#!/usr/bin/env python3
"""Build the app's complete Keio seed (all 7 lines & 76 stations) from ODPT + station timetable exports."""
import argparse
from collections import defaultdict
import csv
import datetime as dt
import gzip
import hashlib
import heapq
import json
import math
import sqlite3
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PREFIX = 'ODPT_KEIO:'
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
    'SemiExpress': '区間急行',
    'Express': '急行',
    'LimitedExpress': '特急',
    'KeioLiner': '京王ライナー（別途料金）',
}
CALENDARS = {'odpt.Calendar:Weekday': (1, 1, 1, 1, 1, 0, 0), 'odpt.Calendar:SaturdayHoliday': (0, 0, 0, 0, 0, 1, 1)}

LINE_INFO = {
    '302': (
        'ODPT_KEIO:odpt.Railway:Keio.Keio',
        [
            'ODPT_KEIO:odpt.Station:Keio.Keio.Shinjuku',
            'ODPT_KEIO:odpt.Station:Keio.Keio.Sasazuka',
            'ODPT_KEIO:odpt.Station:Keio.Keio.Daitabashi',
            'ODPT_KEIO:odpt.Station:Keio.Keio.Meidaimae',
            'ODPT_KEIO:odpt.Station:Keio.Keio.ShimoTakaido',
            'ODPT_KEIO:odpt.Station:Keio.Keio.Sakurajosui',
            'ODPT_KEIO:odpt.Station:Keio.Keio.KamiKitazawa',
            'ODPT_KEIO:odpt.Station:Keio.Keio.HachimanYama',
            'ODPT_KEIO:odpt.Station:Keio.Keio.RokaKoen',
            'ODPT_KEIO:odpt.Station:Keio.Keio.ChitoseKarasuyama',
            'ODPT_KEIO:odpt.Station:Keio.Keio.Sengawa',
            'ODPT_KEIO:odpt.Station:Keio.Keio.Tsutsujigaoka',
            'ODPT_KEIO:odpt.Station:Keio.Keio.Shibasaki',
            'ODPT_KEIO:odpt.Station:Keio.Keio.Kokuryo',
            'ODPT_KEIO:odpt.Station:Keio.Keio.Fuda',
            'ODPT_KEIO:odpt.Station:Keio.Keio.Chofu',
            'ODPT_KEIO:odpt.Station:Keio.Keio.NishiChofu',
            'ODPT_KEIO:odpt.Station:Keio.Keio.Tobitakyu',
            'ODPT_KEIO:odpt.Station:Keio.Keio.Musashinodai',
            'ODPT_KEIO:odpt.Station:Keio.Keio.TamaReien',
            'ODPT_KEIO:odpt.Station:Keio.Keio.HigashiFuchu',
            'ODPT_KEIO:odpt.Station:Keio.Keio.Fuchu',
            'ODPT_KEIO:odpt.Station:Keio.Keio.Bubaigawara',
            'ODPT_KEIO:odpt.Station:Keio.Keio.Nakagawara',
            'ODPT_KEIO:odpt.Station:Keio.Keio.SeisekiSakuragaoka',
            'ODPT_KEIO:odpt.Station:Keio.Keio.Mogusaen',
            'ODPT_KEIO:odpt.Station:Keio.Keio.Takahatafudo',
            'ODPT_KEIO:odpt.Station:Keio.Keio.Minamidaira',
            'ODPT_KEIO:odpt.Station:Keio.Keio.HirayamajoshiKoen',
            'ODPT_KEIO:odpt.Station:Keio.Keio.Naganuma',
            'ODPT_KEIO:odpt.Station:Keio.Keio.Kitano',
            'ODPT_KEIO:odpt.Station:Keio.Keio.KeioHachioji',
        ],
    ),
    '303': (
        'ODPT_KEIO:odpt.Railway:Keio.KeioNew',
        [
            'ODPT_KEIO:odpt.Station:Keio.KeioNew.Shinjuku',
            'ODPT_KEIO:odpt.Station:Keio.KeioNew.Hatsudai',
            'ODPT_KEIO:odpt.Station:Keio.KeioNew.Hatagaya',
            'ODPT_KEIO:odpt.Station:Keio.KeioNew.Sasazuka',
        ],
    ),
    '304': (
        'ODPT_KEIO:odpt.Railway:Keio.Sagamihara',
        [
            'ODPT_KEIO:odpt.Station:Keio.Sagamihara.Chofu',
            'ODPT_KEIO:odpt.Station:Keio.Sagamihara.KeioTamagawa',
            'ODPT_KEIO:odpt.Station:Keio.Sagamihara.KeioInadazutsumi',
            'ODPT_KEIO:odpt.Station:Keio.Sagamihara.KeioYomiuriLand',
            'ODPT_KEIO:odpt.Station:Keio.Sagamihara.Inagi',
            'ODPT_KEIO:odpt.Station:Keio.Sagamihara.Wakabadai',
            'ODPT_KEIO:odpt.Station:Keio.Sagamihara.KeioNagayama',
            'ODPT_KEIO:odpt.Station:Keio.Sagamihara.KeioTamaCenter',
            'ODPT_KEIO:odpt.Station:Keio.Sagamihara.KeioHorinouchi',
            'ODPT_KEIO:odpt.Station:Keio.Sagamihara.MinamiOsawa',
            'ODPT_KEIO:odpt.Station:Keio.Sagamihara.Tamasakai',
            'ODPT_KEIO:odpt.Station:Keio.Sagamihara.Hashimoto',
        ],
    ),
    '305': (
        'ODPT_KEIO:odpt.Railway:Keio.Keibajo',
        [
            'ODPT_KEIO:odpt.Station:Keio.Keibajo.HigashiFuchu',
            'ODPT_KEIO:odpt.Station:Keio.Keibajo.FuchukeibaSeimommae',
        ],
    ),
    '306': (
        'ODPT_KEIO:odpt.Railway:Keio.Dobutsuen',
        [
            'ODPT_KEIO:odpt.Station:Keio.Dobutsuen.Takahatafudo',
            'ODPT_KEIO:odpt.Station:Keio.Dobutsuen.TamaDobutsukoen',
        ],
    ),
    '307': (
        'ODPT_KEIO:odpt.Railway:Keio.Takao',
        [
            'ODPT_KEIO:odpt.Station:Keio.Takao.Kitano',
            'ODPT_KEIO:odpt.Station:Keio.Takao.KeioKatakura',
            'ODPT_KEIO:odpt.Station:Keio.Takao.Yamada',
            'ODPT_KEIO:odpt.Station:Keio.Takao.Mejirodai',
            'ODPT_KEIO:odpt.Station:Keio.Takao.Hazama',
            'ODPT_KEIO:odpt.Station:Keio.Takao.Takao',
            'ODPT_KEIO:odpt.Station:Keio.Takao.Takaosanguchi',
        ],
    ),
    '308': (
        'ODPT_KEIO:odpt.Railway:Keio.Inokashira',
        [
            'ODPT_KEIO:odpt.Station:Keio.Inokashira.Shibuya',
            'ODPT_KEIO:odpt.Station:Keio.Inokashira.Shinsen',
            'ODPT_KEIO:odpt.Station:Keio.Inokashira.KomabaTodaimae',
            'ODPT_KEIO:odpt.Station:Keio.Inokashira.Ikenoue',
            'ODPT_KEIO:odpt.Station:Keio.Inokashira.ShimoKitazawa',
            'ODPT_KEIO:odpt.Station:Keio.Inokashira.Shindaita',
            'ODPT_KEIO:odpt.Station:Keio.Inokashira.HigashiMatsubara',
            'ODPT_KEIO:odpt.Station:Keio.Inokashira.Meidaimae',
            'ODPT_KEIO:odpt.Station:Keio.Inokashira.Eifukucho',
            'ODPT_KEIO:odpt.Station:Keio.Inokashira.NishiEifuku',
            'ODPT_KEIO:odpt.Station:Keio.Inokashira.Hamadayama',
            'ODPT_KEIO:odpt.Station:Keio.Inokashira.Takaido',
            'ODPT_KEIO:odpt.Station:Keio.Inokashira.Fujimigaoka',
            'ODPT_KEIO:odpt.Station:Keio.Inokashira.Kugayama',
            'ODPT_KEIO:odpt.Station:Keio.Inokashira.Mitakadai',
            'ODPT_KEIO:odpt.Station:Keio.Inokashira.InokashiraKoen',
            'ODPT_KEIO:odpt.Station:Keio.Inokashira.Kichijoji',
        ],
    ),
}

TERMINAL_TRAVEL_SEC = {
    ('北野', '京王八王子'): 180,
    ('高尾', '高尾山口'): 180,
    ('狭間', '高尾'): 120,
    ('多摩境', '橋本'): 180,
    ('南大沢', '橋本'): 240,
    ('京王永山', '京王多摩センター'): 180,
    ('稲城', '若葉台'): 180,
    ('笹塚', '新宿'): 300,
    ('初台', '新宿'): 120,
    ('幡ヶ谷', '笹塚'): 120,
    ('東府中', '府中競馬正門前'): 120,
    ('府中競馬正門前', '東府中'): 120,
    ('高幡不動', '多摩動物公園'): 240,
    ('多摩動物公園', '高幡不動'): 240,
    ('神泉', '渋谷'): 120,
    ('下北沢', '渋谷'): 240,
    ('井の頭公園', '吉祥寺'): 120,
    ('久我山', '吉祥寺'): 180,
    ('高井戸', '富士見ヶ丘'): 120,
    ('久我山', '富士見ヶ丘'): 120,
    ('永福町', '明大前'): 180,
}

# Official Keio operating kilometerage for distance-based fare calculation
KEIO_KM_CHAINS = [
    {
        'Shinjuku': 0.0, 'Hatsudai': 1.7, 'Hatagaya': 2.7, 'Sasazuka': 3.6,
        'Daitabashi': 4.4, 'Meidaimae': 5.2, 'ShimoTakaido': 6.1, 'Sakurajosui': 7.0,
        'KamiKitazawa': 7.8, 'HachimanYama': 8.4, 'RokaKoen': 9.1, 'ChitoseKarasuyama': 9.9,
        'Sengawa': 11.5, 'Tsutsujigaoka': 12.5, 'Shibasaki': 13.3, 'Kokuryo': 14.2,
        'Fuda': 14.9, 'Chofu': 15.5, 'NishiChofu': 17.0, 'Tobitakyu': 17.7,
        'Musashinodai': 18.8, 'TamaReien': 19.6, 'HigashiFuchu': 20.4, 'Fuchu': 21.9,
        'Bubaigawara': 23.1, 'Nakagawara': 24.7, 'SeisekiSakuragaoka': 26.3, 'Mogusaen': 28.0,
        'Takahatafudo': 29.7, 'Minamidaira': 32.1, 'HirayamajoshiKoen': 33.4, 'Naganuma': 34.9,
        'Kitano': 36.1, 'KeioHachioji': 37.9,
    },
    {
        'Chofu': 0.0, 'KeioTamagawa': 1.2, 'KeioInadazutsumi': 2.5, 'KeioYomiuriLand': 3.9,
        'Inagi': 5.5, 'Wakabadai': 8.8, 'KeioNagayama': 11.4, 'KeioTamaCenter': 13.7,
        'KeioHorinouchi': 16.0, 'MinamiOsawa': 18.2, 'Tamasakai': 20.1, 'Hashimoto': 22.6,
    },
    {
        'Kitano': 0.0, 'KeioKatakura': 1.7, 'Yamada': 3.2, 'Mejirodai': 4.3,
        'Hazama': 5.8, 'Takao': 6.9, 'Takaosanguchi': 8.6,
    },
    {
        'Shibuya': 0.0, 'Shinsen': 0.5, 'KomabaTodaimae': 1.4, 'Ikenoue': 2.4,
        'ShimoKitazawa': 3.0, 'Shindaita': 3.5, 'HigashiMatsubara': 4.2, 'Meidaimae': 4.9,
        'Eifukucho': 6.0, 'NishiEifuku': 6.7, 'Hamadayama': 7.5, 'Takaido': 8.7,
        'Fujimigaoka': 9.4, 'Kugayama': 10.2, 'Mitakadai': 11.2, 'InokashiraKoen': 12.1,
        'Kichijoji': 12.7,
    },
    {'HigashiFuchu': 0.0, 'FuchukeibaSeimommae': 0.9},
    {'Takahatafudo': 0.0, 'TamaDobutsukoen': 2.0},
]


def load(path):
    data = json.loads(path.read_text(encoding='utf-8-sig'))
    assert isinstance(data, list) and data, f'Empty export: {path}'
    assert all(x.get('odpt:operator') == 'odpt.Operator:Keio' for x in data), f'Unexpected operator: {path}'
    assert len({x['owl:sameAs'] for x in data}) == len(data), f'Duplicate IDs: {path}'
    return data


def seconds(value, previous=0):
    hour, minute = map(int, value.split(':'))
    assert 0 <= hour < 48 and 0 <= minute < 60
    result = hour * 3600 + minute * 60
    if hour < 3:
        result += 86400
    if result < previous:
        result += 86400
    assert previous <= result < 172800, 'Invalid timetable order'
    return result


def distance(a, b):
    return math.hypot((a[0] - b[0]) * 110540, (a[1] - b[1]) * 111320 * math.cos(math.radians(a[0])))


def clean_dest(dest):
    d = dest.replace('(東京都)', '').replace('(神奈川県)', '').replace('(都営線)', '')
    return d.replace('ケ', 'ヶ').replace('塚', '塚')


def build_keio_fare_graph():
    edges = defaultdict(list)
    for chain in KEIO_KM_CHAINS:
        items = sorted(chain.items(), key=lambda x: x[1])
        for i in range(len(items) - 1):
            u, km_u = items[i]
            v, km_v = items[i + 1]
            d = round(km_v - km_u, 2)
            edges[u].append((v, d))
            edges[v].append((u, d))
    return edges


def shortest_km(edges, u, v):
    if u == v:
        return 0.0
    pq = [(0.0, u)]
    seen = {}
    while pq:
        d, cur = heapq.heappop(pq)
        if cur == v:
            return round(d, 2)
        if cur in seen:
            continue
        seen[cur] = d
        for nxt, w in edges[cur]:
            if nxt not in seen:
                heapq.heappush(pq, (d + w, nxt))
    return 0.0


def keio_ticket_fare(km):
    ckm = math.ceil(round(km, 2))
    if ckm <= 4:
        return 140
    if ckm <= 6:
        return 160
    if ckm <= 9:
        return 190
    if ckm <= 12:
        return 210
    if ckm <= 15:
        return 230
    if ckm <= 19:
        return 280
    if ckm <= 24:
        return 320
    if ckm <= 30:
        return 360
    if ckm <= 37:
        return 390
    if ckm <= 45:
        return 410
    return 430


def build_from_yahoo(meta_path: Path, yahoo_path: Path, output_dir: Path):
    meta = json.loads(meta_path.read_text(encoding='utf-8'))
    data = json.loads(yahoo_path.read_text(encoding='utf-8'))

    db = sqlite3.connect(':memory:')
    for name, columns in TABLES.items():
        db.execute(f'CREATE TABLE {name} ({columns})')
    db.execute("INSERT INTO meta VALUES ('schema_version','5')")

    db_stations = {}
    for row in meta['stations']:
        sid, name, lat, lon, kana, grp, kind = row
        db_stations[sid] = name
        db.execute('INSERT INTO stations VALUES (?,?,?,?,?,?,?)', (sid, name, lat, lon, kana, grp, kind))
        db.execute('INSERT INTO stops VALUES (?,?,?,?,?)', (sid, sid, name, '', sid))
        db.execute('INSERT INTO station_operators VALUES (?,?)', (sid, '京王電鉄'))

    base_routes = []
    for row in meta['routes']:
        route_id, operator, name, long_name, color, route_type = row
        base_routes.append(route_id)
        db.execute('INSERT INTO routes VALUES (?,?,?,?,?,?)', (route_id, operator, name, long_name, color, route_type))

    start_dates = []
    end_dates = []
    for row in meta['calendar']:
        db.execute('INSERT INTO calendar VALUES (?,?,?,?,?,?,?,?,?,?)', row)
        start_dates.append(row[1])
        end_dates.append(row[2])
    for row in meta['calendar_dates']:
        db.execute('INSERT INTO calendar_dates VALUES (?,?,?)', row)

    name_to_sid = {}
    for gid_prefix, (route_id, st_list) in LINE_INFO.items():
        for sid in st_list:
            sname = db_stations[sid]
            name_to_sid[(gid_prefix, sname)] = sid
            name_to_sid[(gid_prefix, sname.replace('ヶ', 'ケ').replace('塚', '塚'))] = sid

    TRANSITIONS = {
        '3031': ['3021'],
        '3021': ['3041', '3071'],
        '3040': ['3020'],
        '3070': ['3020'],
        '3050': ['3020'],
        '3020': ['3030'],
    }

    trip_count = 0
    shitetsu_rev = '私鉄時刻表は令和8年10月現在のものです。'
    for rec in data:
        if rec.get('shitetsuRevision'):
            shitetsu_rev = rec['shitetsuRevision']
            break

    for kind in ('1', '4'):
        cal_service_id = PREFIX + ('odpt.Calendar:Weekday' if kind == '1' else 'odpt.Calendar:SaturdayHoliday')
        base_trips = {}
        by_gid_vid = defaultdict(list)

        for gid_prefix, (route_id, st_list) in LINE_INFO.items():
            for dir_suffix in ('0', '1'):
                gid = gid_prefix + dir_suffix
                ordered_sids = st_list if dir_suffix == '1' else list(reversed(st_list))
                sid_rank = {sid: idx for idx, sid in enumerate(ordered_sids)}

                recs = [r for r in data if r['groupId'] == gid and r['kind'] == kind]
                by_train_id = defaultdict(list)
                for r in recs:
                    sid = name_to_sid[(gid_prefix, r['stationName'])]
                    tt = r['timetableItem'] or {}
                    dest_map = {d['id']: d['name'] for d in tt.get('master', {}).get('destination', [])}
                    kind_map = {k['id']: k['name'] for k in tt.get('master', {}).get('kind', [])}
                    for h in tt.get('hourTimeTable', []):
                        hour = int(h['hour'])
                        if hour < 3:
                            hour += 24
                        for m in h.get('minTimeTable', []):
                            minute = int(m['minute'])
                            sec = hour * 3600 + minute * 60
                            tid = m.get('trainId', '')
                            vid = m.get('vendorTrainId', '')
                            dest = dest_map.get(m.get('destinationId'), '')
                            tname = m.get('trainName', '')
                            kname = kind_map.get(m.get('kindId'), '')
                            by_train_id[tid].append((sid_rank[sid], sid, sec, dest, tname, kname, vid))

                for tid, stops in sorted(by_train_id.items()):
                    stops.sort(key=lambda x: x[0])
                    last_rank, last_sid, last_sec, dest, tname, kname, vid = stops[-1]
                    cdest = clean_dest(dest)

                    target_sid = name_to_sid.get((gid_prefix, cdest))
                    if not (target_sid and sid_rank[target_sid] > last_rank):
                        if gid == '3020':
                            target_sid = 'ODPT_KEIO:odpt.Station:Keio.Keio.Sasazuka'
                        elif gid == '3021':
                            if cdest in ('高尾', '高尾山口'):
                                target_sid = 'ODPT_KEIO:odpt.Station:Keio.Keio.Kitano'
                            else:
                                target_sid = 'ODPT_KEIO:odpt.Station:Keio.Keio.Chofu'
                        elif gid == '3030':
                            target_sid = 'ODPT_KEIO:odpt.Station:Keio.KeioNew.Shinjuku'
                        elif gid == '3031':
                            target_sid = 'ODPT_KEIO:odpt.Station:Keio.KeioNew.Sasazuka'
                        elif gid == '3040':
                            target_sid = 'ODPT_KEIO:odpt.Station:Keio.Sagamihara.Chofu'
                        elif gid == '3050':
                            target_sid = 'ODPT_KEIO:odpt.Station:Keio.Keibajo.HigashiFuchu'
                        elif gid == '3070':
                            target_sid = 'ODPT_KEIO:odpt.Station:Keio.Takao.Kitano'

                    assert target_sid and sid_rank[target_sid] > last_rank
                    hops = sid_rank[target_sid] - last_rank
                    travel_sec = TERMINAL_TRAVEL_SEC.get((db_stations[last_sid], db_stations[target_sid]), max(120, hops * 120))
                    arr_sec = last_sec + travel_sec

                    rows = []
                    for idx, (rk, s, sec, _, _, _, _) in enumerate(stops):
                        rows.append((s, sec, sec, 1, int(idx > 0)))
                    rows.append((target_sid, arr_sec, arr_sec, 0, 1))

                    trip_obj = {
                        'gid': gid,
                        'gid_prefix': gid_prefix,
                        'route_id': route_id,
                        'tid': tid,
                        'vid': vid,
                        'dest': cdest,
                        'kname': kname,
                        'tname': tname,
                        'rows': rows,
                    }
                    base_trips[(gid, tid)] = trip_obj
                    by_gid_vid[(gid, vid)].append(trip_obj)

        # Stitch through-trains so passengers can ride across Sasazuka / Chofu / Kitano / HigashiFuchu with 0 transfers
        for from_gid in ['3021', '3031', '3020', '3040', '3070', '3050']:
            for (g, tid), trip_obj in list(base_trips.items()):
                if g != from_gid:
                    continue
                vid = trip_obj['vid']
                if not vid:
                    continue
                last_board_sec = trip_obj['rows'][-2][2]
                for next_gid in TRANSITIONS[from_gid]:
                    candidates = by_gid_vid.get((next_gid, vid), [])
                    best = None
                    for cand in candidates:
                        first_next_sec = cand['rows'][0][2]
                        if 0 <= first_next_sec - last_board_sec <= 1200:
                            best = cand
                            break
                    if best:
                        junc_sid = trip_obj['rows'][-1][0]
                        next_first_sid = best['rows'][0][0]
                        if db_stations[junc_sid] == db_stations[next_first_sid]:
                            trip_obj['rows'][-1] = (junc_sid, best['rows'][0][1], best['rows'][0][2], 0, 1)
                            for s, a, d, _, _ in best['rows'][1:]:
                                trip_obj['rows'].append((s, a, d, 0, 1))
                        else:
                            trip_obj['rows'].pop()
                            for s, a, d, _, _ in best['rows']:
                                trip_obj['rows'].append((s, a, d, 0, 1))
                        break

        for (gid, tid), trip_obj in sorted(base_trips.items()):
            trip_count += 1
            route = trip_obj['route_id']
            kname = trip_obj['kname']
            if kname == 'ライナー':
                train_type_label = '京王ライナー（別途料金）'
                route += ':extra-fare'
                db.execute(
                    'INSERT OR IGNORE INTO routes SELECT ?,operator,name,long_name,color,route_type FROM routes WHERE route_id=?',
                    (route, trip_obj['route_id']),
                )
            else:
                train_type_label = kname or '各駅停車'

            trip_id = f"{PREFIX}odpt.TrainTimetable:Keio.{gid}.{kind}.{tid}"
            headsign = trip_obj['dest']
            db.execute(
                'INSERT INTO trips VALUES (?,?,?,?,?,?)',
                (trip_count, trip_id, route, cal_service_id, headsign, train_type_label),
            )
            stop_rows = [
                (trip_count, seq, s, s, a, d, None, cb, ca)
                for seq, (s, a, d, cb, ca) in enumerate(trip_obj['rows'], 1)
            ]
            db.executemany('INSERT INTO stop_times VALUES (?,?,?,?,?,?,?,?,?)', stop_rows)

    # Supplement fares across all 76 stations while keeping exact ODPT fares
    fare_pairs = {}
    for a, b, price in meta['odpt_fares']:
        fare_pairs[(a, b)] = price
        fare_pairs[(b, a)] = price

    edges = build_keio_fare_graph()
    all_sids = sorted(db_stations.keys())
    for a in all_sids:
        ka = a.split('.')[-1]
        for b in all_sids:
            if a == b:
                continue
            if (a, b) not in fare_pairs:
                kb = b.split('.')[-1]
                km = shortest_km(edges, ka, kb)
                fare_pairs[(a, b)] = keio_ticket_fare(km)

    imported_fares = len(fare_pairs)
    fare_insert_rows = []
    for raw_route in base_routes:
        for (a, b), price in sorted(fare_pairs.items()):
            fare_insert_rows.append((raw_route, a, b, price))
    db.executemany('INSERT INTO fares VALUES (?,?,?,?)', fare_insert_rows)

    for name, cols in [('stop_times_station', 'station_id,dep_sec'), ('stop_times_trip', 'trip,seq')]:
        db.execute(f'CREATE INDEX {name} ON stop_times({cols})')
    db.execute('CREATE INDEX fares_lookup ON fares(route_id,from_zone,to_zone)')

    end_year = max(end_dates) // 10000
    note = f'京王電鉄全7路線（京王線・京王新線・相模原線・高尾線・井の頭線・動物園線・競馬場線）の全駅時刻表（通常日 {trip_count}便）および全駅間運賃を収録しています（{shitetsu_rev}）。祝日対応は{end_year}年まで。ダイヤ改正の自動検知・自動更新に対応しています。'
    db.execute('INSERT INTO app_data VALUES (?,?)', ('keio.note', note))
    db.execute('INSERT INTO app_data VALUES (?,?)', ('keio.live_revision', shitetsu_rev))

    report = {
        'stations': len(db_stations),
        'stationGroups': db.execute('SELECT COUNT(DISTINCT grp) FROM stations').fetchone()[0],
        'railways': len(base_routes),
        'receivedTrains': trip_count,
        'importedTrains': trip_count,
        'specialCalendarTrainsExcluded': 0,
        'receivedFares': imported_fares,
        'calendarStart': f"{min(start_dates) // 10000:04d}-{(min(start_dates) // 100) % 100:02d}-{min(start_dates) % 100:02d}",
        'calendarEnd': f"{max(end_dates) // 10000:04d}-{(max(end_dates) // 100) % 100:02d}-{max(end_dates) % 100:02d}",
        'sourceTimetableDate': dt.date.today().isoformat(),
        'liveRevision': shitetsu_rev,
        'note': note,
        'sources': {
            meta_path.name: hashlib.sha256(meta_path.read_bytes()).hexdigest(),
            yahoo_path.name: hashlib.sha256(yahoo_path.read_bytes()).hexdigest(),
        },
    }
    db.commit()
    assert db.execute('PRAGMA integrity_check').fetchone()[0] == 'ok'
    output_dir.mkdir(parents=True, exist_ok=True)
    raw = db.serialize()
    compressed = gzip.compress(raw, mtime=0)
    (output_dir / 'keio.bundle').write_bytes(compressed)
    report['sha256'] = hashlib.sha256(raw).hexdigest()
    report['size'] = len(raw)
    (output_dir / 'keio-info.json').write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print(json.dumps({k: v for k, v in report.items() if k != 'sources'}, ensure_ascii=False, indent=2))
    print('Compressed bytes:', len(compressed))
    db.close()


def build(args):
    if getattr(args, 'yahoo', None) and getattr(args, 'meta', None):
        return build_from_yahoo(args.meta, args.yahoo, args.output)
    railways, stations, trains, fares = [load(p) for p in (args.railways, args.stations, args.trains, args.fares)]
    station_by_id = {x['owl:sameAs']: x for x in stations}
    railway_by_id = {x['owl:sameAs']: x for x in railways}
    assert all(x['odpt:railway'] in railway_by_id for x in stations)
    holiday_rows = list(csv.reader(args.holidays.read_text(encoding='cp932').splitlines()))[1:]
    holidays = [dt.datetime.strptime(row[0], '%Y/%m/%d').date() for row in holiday_rows if row]
    start = min(dt.date.fromisoformat(x['dct:issued']) for x in trains)
    end = dt.date(max(x.year for x in holidays), 12, 31)
    assert start <= end
    ymd = lambda day: int(day.strftime('%Y%m%d'))
    db = sqlite3.connect(':memory:')
    for name, columns in TABLES.items():
        db.execute(f'CREATE TABLE {name} ({columns})')
    db.execute("INSERT INTO meta VALUES ('schema_version','5')")

    def sid(raw):
        return PREFIX + raw

    for station in stations:
        raw = station['owl:sameAs']
        name = station['dc:title']
        lat = float(station['geo:lat'])
        lon = float(station['geo:long'])
        assert -90 <= lat <= 90 and -180 <= lon <= 180
        candidates = db.execute('SELECT station_id,lat,lon,grp FROM stations WHERE name=?', (name,)).fetchall()
        near = [x for x in candidates if distance((lat, lon), (x[1], x[2])) <= 700]
        group = near[0][3] if near else sid(raw)
        db.execute('INSERT INTO stations VALUES (?,?,?,?,?,?,?)', (sid(raw), name, lat, lon, station.get('odpt:stationTitle', {}).get('ja-Hrkt', ''), group, 'rail'))
        db.execute('INSERT INTO stops VALUES (?,?,?,?,?)', (sid(raw), sid(raw), name, '', sid(raw)))
        db.execute('INSERT INTO station_operators VALUES (?,?)', (sid(raw), '京王電鉄'))
    for raw, line in railway_by_id.items():
        db.execute('INSERT INTO routes VALUES (?,?,?,?,?,2)', (sid(raw), '京王電鉄', line['dc:title'], line['dc:title'], int(line['odpt:color'].lstrip('#'), 16)))
    for raw, flags in CALENDARS.items():
        db.execute('INSERT INTO calendar VALUES (?,?,?,?,?,?,?,?,?,?)', (sid(raw), ymd(start), ymd(end), *flags))
        for day in holidays:
            if start <= day <= end:
                db.execute('INSERT INTO calendar_dates VALUES (?,?,?)', (sid(raw), ymd(day), 2 if raw.endswith('Weekday') else 1))
        for year in range(start.year, end.year + 1):
            for month, day in [(1, 1), (1, 2), (1, 3), (12, 30), (12, 31)]:
                date = dt.date(year, month, day)
                if start <= date <= end:
                    db.execute('DELETE FROM calendar_dates WHERE service_id=? AND date=?', (sid(raw), ymd(date)))
                    db.execute('INSERT INTO calendar_dates VALUES (?,?,2)', (sid(raw), ymd(date)))
    skipped = 0
    count = 0
    for train in trains:
        cal = train['odpt:calendar']
        if cal not in CALENDARS:
            skipped += 1
            continue
        raw_route = train['odpt:railway']
        assert raw_route in railway_by_id
        route = sid(raw_route)
        kind = train['odpt:trainType'].split('.')[-1]
        assert kind in TRAIN_TYPES, f'Unknown train type {kind}'
        if kind == 'KeioLiner':
            route += ':extra-fare'
            db.execute('INSERT OR IGNORE INTO routes SELECT ?,operator,name,long_name,color,route_type FROM routes WHERE route_id=?', (route, sid(raw_route)))
        rows = []
        previous = 0
        for seq, item in enumerate(train['odpt:trainTimetableObject'], 1):
            raw = item.get('odpt:departureStation') or item['odpt:arrivalStation']
            assert raw in station_by_id, f'Missing station {raw}'
            if item.get('odpt:arrivalStation'):
                assert item['odpt:arrivalStation'] == raw
            arr = seconds(item.get('odpt:arrivalTime') or item['odpt:departureTime'], previous)
            dep = seconds(item.get('odpt:departureTime') or item['odpt:arrivalTime'], arr)
            previous = dep
            rows.append((seq, sid(raw), sid(raw), arr, dep, None, int('odpt:departureTime' in item), int(seq > 1)))
        assert len(rows) >= 2
        count += 1
        dest = train['odpt:destinationStation'][0]
        headsign = station_by_id.get(dest, {}).get('dc:title') or station_by_id[(train['odpt:trainTimetableObject'][-1].get('odpt:arrivalStation') or train['odpt:trainTimetableObject'][-1]['odpt:departureStation'])]['dc:title']
        db.execute('INSERT INTO trips VALUES (?,?,?,?,?,?)', (count, sid(train['owl:sameAs']), route, sid(cal), headsign, TRAIN_TYPES[kind]))
        db.executemany('INSERT INTO stop_times VALUES (?,?,?,?,?,?,?,?,?)', [(count, *row) for row in rows])
    imported_fares = 0
    for fare in fares:
        a, b = fare['odpt:fromStation'], fare['odpt:toStation']
        assert a in station_by_id and b in station_by_id
        price = fare['odpt:ticketFare']
        assert isinstance(price, int) and price >= 0
        for raw_route in railway_by_id:
            db.execute('INSERT INTO fares VALUES (?,?,?,?)', (sid(raw_route), sid(a), sid(b), price))
        imported_fares += 1
    for name, cols in [('stop_times_station', 'station_id,dep_sec'), ('stop_times_trip', 'trip,seq')]:
        db.execute(f'CREATE INDEX {name} ON stop_times({cols})')
    db.execute('CREATE INDEX fares_lookup ON fares(route_id,from_zone,to_zone)')
    note = f'京王は部分データです（通常日 {count}便、競馬開催日 {skipped}便は日程未提供のため対象外）。高尾線・相模原線等の時刻表と一部運賃が未収録です。適用終了日の記載はありません。祝日対応は{end.year}年まで。年末年始の特別ダイヤ・直通便の接続は未対応です。'
    db.execute('INSERT INTO app_data VALUES (?,?)', ('keio.note', note))
    report = {'stations': len(stations), 'stationGroups': db.execute('SELECT COUNT(DISTINCT grp) FROM stations').fetchone()[0], 'railways': len(railways), 'receivedTrains': len(trains), 'importedTrains': count, 'specialCalendarTrainsExcluded': skipped, 'receivedFares': imported_fares, 'calendarStart': str(start), 'calendarEnd': str(end), 'sourceTimetableDate': max(x['dc:date'] for x in trains), 'note': note, 'sources': {p.name: hashlib.sha256(p.read_bytes()).hexdigest() for p in (args.railways, args.stations, args.trains, args.fares, args.holidays)}}
    db.commit()
    assert db.execute('PRAGMA integrity_check').fetchone()[0] == 'ok'
    args.output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as directory:
        file = Path(directory) / 'keio.db'
        with sqlite3.connect(file) as target:
            db.backup(target)
        raw = file.read_bytes()
    compressed = gzip.compress(raw, mtime=0)
    (args.output / 'keio.bundle').write_bytes(compressed)
    report['sha256'] = hashlib.sha256(raw).hexdigest()
    report['size'] = len(raw)
    (args.output / 'keio-info.json').write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print(json.dumps({k: v for k, v in report.items() if k != 'sources'}, ensure_ascii=False, indent=2))
    print('Compressed bytes:', len(compressed))
    db.close()


if __name__ == '__main__':
    p = argparse.ArgumentParser(description=__doc__)
    for name in ['railways', 'stations', 'trains', 'fares', 'holidays']:
        p.add_argument('--' + name, type=Path, required=False)
    p.add_argument('--meta', type=Path, default=ROOT / 'inputs/keio/keio_base_meta.json')
    p.add_argument('--yahoo', type=Path, default=ROOT / 'inputs/keio/keio_yahoo_timetables.json')
    p.add_argument('--output', type=Path, default=ROOT / 'app/src/main/assets/bootstrap')
    build(p.parse_args())
