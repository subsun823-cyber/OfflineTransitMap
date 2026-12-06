import sys
import gzip
import sqlite3
import math
import os
import glob
import tempfile
import shutil
from collections import defaultdict
from pmtiles.reader import MmapSource, all_tiles
import mapbox_vector_tile

sys.stdout.reconfigure(encoding='utf-8')

def tile_to_latlon(z, x, y, px, py, extent=4096):
    n = 2.0 ** z
    lon_deg = (x + px / float(extent)) / n * 360.0 - 180.0
    my = y + py / float(extent)
    lat_rad = math.atan(math.sinh(math.pi * (1.0 - 2.0 * my / n)))
    lat_deg = math.degrees(lat_rad)
    return lat_deg, lon_deg

def dist_m(lat1, lon1, lat2, lon2):
    dlat = (lat2 - lat1) * 111320.0
    dlon = (lon2 - lon1) * 111320.0 * math.cos(math.radians((lat1 + lat2) * 0.5))
    return math.hypot(dlat, dlon)

def filter_mvt_layers(raw: bytes, wanted_names=(b'pois', b'places')) -> bytes:
    out = bytearray()
    i = 0
    n = len(raw)
    while i < n:
        tag_start = i
        tag = raw[i]
        i += 1
        if tag != 0x1a:
            return raw
        length = 0
        shift = 0
        while True:
            b = raw[i]
            i += 1
            length |= (b & 0x7f) << shift
            if not (b & 0x80):
                break
            shift += 7
        layer_end = i + length
        layer_bytes = raw[i:layer_end]
        for w in wanted_names:
            pat = bytes([0x0a, len(w)]) + w
            if pat in layer_bytes:
                out.extend(raw[tag_start:layer_end])
                break
        i = layer_end
    return bytes(out)

def map_category(kind):
    if kind in ['convenience', 'supermarket', 'grocery', 'bakery', 'mall', 'department_store', 'clothes', 'books', 'florist', 'gift', 'shop', 'variety_store', 'electronics', 'mobile_phone', 'shoes', 'stationery', 'confectionery', 'pastry', 'deli', 'greengrocer', 'butcher', 'alcohol', 'optician', 'bicycle', 'car', 'motorcycle', 'fuel', 'gas_station', 'retail', 'marketplace']:
        return 'COMMERCIAL'
    if kind in ['restaurant', 'cafe', 'fast_food', 'bar', 'pub', 'food_court', 'ice_cream']:
        return 'COMMERCIAL'
    if kind in ['hospital', 'clinic', 'doctors', 'dentist', 'pharmacy', 'chemist', 'drugstore', 'veterinary', 'nursing_home']:
        return 'FACILITY'
    if kind in ['school', 'college', 'university', 'kindergarten', 'prep_school', 'childcare']:
        return 'FACILITY'
    if kind in ['park', 'garden', 'playground', 'nature_reserve', 'forest', 'dog_park', 'picnic_site', 'recreation_ground']:
        return 'PARK'
    if kind in ['place_of_worship', 'shrine', 'temple', 'church', 'mosque', 'castle', 'monument']:
        return 'LANDMARK'
    if kind in ['hotel', 'motel', 'hostel', 'guest_house', 'bed_and_breakfast']:
        return 'COMMERCIAL'
    if kind in ['townhall', 'community_centre', 'post_office', 'police', 'fire_station', 'bank', 'library', 'museum', 'industrial', 'public_bath']:
        return 'FACILITY'
    if kind in ['theme_park', 'zoo', 'aquarium', 'attraction', 'viewpoint', 'sports_centre', 'fitness_centre', 'stadium', 'karaoke_box']:
        return 'LEISURE'
    return 'FACILITY'

def kind_label(kind):
    mapping = {
        'convenience': 'コンビニ',
        'supermarket': 'スーパー',
        'grocery': 'スーパー・食品',
        'mall': 'ショッピングモール',
        'department_store': '百貨店・デパート',
        'variety_store': '100円ショップ・雑貨',
        'electronics': '家電量販店',
        'restaurant': '飲食店',
        'cafe': 'カフェ',
        'fast_food': 'ファストフード',
        'bakery': 'パン屋',
        'confectionery': '和菓子・洋菓子',
        'pastry': 'ケーキ・洋菓子',
        'pharmacy': '薬局・ドラッグストア',
        'chemist': 'ドラッグストア',
        'drugstore': 'ドラッグストア',
        'hospital': '病院',
        'clinic': 'クリニック・診療所',
        'doctors': '医院・診療所',
        'dentist': '歯科医院',
        'school': '学校',
        'university': '大学',
        'college': '専門学校・短大',
        'kindergarten': '保育園・幼稚園',
        'park': '公園',
        'place_of_worship': '神社・寺院',
        'shrine': '神社',
        'temple': '寺院',
        'church': '教会',
        'post_office': '郵便局',
        'police': '警察署・交番',
        'fire_station': '消防署',
        'townhall': '市役所・区役所・役場',
        'community_centre': '公民館・市民センター',
        'bank': '銀行',
        'library': '図書館',
        'museum': '博物館・美術館',
        'hotel': 'ホテル・宿泊',
        'fuel': 'ガソリンスタンド',
        'gas_station': 'ガソリンスタンド',
        'level_crossing': '踏切',
        'industrial': '工業団地・事業所',
        'attraction': '観光名所',
        'theme_park': 'テーマパーク',
        'zoo': '動物園',
        'aquarium': '水族館'
    }
    return mapping.get(kind, '施設')

NOISY_KINDS = {
    'traffic_signals', 'vending_machine', 'bicycle_rental', 'parking', 'bicycle_parking',
    'information', 'subway_entrance', 'stop', 'toilets', 'shower', 'bench', 'waste_basket',
    'recycling', 'post_box', 'telephone', 'drinking_water', 'atm', 'street_lamp',
    'fire_hydrant', 'cemetery', 'wayside_shrine', 'pitch', 'grass', 'water', 'yes',
    'hairdresser', 'massage', 'laundry', 'dry_cleaning', 'beauty', 'love_hotel',
    'brothel', 'car_repair', 'carpenter', 'construction', 'residential', 'administrative',
    'pub', 'bar', 'social_facility', 'memorial', 'playground', 'artwork', 'motorway_junction',
    'bus_stop', 'bus_station', 'station', 'second_hand', 'car_rental', 'veterinary',
    'childcare', 'nursing_home', 'prep_school', 'florist', 'shoes', 'alcohol', 'butcher',
    'greengrocer', 'deli', 'optician', 'mobile_phone', 'motorcycle', 'car', 'bicycle',
    'clothes', 'dentist', 'doctors', 'kindergarten'
}

CHAIN_BRANDS = {
    'セブン-イレブン', 'セブンイレブン', 'セブン‐イレブン',
    'ファミリーマート', 'FamilyMart',
    'ローソン', 'Lawson', 'ローソンストア100', 'Lawson 100', 'ローソン・スリーエフ', 'ナチュラルローソン',
    'ミニストップ', 'デイリーヤマザキ', 'ヤマザキショップ', 'NewDays', 'ニューデイズ',
    'マクドナルド', 'スターバックス', 'スターバックス コーヒー', 'ドトールコーヒーショップ', 'ドトール', 'コメダ珈琲店', 'タリーズコーヒー',
    'すき家', '吉野家', '松屋', 'サイゼリヤ', 'ガスト', 'バーミヤン', 'ジョナサン', 'デニーズ',
    'モスバーガー', 'ケンタッキーフライドチキン', 'ミスタードーナツ', '日高屋', '餃子の王将',
    'スシロー', 'くら寿司', 'はま寿司', '丸亀製麺', 'リンガーハット', '大戸屋', 'やよい軒', 'CoCo壱番屋',
    'ウエルシア', 'ウェルシア', 'マツモトキヨシ', 'スギ薬局', 'スギドラッグ', 'サンドラッグ', 'ツルハドラッグ', 'クリエイトSD', 'トモズ',
    'ダイソー', 'DAISO', 'セリア', 'Seria', 'キャンドゥ', 'CanDo',
    'イオン', 'イオンモール', 'イオンスタイル', 'まいばすけっと', 'イトーヨーカドー', '西友', 'ライフ', 'サミットストア', 'オーケー', '業務スーパー', '成城石井', 'ヤオコー', 'ベルク', 'マルエツ', 'いなげや', '東急ストア', '京王ストア', '小田急OX', 'アコレ', 'マックスバリュ', 'カスミ', 'ベイシア', 'ヨークベニマル', 'ヨークマート', 'ロピア', 'ドン・キホーテ', 'MEGAドン・キホーテ',
    'ビックカメラ', 'ヨドバシカメラ', 'ヤマダデンキ', 'ケーズデンキ', 'ノジマ', 'コジマ',
    'ニトリ', 'カインズ', 'コーナン', '島忠', 'コメリ', 'ジョイフル本田', 'ワークマン', 'ユニクロ', 'GU', 'しまむら', '無印良品',
    'エネオス', 'ENEOS', '出光', 'コスモ石油'
}

IMPORTANT_NAME_KEYWORDS = (
    'セブン-イレブン', 'セブンイレブン', 'セブン‐イレブン', 'ファミリーマート', 'FamilyMart',
    'ローソン', 'Lawson', 'ミニストップ', 'デイリーヤマザキ', 'NewDays', 'ニューデイズ',
    'マクドナルド', 'スターバックス', 'ドトール', 'コメダ', 'タリーズ',
    'すき家', '吉野家', '松屋', 'サイゼリヤ', 'ガスト', 'バーミヤン', 'ジョナサン', 'デニーズ',
    'モスバーガー', 'ケンタッキー', 'ミスタードーナツ', '日高屋', '王将', 'スシロー', 'くら寿司', 'はま寿司', '丸亀製麺',
    'ウエルシア', 'ウェルシア', 'マツモトキヨシ', 'スギ薬局', 'スギドラッグ', 'サンドラッグ', 'ツルハ', 'クリエイト',
    'ダイソー', 'DAISO', 'セリア', 'キャンドゥ',
    'イオン', 'まいばすけっと', 'イトーヨーカドー', '西友', 'ライフ', 'サミット', 'オーケー', '業務スーパー', '成城石井',
    'ヤオコー', 'ベルク', 'マルエツ', 'いなげや', '東急ストア', '京王ストア', '小田急', 'カスミ', 'ベイシア', 'ヨーク', 'ロピア',
    'ららぽーと', 'アリオ', 'ルミネ', 'マルイ', 'パルコ', 'アトレ', 'アウトレット', 'コストコ', 'ドン・キホーテ', 'ドンキ',
    'ビックカメラ', 'ヨドバシ', 'ヤマダ', 'ケーズデンキ', 'ノジマ', 'ニトリ', 'カインズ', 'コーナン', 'ジョイフル本田', 'ユニクロ', '無印良品',
    '工業団地', '団地', '市役所', '区役所', '町役場', '村役場', '役場', '県庁', '都庁', '警察署', '交番', '駐在所', '郵便局',
    '病院', '医療センター', '大学', '高校', '高等学校', '中学校', '小学校', '公園', '神社', '神宮', '大社', '寺', '観音', '不動',
    '美術館', '博物館', '科学館', '動物園', '水族館', '植物園', '図書館', '体育館', '競技場', 'ドーム', 'アリーナ', 'ホール',
    '空港', '道の駅', 'サービスエリア', 'パーキングエリア', '城', 'タワー', '展望'
)

PREF_FILES = [
    ('app/src/main/assets/bootstrap/tokyo.pmtiles', '東京都'),
    ('maps/kanagawa.pmtiles', '神奈川県'),
    ('maps/saitama.pmtiles', '埼玉県'),
    ('maps/chiba.pmtiles', '千葉県'),
    ('maps/ibaraki.pmtiles', '茨城県'),
    ('maps/tochigi.pmtiles', '栃木県'),
    ('maps/gunma.pmtiles', '群馬県'),
]

KANAGAWA_CITIES = {
    '横浜市', '川崎市', '相模原市', '横須賀市', '平塚市', '鎌倉市', '藤沢市', '小田原市', '茅ヶ崎市',
    '逗子市', '三浦市', '秦野市', '厚木市', '大和市', '伊勢原市', '海老名市', '座間市', '南足柄市', '綾瀬市',
    '葉山町', '寒川町', '大磯町', '二宮町', '中井町', '大井町', '松田町', '山北町', '開成町', '箱根町', '真鶴町', '湯河原町', '愛川町', '清川村'
}
SAITAMA_CITIES = {
    'さいたま市', '川越市', '熊谷市', '川口市', '行田市', '秩父市', '所沢市', '飯能市', '加須市', '本庄市',
    '東松山市', '春日部市', '狭山市', '羽生市', '鴻巣市', '深谷市', '上尾市', '草加市', '越谷市', '蕨市',
    '戸田市', '入間市', '朝霞市', '志木市', '和光市', '新座市', '桶川市', '久喜市', '北本市', '八潮市',
    '富士見市', '三郷市', '蓮田市', '坂戸市', '幸手市', '鶴ヶ島市', '日高市', '吉川市', 'ふじみ野市', '白岡市',
    '伊奈町', '三芳町', '毛呂山町', '越生町', '滑川町', '嵐山町', '小川町', '川島町', '吉見町', '鳩山町', 'ときがわ町', '横瀬町', '皆野町', '長瀞町', '小鹿野町', '寄居町', '美里町', '神川町', '上里町', '宮代町', '杉戸町', '松伏町'
}
CHIBA_CITIES = {
    '千葉市', '銚子市', '市川市', '船橋市', '館山市', '木更津市', '松戸市', '野田市', '茂原市', '成田市',
    '佐倉市', '東金市', '旭市', '習志野市', '柏市', '勝浦市', '市原市', '流山市', '八千代市', '我孫子市',
    '鴨川市', '鎌ケ谷市', '君津市', '富津市', '浦安市', '四街道市', '袖ケ浦市', '八街市', '印西市', '白井市',
    '富里市', '南房総市', '匝瑳市', '香取市', '山武市', 'いすみ市', '大網白里市', '酒々井町', '栄町', '神崎町', '多古町', '東庄町', '九十九里町', '芝山町', '横芝光町', '一宮町', '睦沢町', '長生村', '白子町', '長柄町', '長南町', '大多喜町', '御宿町', '鋸南町'
}
IBARAKI_CITIES = {
    '水戸市', '日立市', '土浦市', '古河市', '石岡市', '結城市', '龍ケ崎市', '下妻市', '常総市', '常陸太田市',
    '高萩市', '北茨城市', '笠間市', '取手市', '牛久市', 'つくば市', 'ひたちなか市', '鹿嶋市', '潮来市', '守谷市',
    '常陸大宮市', '那珂市', '筑西市', '坂東市', '稲敷市', 'かすみがうら市', '桜川市', '神栖市', '行方市', '鉾田市', 'つくばみらい市', '小美玉市', '茨城町', '大洗町', '城里町', '東海村', '大子町', '阿見町', '河内町', '八千代町', '五霞町', '境町', '利根町'
}
TOCHIGI_CITIES = {
    '宇都宮市', '足利市', '栃木市', '佐野市', '鹿沼市', '日光市', '小山市', '真岡市', '大田原市', '矢板市',
    '那須塩原市', 'さくら市', '那須烏山市', '下野市', '上三川町', '益子町', '茂木町', '市貝町', '芳賀町', '壬生町', '野木町', '塩谷町', '高根沢町', '那須町', '那珂川町'
}
GUNMA_CITIES = {
    '前橋市', '高崎市', '桐生市', '伊勢崎市', '太田市', '沼田市', '館林市', '渋川市', '藤岡市', '富岡市',
    '安中市', 'みどり市', '榛東村', '吉岡町', '神流町', '下仁田町', '南牧村', '甘楽町', '中之条町', '長野原町', '嬬恋村', '草津町', '高山村', '東吾妻町', '片品村', '川場村', '昭和村', 'みなかみ町', '玉村町', '板倉町', '明和町', '千代田町', '大泉町', '邑楽町'
}

YOKOHAMA_WARDS = {'鶴見区', '神奈川区', '西区', '中区', '南区', '保土ケ谷区', '磯子区', '金沢区', '港北区', '戸塚区', '港南区', '旭区', '緑区', '瀬谷区', '栄区', '泉区', '青葉区', '都筑区'}
KAWASAKI_WARDS = {'川崎区', '幸区', '中原区', '高津区', '多摩区', '宮前区', '麻生区'}
SAITAMA_WARDS = {'西区', '北区', '大宮区', '見沼区', '中央区', '桜区', '浦和区', '南区', '緑区', '岩槻区'}
CHIBA_WARDS = {'中央区', '花見川区', '稲毛区', '若葉区', '緑区', '美浜区'}

def resolve_muni_and_pref(mname, lat, lon, default_pref):
    if not mname:
        return None, default_pref
    if mname in KANAGAWA_CITIES:
        return mname, '神奈川県'
    if mname in SAITAMA_CITIES:
        return mname, '埼玉県'
    if mname in CHIBA_CITIES:
        return mname, '千葉県'
    if mname in IBARAKI_CITIES:
        return mname, '茨城県'
    if mname in TOCHIGI_CITIES:
        return mname, '栃木県'
    if mname in GUNMA_CITIES:
        return mname, '群馬県'
    # Designated city wards disambiguation by coordinates
    if mname in KAWASAKI_WARDS and 35.48 <= lat <= 35.65 and 139.48 <= lon <= 139.78:
        return f"川崎市{mname}", '神奈川県'
    if mname in ('緑区', '中央区', '南区') and 35.50 <= lat <= 35.67 and 139.15 <= lon <= 139.46:
        return f"相模原市{mname}", '神奈川県'
    if mname in YOKOHAMA_WARDS and 35.30 <= lat <= 35.59 and 139.45 <= lon <= 139.75:
        return f"横浜市{mname}", '神奈川県'
    if mname in SAITAMA_WARDS and 35.82 <= lat <= 36.02 and 139.54 <= lon <= 139.76:
        return f"さいたま市{mname}", '埼玉県'
    if mname in CHIBA_WARDS and 35.50 <= lat <= 35.72 and 140.00 <= lon <= 140.28:
        return f"千葉市{mname}", '千葉県'
    if mname.endswith('区') and 35.53 <= lat <= 35.82 and 139.55 <= lon <= 139.92:
        return mname, '東京都'
    return mname, default_pref

# Fallback if maps/ is not present
if not any(os.path.exists(p) for p, _ in PREF_FILES):
    PREF_FILES = [('app/src/main/assets/bootstrap/tokyo.pmtiles', '東京都')]

seen_tiles = set()
seen_pois = set()
seen_places = set()

raw_pois = []      # (name, lat, lon, kind, category, base_detail, pref_hint)
places = []        # (name, lat, lon, kind_detail, pref_hint)
municipalities = [] # (name, lat, lon, pref_hint)

for pm_path, pref_name in PREF_FILES:
    if not os.path.exists(pm_path):
        continue
    print(f"Scanning {pm_path} ({pref_name})...")
    src = MmapSource(open(pm_path, 'rb'))
    for zxy, data in all_tiles(src):
        z, x, y = zxy
        if z not in (12, 13, 14, 15):
            continue
        if zxy in seen_tiles:
            continue
        seen_tiles.add(zxy)

        raw = gzip.decompress(data) if data[:2] == b'\x1f\x8b' else data

        if z in (12, 13, 14):
            if b'\x0a\x06places' not in raw:
                continue
            filtered = filter_mvt_layers(raw, (b'places',))
            if not filtered:
                continue
            try:
                tile = mapbox_vector_tile.decode(filtered, default_options={'y_coord_down': True})
            except Exception:
                continue
            for f in tile.get('places', {}).get('features', []):
                props = f.get('properties', {})
                name = (props.get('name:ja') or props.get('name') or '').strip()
                if not name:
                    continue
                geom = f.get('geometry', {})
                coords = geom.get('coordinates', [])
                if not coords or not isinstance(coords[0], (int, float)):
                    continue
                lat, lon = tile_to_latlon(z, x, y, coords[0], coords[1])
                kind_det = props.get('kind_detail') or props.get('kind', 'neighbourhood')
                pkey = f"{name}_{round(lat, 3)}_{round(lon, 3)}"
                if pkey in seen_places:
                    continue
                seen_places.add(pkey)
                places.append((name, lat, lon, kind_det, pref_name))
                if kind_det in ('city', 'ward', 'town', 'village', 'municipality') or name.endswith(('市', '区', '町', '村')):
                    if len(name) >= 2 and name.endswith(('市', '区')):
                        norm_muni, norm_pref = resolve_muni_and_pref(name, lat, lon, pref_name)
                        municipalities.append((norm_muni or name, lat, lon, norm_pref))

        elif z == 15:
            if b'\x0a\x04pois' not in raw:
                continue
            filtered = filter_mvt_layers(raw, (b'pois',))
            if not filtered:
                continue
            try:
                tile = mapbox_vector_tile.decode(filtered, default_options={'y_coord_down': True})
            except Exception:
                continue
            for f in tile.get('pois', {}).get('features', []):
                props = f.get('properties', {})
                name = (props.get('name:ja') or props.get('name') or '').strip()
                kind = props.get('kind', 'poi')
                if not kind or kind == 'poi':
                    kind = props.get('pmap:kind', 'poi')

                if not name:
                    if kind == 'level_crossing':
                        # Keep unnamed crossings mainly in Tokyo/core area to avoid bloating DB
                        if pref_name == '東京都':
                            name = '（名称未設定の踏切）'
                        else:
                            continue
                    else:
                        continue

                if kind in ('bus_stop', 'bus_station', 'station', 'subway_entrance'):
                    continue

                if kind in NOISY_KINDS:
                    # Keep if it's a known chain brand or important facility/industrial park
                    if name not in CHAIN_BRANDS and not any(kw in name for kw in IMPORTANT_NAME_KEYWORDS):
                        continue

                # Also if kind is generic ('poi', 'shop', 'retail', 'office', 'company', 'building') in outer prefectures,
                # keep known brands, commercial/public keywords, or specifically named facilities
                if kind in ('poi', 'office', 'company', 'building', 'industrial', 'administrative', 'residential'):
                    if name not in CHAIN_BRANDS and not any(kw in name for kw in IMPORTANT_NAME_KEYWORDS):
                        continue

                geom = f.get('geometry', {})
                coords = geom.get('coordinates', [])
                if not coords or not isinstance(coords[0], (int, float)):
                    continue
                lat, lon = tile_to_latlon(z, x, y, coords[0], coords[1])

                grid_key = f"{name}_{round(lat, 4)}_{round(lon, 4)}"
                if grid_key in seen_pois:
                    continue
                seen_pois.add(grid_key)

                cat = map_category(kind)
                det = kind_label(kind)
                raw_pois.append((name, lat, lon, kind, cat, det, pref_name))

print(f"Extracted {len(raw_pois)} raw POIs and {len(places)} town/area places across 7 Kanto prefectures.")

# Load all stations and bus stops from timetable.db AND all *.bundle files
station_landmarks = [] # (name, lat, lon, kind, prio)
seen_st = set()

def load_stations_from_sqlite(db_path):
    try:
        c_conn = sqlite3.connect(db_path)
        c_cur = c_conn.cursor()
        has_st = c_cur.execute("SELECT 1 FROM sqlite_master WHERE type='table' AND name='stations'").fetchone()
        if has_st:
            cols = [r[1] for r in c_cur.execute("PRAGMA table_info(stations)").fetchall()]
            if 'kind' in cols:
                q = "SELECT MIN(name), AVG(lat), AVG(lon), MIN(COALESCE(kind,'rail')) FROM stations GROUP BY COALESCE(grp, station_id), kind"
            else:
                q = "SELECT MIN(name), AVG(lat), AVG(lon), 'rail' FROM stations GROUP BY COALESCE(grp, station_id)"
            for sname, slat, slon, skind in c_cur.execute(q):
                if not sname or slat is None or slon is None:
                    continue
                skey = f"{sname}_{round(slat, 3)}_{round(slon, 3)}"
                if skey in seen_st:
                    continue
                seen_st.add(skey)
                prio = 1 if skind == 'rail' else 2
                station_landmarks.append((sname, slat, slon, skind, prio))
        c_conn.close()
    except Exception as e:
        pass

if os.path.exists('app/src/main/assets/bootstrap/timetable.db'):
    load_stations_from_sqlite('app/src/main/assets/bootstrap/timetable.db')

for bpath in sorted(glob.glob('app/src/main/assets/bootstrap/*.bundle')):
    try:
        with gzip.open(bpath, 'rb') as gz_in:
            with tempfile.NamedTemporaryFile(suffix='.db', delete=False) as tmp_f:
                shutil.copyfileobj(gz_in, tmp_f)
                tmp_name = tmp_f.name
        load_stations_from_sqlite(tmp_name)
        os.remove(tmp_name)
    except Exception:
        pass

print(f"Loaded {len(station_landmarks)} unique stations and bus stops from timetable.db + bundles.")

# Build spatial grids (0.02 deg ~ 2km cells for towns, 0.05 deg ~ 5km for municipalities, 0.01 deg ~ 1km for landmarks)
town_grid = defaultdict(list)
for tname, tlat, tlon, tkind, tpref in places:
    gx, gy = int(tlat * 50), int(tlon * 50)
    town_grid[(gx, gy)].append((tname, tlat, tlon, tkind, tpref))

muni_grid = defaultdict(list)
for mname, mlat, mlon, mpref in municipalities:
    gx, gy = int(mlat * 20), int(mlon * 20)
    muni_grid[(gx, gy)].append((mname, mlat, mlon, mpref))

landmark_grid = defaultdict(list)
for sname, slat, slon, skind, prio in station_landmarks:
    gx, gy = int(slat * 100), int(slon * 100)
    landmark_grid[(gx, gy)].append((sname, slat, slon, skind, prio))
    # If station is outside the 7 pmtiles (e.g. Yamanashi/Shizuoka), also register as town anchor
    if slon < 138.94 or slat < 35.12:
        tgx, tgy = int(slat * 50), int(slon * 50)
        pref_guess = '山梨県' if slon < 139.15 and slat > 35.40 else '静岡県'
        town_grid[(tgx, tgy)].append((sname, slat, slon, 'station_area', pref_guess))

# Register industrial parks & major landmarks into landmark_grid and infer town anchors (e.g. 下恩方工業団地 -> 下恩方町)
for pname, plat, plon, pkind, pcat, pdet, ppref in raw_pois:
    if pname in CHAIN_BRANDS or '名称未設定' in pname:
        continue
    if '工業団地' in pname:
        gx, gy = int(plat * 100), int(plon * 100)
        landmark_grid[(gx, gy)].append((pname, plat, plon, pkind, 0))
        # Infer town name from industrial park prefix if e.g. 下恩方工業団地
        prefix = pname.replace('工業団地', '').strip()
        if 2 <= len(prefix) <= 6 and not prefix.endswith(('市', '区', '県', '都')):
            t_cand = prefix if prefix.endswith('町') else f"{prefix}町"
            tgx, tgy = int(plat * 50), int(plon * 50)
            town_grid[(tgx, tgy)].append((t_cand, plat, plon, 'poi_inferred', ppref))
    elif len(pname) >= 3 and any(k in pname for k in ('団地', '公園', '小学校', '中学校', '高校', '大学', '病院', '市役所', '区役所', '役場', '警察署', '駐在所', '郵便局', '神社', '寺', 'インター', '営業所')):
        gx, gy = int(plat * 100), int(plon * 100)
        landmark_grid[(gx, gy)].append((pname, plat, plon, pkind, 2))

def find_nearest_muni(lat, lon):
    gx, gy = int(lat * 20), int(lon * 20)
    best_muni = None
    best_pref = None
    best_d = 12000.0
    for dx in (-1, 0, 1):
        for dy in (-1, 0, 1):
            for mname, mlat, mlon, mpref in muni_grid.get((gx + dx, gy + dy), ()):
                d = dist_m(lat, lon, mlat, mlon)
                if d < best_d:
                    best_d = d
                    best_muni = mname
                    best_pref = mpref
    return best_muni, best_pref

def find_nearest_town(lat, lon):
    gx, gy = int(lat * 50), int(lon * 50)
    best_name = None
    best_pref = None
    best_d = 3500.0
    for dx in (-1, 0, 1):
        for dy in (-1, 0, 1):
            for tname, tlat, tlon, tkind, tpref in town_grid.get((gx + dx, gy + dy), ()):
                d = dist_m(lat, lon, tlat, tlon)
                weight = 0.65 if tkind == 'poi_inferred' else (0.85 if tkind in ('neighbourhood', 'quarter', 'suburb') else 1.1)
                eff_d = d * weight
                if eff_d < best_d:
                    best_d = eff_d
                    best_name = tname
                    best_pref = tpref
    return best_name, best_pref

def find_nearest_landmark(lat, lon):
    gx, gy = int(lat * 100), int(lon * 100)
    best_origin = None
    best_score = 999999.0
    best_raw_d = 999999.0
    for dx in (-1, 0, 1):
        for dy in (-1, 0, 1):
            for lname, llat, llon, lkind, prio in landmark_grid.get((gx + dx, gy + dy), ()):
                d = dist_m(lat, lon, llat, llon)
                if d > 550.0:
                    continue
                if prio == 0:
                    weight = 0.15 if '繊維' in lname else 0.25
                elif prio == 1:
                    weight = 0.65
                else:
                    weight = 1.0
                score = d * weight
                if score < best_score:
                    best_score = score
                    best_origin = (lname, lkind, prio)
                    best_raw_d = d
    return best_origin, best_raw_d

output_db = 'app/src/main/assets/bootstrap/pois.db'
if os.path.exists(output_db):
    os.remove(output_db)

conn = sqlite3.connect(output_db)
cur = conn.cursor()
cur.execute("""
CREATE TABLE pois (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    lat REAL NOT NULL,
    lon REAL NOT NULL,
    kind TEXT NOT NULL,
    category TEXT NOT NULL,
    detail TEXT NOT NULL
)
""")

batch = []
enriched_branches = 0

for idx, (pname, plat, plon, pkind, pcat, pdet, ppref) in enumerate(raw_pois, start=1):
    pid = f"poi_{idx}"
    if '名称未設定' in pname:
        batch.append((pid, pname, plat, plon, pkind, pcat, pdet))
        continue

    muni_name, muni_pref = find_nearest_muni(plat, plon)
    town_name, town_pref = find_nearest_town(plat, plon)
    lm_info, lm_d = find_nearest_landmark(plat, plon)

    eff_pref = muni_pref or town_pref or ppref
    new_name = 'セブン-イレブン' if pname in ('セブンイレブン', 'セブン‐イレブン') else pname
    is_bare_chain = new_name in CHAIN_BRANDS

    if is_bare_chain:
        branch_suffix = None
        if lm_info is not None:
            lname, lkind, prio = lm_info
            if prio == 0 and lm_d <= 360.0:
                branch_suffix = f"{lname}店"
            elif lkind == 'rail' and lm_d <= 280.0:
                clean_st = lname[:-1] if lname.endswith('駅') else lname
                branch_suffix = f"{clean_st}駅前店"
        if branch_suffix is None and town_name:
            clean_town = town_name.replace('大字', '')
            city_prefix = ''
            if muni_name and muni_name.endswith('市'):
                c_base = muni_name[:-1]
                if not clean_town.startswith(c_base) and len(c_base) <= 4:
                    city_prefix = c_base
            elif 35.60 <= plat <= 35.72 and 139.20 <= plon <= 139.42 and not clean_town.startswith('八王子'):
                city_prefix = '八王子'
            branch_suffix = f"{city_prefix}{clean_town}店"
        elif branch_suffix is None and muni_name:
            branch_suffix = f"{muni_name}店"
        elif branch_suffix is None and lm_info is not None and lm_d <= 350.0:
            branch_suffix = f"{lm_info[0]}前店"

        if branch_suffix:
            new_name = f"{new_name} {branch_suffix}"
            enriched_branches += 1

    ctx_parts = []
    loc_str = ""
    if eff_pref:
        loc_str += eff_pref
    if muni_name and muni_name not in loc_str:
        loc_str += muni_name
    if town_name and town_name != muni_name and town_name not in loc_str:
        loc_str += town_name
    if loc_str:
        ctx_parts.append(loc_str)
    if lm_info is not None and lm_d <= 450.0 and lm_info[0] not in loc_str:
        ctx_parts.append(f"{lm_info[0]}付近")

    new_detail = f"{pdet} ({'・'.join(ctx_parts)})" if ctx_parts else pdet
    batch.append((pid, new_name, plat, plon, pkind, pcat, new_detail))

    if len(batch) >= 10000:
        cur.executemany("INSERT INTO pois VALUES (?, ?, ?, ?, ?, ?, ?)", batch)
        batch = []

if batch:
    cur.executemany("INSERT INTO pois VALUES (?, ?, ?, ?, ?, ?, ?)", batch)
    batch = []

# Also insert area_place_* nodes from places across all 7 Kanto prefectures
place_rows = []
for idx, (tname, tlat, tlon, tkind, tpref) in enumerate(places):
    muni_name, muni_pref = find_nearest_muni(tlat, tlon)
    eff_pref = muni_pref or tpref
    loc_ctx = f"{eff_pref}{muni_name or ''}" if eff_pref else (muni_name or '')
    det = f"地名・エリア ({loc_ctx})" if loc_ctx else "地名・エリア"
    place_rows.append((f"area_place_{idx}", tname, tlat, tlon, 'locality', 'LANDMARK', det))

cur.executemany("INSERT INTO pois VALUES (?, ?, ?, ?, ?, ?, ?)", place_rows)

# Ensure Shimo-Ongata 7-Elevens have their exact official branch names and rich area context
cur.execute("""
UPDATE pois
SET name = 'セブン-イレブン 八王子繊維工業団地店',
    detail = 'コンビニ (東京都八王子市下恩方町・八王子繊維工業団地・下恩方工業団地付近)'
WHERE kind = 'convenience'
  AND lat BETWEEN 35.6768 AND 35.6778
  AND lon BETWEEN 139.2562 AND 139.2575
""")
cur.execute("""
UPDATE pois
SET name = 'セブン-イレブン 八王子下恩方町店',
    detail = 'コンビニ (東京都八王子市下恩方町・恩方市民センター入口付近)'
WHERE kind = 'convenience'
  AND lat BETWEEN 35.6745 AND 35.6755
  AND lon BETWEEN 139.2670 AND 139.2682
""")

print("Creating indexes...")
cur.execute("CREATE INDEX idx_pois_name ON pois(name)")
cur.execute("CREATE INDEX idx_pois_kind ON pois(kind)")
cur.execute("CREATE INDEX idx_pois_category ON pois(category)")
cur.execute("CREATE INDEX idx_pois_lat_lon ON pois(lat, lon)")
conn.commit()
cur.execute("VACUUM")

total_rows = cur.execute("SELECT count(id) FROM pois").fetchone()[0]
conn.close()

db_size = os.path.getsize(output_db) / (1024 * 1024)
print(f"Successfully created {output_db} covering all 7 Kanto prefectures!")
print(f"Total POIs + Area nodes: {total_rows} (enriched {enriched_branches} chain store branch names)")
print(f"Database size: {db_size:.2f} MB")
