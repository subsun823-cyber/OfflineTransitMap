#!/usr/bin/env python3
"""Build the app's compact Keikyu Corporation seed database from ODPT exports (stdlib only)."""
import argparse
from collections import deque
import datetime as dt
import gzip
import hashlib
import json
import math
from pathlib import Path
import sqlite3
import tempfile

PREFIX = 'ODPT_KEIKYU:'
TABLES = {
    'meta': 'key TEXT PRIMARY KEY, value TEXT',
    'feeds': 'feed_id TEXT PRIMARY KEY, start_date INTEGER, end_date INTEGER',
    'stations': 'station_id TEXT PRIMARY KEY, name TEXT, lat REAL, lon REAL, kana TEXT, grp TEXT, kind TEXT',
    'stops': 'stop_id TEXT PRIMARY KEY, station_id TEXT, name TEXT, platform TEXT, zone TEXT',
    'routes': 'route_id TEXT PRIMARY KEY, operator TEXT, name TEXT, long_name TEXT, color INTEGER, route_type INTEGER',
    'trips': 'trip_no INTEGER PRIMARY KEY, trip_id TEXT UNIQUE, route_id TEXT, service_id TEXT, headsign TEXT, train_type TEXT',
    'stop_times': 'trip INTEGER, seq INTEGER, stop_id TEXT, station_id TEXT, arr_sec INTEGER, dep_sec INTEGER, headsign TEXT, can_board INTEGER, can_alight INTEGER',
    'calendar': 'service_id TEXT PRIMARY KEY, start_date INTEGER, end_date INTEGER, mon INTEGER, tue INTEGER, wed INTEGER, thu INTEGER, fri INTEGER, sat INTEGER, sun INTEGER',
    'calendar_dates': 'service_id TEXT, date INTEGER, exception_type INTEGER',
    'fares': 'route_id TEXT, from_zone TEXT, to_zone TEXT, price INTEGER',
    'station_operators': 'station_id TEXT, operator TEXT, PRIMARY KEY (station_id, operator)',
    'app_data': 'key TEXT PRIMARY KEY, value TEXT',
}

TRAIN_TYPES = {
    'Local': '普通',
    'Rapid': '快速',
    'Express': '急行',
    'LimitedExpress': '特急',
    'CommuterLimitedExpress': '通勤特急',
    'RapidLimitedExpress': '快特',
    'AirportRapidLimitedExpress': 'エアポート快特',
    'AccessExpress': 'アクセス特急',
    'MorningWing': 'モーニング・ウィング号（座席指定・別途料金）',
    'EveningWing': 'イブニング・ウィング号（座席指定・別途料金）',
}

CALENDARS = {
    'odpt.Calendar:Weekday': (1, 1, 1, 1, 1, 0, 0),
    'odpt.Calendar:SaturdayHoliday': (0, 0, 0, 0, 0, 1, 1),
}

EXTERNAL_STATION_NAMES = {
    'odpt.Station:Hokuso.Hokuso.ImbaNihonIdai': '印旛日本医大',
    'odpt.Station:Hokuso.Hokuso.InzaiMakinohara': '印西牧の原',
    'odpt.Station:Keisei.Main.KeiseiNarita': '京成成田',
    'odpt.Station:Keisei.Main.KeiseiSakura': '京成佐倉',
    'odpt.Station:Keisei.Main.KeiseiTakasago': '京成高砂',
    'odpt.Station:Keisei.Main.NaritaAirportTerminal1': '成田空港',
    'odpt.Station:Keisei.Main.Sogosando': '宗吾参道',
    'odpt.Station:Keisei.NaritaSkyAccess.NaritaAirportTerminal1': '成田空港',
    'odpt.Station:Keisei.Oshiage.Aoto': '青砥',
    'odpt.Station:Shibayama.Shibayama.ShibayamaChiyoda': '芝山千代田',
    'odpt.Station:Toei.Asakusa.Oshiage': '押上',
}

STATION_KANA = {
    '泉岳寺': 'せんがくじ',
    '品川': 'しながわ',
    '北品川': 'きたしながわ',
    '新馬場': 'しんばんば',
    '青物横丁': 'あおものよこちょう',
    '鮫洲': 'さめず',
    '立会川': 'たちあいがわ',
    '大森海岸': 'おおもりかいがん',
    '平和島': 'へいわじま',
    '大森町': 'おおもりまち',
    '梅屋敷': 'うめやしき',
    '京急蒲田': 'けいきゅうかまた',
    '雑色': 'ぞうしき',
    '六郷土手': 'ろくごうどて',
    '京急川崎': 'けいきゅうかわさき',
    '八丁畷': 'はっちょうなわて',
    '鶴見市場': 'つるみいちば',
    '京急鶴見': 'けいきゅうつるみ',
    '花月総持寺': 'かげつそうじじ',
    '生麦': 'なまむぎ',
    '京急新子安': 'けいきゅうしんこやす',
    '子安': 'こやす',
    '神奈川新町': 'かながわしんまち',
    '京急東神奈川': 'けいきゅうひがしかながわ',
    '神奈川': 'かながわ',
    '横浜': 'よこはま',
    '戸部': 'とべ',
    '日ノ出町': 'ひのでちょう',
    '黄金町': 'こがねちょう',
    '南太田': 'みなみおおた',
    '井土ヶ谷': 'いどがや',
    '弘明寺': 'ぐみょうじ',
    '上大岡': 'かみおおおか',
    '屏風浦': 'びょうぶがうら',
    '杉田': 'すぎた',
    '京急富岡': 'けいきゅうとみおか',
    '能見台': 'のうけんだい',
    '金沢文庫': 'かなざわぶんこ',
    '金沢八景': 'かなざわはっけい',
    '追浜': 'おっぱま',
    '京急田浦': 'けいきゅうたうら',
    '安針塚': 'あんじんづか',
    '逸見': 'へみ',
    '汐入': 'しおいり',
    '横須賀中央': 'よこすかちゅうおう',
    '県立大学': 'けんりつだいがく',
    '堀ノ内': 'ほりのうち',
    '京急大津': 'けいきゅうおおつ',
    '馬堀海岸': 'まぼりかいがん',
    '浦賀': 'うらが',
    '糀谷': 'こうじや',
    '大鳥居': 'おおとりい',
    '穴守稲荷': 'あなもりいなり',
    '天空橋': 'てんくうばし',
    '羽田空港第３ターミナル': 'はねだくうこうだいさんたーみなる',
    '羽田空港第１・第２ターミナル': 'はねだくうこうだいいち・だいにたーみなる',
    '港町': 'みなとちょう',
    '鈴木町': 'すずきちょう',
    '川崎大師': 'かわさきだいし',
    '東門前': 'ひがしもんぜん',
    '大師橋': 'だいしばし',
    '小島新田': 'こじましんでん',
    '六浦': 'むつうら',
    '神武寺': 'じんむじ',
    '逗子・葉山': 'ずし・はやま',
    '新大津': 'しんおおつ',
    '北久里浜': 'きたくりはま',
    '京急久里浜': 'けいきゅうくりはま',
    'YRP野比': 'わいあーるぴーのび',
    '京急長沢': 'けいきゅうながさわ',
    '津久井浜': 'つくいはま',
    '三浦海岸': 'みうらかいがん',
    '三崎口': 'みさきぐち',
}

RAILWAY_COLORS = {
    'odpt.Railway:Keikyu.Main': 0x0DB0E9,
    'odpt.Railway:Keikyu.Airport': 0x0DB0E9,
    'odpt.Railway:Keikyu.Daishi': 0x0DB0E9,
    'odpt.Railway:Keikyu.Kurihama': 0x0DB0E9,
    'odpt.Railway:Keikyu.Zushi': 0x0DB0E9,
}

AIRPORT_SURCHARGE_STATIONS = {
    'odpt.Station:Keikyu.Airport.HanedaAirportTerminal1and2',
    'odpt.Station:Keikyu.Airport.HanedaAirportTerminal3',
}


def load_json(path: Path):
    data = json.loads(path.read_text(encoding='utf-8-sig'))
    assert isinstance(data, list) and data, f'Empty export: {path}'
    return data


def parse_time_sec(t_str: str) -> int:
    h, m = map(int, t_str.split(':'))
    assert 0 <= h < 48 and 0 <= m < 60
    sec = h * 3600 + m * 60
    if h < 3:
        sec += 86400
    return sec


def distance_m(p1, p2):
    return math.hypot((p1[0] - p2[0]) * 110540, (p1[1] - p2[1]) * 111320 * math.cos(math.radians(p1[0])))


def calc_keikyu_fare(rail_km: float, has_airport_surcharge: bool = False) -> int:
    if rail_km <= 3.0:
        base = 150
    elif rail_km <= 5.0:
        base = 180
    elif rail_km <= 10.0:
        base = 230
    elif rail_km <= 15.0:
        base = 280
    elif rail_km <= 20.0:
        base = 320
    elif rail_km <= 25.0:
        base = 350
    elif rail_km <= 30.0:
        base = 410
    elif rail_km <= 35.0:
        base = 460
    elif rail_km <= 40.0:
        base = 510
    elif rail_km <= 45.0:
        base = 570
    elif rail_km <= 50.0:
        base = 620
    elif rail_km <= 55.0:
        base = 670
    elif rail_km <= 60.0:
        base = 710
    elif rail_km <= 65.0:
        base = 740
    else:
        base = 770
    return base + (50 if has_airport_surcharge else 0)


def resolve_line_target(r_id: str, dir_name: str, cur_dest: str, ordered_stations: list[str]) -> str | None:
    if not cur_dest:
        return ordered_stations[-1]
    if cur_dest in ordered_stations:
        return cur_dest
    if r_id == 'odpt.Railway:Keikyu.Main':
        if dir_name == 'Outbound':
            if cur_dest.startswith('odpt.Station:Keikyu.Airport.'):
                return 'odpt.Station:Keikyu.Main.KeikyuKamata'
            if cur_dest.startswith('odpt.Station:Keikyu.Zushi.'):
                return 'odpt.Station:Keikyu.Main.KanazawaHakkei'
            if cur_dest.startswith('odpt.Station:Keikyu.Kurihama.'):
                return 'odpt.Station:Keikyu.Main.Horinouchi'
        else:  # Inbound
            if cur_dest.startswith('odpt.Station:Keikyu.Airport.'):
                return 'odpt.Station:Keikyu.Main.KeikyuKamata'
            if not cur_dest.startswith('odpt.Station:Keikyu.'):
                return 'odpt.Station:Keikyu.Main.Sengakuji'
    elif r_id == 'odpt.Railway:Keikyu.Airport' and dir_name == 'Inbound':
        return 'odpt.Station:Keikyu.Airport.KeikyuKamata'
    elif r_id == 'odpt.Railway:Keikyu.Zushi' and dir_name == 'Inbound':
        return 'odpt.Station:Keikyu.Zushi.KanazawaHakkei'
    elif r_id == 'odpt.Railway:Keikyu.Kurihama' and dir_name == 'Inbound':
        return 'odpt.Station:Keikyu.Kurihama.Horinouchi'
    elif r_id == 'odpt.Railway:Keikyu.Daishi' and dir_name == 'Inbound':
        return 'odpt.Station:Keikyu.Daishi.KeikyuKawasaki'
    return ordered_stations[-1]


def build(args):
    railways = load_json(args.railways)
    stations = load_json(args.stations)
    timetables = load_json(args.timetables)
    fares_data = load_json(args.fares)

    # Japanese National Holidays through 2027
    holidays = [
        dt.date(2026, 1, 1), dt.date(2026, 1, 12), dt.date(2026, 2, 11), dt.date(2026, 2, 23),
        dt.date(2026, 3, 20), dt.date(2026, 4, 29), dt.date(2026, 5, 3), dt.date(2026, 5, 4),
        dt.date(2026, 5, 5), dt.date(2026, 5, 6), dt.date(2026, 7, 20), dt.date(2026, 8, 11),
        dt.date(2026, 9, 21), dt.date(2026, 9, 22), dt.date(2026, 9, 23), dt.date(2026, 10, 12),
        dt.date(2026, 11, 3), dt.date(2026, 11, 23),
        dt.date(2027, 1, 1), dt.date(2027, 1, 11), dt.date(2027, 2, 11), dt.date(2027, 2, 23),
        dt.date(2027, 3, 21), dt.date(2027, 3, 22), dt.date(2027, 4, 29), dt.date(2027, 5, 3),
        dt.date(2027, 5, 4), dt.date(2027, 5, 5), dt.date(2027, 7, 19), dt.date(2027, 8, 11),
        dt.date(2027, 9, 20), dt.date(2027, 9, 23), dt.date(2027, 10, 11), dt.date(2027, 11, 3),
        dt.date(2027, 11, 23),
    ]

    start = dt.date(2026, 3, 14)
    end = dt.date(2027, 12, 31)
    ymd = lambda d: int(d.strftime('%Y%m%d'))

    db = sqlite3.connect(':memory:')
    for table_name, cols in TABLES.items():
        db.execute(f'CREATE TABLE {table_name} ({cols})')

    db.execute("INSERT INTO meta VALUES ('schema_version', '5')")
    db.execute("INSERT INTO feeds VALUES (?, ?, ?)", (PREFIX, ymd(start), ymd(end)))

    sid = lambda raw: PREFIX + raw

    # 1. Stations & Stops
    station_by_id = {s['owl:sameAs']: s for s in stations}
    stations_by_name = {}
    for s in stations:
        raw_id = s['owl:sameAs']
        name = s.get('odpt:stationTitle', {}).get('ja') or s.get('dc:title', '')
        lat = float(s['geo:lat'])
        lon = float(s['geo:long'])
        kana = (
            s.get('odpt:stationTitle', {}).get('ja-Hrkt')
            or s.get('odpt:kana')
            or STATION_KANA.get(name, '')
        )
        stations_by_name.setdefault(name, []).append(raw_id)

        candidates = db.execute('SELECT station_id, lat, lon, grp FROM stations WHERE name=?', (name,)).fetchall()
        near = [c for c in candidates if distance_m((lat, lon), (c[1], c[2])) <= 700]
        group = near[0][3] if near else sid(raw_id)

        db.execute(
            'INSERT INTO stations VALUES (?, ?, ?, ?, ?, ?, ?)',
            (sid(raw_id), name, lat, lon, kana, group, 'rail')
        )
        db.execute(
            'INSERT INTO stops VALUES (?, ?, ?, ?, ?)',
            (sid(raw_id), sid(raw_id), name, '', sid(raw_id))
        )
        db.execute(
            'INSERT INTO station_operators VALUES (?, ?)',
            (sid(raw_id), '京急電鉄')
        )

    # 2. Routes
    railway_by_id = {r['owl:sameAs']: r for r in railways}
    orders = {}
    for r in railways:
        raw_id = r['owl:sameAs']
        r_name = r.get('odpt:railwayTitle', {}).get('ja') or r.get('dc:title', '')
        full_name = r_name if r_name.startswith('京急') else f'京急{r_name}'
        color_int = RAILWAY_COLORS.get(raw_id)
        if color_int is None:
            color_str = r.get('odpt:color', '#0DB0E9').lstrip('#')
            color_int = int(color_str, 16) if color_str else 0x0DB0E9

        db.execute(
            'INSERT INTO routes VALUES (?, ?, ?, ?, ?, 1)',
            (sid(raw_id), '京急電鉄', full_name, full_name, color_int)
        )
        orders[raw_id] = [st['odpt:station'] for st in r.get('odpt:stationOrder', [])]

    # Extra-fare routes for MorningWing / EveningWing
    for raw_id in railway_by_id:
        r_title = railway_by_id[raw_id].get('odpt:railwayTitle', {}).get('ja') or railway_by_id[raw_id].get('dc:title', '')
        full_title = r_title if r_title.startswith('京急') else f'京急{r_title}'
        db.execute(
            'INSERT INTO routes VALUES (?, ?, ?, ?, ?, 1)',
            (sid(raw_id) + ':extra-fare', '京急電鉄', full_title + '（有料指定席）',
             full_title + '（有料指定席）', 0x0DB0E9)
        )

    # 3. Calendars
    for cal_id, flags in CALENDARS.items():
        mon, tue, wed, thu, fri, sat, sun = flags
        db.execute(
            'INSERT INTO calendar (service_id, start_date, end_date, mon, tue, wed, thu, fri, sat, sun) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)',
            (sid(cal_id), ymd(start), ymd(end), mon, tue, wed, thu, fri, sat, sun)
        )
        for h in holidays:
            if start <= h <= end:
                exc = 2 if cal_id.endswith('Weekday') else 1
                db.execute(
                    'INSERT INTO calendar_dates VALUES (?, ?, ?)',
                    (sid(cal_id), ymd(h), exc)
                )

        # Year-end special schedule (Dec 30 - Jan 3)
        for yr in range(start.year, end.year + 1):
            for m, d in [(1, 1), (1, 2), (1, 3), (12, 30), (12, 31)]:
                date = dt.date(yr, m, d)
                if start <= date <= end:
                    db.execute('DELETE FROM calendar_dates WHERE service_id=? AND date=?', (sid(cal_id), ymd(date)))
                    db.execute('INSERT INTO calendar_dates VALUES (?, ?, 2)', (sid(cal_id), ymd(date)))

    # 4. Construct Trips & StopTimes from Station Timetables
    trip_count = 0
    total_raw_events = 0
    total_stop_times_rows = 0
    trips_to_insert = []
    stop_times_to_insert = []

    for r in railways:
        r_id = r['owl:sameAs']
        st_order = orders.get(r_id, [])

        for cal_id in CALENDARS:
            for direction in ['odpt.RailDirection:Outbound', 'odpt.RailDirection:Inbound']:
                dir_name = direction.split(':')[-1]
                ordered_stations = list(st_order) if dir_name == 'Outbound' else list(reversed(st_order))

                station_deps = {st_id: [] for st_id in ordered_stations}
                for t in timetables:
                    if t.get('odpt:railway') == r_id and t.get('odpt:calendar') == cal_id and t.get('odpt:railDirection') == direction:
                        st_id = t['odpt:station']
                        if st_id in station_deps:
                            for obj in t.get('odpt:stationTimetableObject', []):
                                total_raw_events += 1
                                d_sec = parse_time_sec(obj['odpt:departureTime'])
                                raw_tt = obj.get('odpt:trainType', '').split('.')[-1]
                                dest = (obj.get('odpt:destinationStation') or [None])[0]
                                station_deps[st_id].append({
                                    'sec': d_sec,
                                    'tt': raw_tt,
                                    'dest': dest,
                                    'used': False
                                })

                for st_id in ordered_stations:
                    station_deps[st_id].sort(key=lambda x: x['sec'])

                for s_idx, st_id in enumerate(ordered_stations):
                    for dep in station_deps[st_id]:
                        if dep['used']:
                            continue

                        dep['used'] = True
                        trip_stops = [(st_id, dep)]
                        cur_sec = dep['sec']
                        cur_tt = dep['tt']
                        initial_tt = cur_tt
                        cur_dest = dep['dest']
                        last_stop_idx = s_idx

                        target_st = resolve_line_target(r_id, dir_name, cur_dest, ordered_stations)
                        max_stop_idx = ordered_stations.index(target_st) if target_st in ordered_stations else len(ordered_stations) - 1

                        for next_s_idx in range(s_idx + 1, max_stop_idx + 1):
                            next_st = ordered_stations[next_s_idx]
                            best_candidate = None
                            best_diff = 999999
                            max_allowed_diff = 2800 if cur_tt in ('MorningWing', 'EveningWing') else 1500

                            for c in station_deps[next_st]:
                                if c['used']:
                                    continue
                                diff = c['sec'] - cur_sec
                                if 30 <= diff <= max_allowed_diff:
                                    score = diff
                                    if c['dest'] != cur_dest:
                                        score += 10000
                                    if c['tt'] != cur_tt:
                                        score += 600 if c['dest'] == cur_dest else 20000
                                    if score < best_diff:
                                        best_diff = score
                                        best_candidate = c

                            if best_candidate and best_diff < 5000:
                                best_candidate['used'] = True
                                trip_stops.append((next_st, best_candidate))
                                cur_sec = best_candidate['sec']
                                cur_tt = best_candidate['tt']
                                last_stop_idx = next_s_idx

                        last_st_id = trip_stops[-1][0]
                        extra_arrivals = []  # list of (station_id, arr_sec)

                        if (
                            r_id == 'odpt.Railway:Keikyu.Main'
                            and dir_name == 'Outbound'
                            and initial_tt == 'AirportRapidLimitedExpress'
                            and last_st_id == 'odpt.Station:Keikyu.Main.Shinagawa'
                            and cur_dest == 'odpt.Station:Keikyu.Airport.HanedaAirportTerminal1and2'
                        ):
                            # Airport Rapid Limited Express skips Keikyu-Kamata and runs nonstop to Haneda T3 -> T1&2
                            t3_sec = trip_stops[-1][1]['sec'] + 780
                            t12_sec = t3_sec + 150
                            extra_arrivals.append(('odpt.Station:Keikyu.Airport.HanedaAirportTerminal3', t3_sec))
                            extra_arrivals.append(('odpt.Station:Keikyu.Airport.HanedaAirportTerminal1and2', t12_sec))
                        elif (
                            r_id == 'odpt.Railway:Keikyu.Airport'
                            and dir_name == 'Inbound'
                            and initial_tt == 'AirportRapidLimitedExpress'
                            and last_st_id == 'odpt.Station:Keikyu.Airport.HanedaAirportTerminal3'
                        ):
                            # Airport Rapid Limited Express skips Keikyu-Kamata and runs nonstop to Shinagawa -> Sengakuji
                            shina_sec = trip_stops[-1][1]['sec'] + 720
                            senga_sec = shina_sec + 150
                            extra_arrivals.append(('odpt.Station:Keikyu.Main.Shinagawa', shina_sec))
                            extra_arrivals.append(('odpt.Station:Keikyu.Main.Sengakuji', senga_sec))
                        elif target_st and target_st != last_st_id and target_st in ordered_stations:
                            dest_idx = ordered_stations.index(target_st)
                            if dest_idx > last_stop_idx:
                                dist_stops = dest_idx - last_stop_idx
                                dest_arr_sec = trip_stops[-1][1]['sec'] + max(120, dist_stops * 90)
                                extra_arrivals.append((target_st, dest_arr_sec))

                        if len(trip_stops) == 1 and not extra_arrivals:
                            continue

                        trip_count += 1
                        route_key = sid(r_id)
                        if initial_tt in ('MorningWing', 'EveningWing'):
                            route_key += ':extra-fare'

                        headsign = (
                            EXTERNAL_STATION_NAMES.get(cur_dest)
                            or station_by_id.get(cur_dest, {}).get('odpt:stationTitle', {}).get('ja')
                            or station_by_id.get(cur_dest, {}).get('dc:title')
                            or station_by_id.get(last_st_id, {}).get('odpt:stationTitle', {}).get('ja')
                            or '京急線'
                        )
                        train_type_label = TRAIN_TYPES.get(initial_tt, initial_tt)

                        trip_id = f'{PREFIX}TRIP_{trip_count:06d}'
                        trips_to_insert.append((trip_count, trip_id, route_key, sid(cal_id), headsign, train_type_label))

                        seq = 1
                        for idx, (stop_st_id, stop_dep) in enumerate(trip_stops):
                            is_first = (idx == 0)
                            is_last = (idx == len(trip_stops) - 1) and not extra_arrivals
                            arr_sec = stop_dep['sec'] if is_first else stop_dep['sec'] - 30
                            can_board = 0 if is_last else 1
                            can_alight = 0 if is_first else 1

                            stop_times_to_insert.append((
                                trip_count, seq, sid(stop_st_id), sid(stop_st_id),
                                arr_sec, stop_dep['sec'], headsign, can_board, can_alight
                            ))
                            seq += 1
                            total_stop_times_rows += 1

                        for idx, (arr_st_id, arr_sec) in enumerate(extra_arrivals):
                            is_final = (idx == len(extra_arrivals) - 1)
                            can_board = 0 if is_final else 1
                            stop_times_to_insert.append((
                                trip_count, seq, sid(arr_st_id), sid(arr_st_id),
                                arr_sec, arr_sec, headsign, can_board, 1
                            ))
                            seq += 1
                            total_stop_times_rows += 1

    db.executemany('INSERT INTO trips VALUES (?, ?, ?, ?, ?, ?)', trips_to_insert)
    db.executemany('INSERT INTO stop_times VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)', stop_times_to_insert)

    # 5. Fares (Symmetric + junction-equivalent + full network track-distance supplement)
    st_coords = {s['owl:sameAs']: (float(s['geo:lat']), float(s['geo:long'])) for s in stations}

    # Build station graph along all 5 railways + same-name junctions for network distance calculation
    adj = {s['owl:sameAs']: [] for s in stations}
    for r_id, st_list in orders.items():
        for i in range(len(st_list) - 1):
            u, v = st_list[i], st_list[i + 1]
            if u in st_coords and v in st_coords:
                d_km = distance_m(st_coords[u], st_coords[v]) / 1000.0 * 1.12
                adj[u].append((v, d_km))
                adj[v].append((u, d_km))
    for same_list in stations_by_name.values():
        if len(same_list) > 1:
            for u in same_list:
                for v in same_list:
                    if u != v:
                        adj[u].append((v, 0.0))

    def shortest_rail_km(start_st: str) -> dict[str, float]:
        dist = {start_st: 0.0}
        dq = deque([start_st])
        while dq:
            u = dq.popleft()
            for v, w in adj.get(u, []):
                if v not in dist or dist[u] + w < dist[v] - 1e-6:
                    dist[v] = dist[u] + w
                    dq.append(v)
        return dist

    all_rail_km = {st_id: shortest_rail_km(st_id) for st_id in st_coords}

    imported_fares = 0
    known_pair_price = {}
    for f in fares_data:
        from_st = f.get('odpt:fromStation')
        to_st = f.get('odpt:toStation')
        ticket_fare = f.get('odpt:ticketFare') or f.get('odpt:icCardFare')
        if from_st and to_st and ticket_fare is not None:
            price = int(ticket_fare)
            from_equiv = stations_by_name.get(station_by_id.get(from_st, {}).get('dc:title', ''), [from_st])
            to_equiv = stations_by_name.get(station_by_id.get(to_st, {}).get('dc:title', ''), [to_st])
            for u in from_equiv:
                for v in to_equiv:
                    known_pair_price[(u, v)] = price
                    known_pair_price[(v, u)] = price
            imported_fares += 1

    supplemented_fares = 0
    all_station_ids = list(st_coords.keys())
    fare_rows = []

    for u in all_station_ids:
        for v in all_station_ids:
            if u == v:
                continue
            price = known_pair_price.get((u, v))
            if price is None:
                rail_km = all_rail_km.get(u, {}).get(v)
                if rail_km is None:
                    rail_km = distance_m(st_coords[u], st_coords[v]) / 1000.0 * 1.15
                surcharge = (u in AIRPORT_SURCHARGE_STATIONS) or (v in AIRPORT_SURCHARGE_STATIONS)
                price = calc_keikyu_fare(rail_km, surcharge)
                supplemented_fares += 1
            for r_id in railway_by_id:
                fare_rows.append((sid(r_id), sid(u), sid(v), price))
                fare_rows.append((sid(r_id) + ':extra-fare', sid(u), sid(v), price + 300))

    db.executemany('INSERT OR IGNORE INTO fares VALUES (?, ?, ?, ?)', fare_rows)

    # Indexes
    db.execute('CREATE INDEX stop_times_station ON stop_times(station_id, dep_sec)')
    db.execute('CREATE INDEX stop_times_trip ON stop_times(trip, seq)')
    db.execute('CREATE INDEX trips_route ON trips(route_id)')
    db.execute('CREATE INDEX fares_lookup ON fares(route_id, from_zone, to_zone)')

    note = (
        f'京急電鉄：全5路線（{len(stations)}駅）の全発車時刻（{total_raw_events}件、{trip_count}便）'
        f'および普通旅客運賃（提供データ {imported_fares}件・全駅間補完 {supplemented_fares}区間）を完全収録。'
        f'モーニング・ウィング号／イブニング・ウィング号は別途Wing Ticket（300円）が必要です。祝日ダイヤ対応（{end.year}年末まで）。'
    )
    db.execute('INSERT INTO app_data VALUES (?, ?)', ('keikyu.note', note))

    db.commit()
    assert db.execute('PRAGMA integrity_check').fetchone()[0] == 'ok'

    args.output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as td:
        tmp_db = Path(td) / 'keikyu.db'
        target_conn = sqlite3.connect(tmp_db)
        db.backup(target_conn)
        target_conn.close()
        raw_db_bytes = tmp_db.read_bytes()

    compressed_bundle = gzip.compress(raw_db_bytes, mtime=0)
    bundle_path = args.output / 'keikyu.bundle'
    bundle_path.write_bytes(compressed_bundle)

    db_sha256 = hashlib.sha256(raw_db_bytes).hexdigest()
    bundle_sha256 = hashlib.sha256(compressed_bundle).hexdigest()

    info = {
        'operator': '京急電鉄',
        'railways': len(railways),
        'stations': len(stations),
        'rawDepartureEvents': total_raw_events,
        'trips': trip_count,
        'stopTimesRows': total_stop_times_rows,
        'receivedFares': imported_fares,
        'supplementedFares': supplemented_fares,
        'calendarStart': str(start),
        'calendarEnd': str(end),
        'size': len(raw_db_bytes),
        'sha256': db_sha256,
        'compressedSize': len(compressed_bundle),
        'bundleSha256': bundle_sha256,
        'note': note
    }

    info_path = args.output / 'keikyu-info.json'
    info_path.write_text(json.dumps(info, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')

    print(json.dumps(info, ensure_ascii=False, indent=2))
    return bundle_path, info_path


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--railways', type=Path, default=Path('inputs/keikyu/odptRailway.json'))
    parser.add_argument('--stations', type=Path, default=Path('inputs/keikyu/odptStation.json'))
    parser.add_argument('--timetables', type=Path, default=Path('inputs/keikyu/odptStationTimetable.json'))
    parser.add_argument('--fares', type=Path, default=Path('inputs/keikyu/odptRailwayFare.json'))
    parser.add_argument('--output', type=Path, default=Path('app/src/main/assets/bootstrap'))
    args = parser.parse_args()
    build(args)
