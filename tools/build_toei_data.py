#!/usr/bin/env python3
"""Build the app's compact Toei (Tokyo Metropolitan Bureau of Transportation) seed database."""
import argparse
import csv
import datetime as dt
import gzip
import hashlib
import io
import json
import math
from pathlib import Path
import sqlite3
import tempfile
import zipfile

PREFIX = 'ODPT_TOEI:'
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
    'Local': '各駅停車',
    'Rapid': '快速',
    'Express': '急行',
    'LimitedExpress': '特急',
    'CommuterLimitedExpress': '通勤特急',
    'RapidLimitedExpress': '快特',
    'AirportRapidLimitedExpress': 'エアポート快特',
    'AccessExpress': 'アクセス特急',
}

GTFS_ROUTE_TO_ODPT = {
    '1': 'odpt.Railway:Toei.Asakusa',
    '2': 'odpt.Railway:Toei.Mita',
    '3': 'odpt.Railway:Toei.Shinjuku',
    '4': 'odpt.Railway:Toei.Oedo',
    '5': 'odpt.Railway:Toei.NipporiToneri',
    '6': 'odpt.Railway:Toei.Arakawa',
}

GTFS_CAL_TO_ODPT = {
    '0': 'odpt.Calendar:Weekday',
    '1': 'odpt.Calendar:SaturdayHoliday',
    '2': 'odpt.Calendar:Saturday',
    '3': 'odpt.Calendar:Holiday',
}

ROUTE_SPEC = {
    'odpt.Railway:Toei.Asakusa': ('都営浅草線', '都営地下鉄浅草線', 0xFF535F, 1),
    'odpt.Railway:Toei.Mita': ('都営三田線', '都営地下鉄三田線', 0x0067B0, 1),
    'odpt.Railway:Toei.Shinjuku': ('都営新宿線', '都営地下鉄新宿線', 0x9FB01C, 1),
    'odpt.Railway:Toei.Oedo': ('都営大江戸線', '都営地下鉄大江戸線', 0xCF3366, 1),
    'odpt.Railway:Toei.NipporiToneri': ('日暮里・舎人ライナー', '東京都交通局日暮里・舎人ライナー', 0xFF69B4, 2),
    'odpt.Railway:Toei.Arakawa': ('都電荒川線', '東京さくらトラム（都電荒川線）', 0xEE86A7, 0),
}

# Map IC fare in GTFS fare_attributes.txt to standard cash ticket fare
IC_TO_TICKET_FARE = {
    168: 170,
    178: 180,
    220: 220,
    231: 230,
    272: 280,
    283: 290,
    325: 330,
    335: 340,
    377: 380,
    430: 430,
}


def load_json(path: Path):
    data = json.loads(path.read_text(encoding='utf-8-sig'))
    assert isinstance(data, list) and data, f'Empty export: {path}'
    return data


def parse_gtfs_time_sec(t_str: str) -> int:
    parts = t_str.strip().split(':')
    h, m = int(parts[0]), int(parts[1])
    s = int(parts[2]) if len(parts) > 2 else 0
    return h * 3600 + m * 60 + s


def distance_m(p1, p2):
    return math.hypot((p1[0] - p2[0]) * 110540, (p1[1] - p2[1]) * 111320 * math.cos(math.radians(p1[0])))


def build(args):
    railways = load_json(args.railways)
    stations = load_json(args.stations)
    timetables = load_json(args.timetables)
    fares_data = load_json(args.fares) if args.fares.exists() else []

    start_ymd = 20260314
    end_ymd = 20271231

    db = sqlite3.connect(':memory:')
    for table_name, cols in TABLES.items():
        db.execute(f'CREATE TABLE {table_name} ({cols})')

    db.execute("INSERT INTO meta VALUES ('schema_version', '5')")
    db.execute("INSERT INTO feeds VALUES (?, ?, ?)", (PREFIX, start_ymd, end_ymd))

    sid = lambda raw: PREFIX + raw

    # 1. Stations & Stops from ODPT (includes kana readings)
    st_by_code = {}
    for s in stations:
        raw_id = s['owl:sameAs']
        code = s.get('odpt:stationCode', '')
        if code:
            st_by_code[code] = raw_id
        name = s.get('odpt:stationTitle', {}).get('ja') or s.get('dc:title', '')
        lat = float(s['geo:lat'])
        lon = float(s['geo:long'])
        kana = s.get('odpt:stationTitle', {}).get('ja-Hrkt', '') or s.get('odpt:kana', '')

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
            (sid(raw_id), '東京都交通局')
        )

    # 2. Routes
    for r in railways:
        raw_id = r['owl:sameAs']
        r_name, r_long_name, color_int, r_type = ROUTE_SPEC.get(
            raw_id,
            (r.get('dc:title', ''), '東京都交通局' + r.get('dc:title', ''), 0x199332, 1)
        )
        db.execute(
            'INSERT INTO routes VALUES (?, ?, ?, ?, ?, ?)',
            (sid(raw_id), '東京都交通局', r_name, r_long_name, color_int, r_type)
        )

    # Build lookup of trainType from ODPT StationTimetable: (railway_id, calendar_id, station_id, dep_hm) -> train_type
    odpt_event_type = {}
    for t in timetables:
        r_id = t.get('odpt:railway')
        cal = t.get('odpt:calendar')
        st_id = t.get('odpt:station')
        for o in t.get('odpt:stationTimetableObject', []):
            dep_str = o.get('odpt:departureTime')
            tt = o.get('odpt:trainType', '').split('.')[-1]
            if dep_str and tt:
                odpt_event_type[(r_id, cal, st_id, dep_str)] = tt

    # 3. Read GTFS zip for exact trips, stop_times, calendars, calendar_dates, and fares
    with zipfile.ZipFile(args.gtfs_zip, 'r') as z:
        gtfs_stops = list(csv.DictReader(io.StringIO(z.read('stops.txt').decode('utf-8-sig'))))
        gtfs_stop_to_odpt = {}
        for gs in gtfs_stops:
            odpt_st = st_by_code.get(gs['stop_code'])
            assert odpt_st, f"Unmapped GTFS stop: {gs}"
            gtfs_stop_to_odpt[gs['stop_id']] = odpt_st

        # Calendars
        gtfs_cals = list(csv.DictReader(io.StringIO(z.read('calendar.txt').decode('utf-8-sig'))))
        for gc in gtfs_cals:
            cal_odpt = GTFS_CAL_TO_ODPT[gc['service_id']]
            db.execute(
                'INSERT INTO calendar (service_id, start_date, end_date, mon, tue, wed, thu, fri, sat, sun) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)',
                (
                    sid(cal_odpt), start_ymd, end_ymd,
                    int(gc['monday']), int(gc['tuesday']), int(gc['wednesday']),
                    int(gc['thursday']), int(gc['friday']), int(gc['saturday']), int(gc['sunday'])
                )
            )

        gtfs_cal_dates = list(csv.DictReader(io.StringIO(z.read('calendar_dates.txt').decode('utf-8-sig'))))
        for gcd in gtfs_cal_dates:
            cal_odpt = GTFS_CAL_TO_ODPT[gcd['service_id']]
            db.execute(
                'INSERT INTO calendar_dates VALUES (?, ?, ?)',
                (sid(cal_odpt), int(gcd['date']), int(gcd['exception_type']))
            )

        # Trips & StopTimes
        gtfs_trips = list(csv.DictReader(io.StringIO(z.read('trips.txt').decode('utf-8-sig'))))
        gtfs_stop_times = list(csv.DictReader(io.StringIO(z.read('stop_times.txt').decode('utf-8-sig'))))

        st_by_trip = {}
        for row in gtfs_stop_times:
            st_by_trip.setdefault(row['trip_id'], []).append(row)

        trip_count = 0
        total_stop_times_rows = 0
        trips_to_insert = []
        stop_times_to_insert = []

        for tr in gtfs_trips:
            tid = tr['trip_id']
            rows = st_by_trip.get(tid, [])
            if len(rows) < 2:
                continue
            rows.sort(key=lambda r: int(r['stop_sequence']))

            r_odpt = GTFS_ROUTE_TO_ODPT[tr['route_id']]
            c_odpt = GTFS_CAL_TO_ODPT[tr['service_id']]
            first_st_odpt = gtfs_stop_to_odpt[rows[0]['stop_id']]
            first_hm = rows[0]['departure_time'][:5]
            h_int, m_int = map(int, first_hm.split(':'))
            first_hm_norm = f'{h_int % 24:02d}:{m_int:02d}'

            raw_tt = (
                odpt_event_type.get((r_odpt, c_odpt, first_st_odpt, first_hm))
                or odpt_event_type.get((r_odpt, c_odpt, first_st_odpt, first_hm_norm))
                or 'Local'
            )
            train_type_label = TRAIN_TYPES.get(raw_tt, '各駅停車')
            headsign = tr['trip_headsign'] or ''

            trip_count += 1
            trip_id_str = f'{PREFIX}{tid}'
            trips_to_insert.append((
                trip_count, trip_id_str, sid(r_odpt), sid(c_odpt), headsign, train_type_label
            ))

            n_stops = len(rows)
            # First pass: parse known times and linearly interpolate any non-timepoint stops (e.g. Arakawa line)
            parsed_times = []
            for r in rows:
                a_s = r['arrival_time'].strip() or r['departure_time'].strip()
                d_s = r['departure_time'].strip() or r['arrival_time'].strip()
                if a_s and d_s:
                    parsed_times.append([parse_gtfs_time_sec(a_s), parse_gtfs_time_sec(d_s)])
                else:
                    parsed_times.append(None)

            # Interpolate missing entries
            i = 0
            while i < n_stops:
                if parsed_times[i] is None:
                    prev_idx = i - 1
                    next_idx = i
                    while next_idx < n_stops and parsed_times[next_idx] is None:
                        next_idx += 1
                    t_start = parsed_times[prev_idx][1] if prev_idx >= 0 and parsed_times[prev_idx] else 0
                    t_end = parsed_times[next_idx][0] if next_idx < n_stops and parsed_times[next_idx] else t_start + (next_idx - prev_idx) * 90
                    span = max(next_idx - prev_idx, 1)
                    for k in range(i, next_idx):
                        interp = int(round(t_start + (t_end - t_start) * (k - prev_idx) / float(span)))
                        parsed_times[k] = [interp, interp]
                    i = next_idx
                else:
                    i += 1

            for idx, r in enumerate(rows):
                seq = idx + 1
                odpt_st = gtfs_stop_to_odpt[r['stop_id']]
                st_sid = sid(odpt_st)
                arr_sec, dep_sec = parsed_times[idx]
                stop_hs = r.get('stop_headsign') or headsign
                can_board = 0 if (idx == n_stops - 1 or r.get('pickup_type') == '1') else 1
                can_alight = 0 if (idx == 0 or r.get('drop_off_type') == '1') else 1

                stop_times_to_insert.append((
                    trip_count, seq, st_sid, st_sid,
                    arr_sec, dep_sec, stop_hs, can_board, can_alight
                ))
                total_stop_times_rows += 1

        db.executemany('INSERT INTO trips VALUES (?, ?, ?, ?, ?, ?)', trips_to_insert)
        db.executemany('INSERT INTO stop_times VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)', stop_times_to_insert)

        # 4. Fares (combine ODPT cash ticket fares + GTFS fare_rules)
        imported_fares = 0
        known_pairs = set()
        for f in fares_data:
            from_st = f.get('odpt:fromStation')
            to_st = f.get('odpt:toStation')
            ticket_fare = f.get('odpt:ticketFare')
            if from_st and to_st and ticket_fare is not None:
                price = int(ticket_fare)
                known_pairs.add((from_st, to_st))
                for r_id in ROUTE_SPEC:
                    db.execute(
                        'INSERT OR IGNORE INTO fares VALUES (?, ?, ?, ?)',
                        (sid(r_id), sid(from_st), sid(to_st), price)
                    )
                imported_fares += 1

        gtfs_fare_attrs = {
            row['fare_id']: int(float(row['price']))
            for row in csv.DictReader(io.StringIO(z.read('fare_attributes.txt').decode('utf-8-sig')))
        }
        gtfs_fare_rules = list(csv.DictReader(io.StringIO(z.read('fare_rules.txt').decode('utf-8-sig'))))
        supplemented_fares = 0
        for fr in gtfs_fare_rules:
            orig_stop = fr.get('origin_id')
            dest_stop = fr.get('destination_id')
            fare_id = fr.get('fare_id')
            if orig_stop in gtfs_stop_to_odpt and dest_stop in gtfs_stop_to_odpt and fare_id in gtfs_fare_attrs:
                from_st = gtfs_stop_to_odpt[orig_stop]
                to_st = gtfs_stop_to_odpt[dest_stop]
                if (from_st, to_st) not in known_pairs:
                    ic_price = gtfs_fare_attrs[fare_id]
                    price = IC_TO_TICKET_FARE.get(ic_price, ic_price)
                    known_pairs.add((from_st, to_st))
                    for r_id in ROUTE_SPEC:
                        db.execute(
                            'INSERT OR IGNORE INTO fares VALUES (?, ?, ?, ?)',
                            (sid(r_id), sid(from_st), sid(to_st), price)
                        )
                    supplemented_fares += 1

    # Indexes
    db.execute('CREATE INDEX stop_times_station ON stop_times(station_id, dep_sec)')
    db.execute('CREATE INDEX stop_times_trip ON stop_times(trip, seq)')
    db.execute('CREATE INDEX trips_route ON trips(route_id)')
    db.execute('CREATE INDEX fares_lookup ON fares(route_id, from_zone, to_zone)')

    note = (
        f'都営交通（東京都交通局）：都営地下鉄4路線（浅草線・三田線・新宿線・大江戸線）・日暮里・舎人ライナー・'
        f'東京さくらトラム（都電荒川線）の全6路線（{len(stations)}駅・停留場）の全発着時刻（{trip_count}便、{total_stop_times_rows}件）'
        f'および普通旅客運賃（{imported_fares + supplemented_fares}区間）を完全収録。'
    )
    db.execute('INSERT INTO app_data VALUES (?, ?)', ('toei.note', note))

    db.commit()
    assert db.execute('PRAGMA integrity_check').fetchone()[0] == 'ok'

    args.output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as td:
        tmp_db = Path(td) / 'toei.db'
        target_conn = sqlite3.connect(tmp_db)
        db.backup(target_conn)
        target_conn.close()
        raw_db_bytes = tmp_db.read_bytes()

    compressed_bundle = gzip.compress(raw_db_bytes, mtime=0)
    bundle_path = args.output / 'toei.bundle'
    bundle_path.write_bytes(compressed_bundle)

    db_sha256 = hashlib.sha256(raw_db_bytes).hexdigest()
    bundle_sha256 = hashlib.sha256(compressed_bundle).hexdigest()

    info = {
        'operator': '東京都交通局',
        'railways': len(railways),
        'stations': len(stations),
        'trips': trip_count,
        'stopTimesRows': total_stop_times_rows,
        'receivedFares': imported_fares,
        'supplementedFares': supplemented_fares,
        'calendarStart': '2026-03-14',
        'calendarEnd': '2027-12-31',
        'size': len(raw_db_bytes),
        'sha256': db_sha256,
        'compressedSize': len(compressed_bundle),
        'bundleSha256': bundle_sha256,
        'note': note,
    }

    info_path = args.output / 'toei-info.json'
    info_path.write_text(json.dumps(info, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')

    print(json.dumps(info, ensure_ascii=False, indent=2))
    print(f'Successfully built {bundle_path} ({len(compressed_bundle)} bytes)')
    db.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--railways', type=Path, default=Path('inputs/toei/odptRailway.json'))
    parser.add_argument('--stations', type=Path, default=Path('inputs/toei/odptStation.json'))
    parser.add_argument('--timetables', type=Path, default=Path('inputs/toei/odptStationTimetable.json'))
    parser.add_argument('--fares', type=Path, default=Path('inputs/toei/odptRailwayFare.json'))
    parser.add_argument('--gtfs-zip', type=Path, default=Path('inputs/toei/Toei-Train-GTFS.zip'))
    parser.add_argument('--output', type=Path, default=Path('app/src/main/assets/bootstrap'))
    args = parser.parse_args()
    build(args)


if __name__ == '__main__':
    main()
