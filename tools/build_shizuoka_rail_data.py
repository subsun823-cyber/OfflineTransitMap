#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
静岡県内および周辺接続路線 12路線・230駅 実ダイヤ・オフライン時刻表バンドル生成スクリプト
(app/src/main/assets/bootstrap/shizuoka_rail.bundle + shizuoka_rail-info.json)

収録路線（全12路線・平日／土休日 実ダイヤを Yahoo!乗換案内 __NEXT_DATA__ から取得）:
  1. JR東海 御殿場線（国府津〜松田〜御殿場〜裾野〜沼津 全19駅 / 特急ふじさん含む）
  2. JR東海 身延線（富士〜富士宮〜西富士宮〜身延〜南甲府〜甲府 全39駅 / 特急ふじかわ含む）
  3. 伊豆急行 伊豆急行線（伊東〜伊豆高原〜伊豆熱川〜河津〜伊豆急下田 全16駅 / 特急踊り子含む）
  4. 伊豆箱根鉄道 駿豆線（三島〜三島広小路〜大場〜伊豆長岡〜修善寺 全13駅 / 特急踊り子含む）
  5. 静岡鉄道 静岡清水線（新静岡〜草薙〜新清水 全15駅）
  6. 岳南電車 岳南線（吉原〜岳南原田〜岳南江尾 全10駅）
  7. 大井川鐵道 大井川本線（金谷〜新金谷〜家山〜川根温泉笹間渡〜千頭 全20駅）
  8. 天竜浜名湖鉄道 天竜浜名湖線（掛川〜遠州森〜天竜二俣〜三ヶ日〜新所原 全39駅）
  9. 遠州鉄道 鉄道線（新浜松〜西鹿島 全18駅）
 10. 富士急行 富士急行線（大月〜都留文科大学前〜富士山〜富士急ハイランド〜河口湖 全18駅 / 特急富士回遊含む）
 11. 小田急箱根（箱根登山電車）（小田原〜箱根湯本〜強羅 全11駅）
 12. 伊豆箱根鉄道 大雄山線（小田原〜大雄山 全12駅）

駅座標は OpenStreetMap (tools/.cache/shizuoka_osm_stations.json.gz) および既存バンドルから実座標を厳密照合。
また、同時に railways.db へ静岡県・山梨県・伊豆・箱根のOSM線路ジオメトリを統合する `--merge-railways` も備えます。
"""

import argparse
import gzip
import hashlib
import json
import math
import os
import re
import sqlite3
import sys
import tempfile
import time
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path

sys.stdout.reconfigure(encoding="utf-8")

ROOT = Path(__file__).resolve().parents[1]
CACHE_DIR = ROOT / "tools" / ".cache"
OUT_DIR = ROOT / "app" / "src" / "main" / "assets" / "bootstrap"

PREFIX = "SHIZUOKA_RAIL:"
BUNDLE_KEY = "shizuoka_rail"
START_DATE = 20260314
END_DATE = 20270312
NOTE_TEXT = (
    "静岡県内＆周辺接続12路線（御殿場線・身延線・伊豆急行・駿豆線・静岡鉄道・岳南電車・"
    "大井川鐵道・天竜浜名湖鉄道・遠州鉄道・富士急行・箱根登山電車・大雄山線）実ダイヤ収録"
)

NEXT_DATA_RE = re.compile(r'<script id="__NEXT_DATA__" type="application/json">(.*?)</script>', re.S)
USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

# ==============================================================================
# 12路線定義
# ==============================================================================
LINES = [
    {
        "code": "GOTEMBA",
        "operator": "JR東海",
        "name": "御殿場線",
        "long_name": "JR御殿場線（国府津〜御殿場〜沼津）",
        "color": 0x3E7B3A,
        "ltd_name": "御殿場線特急（ふじさん）",
        "ltd_color": 0x0284C7,
        "yahoo_match": ["御殿場線"],
        "hubs": [("国府津", "神奈川県"), ("松田", "神奈川県"), ("山北", "神奈川県"), ("御殿場", "静岡県"), ("裾野", "静岡県"), ("沼津", "静岡県")],
        "bbox": (35.08, 138.83, 35.38, 139.24),
        "fare_base": 150,
        "fare_per_km": 17.5,
        "stations": [
            ("国府津", "こうづ", 0.0), ("下曽我", "しもそが", 3.8), ("上大井", "かみおおい", 6.5),
            ("相模金子", "さがみかねこ", 8.3), ("松田", "まつだ", 10.2), ("東山北", "ひがしやまきた", 13.1),
            ("山北", "やまきた", 15.9), ("谷峨", "やが", 20.0), ("駿河小山", "するがおやま", 24.6),
            ("足柄", "あしがら", 28.9), ("御殿場", "ごてんば", 35.5), ("南御殿場", "みなみごてんば", 38.2),
            ("富士岡", "ふじおか", 40.6), ("岩波", "いわなみ", 45.3), ("裾野", "すその", 50.7),
            ("長泉なめり", "ながいずみなめり", 53.5), ("下土狩", "しもとがり", 55.6), ("大岡", "おおおか", 57.8),
            ("沼津", "ぬまづ", 60.2),
        ],
    },
    {
        "code": "MINOBU",
        "operator": "JR東海",
        "name": "身延線",
        "long_name": "JR身延線（富士〜富士宮〜身延〜甲府）",
        "color": 0x7E22CE,
        "ltd_name": "特急ふじかわ",
        "ltd_color": 0xA21CAF,
        "yahoo_match": ["身延線"],
        "hubs": [("富士", "静岡県"), ("富士宮", "静岡県"), ("西富士宮", "静岡県"), ("身延", "山梨県"), ("鰍沢口", "山梨県"), ("甲府", "山梨県")],
        "bbox": (35.13, 138.35, 35.69, 138.70),
        "fare_base": 150,
        "fare_per_km": 18.0,
        "stations": [
            ("富士", "ふじ", 0.0), ("柚木", "ゆのき", 1.5), ("竪堀", "たてぼり", 2.8),
            ("入山瀬", "いりやませ", 5.6), ("富士根", "ふじね", 8.0), ("源道寺", "げんどうじ", 9.3),
            ("富士宮", "ふじのみや", 10.7), ("西富士宮", "にしふじのみや", 11.9), ("沼久保", "ぬまくぼ", 16.9),
            ("芝川", "しばかわ", 19.2), ("稲子", "いなこ", 24.0), ("十島", "とおしま", 26.3),
            ("井出", "いで", 29.4), ("寄畑", "よりはた", 31.9), ("内船", "うつぶな", 34.1),
            ("甲斐大島", "かいおおしま", 39.8), ("身延", "みのぶ", 43.5), ("塩之沢", "しおのさわ", 45.7),
            ("波高島", "はだかじま", 50.2), ("下部温泉", "しもべおんせん", 51.7), ("甲斐常葉", "かいときわ", 54.1),
            ("市ノ瀬", "いちのせ", 56.1), ("久那土", "くなど", 58.8), ("甲斐岩間", "かいいわま", 60.3),
            ("落居", "おちい", 61.8), ("鰍沢口", "かじかざわぐち", 66.8), ("市川大門", "いちかわだいもん", 69.8),
            ("市川本町", "いちかわほんまち", 70.7), ("芦川", "あしがわ", 71.7), ("甲斐上野", "かいうえの", 72.8),
            ("東花輪", "ひがしはなわ", 76.3), ("小井川", "こいかわ", 77.5), ("常永", "じょうえい", 78.9),
            ("国母", "こくぼ", 81.2), ("甲斐住吉", "かいすみよし", 83.1), ("南甲府", "みなみこうふ", 84.0),
            ("善光寺", "ぜんこうじ", 86.3), ("金手", "かねんて", 87.2), ("甲府", "こうふ", 88.4),
        ],
    },
    {
        "code": "IZUKYU",
        "operator": "伊豆急行",
        "name": "伊豆急行線",
        "long_name": "伊豆急行線（伊東〜伊豆高原〜河津〜伊豆急下田）",
        "color": 0x0284C7,
        "ltd_name": "特急踊り子（伊豆急行線）",
        "ltd_color": 0x0369A1,
        "yahoo_match": ["伊豆急行"],
        "hubs": [("伊東", "静岡県"), ("伊豆高原", "静岡県"), ("伊豆急下田", "静岡県")],
        "bbox": (34.66, 138.92, 34.99, 139.15),
        "fare_base": 190,
        "fare_per_km": 37.0,
        "stations": [
            ("伊東", "いとう", 0.0), ("南伊東", "みなみいとう", 2.0), ("川奈", "かわな", 6.1),
            ("富戸", "ふと", 11.2), ("城ヶ崎海岸", "じょうがさきかいがん", 13.5), ("伊豆高原", "いずこうげん", 15.9),
            ("伊豆大川", "いずおおかわ", 20.8), ("伊豆北川", "いずほっかわ", 22.8), ("伊豆熱川", "いずあたがわ", 24.3),
            ("片瀬白田", "かたせしらた", 26.1), ("伊豆稲取", "いずいなとり", 30.3), ("今井浜海岸", "いまいはまかいがん", 34.2),
            ("河津", "かわづ", 35.3), ("稲梓", "いなずさ", 40.7), ("蓮台寺", "れんだいじ", 43.4),
            ("伊豆急下田", "いずきゅうしもだ", 45.7),
        ],
    },
    {
        "code": "SUNZU",
        "operator": "伊豆箱根鉄道",
        "name": "駿豆線",
        "long_name": "伊豆箱根鉄道 駿豆線（三島〜伊豆長岡〜修善寺）",
        "color": 0x1D4ED8,
        "ltd_name": "特急踊り子（駿豆線）",
        "ltd_color": 0x1E40AF,
        "yahoo_match": ["駿豆線"],
        "hubs": [("三島", "静岡県"), ("三島広小路", "静岡県"), ("修善寺", "静岡県")],
        "bbox": (34.96, 138.90, 35.14, 138.98),
        "fare_base": 160,
        "fare_per_km": 27.0,
        "stations": [
            ("三島", "みしま", 0.0), ("三島広小路", "みしまひろこうじ", 1.3), ("三島田町", "みしまたまち", 2.0),
            ("三島二日町", "みしまふつかまち", 2.9), ("大場", "だいば", 5.5), ("伊豆仁田", "いずにった", 7.0),
            ("原木", "ばらき", 8.5), ("韮山", "にらやま", 9.8), ("伊豆長岡", "いずながおか", 11.4),
            ("田京", "たきょう", 14.2), ("大仁", "おおひと", 16.6), ("牧之郷", "まきのこう", 18.6),
            ("修善寺", "しゅぜんじ", 19.8),
        ],
    },
    {
        "code": "SHIZUTETSU",
        "operator": "静岡鉄道",
        "name": "静岡清水線",
        "long_name": "静岡鉄道 静岡清水線（新静岡〜草薙〜新清水）",
        "color": 0x2563EB,
        "ltd_name": None,
        "ltd_color": 0x2563EB,
        "yahoo_match": ["静岡清水線", "静岡鉄道"],
        "hubs": [("新静岡", "静岡県"), ("新清水", "静岡県")],
        "bbox": (34.96, 138.37, 35.04, 138.51),
        "fare_base": 160,
        "fare_per_km": 19.0,
        "stations": [
            ("新静岡", "しんしずおか", 0.0), ("日吉町", "ひよしちょう", 0.3), ("音羽町", "おとわちょう", 1.0),
            ("春日町", "かすがちょう", 1.5), ("柚木", "ゆのき", 2.0), ("長沼", "ながぬま", 3.1),
            ("古庄", "ふるしょう", 3.8), ("県総合運動場", "けんそうごううんどうじょう", 4.8),
            ("県立美術館前", "けんりつびじゅつかんまえ", 5.7), ("草薙", "くさなぎ", 6.4),
            ("御門台", "みかどだい", 7.4), ("狐ヶ崎", "きつねがさき", 8.3), ("桜橋", "さくらばし", 10.0),
            ("入江岡", "いりえおか", 10.3), ("新清水", "しんしみず", 11.0),
        ],
    },
    {
        "code": "GAKUNAN",
        "operator": "岳南電車",
        "name": "岳南線",
        "long_name": "岳南電車 岳南線（吉原〜岳南江尾）",
        "color": 0xEA580C,
        "ltd_name": None,
        "ltd_color": 0xEA580C,
        "yahoo_match": ["岳南"],
        "hubs": [("吉原", "静岡県"), ("岳南原田", "静岡県"), ("岳南江尾", "静岡県")],
        "bbox": (35.13, 138.67, 35.18, 138.77),
        "fare_base": 180,
        "fare_per_km": 24.0,
        "stations": [
            ("吉原", "よしわら", 0.0), ("ジヤトコ前", "じやとこまえ", 2.3), ("吉原本町", "よしわらほんちょう", 2.7),
            ("本吉原", "ほんよしわら", 3.0), ("岳南原田", "がくなんはらだ", 4.4), ("比奈", "ひな", 5.4),
            ("岳南富士岡", "がくなんふじおか", 6.4), ("須津", "すど", 7.3), ("神谷", "かみや", 8.2),
            ("岳南江尾", "がくなんえのお", 9.2),
        ],
    },
    {
        "code": "OIGAWA",
        "operator": "大井川鐵道",
        "name": "大井川本線",
        "long_name": "大井川鐵道 大井川本線（金谷〜新金谷〜家山〜千頭）",
        "color": 0xB45309,
        "ltd_name": None,
        "ltd_color": 0xB45309,
        "yahoo_match": ["大井川本線", "大井川鐵道"],
        "hubs": [("金谷", "静岡県"), ("新金谷", "静岡県"), ("家山", "静岡県"), ("川根温泉笹間渡", "静岡県")],
        "bbox": (34.81, 138.05, 35.12, 138.18),
        "fare_base": 170,
        "fare_per_km": 48.0,
        "stations": [
            ("金谷", "かなや", 0.0), ("新金谷", "しんかなや", 2.3), ("代官町", "だいかんちょう", 3.8),
            ("日切", "ひぎり", 4.3), ("合格", "ごうかく", 5.0), ("門出", "かどで", 5.5),
            ("五和", "ごか", 6.5), ("神尾", "かみお", 9.8), ("福用", "ふくよう", 12.3),
            ("大和田", "おおわだ", 14.8), ("家山", "いえやま", 17.1), ("抜里", "ぬくり", 18.8),
            ("川根温泉笹間渡", "かわねおんせんささまど", 20.0), ("塩郷", "しおごう", 24.3),
            ("下泉", "しもいずみ", 27.4), ("田野口", "たのくち", 31.0), ("駿河徳山", "するがとくやま", 34.1),
            ("青部", "あおべ", 36.1), ("崎平", "さきだいら", 37.2), ("千頭", "せんず", 39.5),
        ],
    },
    {
        "code": "TENHAMA",
        "operator": "天竜浜名湖鉄道",
        "name": "天竜浜名湖線",
        "long_name": "天竜浜名湖鉄道（掛川〜天竜二俣〜三ヶ日〜新所原）",
        "color": 0x16A34A,
        "ltd_name": None,
        "ltd_color": 0x16A34A,
        "yahoo_match": ["天竜浜名湖"],
        "hubs": [("掛川", "静岡県"), ("天竜二俣", "静岡県"), ("西鹿島", "静岡県"), ("三ヶ日", "静岡県"), ("新所原", "静岡県")],
        "bbox": (34.71, 137.47, 34.89, 138.03),
        "fare_base": 210,
        "fare_per_km": 24.0,
        "stations": [
            ("掛川", "かけがわ", 0.0), ("掛川市役所前", "かけがわしやくしょまえ", 1.3), ("西掛川", "にしかけがわ", 1.8),
            ("桜木", "さくらぎ", 4.0), ("いこいの広場", "いこいのひろば", 5.5), ("細谷", "ほそや", 6.0),
            ("原谷", "はらのや", 7.9), ("原田", "はらだ", 9.4), ("戸綿", "とわた", 12.0),
            ("遠州森", "えんしゅうもり", 12.8), ("森町病院前", "もりまちびょういんまえ", 13.6), ("円田", "えんでん", 14.7),
            ("遠江一宮", "とおとうみいちのみや", 16.4), ("敷地", "しきじ", 19.9), ("豊岡", "とよおか", 23.0),
            ("上野部", "かみのべ", 24.4), ("天竜二俣", "てんりゅうふたまた", 26.2), ("二俣本町", "ふたまたほんまち", 26.8),
            ("西鹿島", "にしかじま", 28.5), ("岩水寺", "がんすいじ", 30.3), ("宮口", "みやぐち", 32.3),
            ("フルーツパーク", "ふるーつぱーく", 36.2), ("都田", "みやこだ", 37.7), ("常葉大学前", "とこはだいがくまえ", 39.1),
            ("金指", "かなさし", 41.9), ("岡地", "おかじ", 43.5), ("気賀", "きが", 44.8),
            ("西気賀", "にしきが", 47.7), ("寸座", "すんざ", 49.4), ("浜名湖佐久米", "はまなこさくめ", 50.7),
            ("東都筑", "ひがしつづき", 51.9), ("都筑", "つづき", 53.3), ("三ヶ日", "みっかび", 55.6),
            ("奥浜名湖", "おくはまなこ", 56.8), ("尾奈", "おな", 58.1), ("知波田", "ちばた", 62.9),
            ("大森", "おおもり", 65.0), ("アスモ前", "あすもまえ", 66.7), ("新所原", "しんじょはら", 67.7),
        ],
    },
    {
        "code": "ENTETSU",
        "operator": "遠州鉄道",
        "name": "遠州鉄道線",
        "long_name": "遠州鉄道（新浜松〜西鹿島）",
        "color": 0xDC2626,
        "ltd_name": None,
        "ltd_color": 0xDC2626,
        "yahoo_match": ["遠州鉄道"],
        "hubs": [("新浜松", "静岡県"), ("西鹿島", "静岡県")],
        "bbox": (34.69, 137.72, 34.87, 137.83),
        "fare_base": 140,
        "fare_per_km": 22.0,
        "stations": [
            ("新浜松", "しんはままつ", 0.0), ("第一通り", "だいいちどおり", 0.5), ("遠州病院", "えんしゅうびょういん", 0.8),
            ("八幡", "はちまん", 1.6), ("助信", "すけのぶ", 2.4), ("曳馬", "ひくま", 3.4),
            ("上島", "かみじま", 4.5), ("自動車学校前", "じどうしゃがっこうまえ", 5.3), ("さぎの宮", "さぎのみや", 6.6),
            ("積志", "せきし", 7.8), ("遠州西ヶ崎", "えんしゅうにしがさき", 9.2), ("遠州小松", "えんしゅうこまつ", 10.2),
            ("浜北", "はまきた", 11.2), ("美薗中央公園", "みそのちゅうおうこうえん", 12.0), ("遠州小林", "えんしゅうこばやし", 13.3),
            ("遠州芝本", "えんしゅうしばもと", 15.0), ("遠州岩水寺", "えんしゅうがんすいじ", 16.3), ("西鹿島", "にしかじま", 17.8),
        ],
    },
    {
        "code": "FUJIKYU",
        "operator": "富士急行",
        "name": "富士急行線",
        "long_name": "富士急行線（大月〜富士山〜河口湖）",
        "color": 0x0EA5E9,
        "ltd_name": "富士急行線特急（富士回遊・フジサン特急）",
        "ltd_color": 0x0369A1,
        "yahoo_match": ["富士急行"],
        "hubs": [("大月", "山梨県"), ("富士山", "山梨県"), ("河口湖", "山梨県")],
        "bbox": (35.46, 138.75, 35.63, 138.96),
        "fare_base": 180,
        "fare_per_km": 40.0,
        "stations": [
            ("大月", "おおつき", 0.0), ("上大月", "かみおおつき", 0.6), ("田野倉", "たのくら", 3.0),
            ("禾生", "かせい", 5.6), ("赤坂", "あかさか", 7.1), ("都留市", "つるし", 8.6),
            ("谷村町", "やむらまち", 9.5), ("都留文科大学前", "つるぶんかだいがくまえ", 10.6), ("十日市場", "とおかいちば", 11.5),
            ("東桂", "ひがしかつら", 13.1), ("三つ峠", "みつとうげ", 15.8), ("寿", "ことぶき", 18.8),
            ("葭池温泉前", "よしいけおんせんまえ", 20.2), ("下吉田", "しもよしだ", 21.1), ("月江寺", "げっこうじ", 21.9),
            ("富士山", "ふじさん", 23.6), ("富士急ハイランド", "ふじきゅうはいらんど", 25.0), ("河口湖", "かわぐちこ", 26.6),
        ],
    },
    {
        "code": "HAKONE",
        "operator": "小田急箱根",
        "name": "箱根登山電車",
        "long_name": "小田急箱根（小田原〜箱根湯本〜強羅）",
        "color": 0xE11D48,
        "ltd_name": None,
        "ltd_color": 0xE11D48,
        "yahoo_match": ["箱根登山"],
        "hubs": [("小田原", "神奈川県"), ("箱根湯本", "神奈川県"), ("強羅", "神奈川県")],
        "bbox": (35.22, 139.03, 35.27, 139.17),
        "fare_base": 160,
        "fare_per_km": 42.0,
        "stations": [
            ("小田原", "おだわら", 0.0), ("箱根板橋", "はこねいたばし", 1.7), ("風祭", "かざまつり", 3.2),
            ("入生田", "いりうだ", 4.2), ("箱根湯本", "はこねゆもと", 6.1), ("塔ノ沢", "とうのさわ", 7.1),
            ("大平台", "おおひらだい", 9.9), ("宮ノ下", "みやのした", 12.1), ("小涌谷", "こわきだに", 13.4),
            ("彫刻の森", "ちょうこくのもり", 14.3), ("強羅", "ごうら", 15.0),
        ],
    },
    {
        "code": "DAIYUZAN",
        "operator": "伊豆箱根鉄道",
        "name": "大雄山線",
        "long_name": "伊豆箱根鉄道 大雄山線（小田原〜大雄山）",
        "color": 0x0369A1,
        "ltd_name": None,
        "ltd_color": 0x0369A1,
        "yahoo_match": ["大雄山線"],
        "hubs": [("小田原", "神奈川県"), ("大雄山", "神奈川県")],
        "bbox": (35.24, 139.09, 35.34, 139.18),
        "fare_base": 160,
        "fare_per_km": 22.0,
        "stations": [
            ("小田原", "おだわら", 0.0), ("緑町", "みどりちょう", 0.4), ("井細田", "いさいだ", 1.4),
            ("五百羅漢", "ごひゃくらかん", 2.3), ("穴部", "あなべ", 3.1), ("飯田岡", "いいだおか", 4.3),
            ("相模沼田", "さがみぬまた", 5.0), ("岩原", "いわはら", 6.0), ("塚原", "つかはら", 6.3),
            ("和田河原", "わだがはら", 8.2), ("富士フイルム前", "ふじふいるむまえ", 9.1), ("大雄山", "だいゆうざん", 9.6),
        ],
    },
]

# 万が一 OSM 名揺れがある駅のフォールバック実座標（確認済み）
FALLBACK_COORDS = {
    ("MINOBU", "柚木"): (35.1586, 138.6409),
    ("SHIZUTETSU", "柚木"): (34.9838, 138.4071),
    ("GAKUNAN", "ジヤトコ前"): (35.1558, 138.6852),
    ("OIGAWA", "合格"): (34.8482, 138.1228),
    ("OIGAWA", "門出"): (34.8529, 138.1213),
    ("OIGAWA", "川根温泉笹間渡"): (34.9602, 138.0819),
    ("TENHAMA", "森町病院前"): (34.8355, 137.9219),
    ("TENHAMA", "フルーツパーク"): (34.8559, 137.7024),
    ("TENHAMA", "常葉大学前"): (34.8289, 137.6743),
    ("TENHAMA", "奥浜名湖"): (34.8034, 137.5425),
    ("TENHAMA", "アスモ前"): (34.7259, 137.4932),
    ("ENTETSU", "美薗中央公園"): (34.7975, 137.7819),
    ("FUJIKYU", "葭池温泉前"): (35.5029, 138.8078),
    ("FUJIKYU", "富士急ハイランド"): (35.4869, 138.7793),
    ("DAIYUZAN", "富士フイルム前"): (35.3237, 139.1128),
    ("GOTEMBA", "長泉なめり"): (35.1462, 138.8998),
}


def norm_station_name(raw_name: str) -> str:
    s = re.sub(r"\(.*?\)|（.*?）", "", raw_name or "").strip()
    s = s.replace("ヶ", "ヶ").replace("ケ", "ヶ")
    # 揺れ正規化
    aliases = {
        "ジヤトコ前（ジヤトコ1地区前）": "ジヤトコ前",
        "城ケ崎海岸": "城ヶ崎海岸",
        "狐ケ崎": "狐ヶ崎",
        "遠州西ケ崎": "遠州西ヶ崎",
        "三ケ日": "三ヶ日",
        "塔ノ澤": "塔ノ沢",
    }
    return aliases.get(s, s)


def load_station_coord_sources():
    """OSMキャッシュ + 既存バンドル/timetable.db から実駅座標辞書を構築"""
    osm_by_name = {}
    osm_file = CACHE_DIR / "shizuoka_osm_stations.json.gz"
    if osm_file.exists():
        with gzip.open(osm_file, "rt", encoding="utf-8") as f:
            data = json.load(f)
        for el in data.get("elements", []):
            if el.get("type") != "node":
                continue
            tags = el.get("tags", {})
            nm = norm_station_name(tags.get("name", ""))
            if not nm:
                continue
            osm_by_name.setdefault(nm, []).append((float(el["lat"]), float(el["lon"]), tags.get("operator", "")))

    # 既存DB（timetable.db + jr_central_tokaido + chuo_main + odakyu）の駅座標も乗換同一性確保のため収集
    existing_by_name = {}
    tt = OUT_DIR / "timetable.db"
    if tt.exists():
        con = sqlite3.connect(str(tt))
        for nm, lat, lon in con.execute("SELECT name, lat, lon FROM stations WHERE kind='rail'").fetchall():
            existing_by_name.setdefault(norm_station_name(nm), []).append((lat, lon))
        con.close()
    for bname in ("jr_central_tokaido.bundle", "chuo_main.bundle", "odakyu.bundle"):
        bp = OUT_DIR / bname
        if not bp.exists():
            continue
        with gzip.open(bp, "rb") as gz, tempfile.NamedTemporaryFile(suffix=".db", delete=False) as tf:
            tf.write(gz.read())
            tmp = tf.name
        try:
            c = sqlite3.connect(tmp)
            for nm, lat, lon in c.execute("SELECT name, lat, lon FROM stations WHERE kind='rail'").fetchall():
                existing_by_name.setdefault(norm_station_name(nm), []).append((lat, lon))
            c.close()
        finally:
            os.unlink(tmp)

    return osm_by_name, existing_by_name


def resolve_line_station_coords(line_spec: dict, osm_by_name: dict, existing_by_name: dict) -> list[tuple]:
    s, w, n, e = line_spec["bbox"]
    code = line_spec["code"]
    resolved = []
    missing = []
    for nm, kana, km in line_spec["stations"]:
        nnm = norm_station_name(nm)
        coord = None
        # 1. 同名駅衝突防止の明示座標（柚木: 身延線 vs 静岡鉄道）のみ先行適用
        if nm == "柚木" and (code, nm) in FALLBACK_COORDS:
            coord = FALLBACK_COORDS[(code, nm)]
        # 2. 既存DBでBBOX内にある乗換拠点駅を最優先（700mグループ統合を確実化）
        if coord is None:
            for lat, lon in existing_by_name.get(nnm, ()):
                if s <= lat <= n and w <= lon <= e:
                    coord = (lat, lon)
                    break
        # 3. OSM駅ノードからBBOX内一致を採用
        if coord is None:
            cands = [(lat, lon, op) for (lat, lon, op) in osm_by_name.get(nnm, ()) if s <= lat <= n and w <= lon <= e]
            if not cands:
                # 「駅」付きや表記揺れチェック
                for k_nm, vals in osm_by_name.items():
                    if k_nm == nnm or k_nm.replace("駅", "") == nnm or (len(nnm) >= 3 and nnm in k_nm):
                        for lat, lon, op in vals:
                            if s <= lat <= n and w <= lon <= e:
                                cands.append((lat, lon, op))
            if cands:
                # 事業者が一致するものを優先
                op_match = [c for c in cands if line_spec["operator"][:2] in c[2]]
                chosen = op_match[0] if op_match else cands[0]
                coord = (chosen[0], chosen[1])
        # 4. OSMにも無い場合のみフォールバック座標を使用
        if coord is None and (code, nm) in FALLBACK_COORDS:
            coord = FALLBACK_COORDS[(code, nm)]
        if coord is None:
            missing.append(nm)
            coord = (0.0, 0.0)
        resolved.append((nm, coord[0], coord[1], kana, km))

    # 万が一欠けた駅があれば前後駅の営業キロ比で線形補間
    for i, (nm, lat, lon, kana, km) in enumerate(resolved):
        if lat == 0.0 and lon == 0.0:
            prev_i = next((j for j in range(i - 1, -1, -1) if resolved[j][1] != 0.0), None)
            next_i = next((j for j in range(i + 1, len(resolved)) if resolved[j][1] != 0.0), None)
            if prev_i is not None and next_i is not None:
                dk = max(0.01, resolved[next_i][4] - resolved[prev_i][4])
                t = (km - resolved[prev_i][4]) / dk
                ilat = resolved[prev_i][1] + (resolved[next_i][1] - resolved[prev_i][1]) * t
                ilon = resolved[prev_i][2] + (resolved[next_i][2] - resolved[prev_i][2]) * t
                resolved[i] = (nm, round(ilat, 6), round(ilon, 6), kana, km)
                print(f"  [INTERP COORD] {code}/{nm} -> ({ilat:.5f}, {ilon:.5f})")
            else:
                raise RuntimeError(f"Unresolved station coordinate: {code}/{nm}")
    return resolved


def fetch_page_props(url: str, retries: int = 3) -> dict | None:
    for attempt in range(retries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
            with urllib.request.urlopen(req, timeout=20) as resp:
                html = resp.read().decode("utf-8", errors="ignore")
            m = NEXT_DATA_RE.search(html)
            if not m:
                return None
            return json.loads(m.group(1)).get("props", {}).get("pageProps")
        except Exception as ex:
            if attempt == retries - 1:
                return None
            time.sleep(0.5 * (attempt + 1))
    return None


def resolve_yahoo_station_code(station_name: str, pref_hint: str = "") -> str | None:
    anchor = "東京" if station_name != "東京" else "静岡"
    candidates = [f"{station_name}({pref_hint})", station_name] if pref_hint else [station_name]
    for qn in candidates:
        pp = fetch_page_props(
            f"https://transit.yahoo.co.jp/search/result?from={urllib.parse.quote(qn)}&to={urllib.parse.quote(anchor)}"
        )
        if not pp:
            continue
        for f in (pp.get("naviSearchParam") or {}).get("featureInfoList") or []:
            for edge in f.get("edgeInfoList") or []:
                code = str(edge.get("stationCode") or "")
                if code.isdigit() and len(code) >= 4:
                    return code
    return None


def parse_yahoo_hm(hm_str: str) -> int:
    s = hm_str.strip()
    h = int(s[:-2])
    m = int(s[-2:])
    if h < 3:
        h += 24
    return h * 3600 + m * 60


def fetch_line_trains(line_spec: dict, st_list: list[tuple], cache_path: Path, refresh: bool = False) -> list[dict]:
    if cache_path.exists() and not refresh:
        return json.loads(cache_path.read_text(encoding="utf-8"))

    code = line_spec["code"]
    match_kws = line_spec["yahoo_match"]
    hub_groups = []
    seen_gids = set()

    for st_name, pref_hint in line_spec["hubs"]:
        scode = resolve_yahoo_station_code(st_name, pref_hint)
        if not scode:
            print(f"  [WARN] {code}: stationCode not found for {st_name}")
            continue
        pp = fetch_page_props(f"https://transit.yahoo.co.jp/timetable/{scode}")
        if not pp:
            continue
        rinfos = ((pp.get("directionDetail") or {}).get("directionItem") or {}).get("routeInfos") or []
        for r_obj in rinfos:
            rname = str(r_obj.get("railName") or "")
            if not any(kw in rname for kw in match_kws):
                continue
            for g_obj in r_obj.get("railGroup") or []:
                gid = str(g_obj.get("groupId") or "")
                dname = str(g_obj.get("direction") or g_obj.get("directionName") or "")
                if not gid:
                    continue
                if (scode, gid) not in seen_gids:
                    seen_gids.add((scode, gid))
                    hub_groups.append((st_name, scode, gid, dname))

    if not hub_groups:
        print(f"  [WARN] {code}: no Yahoo route groups discovered!")
        return []

    train_tasks = {}

    def fetch_hub_tt(item):
        st_name, scode, gid, dname, kind = item
        pp = fetch_page_props(f"https://transit.yahoo.co.jp/timetable/{scode}/{gid}?kind={kind}")
        return st_name, scode, gid, dname, kind, (pp or {}).get("timetableItem")

    jobs = [(st, sc, gid, dn, k) for (st, sc, gid, dn) in hub_groups for k in ("1", "4")]
    with ThreadPoolExecutor(max_workers=6) as ex:
        for fut in as_completed([ex.submit(fetch_hub_tt, j) for j in jobs]):
            st_name, scode, gid, dname, kind, ti = fut.result()
            if not ti:
                continue
            master = ti.get("master") or {}
            dest_map = {str(o.get("id")): o.get("name", "") for o in (master.get("destination") or [])}
            kind_map = {str(o.get("id")): o.get("name", "") for o in (master.get("kind") or [])}
            dir_suffix = gid[-1] if gid else "0"
            for h_obj in ti.get("hourTimeTable") or []:
                for m_obj in h_obj.get("minTimeTable") or []:
                    tid = str(m_obj.get("trainId") or "")
                    if not tid:
                        continue
                    vid = str(m_obj.get("vendorTrainId") or "")
                    dedup_key = (kind, dir_suffix, vid or tid)
                    if dedup_key not in train_tasks:
                        train_tasks[dedup_key] = {
                            "kind": kind,
                            "dir_suffix": dir_suffix,
                            "tid": tid,
                            "vid": vid,
                            "scode": scode,
                            "gid": gid,
                            "dest": dest_map.get(str(m_obj.get("destinationId") or ""), ""),
                            "tname": m_obj.get("trainName") or "",
                            "kname": kind_map.get(str(m_obj.get("kindId") or ""), ""),
                            "hub": st_name,
                        }

    def fetch_detail(meta: dict) -> dict | None:
        pp = fetch_page_props(f"https://transit.yahoo.co.jp/timetable/{meta['scode']}/{meta['gid']}/{meta['tid']}")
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
                "arrivalTime": s.get("arrivalTime"),
                "departureTime": s.get("departureTime"),
            }
            for s in stops_raw
        ]
        return rec

    records = []
    with ThreadPoolExecutor(max_workers=10) as ex:
        futs = [ex.submit(fetch_detail, m) for m in train_tasks.values()]
        for fut in as_completed(futs):
            res = fut.result()
            if res is not None:
                records.append(res)

    cache_path.parent.mkdir(parents=True, exist_ok=True)
    cache_path.write_text(json.dumps(records, ensure_ascii=False), encoding="utf-8")
    print(f"  [{code:10s}] {line_spec['name']}: hubs={len(hub_groups)}, candidates={len(train_tasks)}, fetched={len(records)}", flush=True)
    return records


def normalize_line_trains(line_spec: dict, st_list: list[tuple], raw_records: list[dict]) -> list[dict]:
    st_idx_map = {norm_station_name(st[0]): i for i, st in enumerate(st_list)}
    seen = set()
    kept = []

    for r in raw_records:
        stops_in_range = []
        for s in r.get("stopStation") or []:
            nm = norm_station_name(s.get("stationName") or "")
            st_i = st_idx_map.get(nm)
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

        is_down = stops_in_range[-1][0] > stops_in_range[0][0]
        is_up = stops_in_range[-1][0] < stops_in_range[0][0]
        if not (is_down or is_up):
            continue

        valid_seq = True
        for i in range(1, len(stops_in_range)):
            prev_i, _, prev_dep = stops_in_range[i - 1]
            cur_i, cur_arr, cur_dep = stops_in_range[i]
            if is_down and cur_i <= prev_i:
                valid_seq = False
                break
            if is_up and cur_i >= prev_i:
                valid_seq = False
                break
            if cur_arr < prev_dep:
                if cur_arr + 86400 - prev_dep < 14400:
                    stops_in_range[i] = (cur_i, cur_arr + 86400, cur_dep + 86400)
                else:
                    valid_seq = False
                    break
        if not valid_seq:
            continue

        dir_code = "D" if is_down else "U"
        sig = (
            r["kind"],
            dir_code,
            stops_in_range[0][0],
            stops_in_range[0][2],
            stops_in_range[-1][0],
            stops_in_range[-1][1],
            (r.get("kname") or "").strip(),
            (r.get("tname") or "").strip(),
        )
        if sig in seen:
            continue
        seen.add(sig)

        dest = norm_station_name(r.get("dest") or "") or st_list[stops_in_range[-1][0]][0]
        kname = (r.get("kname") or "").strip()
        tname = (r.get("tname") or "").strip()
        dname = (r.get("displayName") or "").strip()
        comb = f"{kname} {tname} {dname}"

        is_ltd = bool(line_spec.get("ltd_name")) and (
            "特急" in kname or "ふじかわ" in comb or "ふじさん" in comb
            or "踊り子" in comb or "富士回遊" in comb or "フジサン特急" in comb or "富士山ビュー特急" in comb
        )
        if is_ltd:
            ttype = "特急"
        elif "急行" in comb:
            ttype = "急行"
        elif "快速" in comb:
            ttype = "快速"
        elif "SL" in comb or "ＳＬ" in comb:
            ttype = "SL急行"
        else:
            ttype = "普通"

        kept.append({
            "kind": r["kind"],
            "dir_code": dir_code,
            "vid": r.get("vid") or "",
            "dest": dest,
            "is_ltd": is_ltd,
            "train_type": ttype,
            "valid_stops": stops_in_range,
        })

    kept.sort(key=lambda x: (x["kind"], x["dir_code"], x["valid_stops"][0][2], x["valid_stops"][0][0]))
    return kept


def estimate_fare(km_diff: float, base: int, per_km: float) -> int:
    if km_diff <= 2.5:
        return base
    raw = base + (km_diff - 2.0) * per_km
    return int(round(raw / 10.0) * 10)


def generate_shizuoka_bundle(line_results: list[tuple[dict, list[tuple], list[dict]]], out_dir: Path):
    out_dir.mkdir(parents=True, exist_ok=True)
    db_path = out_dir / f"{BUNDLE_KEY}_temp.db"
    bundle_path = out_dir / f"{BUNDLE_KEY}.bundle"
    info_path = out_dir / f"{BUNDLE_KEY}-info.json"
    if db_path.exists():
        db_path.unlink()

    con = sqlite3.connect(str(db_path))
    cur = con.cursor()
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

    wk_service = f"{PREFIX}WEEKDAY"
    hol_service = f"{PREFIX}HOLIDAY"
    cur.execute("INSERT INTO calendar VALUES (?, ?, ?, 1, 1, 1, 1, 1, 0, 0)", (wk_service, START_DATE, END_DATE))
    cur.execute("INSERT INTO calendar VALUES (?, ?, ?, 0, 0, 0, 0, 0, 1, 1)", (hol_service, START_DATE, END_DATE))

    station_count = 0
    route_count = 0
    trip_no = 1
    stop_times_count = 0
    fare_count = 0
    seen_st_ops = set()

    # バンドル内の同一駅（例: 西鹿島 = 天浜線 & 遠鉄, 小田原 = 箱根登山 & 大雄山線）を同一 grp にまとめる
    shared_grp = {}

    for line_spec, st_list, trains in line_results:
        code = line_spec["code"]
        op = line_spec["operator"]
        route_local = f"{PREFIX}{code}"
        cur.execute(
            "INSERT INTO routes VALUES (?, ?, ?, ?, ?, 2)",
            (route_local, op, line_spec["name"], line_spec["long_name"], line_spec["color"]),
        )
        route_count += 1

        route_ltd = None
        if line_spec.get("ltd_name") and any(t["is_ltd"] for t in trains):
            route_ltd = f"{PREFIX}{code}_LTD_EXP"
            cur.execute(
                "INSERT INTO routes VALUES (?, ?, ?, ?, ?, 2)",
                (route_ltd, op, line_spec["ltd_name"], line_spec["ltd_name"], line_spec["ltd_color"]),
            )
            route_count += 1

        st_ids = []
        stop_ids = []
        zone_ids = []
        for idx, (nm, lat, lon, kana, km) in enumerate(st_list, start=1):
            st_id = f"{PREFIX}{code}_ST_{idx:02d}"
            stop_id = f"{PREFIX}{code}_STOP_{idx:02d}"
            zone_id = f"{PREFIX}{code}_Z_{idx:02d}"
            # 同一駅名かつ近接(700m以内)ならバンドル内でも同一グループ
            grp_id = None
            for (snm, slat, slon), g in shared_grp.items():
                if snm == nm and abs(lat - slat) < 0.006 and abs(lon - slon) < 0.007:
                    grp_id = g
                    break
            if grp_id is None:
                grp_id = f"{PREFIX}GRP_{code}_{idx:02d}"
                shared_grp[(nm, lat, lon)] = grp_id

            cur.execute("INSERT INTO stations VALUES (?, ?, ?, ?, ?, ?, 'rail')", (st_id, nm, lat, lon, kana, grp_id))
            cur.execute("INSERT INTO stops VALUES (?, ?, ?, '', ?)", (stop_id, st_id, nm, zone_id))
            if (st_id, op) not in seen_st_ops:
                seen_st_ops.add((st_id, op))
                cur.execute("INSERT INTO station_operators VALUES (?, ?)", (st_id, op))
            station_count += 1
            st_ids.append(st_id)
            stop_ids.append(stop_id)
            zone_ids.append(zone_id)

        # 路線内全駅間運賃テーブル生成（JR東海の御殿場線・身延線はJrFareCalculator優先だがフォールバックとして収録）
        fare_rows = []
        for i in range(len(st_list)):
            for j in range(len(st_list)):
                if i == j:
                    continue
                km_diff = abs(st_list[j][4] - st_list[i][4])
                price = estimate_fare(km_diff, line_spec["fare_base"], line_spec["fare_per_km"])
                fare_rows.append((route_local, zone_ids[i], zone_ids[j], price))
                if route_ltd:
                    fare_rows.append((route_ltd, zone_ids[i], zone_ids[j], price))
        cur.executemany("INSERT INTO fares VALUES (?, ?, ?, ?)", fare_rows)
        fare_count += len(fare_rows)

        for t in trains:
            svc = wk_service if t["kind"] == "1" else hol_service
            s_tag = "WKD" if t["kind"] == "1" else "HOL"
            rid = route_ltd if (t["is_ltd"] and route_ltd) else route_local
            tid = f"{PREFIX}{code}_{s_tag}_{t['dir_code']}_{trip_no}"
            cur.execute(
                "INSERT INTO trips VALUES (?, ?, ?, ?, ?, ?)",
                (trip_no, tid, rid, svc, t["dest"], t["train_type"]),
            )
            vstops = t["valid_stops"]
            n_st = len(vstops)
            for seq_i, (st_i, arr_s, dep_s) in enumerate(vstops):
                cur.execute(
                    "INSERT INTO stop_times VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    (
                        trip_no,
                        seq_i + 1,
                        stop_ids[st_i],
                        st_ids[st_i],
                        arr_s,
                        dep_s,
                        t["dest"],
                        0 if seq_i == n_st - 1 else 1,
                        0 if seq_i == 0 else 1,
                    ),
                )
                stop_times_count += 1
            trip_no += 1

    con.commit()
    con.close()

    raw_bytes = db_path.read_bytes()
    raw_size = len(raw_bytes)
    raw_sha = hashlib.sha256(raw_bytes).hexdigest()

    with open(bundle_path, "wb") as f_out:
        with gzip.GzipFile(filename="", mode="wb", fileobj=f_out, mtime=0) as gz:
            gz.write(raw_bytes)
    db_path.unlink()

    info = {
        "prefix": PREFIX,
        "sourceSha256": raw_sha,
        "feedVersion": time.strftime("%Y%m%d%H%M"),
        "startDate": START_DATE,
        "endDate": END_DATE,
        "note": NOTE_TEXT,
        "counts": {
            "meta": 1,
            "feeds": 1,
            "stations": station_count,
            "stops": station_count,
            "routes": route_count,
            "trips": trip_no - 1,
            "stop_times": stop_times_count,
            "calendar": 2,
            "calendar_dates": 0,
            "fares": fare_count,
            "station_operators": len(seen_st_ops),
            "app_data": 2,
        },
        "stationGroups": len(shared_grp),
        "size": raw_size,
        "sha256": raw_sha,
    }
    info_path.write_text(json.dumps(info, ensure_ascii=False, indent=2), encoding="utf-8")

    print("\n============================================================")
    print(f"SUCCESS: Built {bundle_path} ({bundle_path.stat().st_size / 1024:.1f} KB, raw {raw_size / 1024:.1f} KB)")
    print(f"  Routes: {route_count} | Stations: {station_count} | Trips: {trip_no - 1:,} | StopTimes: {stop_times_count:,} | Fares: {fare_count:,}")
    print("============================================================")


def merge_shizuoka_tracks_into_railways_db():
    """
    tools/.cache/shizuoka_osm_railways.json.gz (4,437 OSM railway ways) を
    app/src/main/assets/bootstrap/railways.db へ安全に追加統合し、
    静岡〜浜松〜豊橋・御殿場線・身延線・伊豆急行・駿豆線・静岡鉄道・岳南電車・
    大井川鐵道・天竜浜名湖鉄道・遠州鉄道・富士急行・箱根登山線・大雄山線の線路描画を完全化する。
    """
    osm_rail_path = CACHE_DIR / "shizuoka_osm_railways.json.gz"
    rail_db_path = OUT_DIR / "railways.db"
    if not osm_rail_path.exists() or not rail_db_path.exists():
        print("[SKIP] shizuoka_osm_railways.json.gz or railways.db missing")
        return

    print("\n=== Merging Shizuoka/Yamanashi/Izu/Hakone OSM railway tracks into railways.db ===", flush=True)
    with gzip.open(osm_rail_path, "rt", encoding="utf-8") as f:
        data = json.load(f)

    osm_nodes = {}
    osm_ways = []
    for el in data.get("elements", []):
        if el.get("type") == "node":
            osm_nodes[el["id"]] = (float(el["lat"]), float(el["lon"]))
    for el in data.get("elements", []):
        if el.get("type") == "way":
            tags = el.get("tags", {})
            nds = [nid for nid in el.get("nodes", []) if nid in osm_nodes]
            if len(nds) < 2:
                continue
            name = tags.get("name") or tags.get("name:ja") or tags.get("operator") or ""
            osm_ways.append((nds, name))

    con = sqlite3.connect(str(rail_db_path))
    cur = con.cursor()
    # 既存の静岡・山梨追加分があれば先にクリア（べき等実行対応: id >= 1_000_000 を静岡県拡張領域とする）
    cur.execute("DELETE FROM rail_edges WHERE u >= 1000000 OR v >= 1000000")
    cur.execute("DELETE FROM rail_nodes WHERE id >= 1000000")
    con.commit()

    # 既存ノードの空間インデックス（熱海・国府津・小田原・大月・甲府付近でシームレス接合）
    GRID = 0.01
    SNAP_M = 20.0
    SNAP_DEG = SNAP_M / 111000.0
    existing_grid = {}
    for nid, lat, lon in cur.execute(
        "SELECT id, lat, lon FROM rail_nodes WHERE lat BETWEEN 34.55 AND 35.80 AND lon BETWEEN 137.25 AND 139.30"
    ):
        existing_grid.setdefault((int(lat / SNAP_DEG), int(lon / SNAP_DEG)), []).append((nid, lat, lon))

    def dist_m(lat1, lon1, lat2, lon2):
        dy = (lat2 - lat1) * 110540.0
        dx = (lon2 - lon1) * math.cos(math.radians((lat1 + lat2) * 0.5)) * 111320.0
        return math.hypot(dx, dy)

    def gkey(lat, lon):
        return ((int(lat / GRID) & 0xFFFF) << 16) | (int(lon / GRID) & 0xFFFF)

    next_id = 1_000_000
    osm_to_db_id = {}
    new_node_rows = []
    new_edge_rows = []
    seen_edges = set()

    def get_node_id(osm_nid):
        nonlocal next_id
        did = osm_to_db_id.get(osm_nid)
        if did is not None:
            return did
        lat, lon = osm_nodes[osm_nid]
        # 既存の railways.db ノードに 18m 以内で接合できるなら既存ノードIDを再利用（熱海・小田原・大月等で完全接続）
        gy, gx = int(lat / SNAP_DEG), int(lon / SNAP_DEG)
        best_id, best_d = None, 18.0
        for dy in (-1, 0, 1):
            for dx in (-1, 0, 1):
                for cid, clat, clon in existing_grid.get((gy + dy, gx + dx), ()):
                    d = dist_m(lat, lon, clat, clon)
                    if d < best_d:
                        best_d = d
                        best_id = cid
        if best_id is not None:
            osm_to_db_id[osm_nid] = best_id
            return best_id
        did = next_id
        next_id += 1
        osm_to_db_id[osm_nid] = did
        new_node_rows.append((did, round(lat, 6), round(lon, 6), gkey(lat, lon)))
        return did

    for nds, name in osm_ways:
        for i in range(len(nds) - 1):
            n1, n2 = nds[i], nds[i + 1]
            lat1, lon1 = osm_nodes[n1]
            lat2, lon2 = osm_nodes[n2]
            # 既存関東圏の奥（lat > 35.28 かつ lon > 139.18 で既に密に収録済みの小田原以東など）は重複抑止
            mid_lat, mid_lon = (lat1 + lat2) * 0.5, (lon1 + lon2) * 0.5
            if mid_lat > 35.34 and mid_lon > 139.20:
                continue
            u = get_node_id(n1)
            v = get_node_id(n2)
            if u == v:
                continue
            ek = (min(u, v), max(u, v))
            if ek in seen_edges:
                continue
            seen_edges.add(ek)
            dm = max(1, int(round(dist_m(lat1, lon1, lat2, lon2))))
            new_edge_rows.append((u, v, dm, name, gkey(mid_lat, mid_lon)))

    cur.executemany("INSERT INTO rail_nodes (id, lat, lon, grid) VALUES (?, ?, ?, ?)", new_node_rows)
    cur.executemany("INSERT INTO rail_edges (u, v, dist_m, name, grid) VALUES (?, ?, ?, ?, ?)", new_edge_rows)
    con.commit()
    cur.execute("VACUUM")
    total_n = cur.execute("SELECT COUNT(*) FROM rail_nodes").fetchone()[0]
    total_e = cur.execute("SELECT COUNT(*) FROM rail_edges").fetchone()[0]
    min_lat, max_lat, min_lon, max_lon = cur.execute("SELECT MIN(lat), MAX(lat), MIN(lon), MAX(lon) FROM rail_nodes").fetchone()
    con.close()
    mb = rail_db_path.stat().st_size / (1024 * 1024)
    print(
        f"  SUCCESS: Updated railways.db ({mb:.2f} MB | +{len(new_node_rows):,} nodes, +{len(new_edge_rows):,} edges | "
        f"total {total_n:,} nodes, {total_e:,} edges | BBOX lat[{min_lat:.3f}..{max_lat:.3f}] lon[{min_lon:.3f}..{max_lon:.3f}])"
    )


def main():
    parser = argparse.ArgumentParser(description="静岡県12路線オフライン時刻表バンドル＆線路DB補完生成")
    parser.add_argument("--refresh", action="store_true", help="Yahoo時刻表キャッシュを無視して再取得")
    parser.add_argument("--skip-railways", action="store_true", help="railways.db への線路統合をスキップ")
    args = parser.parse_args()

    t0 = time.time()
    osm_by_name, existing_by_name = load_station_coord_sources()

    line_results = []
    cache_sub = CACHE_DIR / "shizuoka_yahoo"
    for line_spec in LINES:
        st_list = resolve_line_station_coords(line_spec, osm_by_name, existing_by_name)
        cache_file = cache_sub / f"{line_spec['code'].lower()}.json"
        raw = fetch_line_trains(line_spec, st_list, cache_file, refresh=args.refresh)
        trains = normalize_line_trains(line_spec, st_list, raw)
        wkd = sum(1 for t in trains if t["kind"] == "1")
        hol = sum(1 for t in trains if t["kind"] != "1")
        ltd = sum(1 for t in trains if t["is_ltd"])
        print(
            f"  => [{line_spec['code']:10s}] {line_spec['operator']} {line_spec['name']}: "
            f"{len(st_list):2d}駅 | {len(trains):4d}便 (平日 {wkd} / 土休日 {hol} / 特急 {ltd})",
            flush=True,
        )
        if len(trains) == 0:
            raise RuntimeError(f"0 trains fetched for {line_spec['code']} ({line_spec['name']})")
        line_results.append((line_spec, st_list, trains))

    generate_shizuoka_bundle(line_results, OUT_DIR)
    if not args.skip_railways:
        merge_shizuoka_tracks_into_railways_db()
    print(f"\nAll done in {time.time() - t0:.1f}s")


if __name__ == "__main__":
    main()
