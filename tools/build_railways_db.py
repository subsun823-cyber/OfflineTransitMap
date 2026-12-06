#!/usr/bin/env python3
"""
tokyo.pmtiles および maps/*.pmtiles から鉄道本線（yard/siding/crossover を除外）を抽出し、
MVT タイル境界 [0, extent] での厳密なクリッピングと順方向ギャップ縫合を行って、
往復・折り返しのない高品質な鉄道ナビ用 SQLite データベース (railways.db) を構築する。
"""

import gzip
import math
import os
import sqlite3
import sys
import time
from collections import deque
from pmtiles.reader import MmapSource, all_tiles
import mapbox_vector_tile

sys.stdout.reconfigure(encoding='utf-8')

default_sources = [
    'app/src/main/assets/bootstrap/tokyo.pmtiles',
    'maps/kanagawa.pmtiles',
    'maps/saitama.pmtiles',
    'maps/chiba.pmtiles',
    'maps/ibaraki.pmtiles',
    'maps/tochigi.pmtiles',
    'maps/gunma.pmtiles',
]
if len(sys.argv) > 1:
    src_paths = [p for p in sys.argv[1].split(',') if os.path.exists(p)]
else:
    src_paths = [p for p in default_sources if os.path.exists(p)]

out_path = sys.argv[2] if len(sys.argv) > 2 else 'app/src/main/assets/bootstrap/railways.db'

print("===========================================================")
print(f"Building clean railways.db from {len(src_paths)} sources:")
for sp in src_paths:
    print(f"  - {sp}")
print(f"Target: {out_path}")
print("===========================================================")

def tile_to_latlon(z, x, y, px, py, extent=4096):
    n = 2.0 ** z
    lon_deg = (x + px / float(extent)) / n * 360.0 - 180.0
    my = y + py / float(extent)
    lat_rad = math.atan(math.sinh(math.pi * (1.0 - 2.0 * my / n)))
    lat_deg = math.degrees(lat_rad)
    return lat_deg, lon_deg

def distance_m(lat1, lon1, lat2, lon2):
    dy = (lat2 - lat1) * 110540.0
    dx = (lon2 - lon1) * math.cos(math.radians((lat1 + lat2) * 0.5)) * 111320.0
    return math.hypot(dx, dy)

def unit_vec_m(lat1, lon1, lat2, lon2):
    dy = (lat2 - lat1) * 110540.0
    dx = (lon2 - lon1) * math.cos(math.radians((lat1 + lat2) * 0.5)) * 111320.0
    length = math.hypot(dx, dy)
    if length < 1e-6:
        return None
    return (dx / length, dy / length)

def clip_segment_liang_barsky(x0, y0, x1, y1, xmin, ymin, xmax, ymax):
    """線分 (x0,y0)-(x1,y1) を矩形 [xmin,xmax]x[ymin,ymax] に厳密クリッピング。"""
    dx = x1 - x0
    dy = y1 - y0
    t0 = 0.0
    t1 = 1.0
    for p, q in (
        (-dx, x0 - xmin),
        (dx, xmax - x0),
        (-dy, y0 - ymin),
        (dy, ymax - y0),
    ):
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
    cx0 = x0 + t0 * dx
    cy0 = y0 + t0 * dy
    cx1 = x0 + t1 * dx
    cy1 = y0 + t1 * dy
    return (cx0, cy0, cx1, cy1, t0 > 0.0, t1 < 1.0)

def clip_polyline_to_tile(coords, extent):
    """MVT バッファ領域（[0, extent] 外）を厳密に切り落とし、タイル内ポリライン列へ分割する。"""
    if len(coords) < 2:
        return []
    ext = float(extent)
    pieces = []
    curr = []
    for i in range(len(coords) - 1):
        p0 = coords[i]
        p1 = coords[i + 1]
        clipped = clip_segment_liang_barsky(
            float(p0[0]), float(p0[1]),
            float(p1[0]), float(p1[1]),
            0.0, 0.0, ext, ext
        )
        if clipped is None:
            if len(curr) >= 2:
                pieces.append(curr)
            curr = []
            continue
        cx0, cy0, cx1, cy1, entry_clipped, exit_clipped = clipped
        if abs(cx1 - cx0) < 1e-6 and abs(cy1 - cy0) < 1e-6:
            continue
        if not curr or entry_clipped:
            if len(curr) >= 2:
                pieces.append(curr)
            curr = [(cx0, cy0), (cx1, cy1)]
        else:
            last = curr[-1]
            if abs(last[0] - cx0) > 1e-3 or abs(last[1] - cy0) > 1e-3:
                if len(curr) >= 2:
                    pieces.append(curr)
                curr = [(cx0, cy0), (cx1, cy1)]
            else:
                curr.append((cx1, cy1))
        if exit_clipped:
            if len(curr) >= 2:
                pieces.append(curr)
            curr = []
    if len(curr) >= 2:
        pieces.append(curr)
    return pieces

GRID_CELL_DEG = 0.01
def grid_cell_key(lat, lon):
    y = int(lat / GRID_CELL_DEG)
    x = int(lon / GRID_CELL_DEG)
    return ((y & 0xFFFF) << 16) | (x & 0xFFFF)

t0 = time.time()
raw_lines = []
tile_count = 0
seen_tiles = set()
skipped_service = 0

RAIL_KINDS = {'rail', 'light_rail', 'subway', 'narrow_gauge', 'monorail', 'funicular'}
EXCLUDED_SERVICES = {'yard', 'siding', 'spur', 'crossover'}
EXCLUDED_KIND_DETAILS = {'yard', 'siding', 'spur', 'abandoned', 'disused', 'construction', 'razed', 'miniature'}

for src_path in src_paths:
    with open(src_path, 'rb') as fp:
        src = MmapSource(fp)
        for zxy, data in all_tiles(src):
            if zxy[0] != 14:
                continue
            if zxy in seen_tiles:
                continue
            seen_tiles.add(zxy)
            tile_count += 1
            raw = gzip.decompress(data) if data[:2] == b'\x1f\x8b' else data
            tile = mapbox_vector_tile.decode(raw, default_options={'y_coord_down': True})
            for layer_name in ('roads', 'transit'):
                layer = tile.get(layer_name)
                if not layer:
                    continue
                features = layer.get('features', [])
                extent = layer.get('extent', 4096)
                for f in features:
                    props = f.get('properties', {})
                    k = props.get('kind') or props.get('pmap:kind') or ''
                    kd = props.get('kind_detail') or props.get('pmap:kind_detail') or ''
                    if k not in RAIL_KINDS and kd not in RAIL_KINDS:
                        continue
                    svc = (props.get('service') or '').strip().lower()
                    if svc in EXCLUDED_SERVICES or kd in EXCLUDED_KIND_DETAILS:
                        skipped_service += 1
                        continue

                    geom = f.get('geometry', {})
                    coords = geom.get('coordinates', [])
                    g_type = geom.get('type', '')
                    if g_type == 'LineString':
                        line_list = [coords]
                    elif g_type == 'MultiLineString':
                        line_list = coords
                    else:
                        continue

                    n1 = props.get('name:ja') or props.get('name') or ''
                    n2 = props.get('name2') or ''
                    if n1 and n2 and n2 not in n1:
                        name = f"{n1} {n2}".strip()
                    else:
                        name = n1 or n2 or props.get('name:en') or ''

                    for l in line_list:
                        if len(l) < 2:
                            continue
                        clipped_pieces = clip_polyline_to_tile(l, extent)
                        for piece in clipped_pieces:
                            pts = [
                                (
                                    tile_to_latlon(zxy[0], zxy[1], zxy[2], px, py, extent),
                                    (px <= 0.5 or px >= extent - 0.5 or py <= 0.5 or py >= extent - 0.5)
                                )
                                for px, py in piece
                            ]
                            raw_lines.append((name, pts))

print(
    f"Scanned {tile_count} z14 tiles in {time.time()-t0:.2f}s, "
    f"extracted {len(raw_lines)} clipped mainline polylines (skipped {skipped_service} yard/siding/crossover)"
)

# ノードの統合（約1.1m解像度、タイル境界は隣接タイル同士が同一座標に一致する）
node_map = {}   # (round_lat, round_lon) -> node_id
nodes = []      # [(node_id, lat, lon)]
is_boundary = set()
edges = {}      # (u, v) -> [dist_m, name]

def get_or_create_node(lat, lon, boundary_flag=False):
    # 5 decimal places (~1.1m): 複線間隔(3.8〜4.5m)を潰さず、タイル境界の一致点を統合
    key = (round(lat, 5), round(lon, 5))
    nid = node_map.get(key)
    if nid is not None:
        if boundary_flag:
            is_boundary.add(nid)
        return nid
    nid = len(nodes) + 1
    node_map[key] = nid
    nodes.append((nid, lat, lon))
    if boundary_flag:
        is_boundary.add(nid)
    return nid

for name, pts in raw_lines:
    prev_id = None
    for (lat, lon), bflag in pts:
        curr_id = get_or_create_node(lat, lon, bflag)
        if prev_id is not None and prev_id != curr_id:
            u, v = (prev_id, curr_id) if prev_id < curr_id else (curr_id, prev_id)
            if (u, v) not in edges:
                u_lat, u_lon = nodes[u - 1][1], nodes[u - 1][2]
                v_lat, v_lon = nodes[v - 1][1], nodes[v - 1][2]
                d = max(1, int(round(distance_m(u_lat, u_lon, v_lat, v_lon))))
                edges[(u, v)] = [d, name]
            elif not edges[(u, v)][1] and name:
                edges[(u, v)][1] = name
        prev_id = curr_id

print(f"Initial clipped graph: {len(nodes)} nodes, {len(edges)} edges")

# 隣接リスト構築
adj = {}
for (u, v), (d, name) in edges.items():
    adj.setdefault(u, set()).add(v)
    adj.setdefault(v, set()).add(u)

def within_hops(start, target, max_hops=10):
    if start == target:
        return True
    visited = {start}
    q = deque([(start, 0)])
    while q:
        curr, depth = q.popleft()
        if depth >= max_hops:
            continue
        for nb in adj.get(curr, ()):
            if nb == target:
                return True
            if nb not in visited:
                visited.add(nb)
                q.append((nb, depth + 1))
    return False

def dead_end_dir(nid):
    nbs = adj.get(nid)
    if not nbs or len(nbs) != 1:
        return None
    nb = next(iter(nbs))
    # ノードから外向き（進行方向）の単位ベクトル
    return unit_vec_m(nodes[nb - 1][1], nodes[nb - 1][2], nodes[nid - 1][1], nodes[nid - 1][2])

def dead_end_name(nid):
    nbs = adj.get(nid)
    if not nbs or len(nbs) != 1:
        return ''
    nb = next(iter(nbs))
    pair = (nid, nb) if nid < nb else (nb, nid)
    return edges.get(pair, [0, ''])[1]

def names_compatible(n1, n2):
    if not n1 or not n2:
        return True
    if n1 == n2 or n1 in n2 or n2 in n1:
        return True
    # 共通の2文字以上の路線コア名があるか（例: 中央本線 と 中央線）
    for tok in ('中央', '京王', '小田急', '西武', '東武', '東急', '京急', '京成', '相鉄', '山手', '総武', '常磐', '東海道', '横須賀', '高崎', '宇都宮', '武蔵野', '南武', '横浜', '青梅', '五日市', '八高', '相模', '川越', '埼京', '湘南', '京葉', '内房', '外房', '成田', 'つくば', '都営', '東京メトロ', '銀座', '丸ノ内', '日比谷', '東西', '千代田', '有楽町', '半蔵門', '南北', '副都心', '浅草', '三田', '新宿', '大江戸', '江ノ電', 'ゆりかもめ', 'りんかい', 'モノレール'):
        if tok in n1 and tok in n2:
            return True
    return False

def stitch_dead_ends(max_dist_m, min_fwd_dot, min_collinear_dot, max_hop_guard, allow_close_snap=False):
    dead_ends = [nid for nid, nbs in adj.items() if len(nbs) == 1]
    fine_deg = 0.001
    fine_grid = {}
    for nid in dead_ends:
        lat, lon = nodes[nid - 1][1], nodes[nid - 1][2]
        fine_grid.setdefault((int(lat / fine_deg), int(lon / fine_deg)), []).append(nid)

    stitched = 0
    for u in dead_ends:
        if len(adj.get(u, ())) != 1:
            continue
        du = dead_end_dir(u)
        if du is None:
            continue
        u_lat, u_lon = nodes[u - 1][1], nodes[u - 1][2]
        u_name = dead_end_name(u)
        fy, fx = int(u_lat / fine_deg), int(u_lon / fine_deg)

        best_v = None
        best_score = 1e18
        best_d = 0.0
        for dy in (-1, 0, 1):
            for dx in (-1, 0, 1):
                for v in fine_grid.get((fy + dy, fx + dx), ()):
                    if v == u or len(adj.get(v, ())) != 1:
                        continue
                    pair = (u, v) if u < v else (v, u)
                    if pair in edges:
                        continue
                    v_lat, v_lon = nodes[v - 1][1], nodes[v - 1][2]
                    d = distance_m(u_lat, u_lon, v_lat, v_lon)
                    if d > max_dist_m:
                        continue
                    dv = dead_end_dir(v)
                    if dv is None:
                        continue
                    v_name = dead_end_name(v)
                    if not names_compatible(u_name, v_name):
                        continue

                    uv = unit_vec_m(u_lat, u_lon, v_lat, v_lon)
                    if uv is None:
                        if not allow_close_snap:
                            continue
                        fwd_u = 1.0
                        fwd_v = 1.0
                        collinear = -(du[0] * dv[0] + du[1] * dv[1])
                    else:
                        fwd_u = du[0] * uv[0] + du[1] * uv[1]
                        fwd_v = -(dv[0] * uv[0] + dv[1] * uv[1])
                        collinear = -(du[0] * dv[0] + du[1] * dv[1])

                    if allow_close_snap and d <= 3.2 and collinear >= 0.55:
                        pass  # タイル境界の微小量子化誤差を許容
                    else:
                        if fwd_u < min_fwd_dot or fwd_v < min_fwd_dot or collinear < min_collinear_dot:
                            continue

                    if within_hops(u, v, max_hop_guard):
                        continue

                    score = d * (2.2 - 0.6 * min(fwd_u, fwd_v) - 0.6 * collinear)
                    if score < best_score:
                        best_score = score
                        best_v = v
                        best_d = d

        if best_v is not None:
            pair = (u, best_v) if u < best_v else (best_v, u)
            link_name = u_name or dead_end_name(best_v) or 'rail_link'
            edges[pair] = [max(1, int(round(best_d))), link_name]
            adj[u].add(best_v)
            adj[best_v].add(u)
            stitched += 1
    return stitched

# Pass 1: タイル境界の微小ギャップ（<= 7m）を順方向厳密溶接
s1 = stitch_dead_ends(max_dist_m=7.0, min_fwd_dot=0.50, min_collinear_dot=0.65, max_hop_guard=8, allow_close_snap=True)
# Pass 2: 橋梁・高架・駅構内の短い順方向ギャップ（<= 65m）を厳密な同一直線条件で縫合
s2 = stitch_dead_ends(max_dist_m=65.0, min_fwd_dot=0.84, min_collinear_dot=0.82, max_hop_guard=14, allow_close_snap=False)
print(f"Direction-aware stitched: pass1(<=7m)={s1}, pass2(<=65m)={s2}")

# Pass 3: 分岐部から突き出た35m未満の短い袋小路スタブを除去（駅終端は残す）
pruned = 0
for _ in range(3):
    to_remove = []
    for nid, nbs in list(adj.items()):
        if len(nbs) == 1:
            nb = next(iter(nbs))
            if len(adj.get(nb, ())) >= 3:
                pair = (nid, nb) if nid < nb else (nb, nid)
                if edges.get(pair, [999, ''])[0] <= 35:
                    to_remove.append((nid, nb, pair))
    if not to_remove:
        break
    for nid, nb, pair in to_remove:
        if pair in edges:
            del edges[pair]
        adj[nid].discard(nb)
        adj[nb].discard(nid)
        pruned += 1

print(f"Pruned {pruned} micro dead-end junction stubs")

# 孤立ノードを除去してコンパクトに番号振り直し
used_nodes = set()
for u, v in edges.keys():
    used_nodes.add(u)
    used_nodes.add(v)

new_id_map = {}
node_rows = []
for old_id in sorted(used_nodes):
    _, lat, lon = nodes[old_id - 1]
    new_id = len(node_rows) + 1
    new_id_map[old_id] = new_id
    node_rows.append((new_id, lat, lon, grid_cell_key(lat, lon)))

edge_rows = []
for (u, v), (d, name) in edges.items():
    nu = new_id_map[u]
    nv = new_id_map[v]
    u_lat, u_lon = nodes[u - 1][1], nodes[u - 1][2]
    edge_rows.append((nu, nv, d, name, grid_cell_key(u_lat, u_lon)))

print(f"Final clean graph: {len(node_rows)} nodes, {len(edge_rows)} edges")

if os.path.exists(out_path):
    os.remove(out_path)

conn = sqlite3.connect(out_path)
cur = conn.cursor()
cur.execute("PRAGMA journal_mode = OFF")
cur.execute("PRAGMA synchronous = OFF")

cur.execute("""
    CREATE TABLE rail_nodes (
        id INTEGER PRIMARY KEY,
        lat REAL NOT NULL,
        lon REAL NOT NULL,
        grid INTEGER NOT NULL
    )
""")

cur.execute("""
    CREATE TABLE rail_edges (
        u INTEGER NOT NULL,
        v INTEGER NOT NULL,
        dist_m INTEGER NOT NULL,
        name TEXT,
        grid INTEGER NOT NULL
    )
""")

cur.executemany("INSERT INTO rail_nodes (id, lat, lon, grid) VALUES (?, ?, ?, ?)", node_rows)
cur.executemany("INSERT INTO rail_edges (u, v, dist_m, name, grid) VALUES (?, ?, ?, ?, ?)", edge_rows)

print("Building indices...")
cur.execute("CREATE INDEX idx_rail_nodes_grid ON rail_nodes(grid)")
cur.execute("CREATE INDEX idx_rail_edges_grid ON rail_edges(grid)")
cur.execute("CREATE INDEX idx_rail_edges_u ON rail_edges(u)")
cur.execute("CREATE INDEX idx_rail_edges_v ON rail_edges(v)")

conn.commit()
conn.close()

size_mb = os.path.getsize(out_path) / (1024 * 1024)
print(f"Successfully generated {out_path} ({size_mb:.2f} MB) in {time.time()-t0:.2f}s")
