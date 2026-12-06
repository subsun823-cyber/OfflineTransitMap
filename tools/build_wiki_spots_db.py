#!/usr/bin/env python3
"""
Build compact offline Kanto Wikipedia summary SQLite database:
  app/src/main/assets/bootstrap/wiki_spots.db

Uses Wikimedia official geo_tags dump (jawiki-latest-geo_tags.sql.gz) combined
with local pois.db / timetable.db to pick ~4,500 high-value Kanto landmarks,
stations, mountains, parks, shrines, temples, museums, and facilities, then
fetches clean official Japanese lead summaries via Wikipedia Action API
(CC BY-SA 4.0).
"""

import concurrent.futures
import gzip
import json
import math
import os
import re
import sqlite3
import sys
import time
import unicodedata
import urllib.parse
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CACHE_DIR = os.path.join(ROOT, "tools", ".cache")
GEO_CACHE = os.path.join(CACHE_DIR, "jawiki-latest-geo_tags.sql.gz")
POIS_DB = os.path.join(ROOT, "app", "src", "main", "assets", "bootstrap", "pois.db")
OUT_DB = os.path.join(ROOT, "app", "src", "main", "assets", "bootstrap", "wiki_spots.db")

USER_AGENT = "OfflineTransitMapWikiBuilder/1.0 (https://github.com/subsun823-cyber/OfflineTransitMap)"

# Kanto bounding box matching KantoPrefectures.kt
KANTO_SOUTH, KANTO_NORTH = 34.90, 37.15
KANTO_WEST, KANTO_EAST = 138.30, 140.90

# Greater Tokyo core (Tokyo + Kanagawa + Saitama + Chiba + Mt. Takao / Hakone / Kamakura / Kawagoe)
CORE_SOUTH, CORE_NORTH = 35.15, 36.15
CORE_WEST, CORE_EAST = 138.90, 140.45

# JR東海 東海道本線（熱海〜沼津〜富士〜静岡〜浜松〜豊橋・御殿場・身延・浜名湖）
TOKAI_SOUTH, TOKAI_NORTH = 34.62, 35.38
TOKAI_WEST, TOKAI_EAST = 137.30, 139.15

# JR東日本 中央本線（相模湖〜大月〜塩山〜石和温泉〜甲府〜小淵沢・富士五湖・昇仙峡）
CHUO_SOUTH, CHUO_NORTH = 35.42, 35.95
CHUO_WEST, CHUO_EAST = 138.25, 139.20

# 主要駅座標アンカー（沿線近傍のランドマーク優先スコア用）
TOKAI_CHUO_HUBS = [
    # JR東海 東海道本線
    (35.1038, 139.0781), (35.1263, 138.9115), (35.1031, 138.8593), (35.1515, 138.6509),
    (35.0233, 138.4890), (34.9717, 138.3891), (34.8721, 138.3183), (34.8495, 138.2528),
    (34.8304, 138.1743), (34.7695, 138.0148), (34.7417, 137.9261), (34.7107, 137.8513),
    (34.7038, 137.7347), (34.6852, 137.6033), (34.7233, 137.4844), (34.7631, 137.3822),
    # 中央本線・富士五湖
    (35.6177, 139.1886), (35.6197, 139.1157), (35.6134, 138.9429), (35.6579, 138.7317),
    (35.6851, 138.6832), (35.6576, 138.6353), (35.6672, 138.5690), (35.7100, 138.4500),
    (35.8644, 138.3168), (35.4981, 138.7689), (35.4871, 138.7809), (35.3606, 138.7274),
]

ESSENTIAL_TOKAI_CHUO_TITLES = [
    # JR東海 東海道本線 全43駅（熱海〜豊橋）
    "熱海駅", "函南駅", "三島駅", "沼津駅", "片浜駅", "原駅 (静岡県)", "東田子の浦駅", "吉原駅",
    "富士駅", "富士川駅", "新蒲原駅", "蒲原駅", "由比駅", "興津駅", "清水駅 (静岡県)", "草薙駅 (JR東海)",
    "東静岡駅", "静岡駅", "安倍川駅", "用宗駅", "焼津駅", "西焼津駅", "藤枝駅", "六合駅",
    "島田駅 (静岡県)", "金谷駅", "菊川駅", "掛川駅", "愛野駅 (静岡県)", "袋井駅", "御厨駅 (静岡県)",
    "磐田駅", "豊田町駅", "天竜川駅", "浜松駅", "高塚駅", "舞阪駅", "弁天島駅", "新居町駅",
    "鷲津駅", "新所原駅", "二川駅", "豊橋駅",
    # 御殿場線・身延線・接続私鉄主要駅
    "国府津駅", "松田駅", "御殿場駅", "裾野駅", "富士宮駅", "西富士宮駅", "身延駅",
    "新静岡駅", "新清水駅", "新浜松駅", "修善寺駅", "富士山駅", "河口湖駅", "下吉田駅",
    # 中央本線 全駅（相模湖〜大月〜甲府〜小淵沢）
    "相模湖駅", "藤野駅", "上野原駅", "四方津駅", "梁川駅 (山梨県)", "鳥沢駅", "猿橋駅", "大月駅",
    "初狩駅", "笹子駅", "甲斐大和駅", "勝沼ぶどう郷駅", "塩山駅", "東山梨駅", "山梨市駅", "春日居町駅",
    "石和温泉駅", "酒折駅", "甲府駅", "竜王駅", "塩崎駅", "韮崎駅", "新府駅", "穴山駅",
    "日野春駅", "長坂駅", "小淵沢駅",
    # 東海道本線 沿線主要観光地・ランドマーク
    "熱海城", "MOA美術館", "来宮神社", "熱海サンビーチ", "熱海梅園", "伊豆山神社",
    "三嶋大社", "三島スカイウォーク", "柿田川", "楽寿園",
    "沼津港", "沼津港深海水族館", "沼津御用邸記念公園", "千本浜", "伊豆・三津シーパラダイス",
    "富士山本宮浅間大社", "白糸の滝 (静岡県)", "田貫湖", "富士山世界遺産センター",
    "三保の松原", "久能山東照宮", "日本平", "日本平動物園", "清水港", "エスパルスドリームプラザ",
    "駿府城", "駿府城公園", "静岡浅間神社", "登呂遺跡", "静岡県庁", "静岡市美術館",
    "焼津さかなセンター", "蓮華寺池公園", "蓬莱橋", "大井川鐵道", "寸又峡",
    "掛川城", "掛川花鳥園", "小國神社", "法多山尊永寺", "エコパスタジアム",
    "浜松城", "アクトシティ浜松", "浜松市楽器博物館", "浜松市動物園", "浜名湖",
    "浜名湖パルパル", "舘山寺温泉", "中田島砂丘", "スズキ歴史館", "航空自衛隊浜松広報館",
    "新居関所", "弁天島海浜公園", "吉田城 (三河国)", "豊橋総合動植物公園", "豊川稲荷",
    # 中央本線・山梨・富士五湖 沿線主要観光地・ランドマーク
    "猿橋", "岩殿山", "富士急ハイランド", "河口湖", "山中湖", "西湖 (富士五湖)", "精進湖", "本栖湖",
    "新倉山浅間公園", "北口本宮冨士浅間神社", "忍野八海", "富士山",
    "恵林寺", "大善寺 (甲州市)", "勝沼ぶどうの丘", "ほったらかし温泉", "笛吹川フルーツ公園",
    "石和温泉", "山梨県立博物館", "甲斐善光寺",
    "武田神社", "甲府城", "舞鶴城公園", "昇仙峡", "山梨県立美術館", "山梨県庁", "甲州夢小路",
    "清里高原", "清泉寮", "身延山久遠寺", "下部温泉", "サントリー白州蒸溜所", "道の駅こぶちさわ",
]

MAJOR_POI_KINDS = {
    "shrine", "temple", "place_of_worship", "museum", "gallery", "attraction",
    "castle", "monument", "memorial", "theme_park", "zoo", "aquarium", "viewpoint",
    "park", "garden", "national_park", "botanical_garden", "nature_reserve", "tower",
    "department_store", "mall", "shopping_centre", "stadium", "theatre", "concert_hall",
    "university", "college", "townhall", "library", "hospital", "arts_centre", "ruins",
    "hotel", "resort", "cinema", "sports_centre", "water_park"
}

ESSENTIAL_KANTO_TITLES = [
    "東京タワー", "東京スカイツリー", "浅草寺", "明治神宮", "皇居", "新宿御苑",
    "上野恩賜公園", "代々木公園", "井の頭恩賜公園", "国営昭和記念公園", "日比谷公園",
    "高尾山", "高尾山薬王院", "八王子城", "多摩動物公園", "高幡不動尊", "深大寺", "大國魂神社",
    "東京ディズニーランド", "東京ディズニーシー", "サンリオピューロランド", "よみうりランド",
    "東京ドーム", "国立競技場", "日本武道館", "東京国際フォーラム", "東京ビッグサイト",
    "六本木ヒルズ", "麻布台ヒルズ", "渋谷スクランブルスクエア", "渋谷ヒカリエ", "サンシャインシティ",
    "横浜ランドマークタワー", "横浜赤レンガ倉庫", "横浜中華街", "横浜・八景島シーパラダイス",
    "山下公園", "三溪園", "江の島", "新江ノ島水族館", "鶴岡八幡宮", "高徳院", "長谷寺 (鎌倉市)",
    "箱根神社", "芦ノ湖", "大涌谷", "小田原城", "川越氷川神社", "喜多院", "鉄道博物館 (さいたま市)",
    "さいたまスーパーアリーナ", "幕張メッセ", "成田山新勝寺", "日光東照宮", "華厳滝", "中禅寺湖",
    "筑波山", "御岳山 (東京都)", "恩賜上野動物園", "葛西臨海水族園", "国立科学博物館", "東京国立博物館",
    "東京駅", "新宿駅", "渋谷駅", "池袋駅", "品川駅", "上野駅", "秋葉原駅", "立川駅", "八王子駅",
    "高尾駅 (東京都)", "町田駅", "横浜駅", "川崎駅", "大宮駅 (埼玉県)", "千葉駅", "鎌倉駅",
    "東京国際空港", "成田国際空港", "イーアス高尾", "ららぽーと立川立飛", "三井アウトレットパーク 多摩南大沢"
]


def normalize_title(title: str) -> str:
    s = unicodedata.normalize("NFKC", title).strip()
    # Remove Wikipedia disambiguation parenthetical suffix e.g. "高尾駅 (東京都)" -> "高尾駅"
    s = re.sub(r"\s*[\(（][^()（）]+[\)）]\s*$", "", s)
    s = re.sub(r"[\s　・\-‐‑–—―_]+", "", s).lower()
    return s


def clean_summary(raw: str, max_chars: int = 210) -> str:
    s = re.sub(r"\s+", " ", (raw or "")).strip()
    if not s:
        return ""
    # Skip disambiguation / non-place stubs
    if "曖昧さ回避" in s or "の一覧" in s[:30]:
        return ""
    if len(s) <= max_chars:
        return s
    # Cut cleanly at the last Japanese sentence period within max_chars
    cut = s[:max_chars]
    last_period = cut.rfind("。")
    if last_period >= 45:
        return cut[: last_period + 1]
    return cut.rstrip("、,・ ") + "…"


def download_geo_tags() -> str:
    os.makedirs(CACHE_DIR, exist_ok=True)
    if not os.path.exists(GEO_CACHE) or os.path.getsize(GEO_CACHE) < 1_000_000:
        url = "https://dumps.wikimedia.org/jawiki/latest/jawiki-latest-geo_tags.sql.gz"
        print(f"Downloading {url} ...")
        req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
        with urllib.request.urlopen(req, timeout=60) as r, open(GEO_CACHE, "wb") as f:
            while True:
                chunk = r.read(131072)
                if not chunk:
                    break
                f.write(chunk)
    print(f"Reading {GEO_CACHE} ({os.path.getsize(GEO_CACHE)/1024/1024:.2f} MB)...")
    with gzip.open(GEO_CACHE, "rt", encoding="utf-8", errors="replace") as f:
        return f.read()


def load_major_poi_grid() -> set:
    grid = set()
    if not os.path.exists(POIS_DB):
        return grid
    conn = sqlite3.connect(POIS_DB)
    cur = conn.cursor()
    ph = ",".join("?" * len(MAJOR_POI_KINDS))
    for lat, lon in cur.execute(f"SELECT lat, lon FROM pois WHERE kind IN ({ph})", tuple(MAJOR_POI_KINDS)):
        gx = int(round(lat * 500))  # ~220m grid
        gy = int(round(lon * 400))
        for dx in (-1, 0, 1):
            for dy in (-1, 0, 1):
                grid.add((gx + dx, gy + dy))
    conn.close()
    print(f"Loaded major POI spatial grid cells: {len(grid)}")
    return grid


def select_candidate_pages(raw_sql: str, poi_grid: set, max_total: int = 4600):
    pat = re.compile(
        r"\(\d+,(\d+),'earth',1,([0-9.-]+),([0-9.-]+),(NULL|\d+),(NULL|'[^']*'),"
    )
    candidates = {}
    for m in pat.finditer(raw_sql):
        pid = int(m.group(1))
        if pid in candidates:
            continue
        lat = float(m.group(2))
        lon = float(m.group(3))
        if not (KANTO_SOUTH <= lat <= KANTO_NORTH and KANTO_WEST <= lon <= KANTO_EAST):
            continue
        dim = int(m.group(4)) if m.group(4) != "NULL" else 0
        gtype = m.group(5).strip("'") if m.group(5) != "NULL" else ""
        in_core = (CORE_SOUTH <= lat <= CORE_NORTH and CORE_WEST <= lon <= CORE_EAST)
        near_poi = (int(round(lat * 500)), int(round(lon * 400))) in poi_grid

        # Score priority (higher = more valuable for offline map users)
        score = 0
        if gtype in ("airport", "park", "isle", "building", "waterbody", "forest"):
            score = 100 if in_core else 82
        elif gtype == "railwaystation":
            score = 98 if in_core else 60
        elif gtype == "mountain":
            score = 96 if in_core else 76
        elif gtype == "landmark":
            if in_core and near_poi:
                score = 90 + (5 if dim >= 500 else 0)
            elif in_core and dim >= 500:
                score = 86
            elif near_poi:
                score = 74
            elif in_core:
                score = 52
            else:
                score = 22
        elif gtype == "edu":
            score = 84 if (in_core and near_poi) else (66 if in_core else 35)
        elif gtype == "city":
            score = 62 if in_core else 45
        elif gtype == "":
            if in_core and near_poi:
                score = 85
            elif near_poi:
                score = 55
            else:
                score = 18
        else:
            score = 10

        candidates[pid] = (score, pid, lat, lon, gtype)

    ranked = sorted(candidates.values(), key=lambda x: (-x[0], x[1]))
    chosen = ranked[:max_total]
    print(f"Selected {len(chosen)} top Kanto candidates out of {len(candidates)} total geo_tags")
    return chosen


def fetch_essential_titles(titles):
    out = []
    for i in range(0, len(titles), 20):
        chunk = titles[i : i + 20]
        params = urllib.parse.urlencode({
            "action": "query",
            "format": "json",
            "formatversion": "2",
            "redirects": "1",
            "titles": "|".join(chunk),
            "prop": "extracts|coordinates",
            "exintro": "1",
            "explaintext": "1",
            "exsentences": "2",
            "exlimit": str(len(chunk)),
            "colimit": "50",
        })
        url = f"https://ja.wikipedia.org/w/api.php?{params}"
        try:
            req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
            with urllib.request.urlopen(req, timeout=20) as r:
                payload = json.loads(r.read().decode("utf-8"))
            for page in payload.get("query", {}).get("pages", []):
                if page.get("missing"):
                    continue
                pid = page.get("pageid")
                title = (page.get("title") or "").strip()
                extract = clean_summary(page.get("extract") or "")
                coords = page.get("coordinates") or []
                if not pid or not title or len(extract) < 24 or not coords:
                    continue
                lat = float(coords[0]["lat"])
                lon = float(coords[0]["lon"])
                cat = "railwaystation" if title.endswith("駅") or "駅 (" in title else "landmark"
                out.append((pid, title, normalize_title(title), lat, lon, cat, extract))
        except Exception as e:
            print("Essential fetch err:", e, file=sys.stderr)
    return out


def fetch_batch(batch_items):
    pids = [str(item[1]) for item in batch_items]
    meta_by_pid = {item[1]: item for item in batch_items}
    params = urllib.parse.urlencode({
        "action": "query",
        "format": "json",
        "formatversion": "2",
        "pageids": "|".join(pids),
        "prop": "extracts",
        "exintro": "1",
        "explaintext": "1",
        "exsentences": "2",
        "exlimit": str(len(pids)),
    })
    url = f"https://ja.wikipedia.org/w/api.php?{params}"
    for attempt in range(4):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
            with urllib.request.urlopen(req, timeout=20) as r:
                payload = json.loads(r.read().decode("utf-8"))
            if "error" in payload:
                print("API error:", payload["error"], file=sys.stderr)
                return []
            out = []
            for page in payload.get("query", {}).get("pages", []):
                if page.get("missing"):
                    continue
                pid = page.get("pageid")
                title = (page.get("title") or "").strip()
                extract = clean_summary(page.get("extract") or "")
                if not pid or not title or len(extract) < 24:
                    continue
                if title.startswith(("Category:", "Template:", "File:", "Portal:", "Wikipedia:")):
                    continue
                _, _, lat, lon, gtype = meta_by_pid[pid]
                out.append((pid, title, normalize_title(title), lat, lon, gtype or "landmark", extract))
            return out
        except Exception as e:
            if attempt == 3:
                return []
            time.sleep(0.8 * (attempt + 1))
    return []


def build_db():
    t0 = time.time()
    raw_sql = download_geo_tags()
    poi_grid = load_major_poi_grid()
    chosen = select_candidate_pages(raw_sql, poi_grid, max_total=7500)

    # Wikipedia API exlimit max is 20 per call
    batches = [chosen[i : i + 20] for i in range(0, len(chosen), 20)]
    print(f"Fetching summaries from ja.wikipedia.org in {len(batches)} batches (4 workers)...")

    rows = []
    done = 0
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as ex:
        for res in ex.map(fetch_batch, batches):
            rows.extend(res)
            done += 1
            if done % 50 == 0 or done == len(batches):
                print(f"  progress: {done}/{len(batches)} batches, {len(rows)} valid articles ({time.time()-t0:.1f}s)")

    essential_rows = fetch_essential_titles(ESSENTIAL_KANTO_TITLES)
    print(f"Fetched {len(essential_rows)} essential iconic Kanto spots")
    rows.extend(essential_rows)

    if os.path.exists(OUT_DB):
        os.remove(OUT_DB)
    os.makedirs(os.path.dirname(OUT_DB), exist_ok=True)

    conn = sqlite3.connect(OUT_DB)
    cur = conn.cursor()
    cur.execute("PRAGMA page_size = 4096")
    cur.execute("PRAGMA journal_mode = OFF")
    cur.execute("""
        CREATE TABLE wiki_spots (
            page_id INTEGER PRIMARY KEY,
            title TEXT NOT NULL,
            norm_title TEXT NOT NULL,
            lat REAL NOT NULL,
            lon REAL NOT NULL,
            category TEXT NOT NULL,
            summary TEXT NOT NULL
        )
    """)
    cur.executemany(
        "INSERT OR REPLACE INTO wiki_spots(page_id, title, norm_title, lat, lon, category, summary) VALUES (?,?,?,?,?,?,?)",
        rows,
    )
    cur.execute("CREATE INDEX idx_wiki_norm_title ON wiki_spots(norm_title)")
    cur.execute("CREATE INDEX idx_wiki_lat_lon ON wiki_spots(lat, lon)")
    conn.commit()
    cur.execute("VACUUM")
    conn.close()

    size_mb = os.path.getsize(OUT_DB) / (1024 * 1024)
    print(f"SUCCESS: {OUT_DB} built with {len(rows)} Kanto Wikipedia spots ({size_mb:.2f} MB) in {time.time()-t0:.1f}s")


def select_tokai_chuo_pages(raw_sql: str, existing_pids: set, max_tokai: int = 1850, max_chuo: int = 850):
    pat = re.compile(
        r"\(\d+,(\d+),'earth',1,([0-9.-]+),([0-9.-]+),(NULL|\d+),(NULL|'[^']*'),"
    )
    tokai_cands = {}
    chuo_cands = {}
    for m in pat.finditer(raw_sql):
        pid = int(m.group(1))
        if pid in existing_pids:
            continue
        lat = float(m.group(2))
        lon = float(m.group(3))
        in_tokai = (TOKAI_SOUTH <= lat <= TOKAI_NORTH and TOKAI_WEST <= lon <= TOKAI_EAST)
        in_chuo = (CHUO_SOUTH <= lat <= CHUO_NORTH and CHUO_WEST <= lon <= CHUO_EAST)
        if not (in_tokai or in_chuo):
            continue
        dim = int(m.group(4)) if m.group(4) != "NULL" else 0
        gtype = m.group(5).strip("'") if m.group(5) != "NULL" else ""

        # 最寄り主要駅・観光ハブとの距離（度）から沿線近接度を評価
        min_deg = min(math.hypot(lat - hlat, lon - hlon) for hlat, hlon in TOKAI_CHUO_HUBS)
        near_corridor = min_deg <= 0.085  # ~9km以内
        mid_corridor = min_deg <= 0.18    # ~20km以内

        if gtype == "railwaystation":
            score = 100
        elif gtype in ("airport", "park", "isle", "building", "waterbody", "forest"):
            score = 96 if near_corridor else 88
        elif gtype == "mountain":
            score = 92
        elif gtype == "edu":
            score = 86 if near_corridor else 72
        elif gtype == "landmark":
            if near_corridor and dim >= 500:
                score = 90
            elif near_corridor:
                score = 82
            elif mid_corridor and dim >= 500:
                score = 78
            elif mid_corridor:
                score = 68
            else:
                score = 45
        elif gtype == "city":
            score = 60 if near_corridor else 42
        elif gtype == "":
            score = 66 if near_corridor else (48 if mid_corridor else 24)
        else:
            score = 20

        entry = (score, pid, lat, lon, gtype)
        if in_tokai and pid not in tokai_cands:
            tokai_cands[pid] = entry
        elif in_chuo and pid not in chuo_cands:
            chuo_cands[pid] = entry

    ranked_tokai = sorted(tokai_cands.values(), key=lambda x: (-x[0], x[1]))[:max_tokai]
    ranked_chuo = sorted(chuo_cands.values(), key=lambda x: (-x[0], x[1]))[:max_chuo]
    print(f"Selected Tokai={len(ranked_tokai)}/{len(tokai_cands)}, Chuo={len(ranked_chuo)}/{len(chuo_cands)} new candidates")
    return ranked_tokai + ranked_chuo


def append_tokai_chuo_to_db():
    t0 = time.time()
    if not os.path.exists(OUT_DB):
        print(f"Base DB not found: {OUT_DB}; running full build instead.")
        build_db()
        return

    conn = sqlite3.connect(OUT_DB)
    existing_pids = set(r[0] for r in conn.execute("SELECT page_id FROM wiki_spots"))
    conn.close()
    print(f"Existing wiki_spots rows: {len(existing_pids)}")

    raw_sql = download_geo_tags()
    chosen = select_tokai_chuo_pages(raw_sql, existing_pids, max_tokai=1850, max_chuo=850)
    batches = [chosen[i : i + 20] for i in range(0, len(chosen), 20)]
    print(f"Fetching Tokai & Chuo Main Line summaries in {len(batches)} batches (4 workers)...")

    rows = []
    done = 0
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as ex:
        for res in ex.map(fetch_batch, batches):
            rows.extend(res)
            done += 1
            if done % 25 == 0 or done == len(batches):
                print(f"  progress: {done}/{len(batches)} batches, {len(rows)} valid articles ({time.time()-t0:.1f}s)")

    essential_rows = fetch_essential_titles(ESSENTIAL_TOKAI_CHUO_TITLES)
    print(f"Fetched {len(essential_rows)} essential Tokai & Chuo Main Line spots")
    rows.extend(essential_rows)

    conn = sqlite3.connect(OUT_DB)
    cur = conn.cursor()
    cur.execute("PRAGMA journal_mode = OFF")
    cur.executemany(
        "INSERT OR REPLACE INTO wiki_spots(page_id, title, norm_title, lat, lon, category, summary) VALUES (?,?,?,?,?,?,?)",
        rows,
    )
    conn.commit()
    total_count = cur.execute("SELECT COUNT(*) FROM wiki_spots").fetchone()[0]
    cur.execute("VACUUM")
    conn.close()

    size_mb = os.path.getsize(OUT_DB) / (1024 * 1024)
    print(f"SUCCESS: {OUT_DB} updated -> {total_count} total Wikipedia spots (+{total_count - len(existing_pids)} net new, {size_mb:.2f} MB) in {time.time()-t0:.1f}s")


if __name__ == "__main__":
    if "--append-tokai-chuo" in sys.argv:
        append_tokai_chuo_to_db()
    else:
        build_db()
