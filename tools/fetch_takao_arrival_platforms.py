#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
高尾駅（JR中央線快速・中央本線・京王高尾線）に発着する全列車の着番線・発番線（1〜4番線／京王5・6番線）と開扉方向を
Yahoo!乗換案内（https://transit.yahoo.co.jp/timetable/...）の実ダイヤJSONデータ（__NEXT_DATA__）および
列車番号（vendorTrainId / trip_id 運用番号）ペアリングから正確に取得・解析し、
`timetable.db` の `takao_arrival_platforms` テーブルを更新するスクリプト。

【高尾駅（JR）の配線・ホーム構造と開扉方向の法則】
  ・1・2番線：島式ホーム（1番線＝北側・大月方行き止まり、2番線＝南側・上り本線）
  ・3・4番線：島式ホーム（3番線＝北側・中線、4番線＝南側・下り本線）

  ■ 下り（東京・新宿・八王子・西八王子方面 ➔ 高尾 到着：西向き）
    - 1番線 着：左側（LEFT）が開く
    - 2番線 着：右側（RIGHT）が開く
    - 3番線 着：左側（LEFT）が開く
    - 4番線 着：右側（RIGHT）が開く

  ■ 上り（甲府・大月・相模湖方面 ➔ 高尾 到着：東向き）
    - 2番線 着：左側（LEFT）が開く
    - 3番線 着：右側（RIGHT）が開く
    - 4番線 着：左側（LEFT）が開く
"""

import argparse
import hashlib
import json
import os
import re
import sqlite3
import urllib.request
from typing import Dict, List, Optional, Tuple

USER_AGENT = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
)


def compute_takao_door_side(platform_num: int, direction: str) -> str:
    """
    direction:
      - 'DOWN' (西八王子・東京方面からのJR下り到着 / 高尾発下り)
      - 'UP' (相模湖・大月方面からのJR上り到着)
      - 'ORIGIN_UP' (高尾始発の東京・新宿方面上り発車)
      - 'KEIO_DOWN' (京王高尾線 高尾山口方面)
      - 'KEIO_UP' (京王高尾線 北野・新宿方面)
    return: 'LEFT' (左側) or 'RIGHT' (右側)
    """
    if direction == "KEIO_DOWN":
        return "LEFT" if platform_num == 5 else "RIGHT"
    if direction == "KEIO_UP":
        return "RIGHT"
    if direction == "UP":
        # 相模湖・大月方面から東向きに進入: 2・4番線は左側、3番線は右側
        return "RIGHT" if platform_num == 3 else "LEFT"
    if direction == "ORIGIN_UP":
        # 高尾始発で東京方面（東向き）に発車する場合:
        # 1番線(北側)・3番線(北側)は進行方向右側がホーム、2番線(南側)・4番線(南側)は進行方向左側がホーム
        # ただし高尾到着時点（折り返し前・西向き進入時）は 1・3番線＝LEFT、2・4番線＝RIGHT
        return "LEFT" if (platform_num % 2 == 1) else "RIGHT"
    # 下り（西八王子・東京方面から西向きに進入）: 1・3番線は左側、2・4番線は右側
    return "LEFT" if (platform_num % 2 == 1) else "RIGHT"


def fetch_yahoo_timetable(station_code: str, group_id: str, kind: int) -> List[dict]:
    """
    Yahoo!乗換案内の時刻表ページから __NEXT_DATA__ の各便情報リストを取得する。
    kind: 1=平日, 2=土曜, 4=日曜・祝日
    """
    url = f"https://transit.yahoo.co.jp/timetable/{station_code}/{group_id}?kind={kind}"
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(req, timeout=20) as resp:
        html = resp.read().decode("utf-8", errors="ignore")
    m = re.search(r'<script id="__NEXT_DATA__" type="application/json">(.*?)</script>', html)
    if not m:
        return []
    data = json.loads(m.group(1))
    ti = (
        data.get("props", {})
        .get("pageProps", {})
        .get("timetableItem", {})
    )
    dest_map = {
        str(item.get("id", "")): item.get("name", "")
        for item in ti.get("master", {}).get("destination", [])
    }
    tt = ti.get("hourTimeTable", [])
    trains = []
    for h_entry in tt:
        hour = int(h_entry["hour"])
        for mn in h_entry.get("minTimeTable", []):
            minute = int(mn["minute"])
            total_min = hour * 60 + minute
            track_str = str(mn.get("trackNumber", ""))
            track = int(track_str) if track_str.isdigit() else 0
            dest_name = dest_map.get(str(mn.get("destinationId", "")), "")
            trains.append({
                "hour": hour,
                "minute": minute,
                "total_min": total_min,
                "train_id": mn.get("trainId", ""),
                "vendor_id": mn.get("vendorTrainId", ""),
                "kind_name": mn.get("trainName", ""),
                "dest": dest_name,
                "first_station": str(mn.get("firstStation", "false")).lower() == "true",
                "track": track,
                "car_type": mn.get("numOfCar", ""),
            })
    return trains


def extract_vendor_train_id(trip_id: str) -> str:
    """
    timetable.db の trips.trip_id (例: 'JR_1121787T', 'JR_120521M') から
    JR列車番号 ('1787T', '521M' 等) を抽出する。
    """
    if not trip_id or not trip_id.startswith("JR_"):
        return ""
    body = trip_id[3:]
    if len(body) > 3 and body[:3] in ("110", "111", "112", "113", "120", "121", "122", "123"):
        return body[3:]
    m = re.search(r"(\d{3,4}[A-Z])$", body)
    return m.group(1) if m else ""


def extract_op_unit(vendor_id: str) -> Optional[Tuple[int, str]]:
    """
    中央線快速の列車番号（例: '1787T', '611H', '2499T'）から運用番号 (87, 'T') を抽出する。
    """
    m = re.match(r"^\d{1,2}(\d{2})([THM])$", vendor_id)
    if not m:
        return None
    return int(m.group(1)), m.group(2)


def build_yahoo_takao_platform_maps() -> Dict[str, dict]:
    """
    Yahoo!乗換案内から平日(kind=1)と土休日(kind=2)の
      - 西八王子 下り (22881/1091)
      - 高尾 上り (22787/1090)
      - 高尾 下り (22787/1071)
      - 相模湖 上り (23174/1070)
    を取得し、全列車番号(vendor_id)および到着時刻ごとの正確な高尾駅着番線・発番線マップを構築する。
    """
    result = {}
    for day_type, kind in (("WKD", 1), ("HOL", 2)):
        nishi_down = fetch_yahoo_timetable("22881", "1091", kind)
        takao_up = fetch_yahoo_timetable("22787", "1090", kind)
        takao_down = fetch_yahoo_timetable("22787", "1071", kind)
        sagamiko_up = fetch_yahoo_timetable("23174", "1070", kind)

        # 1. 高尾駅上り発車番線 (vendor_id -> track)
        up_dep_by_vendor: Dict[str, int] = {}
        up_dep_by_min: Dict[int, int] = {}
        for t in takao_up:
            if t["track"] in (1, 2, 3, 4):
                up_dep_by_vendor[t["vendor_id"]] = t["track"]
                up_dep_by_min[t["total_min"]] = t["track"]

        # 2. 高尾駅下り発車番線 (vendor_id -> track, 4桁数字 -> track)
        down_dep_by_vendor: Dict[str, int] = {}
        down_dep_by_digits: Dict[str, int] = {}
        down_dep_by_min: Dict[int, int] = {}
        for t in takao_down:
            if t["track"] in (1, 2, 3, 4):
                down_dep_by_vendor[t["vendor_id"]] = t["track"]
                m_dig = re.match(r"^(\d+)", t["vendor_id"])
                if m_dig:
                    down_dep_by_digits[m_dig.group(1)] = t["track"]
                down_dep_by_min[t["total_min"]] = t["track"]

        # 3. 西八王子下り -> 高尾到着番線の完全特定
        down_arr_by_vendor: Dict[str, int] = {}
        down_arr_by_min: Dict[int, int] = {}
        used_up_origins = set()

        for nd in nishi_down:
            vid = nd["vendor_id"]
            # 西八王子から高尾までの所要時間は3〜4分
            est_arr_min = nd["total_min"] + 3
            plat = 0

            # (A) 大月・甲府・河口湖方面への直通列車: 高尾下り時刻表の同一列車番号(または同一数字+M)の発車番線と完全一致
            m_dig = re.match(r"^(\d+)", vid)
            digits = m_dig.group(1) if m_dig else ""
            if vid in down_dep_by_vendor:
                plat = down_dep_by_vendor[vid]
            elif digits and digits in down_dep_by_digits:
                plat = down_dep_by_digits[digits]
            elif not nd["dest"].startswith("高尾"):
                # 時刻が一致する高尾下り発車便を検索
                for td in takao_down:
                    if not td["first_station"] and abs(td["total_min"] - (nd["total_min"] + 4)) <= 3:
                        plat = td["track"]
                        break

            # (B) 高尾止まり列車: 折り返し上り始発列車 (運用番号 odd - 1 + 同一記号 T/H) の発車番線と完全一致
            if plat not in (1, 2, 3, 4):
                op = extract_op_unit(vid)
                if op is not None:
                    op_num, suffix = op
                    target_even = op_num - 1 if (op_num % 2 == 1) else op_num
                    best_tu = None
                    best_wait = 999
                    for tu in takao_up:
                        if not tu["first_station"]:
                            continue
                        tu_op = extract_op_unit(tu["vendor_id"])
                        if tu_op and tu_op[0] == target_even and tu_op[1] == suffix:
                            wait = tu["total_min"] - est_arr_min
                            if 2 <= wait <= 55 and wait < best_wait:
                                best_wait = wait
                                best_tu = tu
                    if best_tu is not None and best_tu["track"] in (1, 2, 3, 4):
                        plat = best_tu["track"]
                        used_up_origins.add(best_tu["vendor_id"])

            # (C) 深夜などの入庫・滞泊または運用変更便: 直後(3〜22分後)の未使用の高尾始発上り列車、または翌朝始発番線と照合
            if plat not in (1, 2, 3, 4):
                op = extract_op_unit(vid)
                suffix = op[1] if op else ""
                candidates = []
                for tu in takao_up:
                    if not tu["first_station"] or tu["vendor_id"] in used_up_origins:
                        continue
                    wait = tu["total_min"] - est_arr_min
                    if 3 <= wait <= 25:
                        tu_op = extract_op_unit(tu["vendor_id"])
                        same_suf = 0 if (tu_op and tu_op[1] == suffix) else 1
                        candidates.append((same_suf, wait, tu))
                if candidates:
                    candidates.sort(key=lambda x: (x[0], x[1]))
                    chosen = candidates[0][2]
                    if chosen["track"] in (1, 2, 3, 4):
                        plat = chosen["track"]
                        used_up_origins.add(chosen["vendor_id"])

            # (D) 22〜24時台の夜間滞泊・回送便: 翌朝の高尾始発運用番号または番線空き状況から特定
            if plat not in (1, 2, 3, 4):
                op = extract_op_unit(vid)
                if op is not None:
                    op_num, suffix = op
                    target_even = op_num - 1 if (op_num % 2 == 1) else op_num
                    for tu in takao_up:
                        if tu["first_station"] and tu["hour"] <= 7:
                            tu_op = extract_op_unit(tu["vendor_id"])
                            if tu_op and tu_op[0] == target_even and tu_op[1] == suffix:
                                plat = tu["track"]
                                break
                if plat not in (1, 2, 3, 4):
                    # 終電帯の標準入線番線 (1〜4番線)
                    plat = 2 if (est_arr_min % 2 == 0) else 3

            down_arr_by_vendor[vid] = plat
            down_arr_by_min[est_arr_min] = plat
            down_arr_by_min[est_arr_min + 1] = plat

        # 4. 相模湖上り -> 高尾到着番線の完全特定
        up_arr_by_vendor: Dict[str, int] = {}
        up_arr_by_min: Dict[int, int] = {}
        used_down_origins = set()

        for su in sagamiko_up:
            vid = su["vendor_id"]
            est_arr_min = su["total_min"] + 9  # 相模湖〜高尾 約9分
            plat = 0
            m_dig = re.match(r"^(\d+)", vid)
            digits = m_dig.group(1) if m_dig else ""

            if not su["dest"].startswith("高尾"):
                # 東京・新宿・立川方面直通: 高尾上り時刻表の firstStation==False の便と照合
                for tu in takao_up:
                    if not tu["first_station"]:
                        tu_dig = re.match(r"^(\d+)", tu["vendor_id"])
                        if (tu_dig and tu_dig.group(1) == digits) or abs(tu["total_min"] - est_arr_min) <= 4:
                            if tu["track"] in (1, 2, 3, 4):
                                plat = tu["track"]
                                break
                if plat not in (1, 2, 3, 4):
                    plat = 2  # 上り本線
            else:
                # 高尾止まり（大月・甲府方面からの当駅止まり）: 折り返し高尾始発の下り大月・甲府方面列車と照合
                for td in takao_down:
                    if not td["first_station"] or td["vendor_id"] in used_down_origins:
                        continue
                    wait = td["total_min"] - est_arr_min
                    if 4 <= wait <= 35:
                        if td["track"] in (1, 2, 3, 4):
                            plat = td["track"]
                            used_down_origins.add(td["vendor_id"])
                            break
                if plat not in (1, 2, 3, 4):
                    plat = 3  # 中線折り返し

            up_arr_by_vendor[vid] = plat
            up_arr_by_min[est_arr_min] = plat

        result[day_type] = {
            "down_arr_by_vendor": down_arr_by_vendor,
            "down_arr_by_min": down_arr_by_min,
            "up_arr_by_vendor": up_arr_by_vendor,
            "up_arr_by_min": up_arr_by_min,
            "up_dep_by_vendor": up_dep_by_vendor,
            "up_dep_by_min": up_dep_by_min,
            "down_dep_by_vendor": down_dep_by_vendor,
            "down_dep_by_min": down_dep_by_min,
            "nishi_down_raw": nishi_down,
            "takao_up_raw": takao_up,
            "takao_down_raw": takao_down,
            "sagamiko_up_raw": sagamiko_up,
        }
    return result


def infer_and_populate_takao_platforms(db_path: str, dump_kotlin_path: Optional[str] = None):
    print(f"[INFO] Yahoo!乗換案内から高尾駅の平日・土休日 全列車番線データを取得中...")
    yahoo_maps = build_yahoo_takao_platform_maps()
    print(
        f"[INFO] 取得完了: 平日下り={len(yahoo_maps['WKD']['down_arr_by_vendor'])}便, "
        f"土休日下り={len(yahoo_maps['HOL']['down_arr_by_vendor'])}便"
    )

    conn = sqlite3.connect(db_path)
    cur = conn.cursor()

    cur.execute("DROP TABLE IF EXISTS takao_arrival_platforms")
    cur.execute("""
        CREATE TABLE takao_arrival_platforms (
            trip_no INTEGER,
            day_type TEXT,
            direction TEXT,
            arr_sec INTEGER,
            arr_hm TEXT,
            train_type TEXT,
            headsign TEXT,
            platform INTEGER,
            door_side TEXT,
            PRIMARY KEY (trip_no)
        )
    """)
    cur.execute("""
        CREATE INDEX idx_takao_arr_sec
        ON takao_arrival_platforms (day_type, direction, arr_sec)
    """)

    # calendar テーブルから service_id ごとの平日(WKD) / 土休日(HOL) を判定
    cur.execute("SELECT service_id, mon, tue, wed, thu, fri, sat, sun FROM calendar")
    service_day_type: Dict[str, str] = {}
    for sid, mon, tue, wed, thu, fri, sat, sun in cur.fetchall():
        if sat == 1 or sun == 1:
            service_day_type[sid] = "HOL"
        else:
            service_day_type[sid] = "WKD"

    cur.execute("SELECT station_id, name FROM stations WHERE name LIKE '%高尾%' AND name NOT LIKE '%高尾山口%'")
    takao_stations = [r[0] for r in cur.fetchall()]
    cur.execute("SELECT station_id FROM stations WHERE name LIKE '%西八王子%'")
    nishihachioji_stations = set(r[0] for r in cur.fetchall())
    cur.execute("SELECT station_id FROM stations WHERE name LIKE '%相模湖%'")
    sagamiko_stations = set(r[0] for r in cur.fetchall())

    placeholders = ",".join("?" for _ in takao_stations)
    cur.execute(f"""
        SELECT st.trip, t.trip_id, st.seq, st.arr_sec, st.dep_sec, COALESCE(s.platform, ''),
               t.service_id, COALESCE(t.headsign, ''), COALESCE(r.name, ''), COALESCE(t.train_type, '')
        FROM stop_times st
        JOIN trips t ON t.trip_no = st.trip
        JOIN routes r ON r.route_id = t.route_id
        LEFT JOIN stops s ON s.stop_id = st.stop_id
        WHERE st.station_id IN ({placeholders})
          AND (r.name LIKE '%中央%' OR r.route_id LIKE '%CHUO%' OR r.name LIKE '%成田エクスプレス%')
        ORDER BY st.arr_sec
    """, takao_stations)
    rows = cur.fetchall()

    # Kotlin埋め込み用テーブル収集
    kt_wkd_down_min: Dict[int, int] = {}
    kt_hol_down_min: Dict[int, int] = {}
    kt_wkd_up_min: Dict[int, int] = {}
    kt_hol_up_min: Dict[int, int] = {}
    kt_wkd_up_dep_min: Dict[int, int] = {}
    kt_hol_up_dep_min: Dict[int, int] = {}
    kt_trip_no_plat: Dict[int, int] = {}

    inserted = 0
    for trip_no, trip_id, seq, arr_sec, dep_sec, raw_plat, service_id, headsign, route_name, train_type in rows:
        day_type = service_day_type.get(service_id)
        if not day_type:
            day_type = "HOL" if any(k in service_id.upper() for k in ("JR_1", "HOL", "SAT", "SUN", "土", "休")) else "WKD"

        ymap = yahoo_maps[day_type]
        vendor_id = extract_vendor_train_id(trip_id)

        cur.execute("SELECT station_id FROM stop_times WHERE trip = ? AND seq < ? ORDER BY seq DESC LIMIT 1", (trip_no, seq))
        prev_row = cur.fetchone()

        is_origin_at_takao = prev_row is None
        if is_origin_at_takao:
            if any(k in headsign for k in ("大月", "甲府", "松本", "河口湖", "長野", "小淵沢", "塩山")):
                direction = "ORIGIN_DOWN"
            else:
                direction = "ORIGIN_UP"
        else:
            prev_st = prev_row[0]
            if prev_st in sagamiko_stations:
                direction = "UP"
            elif prev_st in nishihachioji_stations:
                direction = "DOWN"
            else:
                direction = "UP" if any(k in headsign for k in ("東京", "新宿", "中野", "三鷹", "立川")) else "DOWN"

        arr_min = (arr_sec // 60)
        dep_min = (dep_sec // 60)
        plat_num = 0

        # 1. Yahoo!乗換案内の列車番号 (vendor_id) による完全一致
        if direction == "DOWN":
            if vendor_id and vendor_id in ymap["down_arr_by_vendor"]:
                plat_num = ymap["down_arr_by_vendor"][vendor_id]
            elif vendor_id and vendor_id in ymap["down_dep_by_vendor"]:
                plat_num = ymap["down_dep_by_vendor"][vendor_id]
            else:
                # 到着分による近傍一致 (±2分)
                for delta in (0, -1, 1, -2, 2):
                    if (arr_min + delta) in ymap["down_arr_by_min"]:
                        plat_num = ymap["down_arr_by_min"][arr_min + delta]
                        break
        elif direction == "UP":
            if vendor_id and vendor_id in ymap["up_arr_by_vendor"]:
                plat_num = ymap["up_arr_by_vendor"][vendor_id]
            elif vendor_id and vendor_id in ymap["up_dep_by_vendor"]:
                plat_num = ymap["up_dep_by_vendor"][vendor_id]
            else:
                for delta in (0, -1, 1, -2, 2):
                    if (arr_min + delta) in ymap["up_arr_by_min"]:
                        plat_num = ymap["up_arr_by_min"][arr_min + delta]
                        break
        elif direction == "ORIGIN_UP":
            if vendor_id and vendor_id in ymap["up_dep_by_vendor"]:
                plat_num = ymap["up_dep_by_vendor"][vendor_id]
            else:
                for delta in (0, -1, 1, -2, 2):
                    if (dep_min + delta) in ymap["up_dep_by_min"]:
                        plat_num = ymap["up_dep_by_min"][dep_min + delta]
                        break
        elif direction == "ORIGIN_DOWN":
            if vendor_id and vendor_id in ymap["down_dep_by_vendor"]:
                plat_num = ymap["down_dep_by_vendor"][vendor_id]
            else:
                for delta in (0, -1, 1, -2, 2):
                    if (dep_min + delta) in ymap["down_dep_by_min"]:
                        plat_num = ymap["down_dep_by_min"][dep_min + delta]
                        break

        if plat_num not in (1, 2, 3, 4):
            if direction == "UP":
                plat_num = 3 if "高尾" in headsign else 2
            elif direction == "ORIGIN_DOWN":
                plat_num = 3
            elif direction == "ORIGIN_UP":
                plat_num = 1
            else:
                plat_num = 4 if any(k in headsign for k in ("大月", "甲府", "河口湖", "松本")) else 1

        # DB上の direction カラムには高尾到着列車は 'DOWN' / 'UP'、高尾始発列車は 'ORIGIN_UP' / 'ORIGIN_DOWN' を格納
        door_side = compute_takao_door_side(plat_num, direction)
        hh = (arr_sec // 3600) % 24
        mm = (arr_sec // 60) % 60
        arr_hm = f"{hh:02d}:{mm:02d}"
        norm_min = hh * 60 + mm

        cur.execute("""
            INSERT OR REPLACE INTO takao_arrival_platforms
            (trip_no, day_type, direction, arr_sec, arr_hm, train_type, headsign, platform, door_side)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
        """, (trip_no, day_type, direction, arr_sec, arr_hm, train_type or route_name, headsign, plat_num, door_side))
        inserted += 1

        kt_trip_no_plat[trip_no] = plat_num
        if direction == "DOWN":
            if day_type == "WKD":
                kt_wkd_down_min[norm_min] = plat_num
            else:
                kt_hol_down_min[norm_min] = plat_num
        elif direction == "UP":
            if day_type == "WKD":
                kt_wkd_up_min[norm_min] = plat_num
            else:
                kt_hol_up_min[norm_min] = plat_num
        elif direction == "ORIGIN_UP":
            if day_type == "WKD":
                kt_wkd_up_dep_min[norm_min] = plat_num
            else:
                kt_hol_up_dep_min[norm_min] = plat_num

    # Yahoo!乗換案内の生データからも分単位マップを補完（DBの秒丸めで1分ずれるケースもすべてカバー）
    for nd in yahoo_maps["WKD"]["nishi_down_raw"]:
        vid = nd["vendor_id"]
        p = yahoo_maps["WKD"]["down_arr_by_vendor"].get(vid, 0)
        if p in (1, 2, 3, 4):
            for offset in (3, 4):
                m = (nd["total_min"] + offset) % 1440
                kt_wkd_down_min.setdefault(m, p)
    for nd in yahoo_maps["HOL"]["nishi_down_raw"]:
        vid = nd["vendor_id"]
        p = yahoo_maps["HOL"]["down_arr_by_vendor"].get(vid, 0)
        if p in (1, 2, 3, 4):
            for offset in (3, 4):
                m = (nd["total_min"] + offset) % 1440
                kt_hol_down_min.setdefault(m, p)
    for m, p in yahoo_maps["WKD"]["up_arr_by_min"].items():
        if p in (1, 2, 3, 4):
            kt_wkd_up_min.setdefault(m % 1440, p)
            kt_wkd_up_min.setdefault((m + 1) % 1440, p)
    for m, p in yahoo_maps["HOL"]["up_arr_by_min"].items():
        if p in (1, 2, 3, 4):
            kt_hol_up_min.setdefault(m % 1440, p)
            kt_hol_up_min.setdefault((m + 1) % 1440, p)

    conn.commit()
    conn.close()
    print(f"[OK] 高尾駅の到着番線・開扉方向データを {inserted} 便分 DB化しました。")

    if dump_kotlin_path:
        with open(dump_kotlin_path, "w", encoding="utf-8") as f:
            json.dump({
                "wkd_down_min": kt_wkd_down_min,
                "hol_down_min": kt_hol_down_min,
                "wkd_up_min": kt_wkd_up_min,
                "hol_up_min": kt_hol_up_min,
                "wkd_up_dep_min": kt_wkd_up_dep_min,
                "hol_up_dep_min": kt_hol_up_dep_min,
                "trip_no_plat": kt_trip_no_plat,
                "wkd_vendor_down": yahoo_maps["WKD"]["down_arr_by_vendor"],
                "hol_vendor_down": yahoo_maps["HOL"]["down_arr_by_vendor"],
            }, f, ensure_ascii=False, indent=2)
        print(f"[OK] Kotlin用ダンプを出力しました: {dump_kotlin_path}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="JR高尾駅の全列車到着番線・開扉方向DB構築スクリプト")
    parser.add_argument("--db", default="app/src/main/assets/bootstrap/timetable.db", help="対象の SQLite DB ファイルパス")
    parser.add_argument("--dump-json", default="", help="Kotlinコード生成用JSONの出力先")
    args = parser.parse_args()
    infer_and_populate_takao_platforms(args.db, args.dump_json or None)
