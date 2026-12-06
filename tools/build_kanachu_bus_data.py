#!/usr/bin/env python3
"""Build the app's compact Kanachu Bus (Kanagawa Chuo Kotsu) seed database from ODPT exports
and MLIT National Land Numerical Information (P11 Bus Stop) coordinates."""
import argparse
from collections import defaultdict
import datetime as dt
import gzip
import hashlib
import json
import math
from pathlib import Path
import re
import shutil
import sqlite3
import tempfile
import unicodedata

PREFIX = 'ODPT_KANACHU_BUS:'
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

CALENDARS = {
    'odpt.Calendar:Weekday': (1, 1, 1, 1, 1, 0, 0),
    'odpt.Calendar:Saturday': (0, 0, 0, 0, 0, 1, 0),
    'odpt.Calendar:Holiday': (0, 0, 0, 0, 0, 0, 1),
}

NAME_ALIASES = {
    'カトレアホーム湘南さくら': ['カトレアホーム・湘南さくら病院前'],
    'サザン通り中央': ['サザン通り北通り中央'],
    'ツインウェイブ': ['ツインウェイヴ'],
    '下荻野車庫前': ['糀屋前'],
    '仲町自治会館前': ['津久井警察署前'],
    '富士見台病院': ['田代'],
    '平塚支援学校前': ['平塚養護学校前'],
    '湘南大磯病院': ['東海大学大磯病院'],
    '積水ソフランウイズ前': ['積水ソフランウイズ前〔旧:東洋ソフラン前〕'],
    '西四ッ谷': ['西四ツ谷'],
    '野外センター前': ['愛川ふれあいの村野外センター前'],
    '長堀公園前': ['鶴間車庫'],
    '鳥屋学園前': ['鳥屋中学校前'],
    'ネイチャーファクトリー東京町田': ['大地沢青少年センター', '青少年センター入口'],
    '長竹': ['長竹', '串川診療所前'],
}

EXPLICIT_COORDS = {
    'ツインシティ大神': [(35.39115, 139.36985, {'平153', '平157', '平158', '平53', '平54'})],
    'ネイチャーファクトリー東京町田': [(35.61194, 139.27750, {'町28', '橋16', '橋63'})],
    '保健センター': [(35.35969, 139.34225, {'16206', '16207', '16208'})],
}


def norm(s: str) -> str:
    return unicodedata.normalize('NFKC', s).strip()


def strip_all_brackets(s: str) -> str:
    s = norm(s)
    s = re.sub(r'(\([^)]*\)|\[[^\]]*\]|〔[^〕]*〕)', '', s)
    return s.strip()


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


def extract_route_short_name(pat_id: str, title: str) -> str:
    if title:
        first_token = title.split()[0].strip()
        if first_token and '(' not in first_token and '（' not in first_token:
            if first_token.isdigit():
                return f'{first_token}系統'
            return first_token
    parts = pat_id.split('.')
    if len(parts) >= 3:
        code = parts[2]
        if code.isdigit():
            return f'{code}系統'
        return code
    return '神奈中バス'


def parse_p11_22(xml_path: Path):
    if not xml_path.exists():
        return []
    text = xml_path.read_text(encoding='utf-8', errors='replace')
    points = {}
    for m in re.finditer(r'<gml:Point gml:id="([^"]+)">\s*<gml:pos>([0-9.]+)\s+([0-9.]+)</gml:pos>\s*</gml:Point>', text):
        points[m.group(1)] = (float(m.group(2)), float(m.group(3)))
    stops = []
    for m in re.finditer(r'<ksj:BusStop gml:id="[^"]+">(.*?)</ksj:BusStop>', text, re.DOTALL):
        body = m.group(1)
        loc_m = re.search(r'<ksj:loc xlink:href="#([^"]+)"/>', body)
        bsn_m = re.search(r'<ksj:bsn>([^<]+)</ksj:bsn>', body)
        if not loc_m or not bsn_m:
            continue
        pt = points.get(loc_m.group(1))
        if not pt:
            continue
        name = norm(bsn_m.group(1))
        bocs = [norm(x) for x in re.findall(r'<ksj:boc>([^<]+)</ksj:boc>', body)]
        brns = {norm(x) for x in re.findall(r'<ksj:brn>([^<]+)</ksj:brn>', body)}
        is_kanachu = any(('神奈川中央' in b or '神奈中' in b) for b in bocs)
        stops.append({'name': name, 'lat': pt[0], 'lon': pt[1], 'bocs': bocs, 'brns': brns, 'is_kanachu': is_kanachu})
    return stops


def parse_p11_10(xml_path: Path):
    if not xml_path.exists():
        return []
    text = xml_path.read_text(encoding='utf-8', errors='replace')
    points = {}
    for m in re.finditer(r'<gml:Point gml:id="([^"]+)">\s*<gml:pos>([0-9.]+)\s+([0-9.]+)</gml:pos>\s*</gml:Point>', text):
        points[m.group(1)] = (float(m.group(2)), float(m.group(3)))
    stops = []
    for m in re.finditer(r'<ksj:BusStop gml:id="[^"]+">(.*?)</ksj:BusStop>', text, re.DOTALL):
        body = m.group(1)
        loc_m = re.search(r'<ksj:location xlink:href="#([^"]+)"/>', body)
        bsn_m = re.search(r'<ksj:busStopName>([^<]+)</ksj:busStopName>', body)
        if not loc_m or not bsn_m:
            continue
        pt = points.get(loc_m.group(1))
        if not pt:
            continue
        name = norm(bsn_m.group(1))
        bocs = [norm(x) for x in re.findall(r'<ksj:busOperationCompany>([^<]+)</ksj:busOperationCompany>', body)]
        brns = {norm(x) for x in re.findall(r'<ksj:busLineName>([^<]+)</ksj:busLineName>', body)}
        is_kanachu = any(('神奈川中央' in b or '神奈中' in b) for b in bocs)
        stops.append({'name': name, 'lat': pt[0], 'lon': pt[1], 'bocs': bocs, 'brns': brns, 'is_kanachu': is_kanachu})
    return stops


def resolve_pole_coordinates(poles: dict, patterns: dict, pattern_pole_orders: dict, used_poles: set, mlit_dir: Path, cache_path: Path) -> dict:
    all_mlit = []
    all_mlit.extend(parse_p11_22(mlit_dir / 'P11-22_14_GML/P11-22_14_GML/P11-22_14.xml'))
    all_mlit.extend(parse_p11_22(mlit_dir / 'P11-22_13_GML/P11-22_13_GML/P11-22_13.xml'))
    all_mlit.extend(parse_p11_10(mlit_dir / 'P11-10_14_GML/P11-10_14_GML/P11-10_14-jgd-g.xml'))
    all_mlit.extend(parse_p11_10(mlit_dir / 'P11-10_13_GML/P11-10_13_GML/P11-10_13-jgd-g.xml'))

    if not all_mlit and cache_path.exists():
        cached = json.loads(cache_path.read_text(encoding='utf-8'))
        return {k: (float(v[0]), float(v[1])) for k, v in cached.items()}

    by_exact_kanachu = defaultdict(list)
    by_exact_all = defaultdict(list)
    by_stripped_kanachu = defaultdict(list)
    by_stripped_all = defaultdict(list)

    for s in all_mlit:
        by_exact_all[s['name']].append(s)
        if s['is_kanachu']:
            by_exact_kanachu[s['name']].append(s)
        st = strip_all_brackets(s['name'])
        if st:
            by_stripped_all[st].append(s)
            if s['is_kanachu']:
                by_stripped_kanachu[st].append(s)

    def get_candidates(raw_title: str):
        t = norm(raw_title)
        cands = []
        if t in EXPLICIT_COORDS:
            for lat, lon, brns in EXPLICIT_COORDS[t]:
                cands.append({'lat': lat, 'lon': lon, 'brns': set(brns), 'is_kanachu': True})

        lookup_names = [t]
        if t in NAME_ALIASES:
            lookup_names.extend(NAME_ALIASES[t])
        for name in lookup_names:
            cands.extend(by_exact_kanachu.get(name, []))
            cands.extend(by_exact_all.get(name, []))

        stripped = strip_all_brackets(t)
        if not cands or stripped == t:
            cands.extend(by_stripped_kanachu.get(stripped, []))
            cands.extend(by_stripped_all.get(stripped, []))

        merged = []
        for c in cands:
            found = False
            for m in merged:
                if distance_m((c['lat'], c['lon']), (m['lat'], m['lon'])) < 30.0:
                    m['brns'] = m['brns'] | c['brns']
                    m['is_kanachu'] = m['is_kanachu'] or c['is_kanachu']
                    found = True
                    break
            if not found:
                merged.append({
                    'lat': c['lat'],
                    'lon': c['lon'],
                    'brns': set(c['brns']),
                    'is_kanachu': c['is_kanachu'],
                })
        return merged

    pole_assigned_coords = defaultdict(list)

    for pat_id, seq in pattern_pole_orders.items():
        pat_obj = patterns.get(pat_id, {})
        title = norm(pat_obj.get('dc:title') or '')
        route_code = ''
        if title:
            tok = title.split()[0]
            if tok and '(' not in tok:
                route_code = tok

        seq_cands = []
        for pid in seq:
            p_obj = poles.get(pid, {})
            if p_obj.get('geo:lat') is not None and p_obj.get('geo:long') is not None:
                cands = [{'lat': float(p_obj['geo:lat']), 'lon': float(p_obj['geo:long']), 'brns': {route_code}, 'is_kanachu': True}]
            else:
                cands = get_candidates(p_obj.get('dc:title', ''))
            seq_cands.append((pid, cands))

        valid_steps = [(idx, pid, cands) for idx, (pid, cands) in enumerate(seq_cands) if cands]
        if not valid_steps:
            continue

        dp = []
        back = []
        for step_i, (orig_idx, pid, cands) in enumerate(valid_steps):
            cur_dp = []
            cur_back = []
            for c_idx, c in enumerate(cands):
                node_cost = 0.0
                if route_code and any(route_code == b or route_code in b for b in c['brns']):
                    node_cost -= 2000.0
                if not c['is_kanachu']:
                    node_cost += 800.0

                if step_i == 0:
                    cur_dp.append(node_cost)
                    cur_back.append(-1)
                else:
                    prev_cands = valid_steps[step_i - 1][2]
                    prev_dp = dp[step_i - 1]
                    best_cost = float('inf')
                    best_prev = 0
                    for p_idx, pc in enumerate(prev_cands):
                        dist = distance_m((pc['lat'], pc['lon']), (c['lat'], c['lon']))
                        cost = prev_dp[p_idx] + dist + node_cost
                        if cost < best_cost:
                            best_cost = cost
                            best_prev = p_idx
                    cur_dp.append(best_cost)
                    cur_back.append(best_prev)
            dp.append(cur_dp)
            back.append(cur_back)

        best_last = min(range(len(dp[-1])), key=lambda i: dp[-1][i])
        chosen = [0] * len(valid_steps)
        chosen[-1] = best_last
        for step_i in range(len(valid_steps) - 1, 0, -1):
            chosen[step_i - 1] = back[step_i][chosen[step_i]]

        for step_i, (orig_idx, pid, cands) in enumerate(valid_steps):
            c = cands[chosen[step_i]]
            pole_assigned_coords[pid].append((c['lat'], c['lon']))

    pole_coords = {pid: assigns[0] for pid, assigns in pole_assigned_coords.items()}

    # Fallback for any isolated pole not on a pattern
    for pid in used_poles:
        if pid not in pole_coords:
            cands = get_candidates(poles.get(pid, {}).get('dc:title', ''))
            if cands:
                pole_coords[pid] = (cands[0]['lat'], cands[0]['lon'])
            else:
                pole_coords[pid] = (35.4394, 139.3644)

    cache_path.parent.mkdir(parents=True, exist_ok=True)
    cache_path.write_text(
        json.dumps({k: [round(v[0], 7), round(v[1], 7)] for k, v in sorted(pole_coords.items())}, ensure_ascii=False, indent=2) + '\n',
        encoding='utf-8'
    )
    return pole_coords


def build(args):
    poles_data = load_json(args.poles)
    patterns_data = load_json(args.patterns)
    timetables = load_json(args.timetables)
    fares_data = load_json(args.fares) if args.fares.exists() else []

    poles = {p['owl:sameAs']: p for p in poles_data}
    patterns = {p['owl:sameAs']: p for p in patterns_data}

    used_poles = set()
    active_patterns = {}
    pattern_pole_orders = {}

    for pat_id, pat in patterns.items():
        orders = [e['odpt:busstopPole'] for e in pat.get('odpt:busstopPoleOrder', []) if e.get('odpt:busstopPole')]
        if orders:
            pattern_pole_orders[pat_id] = orders

    for tt in timetables:
        pat_id = tt.get('odpt:busroutePattern', '')
        objs = tt.get('odpt:busTimetableObject', [])
        if len(objs) < 2 or not pat_id:
            continue
        seq = [o['odpt:busstopPole'] for o in objs if o.get('odpt:busstopPole')]
        for pid in seq:
            used_poles.add(pid)
        if pat_id not in pattern_pole_orders or len(seq) > len(pattern_pole_orders[pat_id]):
            pattern_pole_orders[pat_id] = seq
        if pat_id not in active_patterns:
            pat_obj = patterns.get(pat_id, {})
            title = pat_obj.get('dc:title') or tt.get('dc:title') or ''
            parts = pat_id.split('.')
            r_id = pat_obj.get('odpt:busroute') or (f'odpt.Busroute:Kanachu.{parts[2]}' if len(parts) >= 3 else pat_id)
            active_patterns[pat_id] = {
                'route_id': r_id,
                'title': title,
                'short_name': extract_route_short_name(pat_id, title),
            }

    # Resolve accurate coordinates for poles using MLIT P11 + route-consistent Viterbi
    mlit_dir = args.poles.parent / 'mlit_p11'
    cache_path = args.poles.parent / 'pole_coordinates.json'
    pole_coords = resolve_pole_coordinates(poles, patterns, pattern_pole_orders, used_poles, mlit_dir, cache_path)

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
        dt.date(2027, 11, 23)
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

    # 2. Stations & Stops
    for pid in sorted(used_poles):
        p = poles.get(pid, {})
        name = p.get('dc:title') or p.get('title', {}).get('ja') or pid.split('.')[-1]
        lat, lon = pole_coords[pid]
        kana = p.get('odpt:kana') or p.get('title', {}).get('ja-Hrkt') or ''
        pole_num = p.get('odpt:busstopPoleNumber') or ''

        candidates = db.execute('SELECT station_id, lat, lon, grp FROM stations WHERE name=?', (name,)).fetchall()
        near = [c for c in candidates if distance_m((lat, lon), (c[1], c[2])) <= 700]
        group = near[0][3] if near else sid(pid)

        db.execute(
            'INSERT INTO stations VALUES (?, ?, ?, ?, ?, ?, ?)',
            (sid(pid), name, lat, lon, kana, group, 'bus')
        )
        db.execute(
            'INSERT INTO stops VALUES (?, ?, ?, ?, ?)',
            (sid(pid), sid(pid), name, pole_num, sid(pid))
        )
        db.execute(
            'INSERT INTO station_operators VALUES (?, ?)',
            (sid(pid), '神奈中バス')
        )

    # 3. Routes
    routes_inserted = set()
    for pat_id, meta in active_patterns.items():
        r_id = meta['route_id']
        if r_id in routes_inserted:
            continue
        routes_inserted.add(r_id)
        short_name = meta['short_name']
        long_name = meta['title'] or short_name
        # Kanachu Bus color: 0xE65100 (Kanachu Orange-Red)
        color_int = 0xE65100
        db.execute(
            'INSERT INTO routes VALUES (?, ?, ?, ?, ?, 3)',
            (sid(r_id), '神奈中バス', short_name, f'神奈中バス {long_name}', color_int)
        )

    # 4. Calendars
    for cal_id, flags in CALENDARS.items():
        mon, tue, wed, thu, fri, sat, sun = flags
        db.execute(
            'INSERT INTO calendar (service_id, start_date, end_date, mon, tue, wed, thu, fri, sat, sun) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)',
            (sid(cal_id), ymd(start), ymd(end), mon, tue, wed, thu, fri, sat, sun)
        )
        for h in holidays:
            if start <= h <= end:
                exc = 2 if cal_id.endswith('Weekday') else (1 if cal_id.endswith('Holiday') else 2)
                db.execute(
                    'INSERT INTO calendar_dates VALUES (?, ?, ?)',
                    (sid(cal_id), ymd(h), exc)
                )

    # 5. Trips and StopTimes
    trip_count = 0
    total_stop_times_rows = 0
    trips_to_insert = []
    stop_times_to_insert = []

    for tt in timetables:
        t_objs = tt.get('odpt:busTimetableObject', [])
        pat_id = tt.get('odpt:busroutePattern', '')
        if len(t_objs) < 2 or pat_id not in active_patterns:
            continue

        trip_count += 1
        meta = active_patterns[pat_id]
        r_id = meta['route_id']
        cal = tt.get('odpt:calendar', 'odpt.Calendar:Weekday')
        if cal not in CALENDARS:
            cal = 'odpt.Calendar:Holiday' if 'Holiday' in cal else 'odpt.Calendar:Weekday'

        last_pole_id = t_objs[-1].get('odpt:busstopPole', '')
        last_pole = poles.get(last_pole_id, {})
        headsign = last_pole.get('dc:title') or meta['title'] or '神奈中バス'

        trip_id = sid(tt.get('owl:sameAs', f'TRIP_{trip_count:06d}'))
        trips_to_insert.append((trip_count, trip_id, sid(r_id), sid(cal), headsign, '一般路線バス'))

        seq = 1
        for idx, obj in enumerate(t_objs):
            p_id = obj.get('odpt:busstopPole')
            if not p_id:
                continue
            arr_time = obj.get('odpt:arrivalTime') or obj.get('odpt:departureTime') or '00:00'
            dep_time = obj.get('odpt:departureTime') or arr_time
            arr_sec = parse_time_sec(arr_time)
            dep_sec = max(parse_time_sec(dep_time), arr_sec)
            can_board = 1 if obj.get('odpt:canGetOn', True) and idx < len(t_objs) - 1 else 0
            can_alight = 1 if obj.get('odpt:canGetOff', True) and idx > 0 else 0

            stop_times_to_insert.append((
                trip_count, seq, sid(p_id), sid(p_id),
                arr_sec, dep_sec, headsign, can_board, can_alight
            ))
            seq += 1
            total_stop_times_rows += 1

    db.executemany('INSERT INTO trips VALUES (?, ?, ?, ?, ?, ?)', trips_to_insert)
    db.executemany('INSERT INTO stop_times VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)', stop_times_to_insert)

    # 6. Fares (explicit from odptBusroutePatternFare.json + supplemented along patterns)
    seen_fares = set()
    fares_to_insert = []
    imported_fares = 0
    for f in fares_data:
        pat_id = f.get('odpt:fromBusroutePattern') or f.get('odpt:toBusroutePattern') or ''
        from_p = f.get('odpt:fromBusstopPole')
        to_p = f.get('odpt:toBusstopPole')
        ticket_fare = f.get('odpt:ticketFare')
        if from_p in used_poles and to_p in used_poles and ticket_fare is not None:
            r_id = active_patterns.get(pat_id, {}).get('route_id')
            if not r_id:
                parts = pat_id.split('.')
                if len(parts) >= 3:
                    r_id = f'odpt.Busroute:Kanachu.{parts[2]}'
            if r_id in routes_inserted:
                key = (sid(r_id), sid(from_p), sid(to_p))
                if key not in seen_fares:
                    seen_fares.add(key)
                    fares_to_insert.append((sid(r_id), sid(from_p), sid(to_p), int(ticket_fare)))
                    imported_fares += 1

    supplemented_fares = 0
    for pat_id, meta in active_patterns.items():
        r_id = meta['route_id']
        pole_orders = [pid for pid in pattern_pole_orders.get(pat_id, []) if pid in used_poles]
        for i, p_a in enumerate(pole_orders):
            for j, p_b in enumerate(pole_orders):
                if i != j:
                    key = (sid(r_id), sid(p_a), sid(p_b))
                    if key not in seen_fares:
                        seen_fares.add(key)
                        stops_diff = abs(j - i)
                        price = 210 if stops_diff <= 6 else (250 if stops_diff <= 14 else 300)
                        fares_to_insert.append((sid(r_id), sid(p_a), sid(p_b), price))
                        supplemented_fares += 1

    db.executemany('INSERT INTO fares VALUES (?, ?, ?, ?)', fares_to_insert)

    # Indexes
    db.execute('CREATE INDEX stop_times_station ON stop_times(station_id, dep_sec)')
    db.execute('CREATE INDEX stop_times_trip ON stop_times(trip, seq)')
    db.execute('CREATE INDEX trips_route ON trips(route_id)')
    db.execute('CREATE INDEX fares_lookup ON fares(route_id, from_zone, to_zone)')

    note = (
        f'神奈川中央交通（神奈中バス）：{len(routes_inserted)}系統（{len(used_poles)}停留所、{trip_count}便）'
        f'の時刻表および運賃データを収録（町田・相模原・厚木・藤沢・茅ヶ崎・横浜エリア等）。祝日ダイヤ対応（{end.year}年末まで）。'
    )
    db.execute('INSERT INTO app_data VALUES (?, ?)', ('kanachu-bus.note', note))

    db.commit()
    assert db.execute('PRAGMA integrity_check').fetchone()[0] == 'ok'

    args.output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as td:
        tmp_db = Path(td) / 'kanachu-bus.db'
        target_conn = sqlite3.connect(tmp_db)
        db.backup(target_conn)
        target_conn.close()
        raw_db_bytes = tmp_db.read_bytes()

    compressed_bundle = gzip.compress(raw_db_bytes, mtime=0)
    bundle_path = args.output / 'kanachu-bus.bundle'
    bundle_path.write_bytes(compressed_bundle)

    db_sha256 = hashlib.sha256(raw_db_bytes).hexdigest()
    bundle_sha256 = hashlib.sha256(compressed_bundle).hexdigest()

    info = {
        'operator': '神奈川中央交通',
        'routes': len(routes_inserted),
        'stations': len(used_poles),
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
        'note': note,
    }

    info_path = args.output / 'kanachu-bus-info.json'
    info_path.write_text(json.dumps(info, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')

    print(json.dumps(info, ensure_ascii=False, indent=2))
    print(f'Successfully built {bundle_path} ({len(compressed_bundle)} bytes)')
    db.close()


def main():
    base = Path('inputs/kanachu')
    for src_name, dst_name in [
        ('odptBusstopPole (1).json', 'odptBusstopPole.json'),
        ('odptBusroutePattern (1).json', 'odptBusroutePattern.json'),
        ('odptBusTimetable (1).json', 'odptBusTimetable.json'),
    ]:
        src = base / src_name
        dst = base / dst_name
        if src.exists() and not dst.exists():
            shutil.move(str(src), str(dst))

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--poles', type=Path, default=Path('inputs/kanachu/odptBusstopPole.json'))
    parser.add_argument('--patterns', type=Path, default=Path('inputs/kanachu/odptBusroutePattern.json'))
    parser.add_argument('--timetables', type=Path, default=Path('inputs/kanachu/odptBusTimetable.json'))
    parser.add_argument('--fares', type=Path, default=Path('inputs/kanachu/odptBusroutePatternFare.json'))
    parser.add_argument('--output', type=Path, default=Path('app/src/main/assets/bootstrap'))
    args = parser.parse_args()
    build(args)


if __name__ == '__main__':
    main()
