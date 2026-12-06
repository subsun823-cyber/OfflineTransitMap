# -*- coding: utf-8 -*-
"""
東京都外（埼玉・神奈川・山梨・千葉）の自転車・歩行者用オフライン道路グラフ (roads_kanto.db) 自動生成スクリプト
Overpass API (OpenStreetMap) から実際の道路形状データを取得し、RoadRouter.kt がそのまま読み込める
app/src/main/assets/bootstrap/roads_kanto.db を生成します。

【実行方法】
Android Studio 下部の Terminal で以下を実行してください：
python tools/build_kanto_roads_db.py
"""
import json
import math
import sqlite3
import time
import urllib.parse
import urllib.request
from pathlib import Path

GRID_CELL_DEG = 0.01

# 取得対象エリア（東京都外の主要サイクリング・移動圏を分割取得）
REGIONS = [
    ("埼玉南西部（飯能・日高・高麗川・入間・狭山・所沢・川越）", 35.76, 139.20, 35.95, 139.52),
    ("埼玉中央（大宮・浦和・武蔵浦和・朝霞・新座・戸田・川口）", 35.77, 139.52, 35.93, 139.75),
    ("神奈川北西部・山梨東部（橋本・相模原・津久井・相模湖・藤野・上野原・大月）", 35.53, 138.92, 35.66, 139.42),
    ("神奈川東部（町田周辺・川崎・武蔵小杉・登戸・新横浜・横浜）", 35.45, 139.42, 35.64, 139.72),
]

OVERPASS_ENDPOINTS = [
    "https://overpass-api.de/api/interpreter",
    "https://lz4.overpass-api.de/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
]


def grid_cell_key(lat: float, lon: float) -> int:
    y = int(lat / GRID_CELL_DEG)
    x = int(lon / GRID_CELL_DEG)
    return ((y & 0xFFFF) << 16) | (x & 0xFFFF)


def calc_dist_m(lat1: float, lon1: float, lat2: float, lon2: float) -> int:
    dy = (lat2 - lat1) * 110540.0
    dx = (lon2 - lon1) * math.cos(math.radians((lat1 + lat2) * 0.5)) * 111320.0
    return max(1, int(round(math.hypot(dx, dy))))


def classify_highway(hw: str) -> int:
    if hw in ("trunk", "primary", "trunk_link", "primary_link"):
        return 1
    if hw in ("secondary", "tertiary", "secondary_link", "tertiary_link"):
        return 2
    if hw in ("cycleway",):
        return 3
    if hw in ("unclassified", "residential", "living_street"):
        return 4
    if hw in ("pedestrian", "footway", "path"):
        return 5
    return 4


def fetch_overpass_bbox(s: float, w: float, n: float, e: float):
    query = f"""
    [out:json][timeout:60];
    (
      way["highway"~"^(trunk|primary|secondary|tertiary|unclassified|residential|cycleway|trunk_link|primary_link|secondary_link|tertiary_link)$"]({s},{w},{n},{e});
    );
    out body;
    >;
    out skel qt;
    """
    data = urllib.parse.urlencode({"data": query}).encode("utf-8")
    for ep in OVERPASS_ENDPOINTS:
        try:
            req = urllib.request.Request(
                ep,
                data=data,
                headers={"User-Agent": "OfflineTransitMapBuilder/1.0"},
            )
            with urllib.request.urlopen(req, timeout=70) as resp:
                return json.loads(resp.read().decode("utf-8", errors="ignore"))
        except Exception as ex:
            print(f"  エンドポイント {ep} 失敗 ({ex})、次を試行します...")
            time.sleep(2)
    return None


def build_kanto_db(out_path: Path):
    out_path.parent.mkdirs(parents=True, exist_ok=True) if hasattr(out_path.parent, "mkdirs") else out_path.parent.mkdir(parents=True, exist_ok=True)
    if out_path.exists():
        out_path.unlink()

    conn = sqlite3.connect(str(out_path))
    cur = conn.cursor()
    cur.execute("CREATE TABLE road_nodes (id INTEGER PRIMARY KEY, lat REAL, lon REAL, grid INTEGER)")
    cur.execute("CREATE TABLE road_edges (u INTEGER, v INTEGER, dist_m INTEGER, is_walk INTEGER, is_bike INTEGER, road_class INTEGER, grid INTEGER)")
    cur.execute("CREATE INDEX idx_road_nodes_grid ON road_nodes(grid)")
    cur.execute("CREATE INDEX idx_road_edges_grid ON road_edges(grid)")

    osm_node_to_local = {}
    node_coords = {}
    next_local_id = 1
    edge_count = 0

    for label, s, w, n, e in REGIONS:
        print(f"取得中: {label} ({s},{w} - {n},{e}) ...")
        res = fetch_overpass_bbox(s, w, n, e)
        if not res or "elements" not in res:
            print(f"  [スキップ] {label}")
            continue

        elements = res["elements"]
        for el in elements:
            if el.get("type") == "node":
                nid = el["id"]
                if nid not in osm_node_to_local:
                    lat = float(el["lat"])
                    lon = float(el["lon"])
                    lid = next_local_id
                    next_local_id += 1
                    osm_node_to_local[nid] = lid
                    node_coords[lid] = (lat, lon)
                    cur.execute(
                        "INSERT INTO road_nodes VALUES (?, ?, ?, ?)",
                        (lid, lat, lon, grid_cell_key(lat, lon)),
                    )

        for el in elements:
            if el.get("type") == "way":
                tags = el.get("tags", {})
                hw = tags.get("highway", "")
                rc = classify_highway(hw)
                nds = el.get("nodes", [])
                for i in range(len(nds) - 1):
                    u = osm_node_to_local.get(nds[i])
                    v = osm_node_to_local.get(nds[i + 1])
                    if u is not None and v is not None and u != v:
                        lat1, lon1 = node_coords[u]
                        lat2, lon2 = node_coords[v]
                        dist_m = calc_dist_m(lat1, lon1, lat2, lon2)
                        gk = grid_cell_key((lat1 + lat2) * 0.5, (lon1 + lon2) * 0.5)
                        cur.execute(
                            "INSERT INTO road_edges VALUES (?, ?, ?, 1, 1, ?, ?)",
                            (u, v, dist_m, rc, gk),
                        )
                        edge_count += 1
        conn.commit()
        print(f"  -> 累計ノード数: {next_local_id - 1:,} / 累計エッジ数: {edge_count:,}")
        time.sleep(1.5)

    conn.commit()
    conn.close()
    print("==========================================")
    print(f"完了しました！ 出力先: {out_path}")
    print(f"収録ノード数: {next_local_id - 1:,} 件 / 収録道路エッジ数: {edge_count:,} 件")
    print("==========================================")


if __name__ == "__main__":
    target = Path("app/src/main/assets/bootstrap/roads_kanto.db")
    if not target.parent.exists():
        target = Path("roads_kanto.db")
    build_kanto_db(target)
