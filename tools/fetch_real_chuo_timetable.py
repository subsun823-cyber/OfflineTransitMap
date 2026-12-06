# -*- coding: utf-8 -*-
"""
JR中央本線（東京〜高尾〜大月〜甲府 全43駅）実ダイヤ・オフライン時刻表バンドル生成スクリプト
--------------------------------------------------------------------------------
・Yahoo!乗換案内（ジョルダン提携エンジン）の全43駅時刻表＆全列車詳細停車駅データ
  (inputs/chuo/chuo_yahoo_trains_detail.json) から1分単位の正確な着発時刻(arr_sec / dep_sec)を完全収録
・東京〜高尾間の全24駅（神田・御茶ノ水・四ツ谷・新宿・中野・高円寺・阿佐ケ谷・荻窪・西荻窪・
  吉祥寺・三鷹・武蔵境・東小金井・武蔵小金井・国分寺・西国分寺・国立・立川・日野・豊田・
  八王子・西八王子・高尾）および高尾〜甲府間の全19駅（相模湖・藤野・上野原・四方津・梁川・
  鳥沢・猿橋・大月・初狩・笹子・甲斐大和・勝沼ぶどう郷・塩山・東山梨・山梨市・春日居町・
  石和温泉・酒折・甲府）の計43駅を網羅
・四方津・上野原・大月・初狩・塩山・山梨市・石和温泉等での特急待避・長時間停車も着時刻と発時刻を分離して完全再現
・塩山〜甲府間の区間列車および平日・土休日のダイヤ差も完全収録
・高尾〜甲府間の普通列車は「普通」、東京〜大月・河口湖直通等のグリーン車連結12両編成は
  「快速(12両) / 中央特快(12両) / 通勤快速(12両) / 通勤特快(12両)」として区別
・特急「あずさ」「かいじ」「富士回遊」は高尾駅を通過し、実際の停車駅のみに停車
"""

import gzip
import hashlib
import json
import re
import sqlite3
import time
from pathlib import Path

PREFIX = "JR_CHUO_EXT:"
START_DATE = 20260314
END_DATE = 20270312
NOTE_TEXT = "JR東日本 中央本線・中央快速線直通（東京〜高尾〜大月〜甲府）全43駅・種別別全停車駅実ダイヤ収録"

# ==============================================================================
# 収録駅マスタ（東京〜高尾〜大月〜甲府 全43駅・抜け駅なし）
# ==============================================================================
STATIONS = [
    ("東京", 35.681278, 139.766250, "とうきょう", "22828"),          # 01 (idx 0)
    ("神田", 35.691690, 139.770883, "かんだ", "22617"),              # 02 (idx 1)
    ("御茶ノ水", 35.699855, 139.763786, "おちゃのみず", "22582"),    # 03 (idx 2)
    ("四ツ谷", 35.686014, 139.730667, "よつや", "23041"),            # 04 (idx 3)
    ("新宿", 35.689583, 139.700361, "しんじゅく", "22741"),          # 05 (idx 4)
    ("中野", 35.705797, 139.665831, "なかの", "22849"),              # 06 (idx 5)
    ("高円寺", 35.705326, 139.649664, "こうえんじ", "22671"),        # 07 (idx 6)
    ("阿佐ケ谷", 35.704885, 139.635863, "あさがや", "22494"),        # 08 (idx 7)
    ("荻窪", 35.704523, 139.620109, "おぎくぼ", "22573"),            # 09 (idx 8)
    ("西荻窪", 35.703806, 139.599361, "にしおぎくぼ", "22867"),      # 10 (idx 9)
    ("吉祥寺", 35.703119, 139.579767, "きちじょうじ", "22637"),      # 11 (idx 10)
    ("三鷹", 35.702708, 139.560831, "みたか", "22986"),              # 12 (idx 11)
    ("武蔵境", 35.702111, 139.544167, "むさしさかい", "23008"),      # 13 (idx 12)
    ("東小金井", 35.701528, 139.524167, "ひがしこがねい", "22933"),  # 14 (idx 13)
    ("武蔵小金井", 35.701222, 139.506389, "むさしこがねい", "23006"),# 15 (idx 14)
    ("国分寺", 35.700139, 139.480278, "こくぶんじ", "22676"),        # 16 (idx 15)
    ("西国分寺", 35.699778, 139.465972, "にしこくぶんじ", "22872"),  # 17 (idx 16)
    ("国立", 35.699222, 139.446306, "くにたち", "22646"),            # 18 (idx 17)
    ("立川", 35.698056, 139.413778, "たちかわ", "22799"),            # 19 (idx 18)
    ("日野", 35.679139, 139.393722, "ひの", "22949"),                # 20 (idx 19)
    ("豊田", 35.659500, 139.381444, "とよだ", "22840"),              # 21 (idx 20)
    ("八王子", 35.655583, 139.338861, "はちおうじ", "22905"),        # 22 (idx 21)
    ("西八王子", 35.656667, 139.312583, "にしはちおうじ", "22881"),  # 23 (idx 22)
    ("高尾", 35.642111, 139.281833, "たかお", "22787"),              # 24 (idx 23)
    ("相模湖", 35.617028, 139.188944, "さがみこ", "23174"),          # 25 (idx 24)
    ("藤野", 35.615833, 139.152500, "ふじの", "23306"),              # 26 (idx 25)
    ("上野原", 35.618722, 139.115778, "うえのはら", "23384"),        # 27 (idx 26)
    ("四方津", 35.614250, 139.072611, "しおつ", "23416"),            # 28 (idx 27)
    ("梁川", 35.605389, 139.038194, "やながわ", "23441"),            # 29 (idx 28)
    ("鳥沢", 35.608278, 139.003389, "とりさわ", "23427"),            # 30 (idx 29)
    ("猿橋", 35.612778, 138.967722, "さるはし", "23414"),            # 31 (idx 30)
    ("大月", 35.613194, 138.942722, "おおつき", "23387"),            # 32 (idx 31)
    ("初狩", 35.594611, 138.884389, "はつかり", "23431"),            # 33 (idx 32)
    ("笹子", 35.604167, 138.827028, "ささご", "23413"),              # 35 (idx 33)
    ("甲斐大和", 35.639611, 138.780694, "かいやまと", "23396"),      # 35 (idx 34)
    ("勝沼ぶどう郷", 35.672444, 138.743000, "かつぬまぶどうきょう", "23400"), # 36 (idx 35)
    ("塩山", 35.705417, 138.734583, "えんざん", "23386"),            # 37 (idx 36)
    ("東山梨", 35.694167, 138.702694, "ひがしやまなし", "23434"),    # 38 (idx 37)
    ("山梨市", 35.685056, 138.683194, "やまなしし", "23442"),        # 39 (idx 38)
    ("春日居町", 35.673500, 138.659056, "かすがいちょう", "23398"),  # 40 (idx 39)
    ("石和温泉", 35.657556, 138.635278, "いさわおんせん", "23379"),  # 41 (idx 40)
    ("酒折", 35.659417, 138.599194, "さかおり", "23412"),            # 42 (idx 41)
    ("甲府", 35.667167, 138.569000, "こうふ", "23408"),              # 43 (idx 42)
]

ST_IDX = {name: i for i, (name, _, _, _, _) in enumerate(STATIONS)}
SCODE_TO_IDX = {scode: i for i, (_, _, _, _, scode) in enumerate(STATIONS)}


def norm_station_name(raw_name: str) -> str:
    return re.sub(r"\(.*?\)", "", raw_name).strip()


def parse_yahoo_hm(hm_str: str) -> int:
    """Yahoo!乗換案内の時刻文字列 ('439', '1620', '2437' 等) を秒に変換"""
    s = hm_str.strip()
    h = int(s[:-2])
    m = int(s[-2:])
    return h * 3600 + m * 60


def resolve_train_type_and_route(record: dict, route_local_id: str, route_ltd_id: str):
    """列車データから route_id と train_type を決定"""
    kname = record.get("kname", "")
    tname = record.get("tname", "")
    if kname == "特急":
        return route_ltd_id, tname

    rapid_kname = record.get("rapid_kname", "")
    display_name = record.get("displayName", "")
    is_green = bool(record.get("greenCar", {}).get("isJreGreen", False))

    combined = f"{rapid_kname} {display_name}"
    if "通勤特別快速" in combined or "通勤特快" in combined:
        return route_local_id, "通勤特快(12両)"
    if "通勤快速" in combined:
        return route_local_id, "通勤快速(12両)"
    if "中央特快" in combined:
        return route_local_id, "中央特快(12両)"
    if "快速" in combined or is_green:
        return route_local_id, "快速(12両)"
    return route_local_id, "普通"


def load_real_chuo_trains(detail_json_path: Path) -> list:
    raw_records = json.loads(detail_json_path.read_text(encoding="utf-8"))
    seen = set()
    kept = []

    for r in raw_records:
        tname = r.get("tname", "")
        vid = r.get("vid", "")
        kname = r.get("kname", "")

        # 季節臨時特急（71号〜99号、さざなみ・わかしお等）を除外（※平日の定期「特急かいじ70号」は収録）
        if kname == "特急":
            if "さざなみ" in tname or "わかしお" in tname:
                continue
            m = re.search(r"(\d+)号", tname)
            if m and int(m.group(1)) >= 71:
                continue

        # 特定日工事変更の重複variantを除外（定期ダイヤ側を採用）
        if r.get("tid") in ("13568", "33563"):
            continue

        # 東京〜甲府(全43駅)内の停車駅を抽出
        valid_stops = []
        for s in r.get("stopStation", []):
            scode = s.get("stationCode", "")
            st_i = SCODE_TO_IDX.get(scode)
            if st_i is None:
                nm = norm_station_name(s.get("stationName", ""))
                st_i = ST_IDX.get(nm)
            if st_i is not None:
                arr_raw = s.get("arrivalTime") or s.get("departureTime")
                dep_raw = s.get("departureTime") or s.get("arrivalTime")
                if arr_raw and dep_raw:
                    valid_stops.append((st_i, parse_yahoo_hm(arr_raw), parse_yahoo_hm(dep_raw)))

        # 東京〜甲府間で2駅以上停車する列車のみ対象（甲府始発の松本方面行き等を除外）
        if len(valid_stops) < 2:
            continue

        key = (r["kind"], r["dir_suffix"], vid, tname)
        if key in seen:
            continue
        seen.add(key)

        item = dict(r)
        item["valid_stops"] = valid_stops
        kept.append(item)

    # 始発駅発車時刻順にソート
    kept.sort(key=lambda x: (x["kind"], x["dir_suffix"], x["valid_stops"][0][2], x["vid"]))
    return kept


def generate_bundle(out_dir: Path, detail_json_path: Path = Path("inputs/chuo/chuo_yahoo_trains_detail.json")):
    out_dir.mkdir(parents=True, exist_ok=True)
    db_path = out_dir / "chuo_main_temp.db"
    bundle_path = out_dir / "chuo_main.bundle"
    info_path = out_dir / "chuo_main-info.json"
    if db_path.exists():
        db_path.unlink()

    trains = load_real_chuo_trains(detail_json_path)

    conn = sqlite3.connect(str(db_path))
    cur = conn.cursor()

    cur.execute("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT)")
    cur.execute("CREATE TABLE feeds (feed_id TEXT PRIMARY KEY, start_date INTEGER, end_date INTEGER)")
    cur.execute("CREATE TABLE stations (station_id TEXT PRIMARY KEY, name TEXT, lat REAL, lon REAL, kana TEXT, grp TEXT, kind TEXT)")
    cur.execute("CREATE TABLE stops (stop_id TEXT PRIMARY KEY, station_id TEXT, name TEXT, platform TEXT, zone TEXT)")
    cur.execute("CREATE TABLE routes (route_id TEXT PRIMARY KEY, operator TEXT, name TEXT, long_name TEXT, color INTEGER, route_type INTEGER)")
    cur.execute("CREATE TABLE trips (trip_no INTEGER PRIMARY KEY, trip_id TEXT UNIQUE, route_id TEXT, service_id TEXT, headsign TEXT, train_type TEXT)")
    cur.execute("CREATE TABLE stop_times (trip INTEGER, seq INTEGER, stop_id TEXT, station_id TEXT, arr_sec INTEGER, dep_sec INTEGER, headsign TEXT, can_board INTEGER, can_alight INTEGER)")
    cur.execute("CREATE TABLE calendar (service_id TEXT PRIMARY KEY, start_date INTEGER, end_date INTEGER, mon INTEGER, tue INTEGER, wed INTEGER, thu INTEGER, fri INTEGER, sat INTEGER, sun INTEGER)")
    cur.execute("CREATE TABLE calendar_dates (service_id TEXT, date INTEGER, exception_type INTEGER)")
    cur.execute("CREATE TABLE fares (route_id TEXT, from_zone TEXT, to_zone TEXT, price INTEGER)")
    cur.execute("CREATE TABLE station_operators (station_id TEXT, operator TEXT, PRIMARY KEY (station_id, operator))")
    cur.execute("CREATE TABLE app_data (key TEXT PRIMARY KEY, value TEXT)")

    cur.execute("INSERT INTO meta VALUES ('schema_version', '5')")
    cur.execute("INSERT INTO feeds VALUES (?, ?, ?)", (PREFIX, START_DATE, END_DATE))
    cur.execute("INSERT INTO app_data VALUES ('chuo_main.note', ?)", (NOTE_TEXT,))
    cur.execute("INSERT INTO app_data VALUES ('chuo_main.live_revision', 'JR時刻表は令和8年11月現在のものです。')")

    for idx, (name, lat, lon, kana, _scode) in enumerate(STATIONS, start=1):
        st_id = f"{PREFIX}ST_{idx:02d}"
        stop_id = f"{PREFIX}STOP_{idx:02d}"
        grp_id = f"{PREFIX}GRP_{idx:02d}"
        cur.execute("INSERT INTO stations VALUES (?, ?, ?, ?, ?, ?, 'rail')", (st_id, name, lat, lon, kana, grp_id))
        cur.execute("INSERT INTO stops VALUES (?, ?, ?, '', '')", (stop_id, st_id, name))
        cur.execute("INSERT INTO station_operators VALUES (?, 'JR東日本')", (st_id,))

    route_local_id = f"{PREFIX}CHUO_MAIN"
    route_ltd_id = f"{PREFIX}CHUO_LTD_EXP"
    cur.execute("INSERT INTO routes VALUES (?, 'JR東日本', '中央本線', 'JR中央本線（東京〜高尾〜大月〜甲府）', ?, 2)", (route_local_id, 0x0068B7))
    cur.execute("INSERT INTO routes VALUES (?, 'JR東日本', '中央本線特急', 'JR中央本線 特急あずさ・かいじ・富士回遊', ?, 2)", (route_ltd_id, 0x7E22CE))

    wk_service = f"{PREFIX}WEEKDAY"
    hol_service = f"{PREFIX}HOLIDAY"
    cur.execute("INSERT INTO calendar VALUES (?, ?, ?, 1, 1, 1, 1, 1, 0, 0)", (wk_service, START_DATE, END_DATE))
    cur.execute("INSERT INTO calendar VALUES (?, ?, ?, 0, 0, 0, 0, 0, 1, 1)", (hol_service, START_DATE, END_DATE))

    trip_no = 1
    stop_times_count = 0

    for r in trains:
        service_id = wk_service if r["kind"] == "1" else hol_service
        s_tag = "WKD" if r["kind"] == "1" else "HOL"
        d_tag = "D" if r["dir_suffix"] == "1" else "U"
        route_id, train_type = resolve_train_type_and_route(r, route_local_id, route_ltd_id)
        r_tag = "LTD" if route_id == route_ltd_id else "LOC"
        headsign = norm_station_name(r.get("dest", ""))
        vid = r.get("vid", "") or str(trip_no)

        t_id = f"{PREFIX}{s_tag}_{d_tag}{r_tag}_{vid}_{trip_no}"
        cur.execute(
            "INSERT INTO trips VALUES (?, ?, ?, ?, ?, ?)",
            (trip_no, t_id, route_id, service_id, headsign, train_type),
        )

        valid_stops = r["valid_stops"]
        n_stops = len(valid_stops)
        for seq_idx, (st_i, arr_sec, dep_sec) in enumerate(valid_stops):
            seq = seq_idx + 1
            st_id = f"{PREFIX}ST_{st_i+1:02d}"
            stop_id = f"{PREFIX}STOP_{st_i+1:02d}"
            can_board = 0 if seq_idx == n_stops - 1 else 1
            can_alight = 0 if seq_idx == 0 else 1
            cur.execute(
                "INSERT INTO stop_times VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                (trip_no, seq, stop_id, st_id, arr_sec, dep_sec, headsign, can_board, can_alight),
            )
            stop_times_count += 1

        trip_no += 1

    conn.commit()
    conn.close()

    raw_bytes = db_path.read_bytes()
    raw_size = len(raw_bytes)
    raw_sha256 = hashlib.sha256(raw_bytes).hexdigest()

    with open(bundle_path, "wb") as f_out:
        with gzip.GzipFile(filename="", mode="wb", fileobj=f_out, mtime=0) as gz:
            gz.write(raw_bytes)

    db_path.unlink()

    info = {
        "prefix": PREFIX,
        "sourceSha256": raw_sha256,
        "feedVersion": time.strftime("%Y%m%d%H%M"),
        "startDate": START_DATE,
        "endDate": END_DATE,
        "note": NOTE_TEXT,
        "counts": {
            "meta": 1,
            "feeds": 1,
            "stations": len(STATIONS),
            "stops": len(STATIONS),
            "routes": 2,
            "trips": trip_no - 1,
            "stop_times": stop_times_count,
            "calendar": 2,
            "calendar_dates": 0,
            "fares": 0,
            "station_operators": len(STATIONS),
            "app_data": 2,
        },
        "stationGroups": len(STATIONS),
        "size": raw_size,
        "sha256": raw_sha256,
    }
    info_path.write_text(json.dumps(info, ensure_ascii=False, indent=2), encoding="utf-8")
    print("==========================================")
    print("JR中央本線（東京〜高尾〜大月〜甲府 全43駅）実ダイヤバンドル生成完了")
    print(f"収録列車本数: {trip_no - 1} 本 / 停車時刻データ: {stop_times_count} 件")
    print(f"出力先1: {bundle_path}")
    print(f"出力先2: {info_path}")
    print("==========================================")


if __name__ == "__main__":
    target_dir = Path("app/src/main/assets/bootstrap")
    if not target_dir.exists():
        target_dir = Path(".")
    generate_bundle(target_dir)
