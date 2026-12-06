# -*- coding: utf-8 -*-
"""
JR東海 東海道本線（熱海 CA00 〜 豊橋 CA42 全43駅・在来線）実ダイヤ・オフライン時刻表バンドル生成スクリプト
--------------------------------------------------------------------------------
・Yahoo!乗換案内の駅時刻表・列車詳細（__NEXT_DATA__）から平日／土休日の全列車（普通・快速・
  ホームライナー・特急ふじかわ等、新幹線を除く在来線全便）の1分単位着発時刻を取得し、
  アプリ互換 SQLite v5 バンドル (`jr_central_tokaido.bundle` + `jr_central_tokaido-info.json`)
  を生成します。
・`--gtfs` オプションを付けると標準 GTFS-JP 互換 `.zip` も同時出力できるため、
  アプリ内の「GTFSファイル選択」機能のテストにもそのまま利用できます。
・駅リスト・路線定義（`LineSpec`）を差し替えることで、豊橋〜米原・御殿場線・身延線・
  中央西線など他の非GTFS路線へも同じ仕組みで横展開できます。
"""

import argparse
import csv
import gzip
import hashlib
import io
import json
import re
import sqlite3
import sys
import time
import urllib.parse
import urllib.request
import zipfile
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path

PREFIX = "JR_CENTRAL_TOKAIDO:"
BUNDLE_KEY = "jr_central_tokaido"
OPERATOR_NAME = "JR東海"
START_DATE = 20260314
END_DATE = 20270312
NOTE_TEXT = "JR東海 東海道本線（熱海〜静岡〜浜松〜豊橋）全43駅・在来線実ダイヤ収録"

# ==============================================================================
# 収録駅マスタ（CA00 熱海 〜 CA42 豊橋 全43駅・抜け駅なし）
# (駅名, 緯度, 経度, かな, 駅番号, 東京起点営業キロ)
# ==============================================================================
STATIONS = [
    ("熱海", 35.103852, 139.078117, "あたみ", "CA00", 104.6),
    ("函南", 35.108727, 138.970990, "かんなみ", "CA01", 114.5),
    ("三島", 35.126297, 138.911516, "みしま", "CA02", 120.7),
    ("沼津", 35.103127, 138.859335, "ぬまづ", "CA03", 126.2),
    ("片浜", 35.117986, 138.819459, "かたはま", "CA04", 130.3),
    ("原", 35.124814, 138.793707, "はら", "CA05", 132.8),
    ("東田子の浦", 35.136107, 138.746107, "ひがしたごのうら", "CA06", 137.4),
    ("吉原", 35.143905, 138.702337, "よしわら", "CA07", 141.3),
    ("富士", 35.151495, 138.650923, "ふじ", "CA08", 146.2),
    ("富士川", 35.141116, 138.618560, "ふじかわ", "CA09", 149.7),
    ("新蒲原", 35.119455, 138.607788, "しんかんばら", "CA10", 152.5),
    ("蒲原", 35.114085, 138.583166, "かんばら", "CA11", 154.9),
    ("由比", 35.097192, 138.552950, "ゆい", "CA12", 158.4),
    ("興津", 35.052559, 138.521974, "おきつ", "CA13", 164.3),
    ("清水", 35.023334, 138.489049, "しみず", "CA14", 169.0),
    ("草薙", 35.002708, 138.441574, "くさなぎ", "CA15", 174.2),
    ("東静岡", 34.984232, 138.413077, "ひがししずおか", "CA16", 177.7),
    ("静岡", 34.971537, 138.388329, "しずおか", "CA17", 180.2),
    ("安倍川", 34.941226, 138.364132, "あべかわ", "CA18", 184.5),
    ("用宗", 34.922202, 138.359575, "もちむね", "CA19", 186.6),
    ("焼津", 34.872318, 138.318173, "やいづ", "CA20", 193.7),
    ("西焼津", 34.859840, 138.285568, "にしやいづ", "CA21", 197.0),
    ("藤枝", 34.849273, 138.252264, "ふじえだ", "CA22", 200.3),
    ("六合", 34.836613, 138.204256, "ろくごう", "CA23", 204.9),
    ("島田", 34.830129, 138.174185, "しまだ", "CA24", 207.8),
    ("金谷", 34.818970, 138.125661, "かなや", "CA25", 212.9),
    ("菊川", 34.761648, 138.085227, "きくがわ", "CA26", 222.2),
    ("掛川", 34.769397, 138.014616, "かけがわ", "CA27", 229.3),
    ("愛野", 34.752347, 137.961514, "あいの", "CA28", 234.6),
    ("袋井", 34.741337, 137.925768, "ふくろい", "CA29", 238.1),
    ("御厨", 34.718396, 137.885208, "みくりや", "CA30", 242.7),
    ("磐田", 34.710121, 137.851798, "いわた", "CA31", 245.9),
    ("豊田町", 34.712028, 137.819956, "とよだちょう", "CA32", 248.8),
    ("天竜川", 34.717009, 137.779284, "てんりゅうがわ", "CA33", 252.7),
    ("浜松", 34.704006, 137.734814, "はままつ", "CA34", 257.1),
    ("高塚", 34.690494, 137.681004, "たかつか", "CA35", 262.4),
    ("舞阪", 34.685716, 137.627139, "まいさか", "CA36", 267.5),
    ("弁天島", 34.689862, 137.603760, "べんてんじま", "CA37", 269.8),
    ("新居町", 34.694407, 137.569576, "あらいまち", "CA38", 272.9),
    ("鷲津", 34.716840, 137.546026, "わしづ", "CA39", 276.6),
    ("新所原", 34.723319, 137.484410, "しんじょはら", "CA40", 282.4),
    ("二川", 34.725834, 137.438926, "ふたがわ", "CA41", 286.7),
    ("豊橋", 34.763055, 137.382176, "とよはし", "CA42", 293.6),
]

# 全区間運転・折返し列車を漏れなく拾うための拠点駅リスト (駅名, 検索用県名ヒント)
HUB_STATIONS = [
    ("熱海", "静岡県"),
    ("三島", "静岡県"),
    ("沼津", "静岡県"),
    ("富士", "静岡県"),
    ("興津", "静岡県"),
    ("静岡", "静岡県"),
    ("島田", "静岡県"),
    ("菊川", "静岡県"),
    ("掛川", "静岡県"),
    ("浜松", "静岡県"),
    ("豊橋", "愛知県"),
]

ST_IDX = {name: i for i, (name, *_rest) in enumerate(STATIONS)}
NEXT_DATA_RE = re.compile(r'<script id="__NEXT_DATA__" type="application/json">(.*?)</script>', re.S)
USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"


def norm_station_name(raw_name: str) -> str:
    return re.sub(r"\(.*?\)|（.*?）", "", raw_name or "").strip()


def fetch_page_props(url: str, retries: int = 3) -> dict | None:
    for attempt in range(retries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
            with urllib.request.urlopen(req, timeout=20) as resp:
                html = resp.read().decode("utf-8", errors="ignore")
            m = NEXT_DATA_RE.search(html)
            if not m:
                return None
            data = json.loads(m.group(1))
            return data.get("props", {}).get("pageProps")
        except Exception as e:
            if attempt == retries - 1:
                print(f"[WARN] fetch failed ({url}): {e}", file=sys.stderr)
                return None
            time.sleep(0.6 * (attempt + 1))
    return None


def resolve_yahoo_station_code(station_name: str, pref_hint: str = "") -> str | None:
    anchor = "東京" if station_name != "東京" else "静岡"
    candidates = [f"{station_name}({pref_hint})", station_name] if pref_hint else [station_name]
    for query_name in candidates:
        q_from = urllib.parse.quote(query_name)
        q_to = urllib.parse.quote(anchor)
        pp = fetch_page_props(f"https://transit.yahoo.co.jp/search/result?from={q_from}&to={q_to}")
        if not pp:
            continue
        features = (pp.get("naviSearchParam") or {}).get("featureInfoList") or []
        for f in features:
            for edge in (f.get("edgeInfoList") or []):
                code = str(edge.get("stationCode") or "")
                if code.isdigit() and len(code) >= 4:
                    return code
    return None


def discover_tokaido_groups(scode: str, station_name: str) -> list[tuple[str, str, str]]:
    """
    駅ページ (https://transit.yahoo.co.jp/timetable/{scode}) の
    directionDetail.directionItem.routeInfos から JR東海道本線（在来線・熱海〜豊橋方面、新幹線除外）の
    (groupId, railName, directionName) を抽出。
    """
    pp = fetch_page_props(f"https://transit.yahoo.co.jp/timetable/{scode}")
    if not pp:
        return []
    route_infos = (
        ((pp.get("directionDetail") or {}).get("directionItem") or {}).get("routeInfos")
        or []
    )
    found = []
    for r_obj in route_infos:
        rname = str(r_obj.get("railName") or "")
        if "東海道本線" not in rname or "新幹線" in rname:
            continue
        for g_obj in (r_obj.get("railGroup") or []):
            gid = str(g_obj.get("groupId") or "")
            dname = str(g_obj.get("direction") or g_obj.get("directionName") or "")
            if not gid:
                continue
            # 熱海駅の上り(東京・横浜・小田原方面＝JR東日本)を除外し、JR東海(沼津・静岡・浜松方面)を採用
            if station_name == "熱海" and any(k in dname for k in ("東京", "小田原", "横浜", "宇都宮", "高崎", "伊東")):
                continue
            # 豊橋駅の下り(名古屋・岐阜・大垣・岡崎方面)を除外し、静岡・浜松方面を採用
            if station_name == "豊橋" and any(k in dname for k in ("名古屋", "岐阜", "大垣", "米原", "岡崎", "豊川", "飯田")):
                continue
            found.append((gid, rname, dname))

    uniq = {}
    for gid, rname, dname in found:
        if gid not in uniq:
            uniq[gid] = (gid, rname, dname)
    return list(uniq.values())


def parse_yahoo_hm(hm_str: str) -> int:
    s = hm_str.strip()
    h = int(s[:-2])
    m = int(s[-2:])
    if h < 3:
        h += 24
    return h * 3600 + m * 60


def fetch_all_trains(cache_path: Path, refresh: bool = False) -> list[dict]:
    if cache_path.exists() and not refresh:
        print(f"キャッシュから読み込み: {cache_path}")
        return json.loads(cache_path.read_text(encoding="utf-8"))

    print("1/3 拠点駅の Yahoo!乗換案内 駅コード・路線グループを解決中…")
    hub_groups = []  # (station_name, scode, gid, dname)
    for st_name, pref_hint in HUB_STATIONS:
        scode = resolve_yahoo_station_code(st_name, pref_hint)
        if not scode:
            print(f"  [WARN] 駅コード未解決: {st_name}")
            continue
        groups = discover_tokaido_groups(scode, st_name)
        print(f"  {st_name} (code={scode}): {[(g[0], g[1], g[2]) for g in groups]}")
        for gid, _rname, dname in groups:
            hub_groups.append((st_name, scode, gid, dname))
        time.sleep(0.15)

    if not hub_groups:
        raise RuntimeError("東海道本線の路線グループを取得できませんでした。")

    print(f"2/3 全 {len(hub_groups)} 方面（平日・土休日）の駅時刻表から列車IDを収集中…")
    train_tasks: dict[tuple[str, str, str], dict] = {}

    def fetch_hub_timetable(item):
        st_name, scode, gid, dname, kind = item
        pp = fetch_page_props(f"https://transit.yahoo.co.jp/timetable/{scode}/{gid}?kind={kind}")
        return st_name, scode, gid, dname, kind, (pp or {}).get("timetableItem")

    hub_jobs = [(st, sc, gid, dn, k) for (st, sc, gid, dn) in hub_groups for k in ("1", "4")]
    with ThreadPoolExecutor(max_workers=6) as ex:
        for fut in as_completed([ex.submit(fetch_hub_timetable, j) for j in hub_jobs]):
            st_name, scode, gid, dname, kind, ti = fut.result()
            if not ti:
                continue
            master = ti.get("master") or {}
            dest_map = {str(o.get("id")): o.get("name", "") for o in (master.get("destination") or [])}
            kind_map = {str(o.get("id")): o.get("name", "") for o in (master.get("kind") or [])}
            dir_suffix = gid[-1] if gid else "0"
            for h_obj in (ti.get("hourTimeTable") or []):
                for m_obj in (h_obj.get("minTimeTable") or []):
                    tid = str(m_obj.get("trainId") or "")
                    if not tid:
                        continue
                    vid = str(m_obj.get("vendorTrainId") or "")
                    dest = dest_map.get(str(m_obj.get("destinationId") or ""), "")
                    tname = m_obj.get("trainName") or ""
                    kname = kind_map.get(str(m_obj.get("kindId") or ""), "")
                    # 臨時列車（特記・臨時）を軽く除外したい場合はここでも制御可能だが定期便はすべて残す
                    dedup_key = (kind, dir_suffix, vid or tid)
                    if dedup_key not in train_tasks:
                        train_tasks[dedup_key] = {
                            "kind": kind,
                            "dir_suffix": dir_suffix,
                            "tid": tid,
                            "vid": vid,
                            "scode": scode,
                            "gid": gid,
                            "dest": dest,
                            "tname": tname,
                            "kname": kname,
                            "hub": st_name,
                        }

    print(f"  重複除去後 列車候補: {len(train_tasks)} 便")
    print("3/3 各列車の全駅着発時刻を取得中…")

    def fetch_train_detail(meta: dict) -> dict | None:
        url = f"https://transit.yahoo.co.jp/timetable/{meta['scode']}/{meta['gid']}/{meta['tid']}"
        pp = fetch_page_props(url)
        if not pp:
            return None
        tt = (pp.get("timetableStationTrainResult") or {}).get("timetable")
        if not tt:
            return None
        stops_raw = tt.get("stopStation") or []
        if not stops_raw:
            return None
        rec = dict(meta)
        rec["displayName"] = tt.get("displayName") or ""
        rec["stopStation"] = [
            {
                "stationName": s.get("stationName") or "",
                "stationCode": str(s.get("stationCode") or ""),
                "arrivalTime": s.get("arrivalTime"),
                "departureTime": s.get("departureTime"),
            }
            for s in stops_raw
        ]
        return rec

    records = []
    done = 0
    total = len(train_tasks)
    with ThreadPoolExecutor(max_workers=8) as ex:
        futs = [ex.submit(fetch_train_detail, m) for m in train_tasks.values()]
        for fut in as_completed(futs):
            res = fut.result()
            done += 1
            if res is not None:
                records.append(res)
            if done % 100 == 0 or done == total:
                print(f"  進捗: {done}/{total} (取得成功 {len(records)} 便)")

    cache_path.parent.mkdir(parents=True, exist_ok=True)
    cache_path.write_text(json.dumps(records, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"キャッシュ保存完了: {cache_path} ({len(records)} 便)")
    return records


def resolve_route_and_type(rec: dict, route_local: str, route_liner: str, route_sunrise: str) -> tuple[str, str]:
    kname = (rec.get("kname") or "").strip()
    tname = (rec.get("tname") or "").strip()
    dname = (rec.get("displayName") or "").strip()
    combined = f"{kname} {tname} {dname}"

    if "サンライズ" in combined:
        return route_sunrise, "寝台"
    if "ホームライナー" in combined:
        label = tname if "ホームライナー" in tname else (dname if "ホームライナー" in dname else "ホームライナー")
        return route_liner, label
    if "特急" in kname or "ふじかわ" in combined or "踊り子" in combined:
        return route_local, "特急"
    if "新快速" in combined:
        return route_local, "新快速"
    if "特別快速" in combined:
        return route_local, "特別快速"
    if "区間快速" in combined:
        return route_local, "区間快速"
    if "快速" in combined:
        return route_local, "快速"
    return route_local, "普通"


def filter_and_normalize_trains(raw_records: list[dict]) -> list[dict]:
    seen = set()
    kept = []

    for r in raw_records:
        stops_in_range = []
        for s in r.get("stopStation") or []:
            nm = norm_station_name(s.get("stationName") or "")
            st_i = ST_IDX.get(nm)
            if st_i is None:
                continue
            arr_raw = s.get("arrivalTime") or s.get("departureTime")
            dep_raw = s.get("departureTime") or s.get("arrivalTime")
            if not arr_raw or not dep_raw:
                continue
            arr_s = parse_yahoo_hm(arr_raw)
            dep_s = parse_yahoo_hm(dep_raw)
            if dep_s < arr_s:
                dep_s = arr_s
            stops_in_range.append((st_i, arr_s, dep_s))

        if len(stops_in_range) < 2:
            continue

        # 進行方向と時刻の単調性を検証（熱海→豊橋なら idx 増加、豊橋→熱海なら idx 減少）
        is_down = stops_in_range[-1][0] > stops_in_range[0][0]
        is_up = stops_in_range[-1][0] < stops_in_range[0][0]
        if not (is_down or is_up):
            continue
        valid_seq = True
        for i in range(1, len(stops_in_range)):
            prev_idx, _, prev_dep = stops_in_range[i - 1]
            cur_idx, cur_arr, _ = stops_in_range[i]
            if is_down and cur_idx <= prev_idx:
                valid_seq = False
                break
            if is_up and cur_idx >= prev_idx:
                valid_seq = False
                break
            if cur_arr < prev_dep:
                # 日跨ぎ（23:55 -> 00:05 で 03:00 以降扱いになった場合など）を補正
                if cur_arr + 86400 - prev_dep < 14400:
                    stops_in_range[i] = (cur_idx, cur_arr + 86400, stops_in_range[i][2] + 86400)
                else:
                    valid_seq = False
                    break
        if not valid_seq:
            continue

        dir_code = "D" if is_down else "U"
        # 始発駅・終着駅・始発発車時刻・種別で重複排除（拠点駅間で同じ便を複数回拾うケースを完全除去）
        dedup_sig = (
            r["kind"],
            dir_code,
            stops_in_range[0][0],
            stops_in_range[0][2],
            stops_in_range[-1][0],
            stops_in_range[-1][1],
            (r.get("kname") or "").strip(),
            (r.get("tname") or "").strip(),
        )
        if dedup_sig in seen:
            continue
        seen.add(dedup_sig)

        # 行先が空の場合は最終停車駅名（範囲外の終点があれば元のdestを優先）
        raw_dest = norm_station_name(r.get("dest") or "")
        if not raw_dest:
            raw_dest = STATIONS[stops_in_range[-1][0]][0]

        item = dict(r)
        item["dir_code"] = dir_code
        item["clean_dest"] = raw_dest
        item["valid_stops"] = stops_in_range
        kept.append(item)

    kept.sort(key=lambda x: (x["kind"], x["dir_code"], x["valid_stops"][0][2], x["valid_stops"][0][0]))
    return kept


def format_gtfs_hms(sec: int) -> str:
    h = sec // 3600
    m = (sec % 3600) // 60
    s = sec % 60
    return f"{h:02d}:{m:02d}:{s:02d}"


def write_gtfs_zip(gtfs_path: Path, trains: list[dict], route_local: str, route_liner: str, route_sunrise: str):
    gtfs_path.parent.mkdir(parents=True, exist_ok=True)

    def csv_bytes(header: list[str], rows: list[list]) -> bytes:
        buf = io.StringIO()
        w = csv.writer(buf, lineterminator="\n")
        w.writerow(header)
        w.writerows(rows)
        return buf.getvalue().encode("utf-8")

    with zipfile.ZipFile(gtfs_path, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr(
            "agency.txt",
            csv_bytes(
                ["agency_id", "agency_name", "agency_url", "agency_timezone", "agency_lang"],
                [["JR_CENTRAL", OPERATOR_NAME, "https://jr-central.co.jp/", "Asia/Tokyo", "ja"]],
            ),
        )
        zf.writestr(
            "stops.txt",
            csv_bytes(
                ["stop_id", "stop_name", "stop_lat", "stop_lon", "location_type"],
                [[f"ST_{i:02d}", nm, f"{lat:.6f}", f"{lon:.6f}", "0"] for i, (nm, lat, lon, *_r) in enumerate(STATIONS, 1)],
            ),
        )
        zf.writestr(
            "routes.txt",
            csv_bytes(
                ["route_id", "agency_id", "route_short_name", "route_long_name", "route_type", "route_color", "route_text_color"],
                [
                    ["TOKAIDO_MAIN", "JR_CENTRAL", "東海道本線", "JR東海道本線（熱海〜豊橋）", "2", "F5761A", "FFFFFF"],
                    ["TOKAIDO_LINER", "JR_CENTRAL", "ホームライナー", "JR東海道本線 ホームライナー", "2", "0284C7", "FFFFFF"],
                    ["SUNRISE", "JR_CENTRAL", "サンライズ出雲・瀬戸", "寝台特急サンライズ出雲・瀬戸", "2", "9F1239", "FFFFFF"],
                ],
            ),
        )
        zf.writestr(
            "calendar.txt",
            csv_bytes(
                ["service_id", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "start_date", "end_date"],
                [
                    ["WEEKDAY", "1", "1", "1", "1", "1", "0", "0", str(START_DATE), str(END_DATE)],
                    ["HOLIDAY", "0", "0", "0", "0", "0", "1", "1", str(START_DATE), str(END_DATE)],
                ],
            ),
        )
        trip_rows = []
        st_rows = []
        for idx, r in enumerate(trains, 1):
            svc = "WEEKDAY" if r["kind"] == "1" else "HOLIDAY"
            rid_full, ttype = resolve_route_and_type(r, route_local, route_liner, route_sunrise)
            rid = rid_full.split(":", 1)[1]
            tid = f"T_{idx:04d}"
            trip_rows.append([rid, svc, tid, r["clean_dest"], ttype])
            stops = r["valid_stops"]
            for seq, (st_i, arr_s, dep_s) in enumerate(stops, 1):
                pickup = "1" if seq == len(stops) else "0"
                dropoff = "1" if seq == 1 else "0"
                st_rows.append([tid, format_gtfs_hms(arr_s), format_gtfs_hms(dep_s), f"ST_{st_i+1:02d}", str(seq), pickup, dropoff])
        zf.writestr("trips.txt", csv_bytes(["route_id", "service_id", "trip_id", "trip_headsign", "trip_short_name"], trip_rows))
        zf.writestr("stop_times.txt", csv_bytes(["trip_id", "arrival_time", "departure_time", "stop_id", "stop_sequence", "pickup_type", "drop_off_type"], st_rows))
    print(f"GTFS-JP ZIP 出力完了: {gtfs_path} ({gtfs_path.stat().st_size / 1024:.1f} KB)")


def generate_bundle(out_dir: Path, trains: list[dict], gtfs_out: Path | None = None):
    out_dir.mkdir(parents=True, exist_ok=True)
    db_path = out_dir / f"{BUNDLE_KEY}_temp.db"
    bundle_path = out_dir / f"{BUNDLE_KEY}.bundle"
    info_path = out_dir / f"{BUNDLE_KEY}-info.json"
    if db_path.exists():
        db_path.unlink()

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
    cur.execute("INSERT INTO app_data VALUES (?, ?)", (f"{BUNDLE_KEY}.note", NOTE_TEXT))
    cur.execute("INSERT INTO app_data VALUES (?, ?)", (f"{BUNDLE_KEY}.live_revision", time.strftime("%Y/%m/%d 実ダイヤ取得")))

    for idx, (name, lat, lon, kana, _num, _km) in enumerate(STATIONS, start=1):
        st_id = f"{PREFIX}ST_{idx:02d}"
        stop_id = f"{PREFIX}STOP_{idx:02d}"
        grp_id = f"{PREFIX}GRP_{idx:02d}"
        cur.execute("INSERT INTO stations VALUES (?, ?, ?, ?, ?, ?, 'rail')", (st_id, name, lat, lon, kana, grp_id))
        cur.execute("INSERT INTO stops VALUES (?, ?, ?, '', '')", (stop_id, st_id, name))
        cur.execute("INSERT INTO station_operators VALUES (?, ?)", (st_id, OPERATOR_NAME))

    route_local = f"{PREFIX}TOKAIDO_MAIN"
    route_liner = f"{PREFIX}TOKAIDO_LINER"
    route_sunrise = f"{PREFIX}SUNRISE"
    cur.execute("INSERT INTO routes VALUES (?, ?, '東海道本線', 'JR東海道本線（熱海〜静岡〜浜松〜豊橋）', ?, 2)", (route_local, OPERATOR_NAME, 0xF5761A))
    cur.execute("INSERT INTO routes VALUES (?, ?, 'ホームライナー', 'JR東海道本線 ホームライナー（沼津・静岡・浜松）', ?, 2)", (route_liner, OPERATOR_NAME, 0x0284C7))
    cur.execute("INSERT INTO routes VALUES (?, ?, 'サンライズ出雲・瀬戸', '寝台特急サンライズ出雲・瀬戸', ?, 2)", (route_sunrise, OPERATOR_NAME, 0x9F1239))

    wk_service = f"{PREFIX}WEEKDAY"
    hol_service = f"{PREFIX}HOLIDAY"
    cur.execute("INSERT INTO calendar VALUES (?, ?, ?, 1, 1, 1, 1, 1, 0, 0)", (wk_service, START_DATE, END_DATE))
    cur.execute("INSERT INTO calendar VALUES (?, ?, ?, 0, 0, 0, 0, 0, 1, 1)", (hol_service, START_DATE, END_DATE))

    trip_no = 1
    stop_times_count = 0
    for r in trains:
        service_id = wk_service if r["kind"] == "1" else hol_service
        s_tag = "WKD" if r["kind"] == "1" else "HOL"
        d_tag = r["dir_code"]
        route_id, train_type = resolve_route_and_type(r, route_local, route_liner, route_sunrise)
        r_tag = "SNR" if route_id == route_sunrise else ("LIN" if route_id == route_liner else ("LTD" if train_type == "特急" else "LOC"))
        headsign = r["clean_dest"]
        vid = r.get("vid") or str(trip_no)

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
            "routes": 3,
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

    if gtfs_out is not None:
        write_gtfs_zip(gtfs_out, trains, route_local, route_liner, route_sunrise)

    wkd_cnt = sum(1 for r in trains if r["kind"] == "1")
    hol_cnt = sum(1 for r in trains if r["kind"] != "1")
    print("==========================================")
    print("JR東海 東海道本線（熱海 CA00 〜 豊橋 CA42 全43駅）実ダイヤバンドル生成完了")
    print(f"収録列車本数: {trip_no - 1} 本（平日 {wkd_cnt} 本 / 土休日 {hol_cnt} 本）")
    print(f"停車時刻データ: {stop_times_count} 件")
    print(f"バンドルサイズ: {bundle_path.stat().st_size / 1024:.1f} KB (非圧縮 {raw_size / 1024:.1f} KB)")
    print(f"出力先1: {bundle_path}")
    print(f"出力先2: {info_path}")
    print("==========================================")


def main():
    parser = argparse.ArgumentParser(description="JR東海 東海道本線（熱海〜豊橋）オフライン時刻表バンドル生成")
    parser.add_argument("--out-dir", type=Path, default=Path("app/src/main/assets/bootstrap"))
    parser.add_argument("--cache", type=Path, default=Path("tools/.cache/jr_central_tokaido_trains.json"))
    parser.add_argument("--refresh", action="store_true", help="キャッシュを無視して最新ダイヤを再取得")
    parser.add_argument("--gtfs", type=Path, default=None, help="同時に出力する標準GTFS-JP ZIPパス")
    args = parser.parse_args()

    raw_records = fetch_all_trains(args.cache, refresh=args.refresh)
    trains = filter_and_normalize_trains(raw_records)
    if len(trains) < 100:
        raise RuntimeError(f"取得された有効列車数が少なすぎます ({len(trains)} 本)。HTML構造やネットワークを確認してください。")
    generate_bundle(args.out_dir, trains, gtfs_out=args.gtfs)


if __name__ == "__main__":
    main()
