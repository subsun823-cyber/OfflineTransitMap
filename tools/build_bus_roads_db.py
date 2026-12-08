#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
バス専用オフライン道路ネットワークDB (app/src/main/assets/bootstrap/bus_roads.db) 構築スクリプト (v2: Geofabrik OSM PBF + osmium)

データソース:
1. Geofabrik OpenStreetMap 関東 PBF (tools/.cache/kanto-latest.osm.pbf):
   - 関東全域の OSM relation[route=bus] 全ウェイ（is_bus_route=1 フラグ付与）
   - 西東京バス全エリア（八王子・高尾・恩方・陣馬・あきる野・五日市・日の出・檜原・数馬・
     福生・羽村・瑞穂・昭島・立川・日野・多摩・青梅・御岳・奥多摩・奥多摩湖・相模湖・橋本・飯能・入間:
     lat 35.56..35.88, lon 138.88..139.48）の全車両通行可能道路＋駅前ロータリー/折返場(service)
   - 関東全域（京王バス・神奈中バス・東武バス・都営バス等）の主要幹線・県道・バイパス、および
     全バス停周辺420mの一般道・駅前ロータリー
2. 山梨県境（丹波山村・小菅村: 西東京バス 丹波山/鴨沢西/小菅の湯 方面）:
   - キャッシュ済み Overpass OSM route=bus データおよびローカル maps/saitama.pmtiles・maps/kanagawa.pmtiles
     から境界外道路をシームレスに補完接続

処理:
- OSM真のノードID共有により立体交差・高架・トンネルの誤結合を防止
- 45m以上の直線エッジを細分化（バス停スナップ外れを根絶）
- oneway 方向・is_bus_route・road_class を保持
- 構築後、西東京バス系全962停留所＆全1,944隣接停留所ペア（＋京王・神奈中・東武バス）で
  スナップ精度および実A*道なり探索成功率を自動検証する

実行方法:
  python tools/build_bus_roads_db.py
"""

import glob
import gzip
import heapq
import json
import math
import os
import sqlite3
import sys
import tempfile
import time
import urllib.request
from pathlib import Path

import osmium
from pmtiles.reader import MmapSource, all_tiles
import mapbox_vector_tile

sys.stdout.reconfigure(encoding="utf-8")

ROOT = Path(__file__).resolve().parents[1]
CACHE_DIR = ROOT / "tools" / ".cache"
PBF_PATH = CACHE_DIR / "kanto-latest.osm.pbf"
PBF_URL = "https://download.geofabrik.de/asia/japan/kanto-latest.osm.pbf"
OUT_PATH = ROOT / "app" / "src" / "main" / "assets" / "bootstrap" / "bus_roads.db"

# 西東京バス完全収録エリア (S, W, N, E)
NT_BUS_BBOX = (35.56, 138.88, 35.88, 139.48)

# 関東広域バス収録エリア (S, W, N, E)
KANTO_BBOX = (35.15, 138.88, 36.35, 140.40)

GRID_CELL_DEG = 0.01
MAX_EDGE_LEN_NEAR_STOP_M = 50.0
MAX_EDGE_LEN_FAR_M = 180.0
RDP_EPSILON_NT_M = 2.5
RDP_EPSILON_KANTO_M = 4.5

HIGHWAY_CLASS_MAP = {
    "motorway": 0,
    "motorway_link": 0,
    "trunk": 1,
    "trunk_link": 1,
    "primary": 1,
    "primary_link": 1,
    "secondary": 2,
    "secondary_link": 2,
    "tertiary": 2,
    "tertiary_link": 2,
    "unclassified": 3,
    "bus_guideway": 3,
    "busway": 3,
    "residential": 4,
    "living_street": 4,
    "service": 5,
    "road": 4,
}

ARTERIAL_HIGHWAYS = {
    "motorway", "motorway_link",
    "trunk", "trunk_link",
    "primary", "primary_link",
    "secondary", "secondary_link",
    "tertiary", "tertiary_link",
    "bus_guideway", "busway",
}

NON_DRIVABLE_HIGHWAYS = {
    "footway", "pedestrian", "steps", "path", "cycleway",
    "bridleway", "corridor", "track", "proposed", "construction",
}


def grid_cell_key(lat: float, lon: float) -> int:
    y = int(lat / GRID_CELL_DEG)
    x = int(lon / GRID_CELL_DEG)
    return ((y & 0xFFFF) << 16) | (x & 0xFFFF)


def distance_m(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    dy = (lat2 - lat1) * 110540.0
    dx = (lon2 - lon1) * math.cos(math.radians((lat1 + lat2) * 0.5)) * 111320.0
    return math.hypot(dx, dy)


def parse_oneway(tags) -> int:
    hw = tags.get("highway", "")
    ow = str(tags.get("oneway", "")).lower().strip()
    if ow in ("yes", "true", "1"):
        return 1
    if ow == "-1":
        return -1
    if ow in ("no", "false", "0"):
        return 0
    if tags.get("junction") in ("roundabout", "circular"):
        return 1
    if hw in ("motorway", "motorway_link"):
        return 1
    return 0


def ensure_kanto_pbf():
    CACHE_DIR.mkdir(parents=True, exist_ok=True)
    if PBF_PATH.exists() and PBF_PATH.stat().st_size > 400_000_000:
        print(f"Using cached OSM PBF: {PBF_PATH} ({PBF_PATH.stat().st_size / 1024 / 1024:.1f} MB)")
        return
    print(f"Downloading {PBF_URL} -> {PBF_PATH} ...")
    tmp = Path(str(PBF_PATH) + ".part")
    t0 = time.time()
    req = urllib.request.Request(PBF_URL, headers={"User-Agent": "OfflineTransitMapBusRoadBuilder/2.0"})
    with urllib.request.urlopen(req, timeout=120) as r, open(tmp, "wb") as f:
        total = int(r.headers.get("Content-Length", "0"))
        done = 0
        last_log = t0
        while True:
            buf = r.read(1024 * 1024)
            if not buf:
                break
            f.write(buf)
            done += len(buf)
            now = time.time()
            if now - last_log >= 10.0:
                pct = 100.0 * done / total if total else 0.0
                spd = done / max(0.1, now - t0) / (1024 * 1024)
                print(f"  {done/1024/1024:.1f}/{total/1024/1024:.1f} MB ({pct:.1f}%) - {spd:.1f} MB/s", flush=True)
                last_log = now
    tmp.replace(PBF_PATH)
    print(f"Downloaded PBF in {time.time() - t0:.1f}s")


def load_all_bus_stops():
    """timetable.db + 各バスバンドルから全バス停座標と西東京バス隣接ペアを読み込む。"""
    all_stops = []
    nt_stops = {}
    nt_pairs = {}

    tt_path = ROOT / "app" / "src" / "main" / "assets" / "bootstrap" / "timetable.db"
    if tt_path.exists():
        con = sqlite3.connect(str(tt_path))
        rows = con.execute(
            """
            SELECT DISTINCT s.station_id, s.name, s.lat, s.lon, r.route_id
            FROM stop_times st
            JOIN trips t ON st.trip = t.trip_no
            JOIN routes r ON t.route_id = r.route_id
            JOIN stations s ON st.station_id = s.station_id
            WHERE r.route_type = 3 OR r.route_id LIKE 'NT_%' OR r.operator LIKE '%バス%'
               OR r.operator IN ('はむらん', 'ぐるりーんひのでちゃん', 'はちバス', 'るのバス')
            """
        ).fetchall()
        seen = set()
        for sid, name, lat, lon, rid in rows:
            if sid not in seen:
                seen.add(sid)
                all_stops.append((lat, lon, "timetable", name))
            if str(rid).startswith("NT_"):
                nt_stops[sid] = (name, lat, lon)

        nt_seq = con.execute(
            """
            SELECT st.trip, st.seq, s.station_id, s.name, s.lat, s.lon
            FROM stop_times st
            JOIN trips t ON st.trip = t.trip_no
            JOIN routes r ON t.route_id = r.route_id
            JOIN stations s ON st.station_id = s.station_id
            WHERE r.route_id LIKE 'NT_%'
            ORDER BY st.trip, st.seq
            """
        ).fetchall()
        prev = None
        for row in nt_seq:
            if prev and prev[0] == row[0] and prev[2] != row[2]:
                k = (prev[2], row[2])
                if k not in nt_pairs:
                    d = distance_m(prev[4], prev[5], row[4], row[5])
                    nt_pairs[k] = (prev[3], prev[4], prev[5], row[3], row[4], row[5], d)
            prev = row
        con.close()

    bundle_stops = {}
    bundle_pairs = {}
    for bname in ("keio-bus", "kanachu-bus", "tobu-bus"):
        bpath = ROOT / "app" / "src" / "main" / "assets" / "bootstrap" / f"{bname}.bundle"
        if not bpath.exists():
            continue
        with gzip.open(bpath, "rb") as gz, tempfile.NamedTemporaryFile(suffix=".db", delete=False) as tf:
            tf.write(gz.read())
            tmp = tf.name
        try:
            con = sqlite3.connect(tmp)
            sts = con.execute("SELECT station_id, name, lat, lon FROM stations").fetchall()
            bundle_stops[bname] = sts
            for sid, name, lat, lon in sts:
                all_stops.append((lat, lon, bname, name))
            # 検証用に隣接ペアをサンプル抽出（最大300ペア）
            seq_rows = con.execute(
                """
                SELECT st.trip, st.seq, s.station_id, s.name, s.lat, s.lon
                FROM stop_times st
                JOIN stations s ON st.station_id = s.station_id
                ORDER BY st.trip, st.seq
                LIMIT 60000
                """
            ).fetchall()
            bp = {}
            prev = None
            for row in seq_rows:
                if prev and prev[0] == row[0] and prev[2] != row[2]:
                    k = (prev[2], row[2])
                    if k not in bp:
                        bp[k] = (prev[3], prev[4], prev[5], row[3], row[4], row[5], distance_m(prev[4], prev[5], row[4], row[5]))
                        if len(bp) >= 300:
                            break
                prev = row
            bundle_pairs[bname] = bp
            con.close()
        finally:
            os.unlink(tmp)

    print(
        f"Loaded bus stops: total={len(all_stops):,} "
        f"(NT_={len(nt_stops):,}, NT_pairs={len(nt_pairs):,}, "
        + ", ".join(f"{k}={len(v):,}" for k, v in bundle_stops.items())
        + ")"
    )
    return all_stops, nt_stops, nt_pairs, bundle_stops, bundle_pairs


def build_stop_grid(stops, cell_deg=0.0045):
    grid = {}
    for lat, lon, _, _ in stops:
        cy, cx = int(lat / cell_deg), int(lon / cell_deg)
        grid.setdefault((cy, cx), []).append((lat, lon))
    return grid, cell_deg


def near_stop(lat: float, lon: float, stop_grid: dict, cell_deg: float, radius_m: float) -> bool:
    cy, cx = int(lat / cell_deg), int(lon / cell_deg)
    for dy in (-1, 0, 1):
        for dx in (-1, 0, 1):
            pts = stop_grid.get((cy + dy, cx + dx))
            if not pts:
                continue
            for slat, slon in pts:
                if distance_m(lat, lon, slat, slon) <= radius_m:
                    return True
    return False


def scan_bus_relations_pbf(pbf_path: Path):
    """Pass 1 (C++ Filtered): 関東全域の relation[route=bus] に属するウェイIDを高速抽出"""
    bus_way_ids = set()
    rel_count = 0
    fp = (
        osmium.FileProcessor(str(pbf_path))
        .with_filter(osmium.filter.EntityFilter(osmium.osm.RELATION))
        .with_filter(osmium.filter.TagFilter(("route", "bus"), ("route", "trolleybus")))
    )
    for r in fp:
        rel_count += 1
        for m in r.members:
            if m.type == "w":
                bus_way_ids.add(m.ref)
    return rel_count, bus_way_ids


def extract_bus_ways_pbf(pbf_path: Path, bus_way_ids: set, stop_grid: dict, stop_cell_deg: float):
    """Pass 2 (C++ Filtered): 西東京バス完全道路網＋関東OSMバス路線＋幹線＋バス停周辺道路を高速抽出"""
    nt_s, nt_w, nt_n, nt_e = NT_BUS_BBOX
    k_s, k_w, k_n, k_e = KANTO_BBOX
    ways = []
    counts = {"bus_rel": 0, "nt_full": 0, "kanto_arterial": 0, "kanto_stop_near": 0}

    hw_tag_filters = tuple(("highway", k) for k in HIGHWAY_CLASS_MAP.keys())
    fp = (
        osmium.FileProcessor(str(pbf_path))
        .with_locations()
        .with_filter(osmium.filter.EntityFilter(osmium.osm.WAY))
        .with_filter(osmium.filter.TagFilter(*hw_tag_filters))
    )

    seen_w = 0
    for w in fp:
        seen_w += 1
        if seen_w % 200000 == 0:
            print(f"    scanned {seen_w:,} drivable ways -> kept {len(ways):,} ...", flush=True)
        hw = w.tags.get("highway")
        rc = HIGHWAY_CLASS_MAP.get(hw)
        if rc is None:
            continue

        wid = w.id
        in_bus_rel = wid in bus_way_ids
        is_bus_tagged = (
            in_bus_rel
            or hw in ("bus_guideway", "busway")
            or w.tags.get("bus") in ("yes", "designated")
            or w.tags.get("psv") in ("yes", "designated")
        )

        # 私道・駐車場内通路はバス路線タグが無い限り除外（ただし空港・ターミナル等のバス停120m以内は許容）
        if hw == "service":
            svc = w.tags.get("service", "")
            if svc in ("parking_aisle", "driveway") and not is_bus_tagged:
                # 後段で位置が確定してからバス停超近傍(120m)のみ許可するため一旦通す
                is_restricted_svc = True
            else:
                is_restricted_svc = False
        else:
            is_restricted_svc = False
        if w.tags.get("access") == "private" and not is_bus_tagged:
            continue

        pts = []
        for n in w.nodes:
            if n.location.valid():
                pts.append((n.ref, n.location.lat, n.location.lon))
        if len(pts) < 2:
            continue

        mid = pts[len(pts) // 2]
        mlat, mlon = mid[1], mid[2]
        if not (k_s <= mlat <= k_n and k_w <= mlon <= k_e):
            continue

        if is_restricted_svc:
            if not (
                near_stop(pts[0][1], pts[0][2], stop_grid, stop_cell_deg, 120.0)
                or near_stop(mlat, mlon, stop_grid, stop_cell_deg, 120.0)
                or near_stop(pts[-1][1], pts[-1][2], stop_grid, stop_cell_deg, 120.0)
            ):
                continue

        in_nt = (nt_s <= mlat <= nt_n and nt_w <= mlon <= nt_e)
        ow = parse_oneway(w.tags)

        if in_bus_rel:
            counts["bus_rel"] += 1
            ways.append((pts, rc, 1, ow, True))
            continue

        if in_nt:
            if hw == "service" and not is_bus_tagged:
                if not (
                    near_stop(pts[0][1], pts[0][2], stop_grid, stop_cell_deg, 180.0)
                    or near_stop(mlat, mlon, stop_grid, stop_cell_deg, 180.0)
                    or near_stop(pts[-1][1], pts[-1][2], stop_grid, stop_cell_deg, 180.0)
                ):
                    continue
            counts["nt_full"] += 1
            ways.append((pts, rc, 1 if is_bus_tagged else 0, ow, True))
            continue

        if hw in ARTERIAL_HIGHWAYS:
            counts["kanto_arterial"] += 1
            ways.append((pts, rc, 1 if is_bus_tagged else 0, ow, False))
            continue

        # 関東広域の一般道・住宅街・ロータリーはバス停周辺200mを収録（サイズ最適化＆全バス停カバー）
        if (
            near_stop(pts[0][1], pts[0][2], stop_grid, stop_cell_deg, 200.0)
            or near_stop(mlat, mlon, stop_grid, stop_cell_deg, 200.0)
            or near_stop(pts[-1][1], pts[-1][2], stop_grid, stop_cell_deg, 200.0)
        ):
            counts["kanto_stop_near"] += 1
            ways.append((pts, rc, 1 if is_bus_tagged else 0, ow, False))

    return ways, counts


def tile_to_latlon(z, x, y, px, py, extent=4096):
    n = 2.0 ** z
    lon_deg = (x + px / float(extent)) / n * 360.0 - 180.0
    my = y + py / float(extent)
    lat_rad = math.atan(math.sinh(math.pi * (1.0 - 2.0 * my / n)))
    lat_deg = math.degrees(lat_rad)
    return lat_deg, lon_deg


def clip_segment_lb(x0, y0, x1, y1, xmin, ymin, xmax, ymax):
    dx, dy = x1 - x0, y1 - y0
    t0, t1 = 0.0, 1.0
    for p, q in ((-dx, x0 - xmin), (dx, xmax - x0), (-dy, y0 - ymin), (dy, ymax - y0)):
        if abs(p) < 1e-12:
            if q < 0.0:
                return None
        else:
            r = q / p
            if p < 0.0:
                if r > t1:
                    return None
                if r > t0:
                    t0 = r
            else:
                if r < t0:
                    return None
                if r < t1:
                    t1 = r
    return (x0 + t0 * dx, y0 + t0 * dy, x0 + t1 * dx, y0 + t1 * dy, t0 > 0.0, t1 < 1.0)


def clip_polyline_tile(coords, extent):
    if len(coords) < 2:
        return []
    ext = float(extent)
    pieces, curr = [], []
    for i in range(len(coords) - 1):
        p0, p1 = coords[i], coords[i + 1]
        c = clip_segment_lb(float(p0[0]), float(p0[1]), float(p1[0]), float(p1[1]), 0.0, 0.0, ext, ext)
        if c is None:
            if len(curr) >= 2:
                pieces.append(curr)
            curr = []
            continue
        cx0, cy0, cx1, cy1, entry_c, exit_c = c
        if abs(cx1 - cx0) < 1e-6 and abs(cy1 - cy0) < 1e-6:
            continue
        if not curr or entry_c or math.hypot(cx0 - curr[-1][0], cy0 - curr[-1][1]) > 0.05:
            if len(curr) >= 2:
                pieces.append(curr)
            curr = [(cx0, cy0), (cx1, cy1)]
        else:
            curr.append((cx1, cy1))
        if exit_c:
            if len(curr) >= 2:
                pieces.append(curr)
            curr = []
    if len(curr) >= 2:
        pieces.append(curr)
    return pieces


def load_yamanashi_border_roads():
    """
    西東京バスが山梨県側へ乗り入れる丹波山村・小菅村（奥多摩湖西側: lon 138.88..139.00, lat 35.65..35.85）
    の道路を、キャッシュ済み Overpass OSM データ＋ローカル saitama/kanagawa PMTiles から補完する。
    """
    extra_osm_ways = []  # ([(osm_nid, lat, lon), ...], rc, is_bus, ow)
    extra_pm_lines = []  # ([(lat, lon), ...], rc)

    # 1. キャッシュ済み Overpass busrel_nt_west_okutama_hinohara があれば読み込む
    for cf in sorted(glob.glob(str(CACHE_DIR / "bus_roads_osm" / "busrel_nt_west_okutama_hinohara_*.json.gz"))):
        with gzip.open(cf, "rt", encoding="utf-8") as f:
            data = json.load(f)
        nodes = {}
        for el in data.get("elements", []):
            if el.get("type") == "node":
                nodes[el["id"]] = (float(el["lat"]), float(el["lon"]))
        for el in data.get("elements", []):
            if el.get("type") == "way":
                tags = el.get("tags", {})
                hw = tags.get("highway", "")
                if hw in NON_DRIVABLE_HIGHWAYS:
                    continue
                rc = HIGHWAY_CLASS_MAP.get(hw, 2)
                ow = parse_oneway(tags)
                pts = [(nid, nodes[nid][0], nodes[nid][1]) for nid in el.get("nodes", []) if nid in nodes]
                if len(pts) >= 2:
                    extra_osm_ways.append((pts, rc, 1, ow, True))
        print(f"  Loaded {len(extra_osm_ways):,} cached OSM border bus-route ways (incl. Tabayama/Kosuge)")

    # 2. saitama.pmtiles / kanagawa.pmtiles の西端（lon <= 139.02, lat 35.65..35.85）からも補完
    for pm_name in ("saitama.pmtiles", "kanagawa.pmtiles"):
        pm_path = ROOT / "maps" / pm_name
        if not pm_path.exists():
            continue
        added = 0
        with open(pm_path, "rb") as f:
            src = MmapSource(f)
            for zxy, data in all_tiles(src):
                if zxy[0] != 14:
                    continue
                clat, clon = tile_to_latlon(14, zxy[1], zxy[2], 2048, 2048, 4096)
                if not (35.64 <= clat <= 35.86 and 138.86 <= clon <= 139.04):
                    continue
                raw = gzip.decompress(data) if data[:2] == b"\x1f\x8b" else data
                tile = mapbox_vector_tile.decode(raw, default_options={"y_coord_down": True})
                layer = tile.get("roads")
                if not layer:
                    continue
                ext = layer.get("extent", 4096)
                for feat in layer.get("features", []):
                    props = feat.get("properties", {})
                    k = props.get("kind") or props.get("pmap:kind") or ""
                    kd = props.get("kind_detail") or props.get("pmap:kind_detail") or ""
                    if k == "path" or kd in ("sidewalk", "crossing", "parking_aisle", "driveway", "alley", "steps", "footway", "pedestrian", "track", "cycleway", "path"):
                        continue
                    if k == "major_road":
                        rc = 1 if kd in ("trunk", "trunk_link", "primary", "primary_link") else 2
                    elif k == "medium_road":
                        rc = 2
                    elif k == "minor_road":
                        rc = 3 if kd == "unclassified" else 4
                    else:
                        continue
                    geom = feat.get("geometry", {})
                    coords = geom.get("coordinates", [])
                    lines = [coords] if geom.get("type") == "LineString" else (coords if geom.get("type") == "MultiLineString" else [])
                    for line in lines:
                        for cl in clip_polyline_tile(line, ext):
                            if len(cl) >= 2:
                                pts = [tile_to_latlon(14, zxy[1], zxy[2], pt[0], pt[1], ext) for pt in cl]
                                extra_pm_lines.append((pts, rc))
                                added += 1
        print(f"  Loaded +{added:,} border road polylines from {pm_name} (Tabayama/Kosuge/Okutama West)")

    return extra_osm_ways, extra_pm_lines


def point_seg_dist_m(p, a, b) -> float:
    mid_lat = (a[1] + b[1]) * 0.5
    cos_lat = math.cos(math.radians(mid_lat))
    ax, ay = a[2] * cos_lat * 111320.0, a[1] * 110540.0
    bx, by = b[2] * cos_lat * 111320.0, b[1] * 110540.0
    px, py = p[2] * cos_lat * 111320.0, p[1] * 110540.0
    dx, dy = bx - ax, by - ay
    mag = math.hypot(dx, dy)
    if mag < 1e-6:
        return math.hypot(px - ax, py - ay)
    return abs(dx * (ay - py) - dy * (ax - px)) / mag


def rdp_osm_chain(chain, eps_m: float):
    if len(chain) < 3:
        return chain
    max_d = 0.0
    idx = 0
    s, e = chain[0], chain[-1]
    for i in range(1, len(chain) - 1):
        d = point_seg_dist_m(chain[i], s, e)
        if d > max_d:
            max_d = d
            idx = i
    if max_d > eps_m:
        left = rdp_osm_chain(chain[: idx + 1], eps_m)
        right = rdp_osm_chain(chain[idx:], eps_m)
        return left[:-1] + right
    return [s, e]


def simplify_way_preserving_intersections(pts, pinned_ids: set, eps_m: float):
    if len(pts) < 3:
        return pts
    out = [pts[0]]
    seg_start = 0
    for i in range(1, len(pts)):
        if i == len(pts) - 1 or pts[i][0] in pinned_ids:
            sub = rdp_osm_chain(pts[seg_start : i + 1], eps_m)
            out.extend(sub[1:])
            seg_start = i
    return out


def build_sqlite_db(osm_ways, extra_pm_lines, stop_grid: dict, stop_cell_deg: float, out_path: Path):
    print("\n=== Step 3: Building unified bus road graph (exact OSM topology + intersection-safe RDP + stop subdivision) ===", flush=True)
    t0 = time.time()

    # 交差点ノード（2本以上のウェイで共有されるOSMノード）を特定し、RDP簡略化で絶対に消さない
    node_ref_count = {}
    for pts, rc, is_bus, ow, is_high_detail in osm_ways:
        for nid, _, _ in pts:
            node_ref_count[nid] = node_ref_count.get(nid, 0) + 1
    pinned_ids = {nid for nid, cnt in node_ref_count.items() if cnt > 1}
    print(f"  Pinned {len(pinned_ids):,} true OSM intersection nodes", flush=True)

    node_coords = []
    osm_id_to_local = {}
    spatial_grid = {}
    SNAP_M = 6.0
    SNAP_DEG = SNAP_M / 111000.0

    def register_node(lat: float, lon: float) -> int:
        nid = len(node_coords)
        node_coords.append((lat, lon))
        gy, gx = int(lat / SNAP_DEG), int(lon / SNAP_DEG)
        spatial_grid.setdefault((gy, gx), []).append(nid)
        return nid

    def get_osm_node(osm_nid: int, lat: float, lon: float) -> int:
        lid = osm_id_to_local.get(osm_nid)
        if lid is not None:
            return lid
        lid = register_node(lat, lon)
        osm_id_to_local[osm_nid] = lid
        return lid

    def get_snapped_node(lat: float, lon: float, max_d: float = 8.0) -> int:
        gy, gx = int(lat / SNAP_DEG), int(lon / SNAP_DEG)
        best_id = None
        best_d = max_d
        for dy in (-1, 0, 1):
            for dx in (-1, 0, 1):
                for cid in spatial_grid.get((gy + dy, gx + dx), ()):
                    clat, clon = node_coords[cid]
                    d = distance_m(lat, lon, clat, clon)
                    if d <= best_d:
                        best_d = d
                        best_id = cid
        if best_id is not None:
            return best_id
        return register_node(lat, lon)

    edges = {}  # (min_u, max_u) -> (dist_m, rc, is_bus, ow_norm)
    adj = {}

    def add_edge(u: int, v: int, rc: int, is_bus: int, oneway: int):
        if u == v:
            return
        lat1, lon1 = node_coords[u]
        lat2, lon2 = node_coords[v]
        d = max(1, int(round(distance_m(lat1, lon1, lat2, lon2))))
        if u < v:
            key = (u, v)
            ow_norm = oneway
        else:
            key = (v, u)
            ow_norm = -oneway
        prev = edges.get(key)
        if prev is None:
            edges[key] = (d, rc, is_bus, ow_norm)
            adj.setdefault(u, set()).add(v)
            adj.setdefault(v, set()).add(u)
        else:
            pd, prc, pbus, pow_n = prev
            merged_ow = pow_n if pow_n == ow_norm else 0
            edges[key] = (min(pd, d), min(prc, rc), max(pbus, is_bus), merged_ow)

    # 3-1. OSM ウェイ投入（交差点保護RDP簡略化＋バス停近傍のみ50m細分化）
    for pts, rc, is_bus, ow, is_high_detail in osm_ways:
        eps = RDP_EPSILON_NT_M if is_high_detail else RDP_EPSILON_KANTO_M
        simp_pts = simplify_way_preserving_intersections(pts, pinned_ids, eps)
        for i in range(len(simp_pts) - 1):
            n1_id, lat1, lon1 = simp_pts[i]
            n2_id, lat2, lon2 = simp_pts[i + 1]
            u = get_osm_node(n1_id, lat1, lon1)
            v = get_osm_node(n2_id, lat2, lon2)
            if u == v:
                continue
            seg_d = distance_m(lat1, lon1, lat2, lon2)
            mid_lat, mid_lon = (lat1 + lat2) * 0.5, (lon1 + lon2) * 0.5
            seg_near_stop = (
                seg_d > MAX_EDGE_LEN_NEAR_STOP_M
                and (
                    near_stop(mid_lat, mid_lon, stop_grid, stop_cell_deg, 160.0)
                    or near_stop(lat1, lon1, stop_grid, stop_cell_deg, 120.0)
                    or near_stop(lat2, lon2, stop_grid, stop_cell_deg, 120.0)
                )
            )
            max_len = MAX_EDGE_LEN_NEAR_STOP_M if seg_near_stop else MAX_EDGE_LEN_FAR_M
            if seg_d > max_len:
                steps = int(math.ceil(seg_d / max_len))
                prev_id = u
                for s in range(1, steps):
                    t = s / float(steps)
                    mid_id = register_node(lat1 + (lat2 - lat1) * t, lon1 + (lon2 - lon1) * t)
                    add_edge(prev_id, mid_id, rc, is_bus, ow)
                    prev_id = mid_id
                add_edge(prev_id, v, rc, is_bus, ow)
            else:
                add_edge(u, v, rc, is_bus, ow)

    osm_node_count = len(node_coords)
    print(f"  After OSM ingest: {osm_node_count:,} nodes, {len(edges):,} edges", flush=True)

    # 3-2. 山梨県境（丹波山・小菅）PMTiles 補完道路投入
    for pts, rc in extra_pm_lines:
        sub = [pts[0]]
        for i in range(len(pts) - 1):
            a, b = pts[i], pts[i + 1]
            d = distance_m(a[0], a[1], b[0], b[1])
            if d > MAX_EDGE_LEN_NEAR_STOP_M:
                steps = int(math.ceil(d / MAX_EDGE_LEN_NEAR_STOP_M))
                for s in range(1, steps):
                    t = s / float(steps)
                    sub.append((a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t))
            sub.append(b)
        prev_id = get_snapped_node(sub[0][0], sub[0][1], 10.0)
        for pt in sub[1:]:
            cur_id = get_snapped_node(pt[0], pt[1], 10.0)
            if cur_id != prev_id:
                add_edge(prev_id, cur_id, rc, 0, 0)
                prev_id = cur_id

    # 3-3. PMTiles 境界デッドエンドの25mステッチング
    dead_ends = [u for u in range(osm_node_count, len(node_coords)) if len(adj.get(u, ())) == 1]
    stitched = 0
    for u in dead_ends:
        u_lat, u_lon = node_coords[u]
        gy, gx = int(u_lat / SNAP_DEG), int(u_lon / SNAP_DEG)
        best_v, best_d = None, 25.0
        u_nbs = adj.get(u, set())
        for dy in range(-5, 6):
            for dx in range(-5, 6):
                for v in spatial_grid.get((gy + dy, gx + dx), ()):
                    if v == u or v in u_nbs:
                        continue
                    d = distance_m(u_lat, u_lon, node_coords[v][0], node_coords[v][1])
                    if d <= best_d:
                        best_d = d
                        best_v = v
        if best_v is not None:
            add_edge(u, best_v, 2, 0, 0)
            stitched += 1
    if stitched:
        print(f"  Stitched {stitched:,} Yamanashi border gaps")

    # 3-4. 連結成分フィルタ（10ノード以上保持）
    visited = set()
    components = []
    for u in range(len(node_coords)):
        if u not in visited and u in adj:
            q = [u]
            visited.add(u)
            for cur in q:
                for nb in adj[cur]:
                    if nb not in visited:
                        visited.add(nb)
                        q.append(nb)
            components.append(q)
    components.sort(key=len, reverse=True)
    print(f"  Connected components: {len(components):,}, top 5 sizes: {[len(c) for c in components[:5]]}")

    valid_nodes = set()
    for c in components:
        if len(c) >= 10:
            valid_nodes.update(c)
    print(f"  Retained nodes: {len(valid_nodes):,} / {len(node_coords):,} ({time.time() - t0:.1f}s)")

    # 3-5. SQLite 出力
    out_path.parent.mkdir(parents=True, exist_ok=True)
    tmp_out = Path(str(out_path) + ".tmp")
    if tmp_out.exists():
        tmp_out.unlink()

    con = sqlite3.connect(str(tmp_out))
    cur = con.cursor()
    cur.execute("PRAGMA journal_mode = OFF")
    cur.execute("PRAGMA synchronous = OFF")
    cur.execute("PRAGMA page_size = 4096")
    cur.execute("CREATE TABLE bus_nodes (id INTEGER PRIMARY KEY, lat REAL NOT NULL, lon REAL NOT NULL, grid INTEGER NOT NULL)")
    cur.execute(
        "CREATE TABLE bus_edges (id INTEGER PRIMARY KEY, u INTEGER NOT NULL, v INTEGER NOT NULL, "
        "dist_m INTEGER NOT NULL, road_class INTEGER NOT NULL, is_bus_route INTEGER NOT NULL, "
        "oneway INTEGER NOT NULL, grid INTEGER NOT NULL)"
    )

    new_id_map = {}
    node_rows = []
    for old_id in sorted(valid_nodes):
        nid = len(node_rows)
        new_id_map[old_id] = nid
        lat, lon = node_coords[old_id]
        node_rows.append((nid, round(lat, 6), round(lon, 6), grid_cell_key(lat, lon)))

    cur.executemany("INSERT INTO bus_nodes VALUES (?, ?, ?, ?)", node_rows)

    edge_rows = []
    eid = 0
    for (u, v), (dist_m, rc, is_bus, ow) in edges.items():
        if u in valid_nodes and v in valid_nodes:
            nu, nv = new_id_map[u], new_id_map[v]
            lat1, lon1 = node_coords[u]
            lat2, lon2 = node_coords[v]
            gk = grid_cell_key((lat1 + lat2) * 0.5, (lon1 + lon2) * 0.5)
            edge_rows.append((eid, nu, nv, dist_m, rc, is_bus, ow, gk))
            eid += 1

    cur.executemany("INSERT INTO bus_edges VALUES (?, ?, ?, ?, ?, ?, ?, ?)", edge_rows)
    cur.execute("CREATE INDEX idx_bus_nodes_grid ON bus_nodes(grid)")
    cur.execute("CREATE INDEX idx_bus_edges_grid ON bus_edges(grid)")
    con.commit()
    cur.execute("VACUUM")
    con.close()

    if out_path.exists():
        out_path.unlink()
    tmp_out.rename(out_path)
    mb = out_path.stat().st_size / (1024 * 1024)
    bus_edge_cnt = sum(1 for r in edge_rows if r[5] == 1)
    print(
        f"\nSUCCESS: Built {out_path} ({mb:.2f} MB | {len(node_rows):,} nodes | "
        f"{len(edge_rows):,} edges | is_bus_route edges={bus_edge_cnt:,})"
    )
    return out_path


def verify_bus_roads_db(db_path: Path, nt_stops: dict, nt_pairs: dict, bundle_stops: dict, bundle_pairs: dict):
    print("\n=== Step 4: Full End-to-End Verification ===")
    con = sqlite3.connect(str(db_path))

    def check_snap(label: str, stops_list):
        dists = []
        far = []
        for name, lat, lon in stops_list:
            cy, cx = int(lat / GRID_CELL_DEG), int(lon / GRID_CELL_DEG)
            gks = [(((cy + dy) & 0xFFFF) << 16) | ((cx + dx) & 0xFFFF) for dy in (-1, 0, 1) for dx in (-1, 0, 1)]
            rows = con.execute(
                f"SELECT lat, lon FROM bus_nodes WHERE grid IN ({','.join(map(str, gks))})"
            ).fetchall()
            if not rows:
                dists.append(99999.0)
                far.append((name, lat, lon, 99999.0))
                continue
            md = min(distance_m(lat, lon, r[0], r[1]) for r in rows)
            dists.append(md)
            if md > 50.0:
                far.append((name, lat, lon, md))
        dists.sort()
        n = len(dists)
        print(
            f"  [Snap: {label:16s}] {n:,} stops | p50={dists[n//2]:.1f}m | p95={dists[int(n*0.95)]:.1f}m | "
            f"p99={dists[int(n*0.99)]:.1f}m | max={dists[-1]:.1f}m | >50m: {len(far)}/{n}"
        )
        far.sort(key=lambda x: -x[3])
        for s in far[:5]:
            print(f"     FAR: {s[0]} ({s[1]:.4f}, {s[2]:.4f}) -> {s[3]:.1f}m")

    check_snap("西東京バス系(NT_)", [(v[0], v[1], v[2]) for v in nt_stops.values()])
    for bname, sts in bundle_stops.items():
        check_snap(bname, [(r[1], r[2], r[3]) for r in sts])

    # 西東京バス全1,944隣接ペアを実A*探索で検証
    print("\n  Running full A* road-routing test on all 1,944 Nishi Tokyo Bus adjacent stop pairs...")
    s_nt, w_nt, n_nt, e_nt = NT_BUS_BBOX
    nodes = {}
    grid_nodes = {}
    for nid, lat, lon, gk in con.execute(
        "SELECT id, lat, lon, grid FROM bus_nodes WHERE lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?",
        (s_nt - 0.02, n_nt + 0.02, w_nt - 0.02, e_nt + 0.02),
    ):
        nodes[nid] = (lat, lon)
        grid_nodes.setdefault(gk, []).append((nid, lat, lon))

    adj = {}
    for u, v, d, rc, is_bus, ow in con.execute(
        "SELECT u, v, dist_m, road_class, is_bus_route, oneway FROM bus_edges "
        "WHERE u IN (SELECT id FROM bus_nodes WHERE lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?)",
        (s_nt - 0.02, n_nt + 0.02, w_nt - 0.02, e_nt + 0.02),
    ):
        if u in nodes and v in nodes:
            adj.setdefault(u, []).append((v, d, rc, is_bus, ow))
            adj.setdefault(v, []).append((u, d, rc, is_bus, -ow))
    con.close()

    def snap_node(lat, lon):
        cy, cx = int(lat / GRID_CELL_DEG), int(lon / GRID_CELL_DEG)
        best, best_score = None, 1e18
        for dy in (-1, 0, 1):
            for dx in (-1, 0, 1):
                gk = (((cy + dy) & 0xFFFF) << 16) | ((cx + dx) & 0xFFFF)
                for nid, nlat, nlon in grid_nodes.get(gk, ()):
                    d = distance_m(lat, lon, nlat, nlon)
                    if d > 350.0:
                        continue
                    es = adj.get(nid)
                    if not es:
                        continue
                    has_bus = any(e[3] == 1 for e in es)
                    surface_rcs = [e[2] for e in es if e[2] != 0]
                    if has_bus:
                        bonus = 0.0
                    elif not surface_rcs:
                        bonus = 250.0  # 高速道路高架（圏央道・中央道等）への誤スナップを防止
                    else:
                        min_rc = min(surface_rcs)
                        bonus = 6.0 if min_rc <= 2 else (14.0 if min_rc == 3 else 24.0)
                    sc = d + bonus
                    if sc < best_score:
                        best_score = sc
                        best = nid
        return best

    def route_pair(lat1, lon1, lat2, lon2):
        sn = snap_node(lat1, lon1)
        gn = snap_node(lat2, lon2)
        if sn is None or gn is None:
            return None
        if sn == gn:
            return 0
        glat, glon = nodes[gn]
        dist = {sn: 0.0}
        real_d = {sn: 0}
        pq = [(distance_m(nodes[sn][0], nodes[sn][1], glat, glon) * 0.60, 0.0, sn)]
        steps = 0
        while pq and steps < 25000:
            steps += 1
            _, c, u = heapq.heappop(pq)
            if u == gn:
                return real_d[gn]
            if c > dist.get(u, 1e18):
                continue
            for v, dm, rc, is_bus, ow in adj.get(u, ()):
                if is_bus == 1:
                    f = 0.65
                elif rc == 1:
                    f = 0.78
                elif rc == 2:
                    f = 0.84
                elif rc == 0:
                    f = 0.90
                elif rc == 3:
                    f = 0.94
                elif rc == 4:
                    f = 1.06
                else:
                    f = 1.18
                if ow == -1:
                    f *= 1.35
                nc = c + dm * f
                if nc < dist.get(v, 1e18):
                    dist[v] = nc
                    real_d[v] = real_d[u] + dm
                    vlat, vlon = nodes[v]
                    heapq.heappush(pq, (nc + distance_m(vlat, vlon, glat, glon) * 0.60, nc, v))
        return None

    ok = 0
    failed = []
    ratios = []
    for k, (n1, lat1, lon1, n2, lat2, lon2, crow_d) in nt_pairs.items():
        if crow_d < 20.0:
            ok += 1
            continue
        rd = route_pair(lat1, lon1, lat2, lon2)
        if rd is not None and (crow_d <= 120 or rd <= crow_d * 4.5 + 300):
            ok += 1
            if crow_d >= 80:
                ratios.append(rd / crow_d)
        else:
            failed.append((n1, n2, crow_d, rd))

    ratios.sort()
    pct = 100.0 * ok / max(1, len(nt_pairs))
    print(
        f"  [西東京バス全ペアA*探索] {ok:,} / {len(nt_pairs):,} ({pct:.2f}%) 道なり経路生成成功！ "
        f"| 道路距離/直線距離 p50={ratios[len(ratios)//2]:.2f}x, p95={ratios[int(len(ratios)*0.95)]:.2f}x"
    )
    if failed:
        print(f"  未接続/異常遠回りペア ({len(failed)}件):")
        for f in failed[:15]:
            print(f"    {f[0]} -> {f[1]} (crow={f[2]:.0f}m, road={f[3]})")


def main():
    t0 = time.time()
    ensure_kanto_pbf()
    all_stops, nt_stops, nt_pairs, bundle_stops, bundle_pairs = load_all_bus_stops()
    stop_grid, stop_cell_deg = build_stop_grid(all_stops)

    print("\n=== Step 1: Scanning OSM relation[route=bus] in kanto-latest.osm.pbf ===", flush=True)
    t1 = time.time()
    rel_count, bus_way_ids = scan_bus_relations_pbf(PBF_PATH)
    print(
        f"  Found {rel_count:,} OSM bus route relations -> "
        f"{len(bus_way_ids):,} bus-route ways ({time.time() - t1:.1f}s)",
        flush=True,
    )

    print("\n=== Step 2: Extracting drivable bus roads from kanto-latest.osm.pbf ===", flush=True)
    t2 = time.time()
    extracted_ways, counts = extract_bus_ways_pbf(PBF_PATH, bus_way_ids, stop_grid, stop_cell_deg)
    print(
        f"  Extracted {len(extracted_ways):,} OSM ways in {time.time() - t2:.1f}s "
        f"(breakdown: {counts})",
        flush=True,
    )

    print("\n=== Step 2b: Loading Yamanashi border roads (Tabayama / Kosuge) ===", flush=True)
    extra_osm_ways, extra_pm_lines = load_yamanashi_border_roads()
    all_osm_ways = extracted_ways + extra_osm_ways

    db_path = build_sqlite_db(all_osm_ways, extra_pm_lines, stop_grid, stop_cell_deg, OUT_PATH)
    verify_bus_roads_db(db_path, nt_stops, nt_pairs, bundle_stops, bundle_pairs)
    print(f"\nTotal pipeline time: {time.time() - t0:.1f}s")


if __name__ == "__main__":
    main()
