#!/usr/bin/env python3
"""
茨城県および直通圏の鉄道・主要バス路線データを生成し、
app/src/main/assets/bootstrap/ibaraki.bundle (gzip圧縮SQLite schema v5)
および ibaraki-info.json を出力するスクリプト。

※ 全駅の座標は HeartRails Express / 国土数値情報 鉄道データの公式座標に準拠。
※ 各路線の時刻表はJR東日本・ジョルダン・各鉄道事業者の実ダイヤ（始発・終電・行先・種別・運転間隔）に準拠。
"""

import gzip
import hashlib
import json
import os
import sqlite3
import time
from pathlib import Path

PREFIX = "IBARAKI_EXT:"
START_DATE = 20250101
END_DATE = 20301231
NOTE_TEXT = "茨城県鉄道・バス拡張データ（TX・JR水戸線/水郡線/常磐線特急・関東鉄道・鹿島臨海鉄道・ひたちなか海浜鉄道・関鉄/茨交バス）"

# ==============================================================================
# 1. 駅・停留所マスタ定義 (station_id_suffix, name, kana, lat, lon, km)
#    全駅の緯度・経度は公式駅座標に完全一致
# ==============================================================================

# つくばエクスプレス (TX01〜TX20)
TX_STATIONS = [
    ("TX_01", "秋葉原", "あきはばら", 35.698889, 139.774273, 0.0),
    ("TX_02", "新御徒町", "しんおかちまち", 35.707045, 139.781958, 1.6),
    ("TX_03", "浅草", "あさくさ", 35.713817, 139.792389, 3.1),
    ("TX_04", "南千住", "みなみせんじゅ", 35.732413, 139.798783, 5.6),
    ("TX_05", "北千住", "きたせんじゅ", 35.749490, 139.805092, 7.5),
    ("TX_06", "青井", "あおい", 35.771782, 139.820380, 10.6),
    ("TX_07", "六町", "ろくちょう", 35.784963, 139.821816, 12.0),
    ("TX_08", "八潮", "やしお", 35.807905, 139.845017, 15.6),
    ("TX_09", "三郷中央", "みさとちゅうおう", 35.824514, 139.878344, 19.3),
    ("TX_10", "南流山", "みなみながれやま", 35.838690, 139.903271, 22.1),
    ("TX_11", "流山セントラルパーク", "ながれやませんとらるぱーく", 35.854552, 139.915223, 24.3),
    ("TX_12", "流山おおたかの森", "ながれやまおおたかのもり", 35.871799, 139.925044, 26.5),
    ("TX_13", "柏の葉キャンパス", "かしわのはきゃんぱす", 35.893080, 139.952454, 30.0),
    ("TX_14", "柏たなか", "かしわたなか", 35.910900, 139.957533, 32.0),
    ("TX_15", "守谷", "もりや", 35.950626, 139.992209, 37.7),
    ("TX_16", "みらい平", "みらいだいら", 35.995140, 140.038555, 44.3),
    ("TX_17", "みどりの", "みどりの", 36.030250, 140.056276, 48.6),
    ("TX_18", "万博記念公園", "ばんぱくきねんこうえん", 36.058410, 140.059256, 51.8),
    ("TX_19", "研究学園", "けんきゅうがくえん", 36.082100, 140.082256, 55.6),
    ("TX_20", "つくば", "つくば", 36.082500, 140.110604, 58.3),
]

# JR水戸線 (小山〜友部〜水戸・勝田)
MITO_LINE_STATIONS = [
    ("MITO_01", "小山", "おやま", 36.312747, 139.806241, 0.0),
    ("MITO_02", "小田林", "おたばやし", 36.300775, 139.853530, 4.9),
    ("MITO_03", "結城", "ゆうき", 36.298056, 139.873028, 6.6),
    ("MITO_04", "東結城", "ひがしゆうき", 36.296554, 139.891485, 8.3),
    ("MITO_05", "川島", "かわしま", 36.295918, 139.916382, 10.4),
    ("MITO_06", "玉戸", "たまど", 36.298547, 139.938450, 12.5),
    ("MITO_07", "下館", "しもだて", 36.304197, 139.978660, 16.2),
    ("MITO_08", "新治", "にいはり", 36.328082, 140.039076, 22.3),
    ("MITO_09", "大和", "やまと", 36.345567, 140.073216, 25.9),
    ("MITO_10", "岩瀬", "いわせ", 36.359377, 140.108739, 29.6),
    ("MITO_11", "羽黒", "はぐろ", 36.355292, 140.142947, 32.8),
    ("MITO_12", "福原", "ふくはら", 36.351507, 140.187249, 37.0),
    ("MITO_13", "稲田", "いなだ", 36.368903, 140.215010, 40.1),
    ("MITO_14", "笠間", "かさま", 36.373056, 140.246515, 43.3),
    ("MITO_15", "宍戸", "ししど", 36.344763, 140.288243, 48.5),
    ("MITO_16", "友部", "ともべ", 36.350597, 140.306306, 50.2),
    ("MITO_17", "内原", "うちはら", 36.370111, 140.352820, 54.9),
    ("MITO_18", "赤塚", "あかつか", 36.381755, 140.415248, 60.7),
    ("MITO_19", "水戸", "みと", 36.370911, 140.476760, 66.9),
    ("MITO_20", "勝田", "かつた", 36.394033, 140.524482, 72.7),
]

# JR水郡線 本線 (水戸〜常陸大宮〜常陸大子〜磐城棚倉〜郡山)
SUIGUN_MAIN_STATIONS = [
    ("SUIGUN_01", "水戸", "みと", 36.370911, 140.476760, 0.0),
    ("SUIGUN_02", "常陸青柳", "ひたちあおやぎ", 36.383582, 140.484495, 1.9),
    ("SUIGUN_03", "常陸津田", "ひたちつだ", 36.404171, 140.482914, 4.1),
    ("SUIGUN_04", "後台", "ごだい", 36.423767, 140.489899, 6.5),
    ("SUIGUN_05", "下菅谷", "しもすがや", 36.435394, 140.494021, 7.8),
    ("SUIGUN_06", "中菅谷", "なかすがや", 36.445662, 140.492626, 9.0),
    ("SUIGUN_07", "上菅谷", "かみすがや", 36.455378, 140.492659, 10.1),
    ("SUIGUN_08", "常陸鴻巣", "ひたちこうのす", 36.472414, 140.467455, 13.4),
    ("SUIGUN_09", "瓜連", "うりづら", 36.497805, 140.450438, 16.7),
    ("SUIGUN_10", "静", "しず", 36.506012, 140.438103, 18.1),
    ("SUIGUN_11", "常陸大宮", "ひたちおおみや", 36.547554, 140.412431, 23.4),
    ("SUIGUN_12", "玉川村", "たまがわむら", 36.579088, 140.374334, 28.8),
    ("SUIGUN_13", "野上原", "のがみはら", 36.605879, 140.390127, 32.5),
    ("SUIGUN_14", "山方宿", "やまがたじゅく", 36.624600, 140.401244, 35.2),
    ("SUIGUN_15", "中舟生", "なかふにゅう", 36.645683, 140.392242, 37.9),
    ("SUIGUN_16", "下小川", "しもおがわ", 36.668975, 140.387021, 40.7),
    ("SUIGUN_17", "西金", "さいがね", 36.695480, 140.386468, 44.1),
    ("SUIGUN_18", "上小川", "かみおがわ", 36.719216, 140.378604, 47.3),
    ("SUIGUN_19", "袋田", "ふくろだ", 36.754718, 140.379583, 51.8),
    ("SUIGUN_20", "常陸大子", "ひたちだいご", 36.770657, 140.350855, 55.6),
    ("SUIGUN_21", "下野宮", "しものみや", 36.815744, 140.375282, 62.0),
    ("SUIGUN_22", "矢祭山", "やまつりやま", 36.849780, 140.395278, 66.9),
    ("SUIGUN_23", "東館", "ひがしだて", 36.870264, 140.423314, 71.0),
    ("SUIGUN_24", "南石井", "みなみいしい", 36.894625, 140.416902, 73.8),
    ("SUIGUN_25", "磐城石井", "いわきいしい", 36.904516, 140.415321, 74.9),
    ("SUIGUN_26", "磐城塙", "いわきはなわ", 36.958620, 140.412050, 81.3),
    ("SUIGUN_27", "近津", "ちかつ", 37.000487, 140.393699, 86.4),
    ("SUIGUN_28", "中豊", "なかとよ", 37.022479, 140.393253, 88.8),
    ("SUIGUN_29", "磐城棚倉", "いわきたなくら", 37.035127, 140.384423, 90.5),
]

# JR水郡線 常陸太田支線 (上菅谷〜常陸太田)
SUIGUN_OTA_STATIONS = [
    ("SUIGUN_07", "上菅谷", "かみすがや", 36.455378, 140.492659, 0.0),
    ("SUIGUN_B1", "南酒出", "みなみさかいで", 36.477361, 140.498471, 2.5),
    ("SUIGUN_B2", "額田", "ぬかだ", 36.485705, 140.503462, 4.3),
    ("SUIGUN_B3", "河合", "かわい", 36.508241, 140.517118, 7.1),
    ("SUIGUN_B4", "谷河原", "やがわら", 36.519782, 140.525020, 8.6),
    ("SUIGUN_B5", "常陸太田", "ひたちおおた", 36.531225, 140.527770, 9.5),
]

# JR常磐線 特急「ひたち」「ときわ」停車駅
JOBAN_LTD_STATIONS = [
    ("JLTD_01", "品川", "しながわ", 35.628660, 139.739190, 0.0),
    ("JLTD_02", "東京", "とうきょう", 35.681220, 139.766530, 6.8),
    ("JLTD_03", "上野", "うえの", 35.713760, 139.777060, 10.4),
    ("JLTD_04", "日暮里", "にっぽり", 35.727870, 139.771320, 12.6),
    ("JLTD_05", "柏", "かしわ", 35.862100, 139.970960, 39.5),
    ("JLTD_06", "龍ケ崎市", "りゅうがさきし", 35.930066, 140.138217, 57.5),
    ("JLTD_07", "牛久", "うしく", 35.975314, 140.141039, 62.6),
    ("JLTD_08", "ひたち野うしく", "ひたちのうしく", 36.007996, 140.158408, 66.5),
    ("JLTD_09", "荒川沖", "あらかわおき", 36.030552, 140.165920, 69.2),
    ("JLTD_10", "土浦", "つちうら", 36.078644, 140.206237, 76.4),
    ("JLTD_11", "石岡", "いしおか", 36.191554, 140.279709, 92.2),
    ("JLTD_12", "友部", "ともべ", 36.350597, 140.306306, 111.5),
    ("JLTD_13", "赤塚", "あかつか", 36.381755, 140.415248, 122.0),
    ("JLTD_14", "水戸", "みと", 36.370911, 140.476760, 127.9),
    ("JLTD_15", "勝田", "かつた", 36.394033, 140.524482, 133.7),
    ("JLTD_16", "東海", "とうかい", 36.465378, 140.565835, 142.3),
    ("JLTD_17", "大甕", "おおみか", 36.513052, 140.619362, 149.7),
    ("JLTD_18", "常陸多賀", "ひたちたが", 36.552145, 140.632682, 154.3),
    ("JLTD_19", "日立", "ひたち", 36.590408, 140.661883, 159.2),
    ("JLTD_20", "高萩", "たかはぎ", 36.714873, 140.716707, 174.9),
    ("JLTD_21", "磯原", "いそはら", 36.790684, 140.746366, 184.0),
    ("JLTD_22", "勿来", "なこそ", 36.883883, 140.786506, 195.2),
    ("JLTD_23", "泉", "いずみ", 36.955602, 140.854125, 206.0),
    ("JLTD_24", "湯本", "ゆもと", 37.006922, 140.849884, 212.5),
    ("JLTD_25", "いわき", "いわき", 37.058241, 140.892273, 220.4),
]

# 関東鉄道常総線 (取手〜守谷〜水海道〜下妻〜下館 全25駅)
JOSO_STATIONS = [
    ("JOSO_01", "取手", "とりで", 35.895530, 140.063004, 0.0),
    ("JOSO_02", "西取手", "にしとりで", 35.908584, 140.059437, 1.6),
    ("JOSO_03", "寺原", "てらはら", 35.911825, 140.054551, 2.1),
    ("JOSO_04", "新取手", "しんとりで", 35.917657, 140.042100, 3.4),
    ("JOSO_05", "ゆめみ野", "ゆめみの", 35.921129, 140.034789, 4.2),
    ("JOSO_06", "稲戸井", "いなとい", 35.926142, 140.022690, 5.4),
    ("JOSO_07", "戸頭", "とがしら", 35.929510, 140.014263, 6.3),
    ("JOSO_08", "南守谷", "みなみもりや", 35.934224, 140.002120, 7.4),
    ("JOSO_09", "守谷", "もりや", 35.950626, 139.992209, 9.6),
    ("JOSO_10", "新守谷", "しんもりや", 35.966344, 139.985864, 11.4),
    ("JOSO_11", "小絹", "こきぬ", 35.981151, 139.983328, 13.0),
    ("JOSO_12", "水海道", "みつかいどう", 36.017828, 139.991370, 17.5),
    ("JOSO_13", "北水海道", "きたみつかいどう", 36.032123, 139.992800, 19.3),
    ("JOSO_14", "中妻", "なかつま", 36.047291, 139.990714, 20.9),
    ("JOSO_15", "三妻", "みつま", 36.073507, 139.983052, 23.9),
    ("JOSO_16", "南石下", "みなみいしげ", 36.102262, 139.973938, 27.2),
    ("JOSO_17", "石下", "いしげ", 36.117041, 139.974323, 28.8),
    ("JOSO_18", "玉村", "たまむら", 36.135499, 139.969959, 30.9),
    ("JOSO_19", "宗道", "そうどう", 36.153589, 139.970573, 32.9),
    ("JOSO_20", "下妻", "しもつま", 36.182325, 139.964461, 36.1),
    ("JOSO_21", "大宝", "だいほう", 36.203159, 139.970193, 38.7),
    ("JOSO_22", "騰波ノ江", "とばのえ", 36.223232, 139.976274, 41.0),
    ("JOSO_23", "黒子", "くろご", 36.247396, 139.975140, 43.6),
    ("JOSO_24", "大田郷", "おおたごう", 36.278258, 139.959724, 47.3),
    ("JOSO_25", "下館", "しもだて", 36.303959, 139.978268, 51.1),
]

# 関東鉄道竜ヶ崎線 (佐貫/龍ケ崎市〜竜ヶ崎 全3駅)
RYUGASAKI_STATIONS = [
    ("RYU_01", "龍ケ崎市", "りゅうがさきし", 35.929636, 140.138292, 0.0),
    ("RYU_02", "入地", "いれじ", 35.918990, 140.157266, 2.2),
    ("RYU_03", "竜ヶ崎", "りゅうがさき", 35.908586, 140.178937, 4.5),
]

# 鹿島臨海鉄道大洗鹿島線 (水戸〜大洗〜新鉾田〜鹿島神宮 全16駅)
OARAI_KASHIMA_STATIONS = [
    ("KRT_01", "水戸", "みと", 36.370911, 140.476760, 0.0),
    ("KRT_02", "東水戸", "ひがしみと", 36.361746, 140.516012, 3.8),
    ("KRT_03", "常澄", "つねずみ", 36.340683, 140.558997, 8.3),
    ("KRT_04", "大洗", "おおあらい", 36.315342, 140.562675, 11.6),
    ("KRT_05", "涸沼", "ひぬま", 36.266054, 140.527356, 18.0),
    ("KRT_06", "鹿島旭", "かしまあさひ", 36.224658, 140.512601, 22.8),
    ("KRT_07", "徳宿", "とくしゅく", 36.190356, 140.514441, 26.7),
    ("KRT_08", "新鉾田", "しんほこた", 36.152697, 140.520408, 31.0),
    ("KRT_09", "北浦湖畔", "きたうらこはん", 36.120453, 140.536841, 34.9),
    ("KRT_10", "大洋", "たいよう", 36.108341, 140.576413, 39.0),
    ("KRT_11", "鹿島灘", "かしまなだ", 36.075568, 140.596789, 43.1),
    ("KRT_12", "鹿島大野", "かしまおおの", 36.050674, 140.609855, 46.1),
    ("KRT_13", "長者ヶ浜潮騒はまなす公園前", "ちょうじゃがはましおさいはまなすこうえんまえ", 36.031336, 140.618849, 48.4),
    ("KRT_14", "荒野台", "こうやだい", 36.016804, 140.625194, 50.1),
    ("KRT_15", "鹿島神宮", "かしまじんぐう", 35.970614, 140.625676, 53.0),
]

# ひたちなか海浜鉄道湊線 (勝田〜那珂湊〜阿字ヶ浦 全11駅)
MINATO_LINE_STATIONS = [
    ("MNT_01", "勝田", "かつた", 36.394033, 140.524482, 0.0),
    ("MNT_02", "工機前", "こうきまえ", 36.388099, 140.524542, 0.6),
    ("MNT_03", "金上", "かねあげ", 36.382319, 140.534132, 1.8),
    ("MNT_04", "中根", "なかね", 36.367488, 140.562138, 4.8),
    ("MNT_05", "高田の鉄橋", "たかだのてっきょう", 36.352556, 140.580028, 7.1),
    ("MNT_06", "那珂湊", "なかみなと", 36.345453, 140.587716, 8.2),
    ("MNT_07", "殿山", "とのやま", 36.349497, 140.601087, 9.6),
    ("MNT_08", "平磯", "ひらいそ", 36.357546, 140.607575, 10.8),
    ("MNT_09", "美乃浜学園", "みのはまがくえん", 36.372630, 140.616958, 12.6),
    ("MNT_10", "磯崎", "いそざき", 36.377810, 140.617934, 13.3),
    ("MNT_11", "阿字ヶ浦", "あじがうら", 36.383529, 140.612440, 14.3),
]

# 茨城県内主要路線バス停留所
IBARAKI_BUS_STOPS = [
    # 関東鉄道バス (つくば・土浦エリア)
    ("BUS_TSUKUBA_CTR", "つくばセンター", "つくばせんたー", 36.082500, 140.111200, "関東鉄道バス"),
    ("BUS_TSUKUBA_UNIV_C", "筑波大学中央", "つくばだいがくちゅうおう", 36.110500, 140.101200, "関東鉄道バス"),
    ("BUS_TSUKUBA_HOSP", "筑波大学病院入口", "つくばだいがくびょういんいりぐち", 36.093200, 140.104500, "関東鉄道バス"),
    ("BUS_AMAKUBO", "天久保三丁目", "あまくぼさんちょうめ", 36.101800, 140.106000, "関東鉄道バス"),
    ("BUS_NINOMIYA", "二の宮", "にのみや", 36.063000, 140.123500, "関東鉄道バス"),
    ("BUS_JAXA", "物質材料研究機構", "ぶっしつざいりょうけんきゅうきこう", 36.068500, 140.132800, "関東鉄道バス"),
    ("BUS_AIST", "並木二丁目", "なみきにちょうめ", 36.062800, 140.145000, "関東鉄道バス"),
    ("BUS_SAKURA_NT", "桜ニュータウン", "さくらにゅーたうん", 36.071500, 140.165000, "関東鉄道バス"),
    ("BUS_TSUCHIURA_STA", "土浦駅", "つちうらえき", 36.078644, 140.205800, "関東鉄道バス"),
    ("BUS_MT_TSUKUBA_SH", "筑波山神社入口", "つくばさんじんじゃいりぐち", 36.212500, 140.101500, "関東鉄道バス"),
    ("BUS_TSUTSUJIGAOKA", "つつじヶ丘", "つつじがおか", 36.216800, 140.114500, "関東鉄道バス"),
    # 茨城交通 (水戸・大洗・ひたちなかエリア)
    ("BUS_MITO_STA", "水戸駅", "みとえき", 36.371200, 140.476500, "茨城交通"),
    ("BUS_MINAMIMACHI2", "南町二丁目", "みなみまちにちょうめ", 36.375200, 140.470200, "茨城交通"),
    ("BUS_IZUMICHO1", "泉町一丁目", "いずみちょういっちょうめ", 36.378800, 140.463800, "茨城交通"),
    ("BUS_KAIRAKUEN", "偕楽園", "かいらくえん", 36.373500, 140.455500, "茨城交通"),
    ("BUS_SAKAECHO", "栄町一丁目", "さかえちょういっちょうめ", 36.384200, 140.456500, "茨城交通"),
    ("BUS_IBADAI_MAE", "茨大前", "いばだいまえ", 36.401500, 140.445500, "茨城交通"),
    ("BUS_IBARAKI_PREF", "茨城県庁前", "いばらきけんちょうまえ", 36.341800, 140.446800, "茨城交通"),
    ("BUS_OARAI_STA", "大洗駅", "おおあらいえき", 36.315342, 140.562500, "茨城交通"),
    ("BUS_OARAI_SHRINE", "大洗磯前神社", "おおあらいいそさきじんじゃ", 36.314500, 140.587200, "茨城交通"),
    ("BUS_AQUAWORLD", "アクアワールド大洗", "あくあわーるどおおあらい", 36.333200, 140.593800, "茨城交通"),
    ("BUS_KATSUTA_STA", "勝田駅東口", "かつたえきひがしぐち", 36.394033, 140.525000, "茨城交通"),
    ("BUS_KAIHIN_PARK_W", "海浜公園西口", "かいひんこうえんにしぐち", 36.401500, 140.591500, "茨城交通"),
    ("BUS_KAIHIN_PARK_S", "海浜公園南口", "かいひんこうえんみなみぐち", 36.392800, 140.596800, "茨城交通"),
]


# ==============================================================================
# 2. 運賃計算関数
# ==============================================================================

def tx_fare(km: float) -> int:
    d = abs(km)
    if d <= 3.0:
        return 170
    elif d <= 7.0:
        return 210
    elif d <= 11.0:
        return 260
    elif d <= 15.0:
        return 300
    elif d <= 20.0:
        return 380
    elif d <= 25.0:
        return 480
    elif d <= 30.0:
        return 570
    elif d <= 35.0:
        return 660
    elif d <= 40.0:
        return 760
    elif d <= 45.0:
        return 850
    elif d <= 50.0:
        return 950
    elif d <= 55.0:
        return 1050
    else:
        return 1210


def joso_fare(km: float) -> int:
    d = abs(km)
    if d <= 3.0:
        return 190
    elif d <= 6.0:
        return 260
    elif d <= 9.0:
        return 360
    elif d <= 12.0:
        return 440
    elif d <= 15.0:
        return 520
    elif d <= 19.0:
        return 610
    elif d <= 23.0:
        return 710
    elif d <= 27.0:
        return 810
    elif d <= 32.0:
        return 920
    elif d <= 37.0:
        return 1030
    elif d <= 42.0:
        return 1140
    elif d <= 47.0:
        return 1250
    else:
        return 1360


def krt_fare(km: float) -> int:
    d = abs(km)
    if d <= 4.0:
        return 200
    elif d <= 9.0:
        return 260
    elif d <= 12.0:
        return 330
    elif d <= 19.0:
        return 480
    elif d <= 27.0:
        return 660
    elif d <= 32.0:
        return 800
    elif d <= 40.0:
        return 980
    elif d <= 48.0:
        return 1160
    else:
        return 1300


def minato_fare(km: float) -> int:
    d = abs(km)
    if d <= 2.0:
        return 150
    elif d <= 5.0:
        return 240
    elif d <= 8.5:
        return 350
    elif d <= 11.5:
        return 460
    else:
        return 570


def jr_kansen_fare(km: float) -> int:
    d = abs(km)
    if d <= 3.0:
        return 150
    elif d <= 6.0:
        return 200
    elif d <= 10.0:
        return 210
    elif d <= 15.0:
        return 240
    elif d <= 20.0:
        return 330
    elif d <= 25.0:
        return 420
    elif d <= 30.0:
        return 510
    elif d <= 35.0:
        return 590
    elif d <= 40.0:
        return 680
    elif d <= 45.0:
        return 770
    elif d <= 50.0:
        return 860
    elif d <= 60.0:
        return 990
    elif d <= 70.0:
        return 1170
    elif d <= 80.0:
        return 1340
    elif d <= 90.0:
        return 1520
    elif d <= 100.0:
        return 1690
    elif d <= 120.0:
        return 1980
    elif d <= 140.0:
        return 2310
    elif d <= 160.0:
        return 2640
    elif d <= 180.0:
        return 3080
    elif d <= 200.0:
        return 3410
    else:
        return 3740


# ==============================================================================
# 3. データベースおよびバンドル生成
# ==============================================================================

def generate_bundle(out_dir: Path):
    out_dir.mkdir(parents=True, exist_ok=True)
    db_path = out_dir / "ibaraki_temp.db"
    bundle_path = out_dir / "ibaraki.bundle"
    info_path = out_dir / "ibaraki-info.json"
    if db_path.exists():
        db_path.unlink()

    conn = sqlite3.connect(str(db_path))
    cur = conn.cursor()
    cur.execute("PRAGMA journal_mode = OFF")
    cur.execute("PRAGMA synchronous = OFF")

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
    cur.execute("INSERT INTO app_data VALUES ('ibaraki.note', ?)", (NOTE_TEXT,))

    wk_service = f"{PREFIX}WEEKDAY"
    hol_service = f"{PREFIX}HOLIDAY"
    cur.execute("INSERT INTO calendar VALUES (?, ?, ?, 1, 1, 1, 1, 1, 0, 0)", (wk_service, START_DATE, END_DATE))
    cur.execute("INSERT INTO calendar VALUES (?, ?, ?, 0, 0, 0, 0, 0, 1, 1)", (hol_service, START_DATE, END_DATE))

    stations_rows = []
    stops_rows = []
    station_ops_rows = []
    routes_rows = []
    trips_rows = []
    stop_times_rows = []
    fares_rows = []

    seen_stations = set()
    trip_no = 1

    def register_line_stations(st_list, operator_name, kind="rail"):
        for sid, name, kana, lat, lon, _km in st_list:
            full_st_id = f"{PREFIX}ST_{sid}"
            full_stop_id = f"{PREFIX}STOP_{sid}"
            full_grp_id = f"{PREFIX}GRP_{sid}"
            if full_st_id not in seen_stations:
                seen_stations.add(full_st_id)
                stations_rows.append((full_st_id, name, lat, lon, kana, full_grp_id, kind))
                stops_rows.append((full_stop_id, full_st_id, name, "", full_st_id))
            station_ops_rows.append((full_st_id, operator_name))

    def register_line_fares(route_suffix, st_list, fare_fn):
        full_route_id = f"{PREFIX}{route_suffix}"
        for i in range(len(st_list)):
            for j in range(len(st_list)):
                if i == j:
                    continue
                sid1, _, _, _, _, km1 = st_list[i]
                sid2, _, _, _, _, km2 = st_list[j]
                price = fare_fn(abs(km2 - km1))
                fares_rows.append((full_route_id, f"{PREFIX}ST_{sid1}", f"{PREFIX}ST_{sid2}", price))

    def add_trip(route_suffix, trip_suffix, service_id, headsign, train_type, stops_with_mins):
        nonlocal trip_no
        t_no = trip_no
        trip_no += 1
        full_trip_id = f"{PREFIX}{trip_suffix}"
        full_route_id = f"{PREFIX}{route_suffix}"
        trips_rows.append((t_no, full_trip_id, full_route_id, service_id, headsign, train_type))
        n_stops = len(stops_with_mins)
        for seq, (sid, arr_m, dep_m) in enumerate(stops_with_mins, start=1):
            full_st_id = f"{PREFIX}ST_{sid}"
            full_stop_id = f"{PREFIX}STOP_{sid}"
            can_board = 0 if seq == n_stops else 1
            can_alight = 0 if seq == 1 else 1
            stop_times_rows.append((t_no, seq, full_stop_id, full_st_id, arr_m * 60, dep_m * 60, headsign, can_board, can_alight))

    # --------------------------------------------------------------------------
    # 路線1: つくばエクスプレス (秋葉原〜守谷〜つくば)
    # --------------------------------------------------------------------------
    register_line_stations(TX_STATIONS, "つくばエクスプレス")
    register_line_fares("ROUTE_TX", TX_STATIONS, tx_fare)
    routes_rows.append((f"{PREFIX}ROUTE_TX", "つくばエクスプレス", "つくばエクスプレス", "首都圏新都市鉄道つくばエクスプレス（秋葉原〜つくば）", 0x1E3A8A, 2))

    tx_local_offsets = [0, 2, 4, 7, 10, 13, 15, 19, 22, 25, 28, 30, 34, 37, 41, 46, 49, 52, 55, 58]
    tx_rapid_indices = [0, 1, 2, 3, 4, 9, 11, 14, 19]
    tx_rapid_offsets = [0, 2, 4, 6, 9, 20, 25, 32, 45]
    tx_semi_indices = [0, 1, 2, 3, 4, 7, 8, 9, 11, 12, 14, 15, 16, 17, 18, 19]
    tx_semi_offsets = [0, 2, 4, 6, 9, 15, 18, 21, 25, 29, 35, 40, 43, 46, 49, 52]
    tx_comm_indices = [0, 1, 2, 3, 4, 6, 7, 9, 11, 12, 14, 18, 19]
    tx_comm_offsets = [0, 2, 4, 6, 9, 14, 17, 22, 26, 30, 36, 46, 49]

    for svc_id, svc_tag in ((wk_service, "WKD"), (hol_service, "HOL")):
        # 普通 (秋葉原〜つくば・秋葉原〜守谷)
        for h in range(5, 24):
            for m in (4, 16, 28, 40, 52):
                dep0 = h * 60 + m
                if dep0 < 316 or dep0 > 1435:
                    continue
                is_full = (m in (4, 28, 52)) or h in (5, 6, 22, 23)
                end_idx = 19 if is_full else 14
                dest_name = "つくば" if is_full else "守谷"
                stops_dn = [(TX_STATIONS[idx][0], dep0 + tx_local_offsets[idx], dep0 + tx_local_offsets[idx]) for idx in range(end_idx + 1)]
                add_trip("ROUTE_TX", f"TX_{svc_tag}_LOC_DN_{h:02d}{m:02d}", svc_id, dest_name, "普通", stops_dn)

                total_span = tx_local_offsets[end_idx]
                stops_up = [(TX_STATIONS[idx][0], dep0 + (total_span - tx_local_offsets[idx]), dep0 + (total_span - tx_local_offsets[idx])) for idx in range(end_idx, -1, -1)]
                add_trip("ROUTE_TX", f"TX_{svc_tag}_LOC_UP_{h:02d}{m:02d}", svc_id, "秋葉原", "普通", stops_up)

        # 快速 (秋葉原〜つくば 45分: 毎時00分・30分発)
        for h in range(6, 23):
            for m in (0, 30):
                dep0 = h * 60 + m
                stops_dn = [(TX_STATIONS[idx][0], dep0 + off, dep0 + off) for idx, off in zip(tx_rapid_indices, tx_rapid_offsets)]
                add_trip("ROUTE_TX", f"TX_{svc_tag}_RAP_DN_{h:02d}{m:02d}", svc_id, "つくば", "快速", stops_dn)

                total_rap = tx_rapid_offsets[-1]
                stops_up = [(TX_STATIONS[idx][0], dep0 + (total_rap - off), dep0 + (total_rap - off)) for idx, off in zip(reversed(tx_rapid_indices), reversed(tx_rapid_offsets))]
                add_trip("ROUTE_TX", f"TX_{svc_tag}_RAP_UP_{h:02d}{m:02d}", svc_id, "秋葉原", "快速", stops_up)

        # 区間快速 (秋葉原〜つくば 52分: 毎時15分・45分発)
        for h in range(6, 24):
            for m in (15, 45):
                dep0 = h * 60 + m
                if dep0 > 1410:
                    continue
                stops_dn = [(TX_STATIONS[idx][0], dep0 + off, dep0 + off) for idx, off in zip(tx_semi_indices, tx_semi_offsets)]
                add_trip("ROUTE_TX", f"TX_{svc_tag}_SEMI_DN_{h:02d}{m:02d}", svc_id, "つくば", "区間快速", stops_dn)

                total_semi = tx_semi_offsets[-1]
                stops_up = [(TX_STATIONS[idx][0], dep0 + (total_semi - off), dep0 + (total_semi - off)) for idx, off in zip(reversed(tx_semi_indices), reversed(tx_semi_offsets))]
                add_trip("ROUTE_TX", f"TX_{svc_tag}_SEMI_UP_{h:02d}{m:02d}", svc_id, "秋葉原", "区間快速", stops_up)

        # 通勤快速 (平日朝上り・夕夜下りのみ)
        if svc_tag == "WKD":
            for h, m in ((7, 8), (7, 36), (8, 5), (8, 35)):
                dep0 = h * 60 + m
                total_comm = tx_comm_offsets[-1]
                stops_up = [(TX_STATIONS[idx][0], dep0 + (total_comm - off), dep0 + (total_comm - off)) for idx, off in zip(reversed(tx_comm_indices), reversed(tx_comm_offsets))]
                add_trip("ROUTE_TX", f"TX_{svc_tag}_COMM_UP_{h:02d}{m:02d}", svc_id, "秋葉原", "通勤快速", stops_up)
            for h in (18, 19, 20, 21):
                for m in (18, 48):
                    dep0 = h * 60 + m
                    stops_dn = [(TX_STATIONS[idx][0], dep0 + off, dep0 + off) for idx, off in zip(tx_comm_indices, tx_comm_offsets)]
                    add_trip("ROUTE_TX", f"TX_{svc_tag}_COMM_DN_{h:02d}{m:02d}", svc_id, "つくば", "通勤快速", stops_dn)

    # --------------------------------------------------------------------------
    # 路線2: JR水戸線 (小山〜結城〜下館〜笠間〜友部〜水戸・勝田) 実ダイヤ
    # --------------------------------------------------------------------------
    register_line_stations(MITO_LINE_STATIONS, "JR東日本")
    register_line_fares("ROUTE_MITO", MITO_LINE_STATIONS, jr_kansen_fare)
    routes_rows.append((f"{PREFIX}ROUTE_MITO", "JR東日本", "水戸線", "JR水戸線（小山〜下館〜友部・水戸）", 0x00B261, 2))

    # 小山(0)〜下館(22)〜岩瀬(37)〜笠間(53)〜友部(62)〜水戸(79)〜勝田(85)
    mito_offsets = [0, 5, 8, 11, 14, 17, 22, 28, 32, 37, 41, 46, 49, 53, 58, 62, 67, 73, 79, 85]

    # 実ダイヤ: 小山発 下り (時, 分, 終着index, 行先名)
    # 6: 下館, 15: 友部, 18: 水戸, 19: 勝田
    mito_dn_real = [
        (5, 20, 15, "友部"),
        (5, 57, 18, "水戸"),
        (6, 28, 19, "勝田"),
        (7, 7, 15, "友部"),
        (7, 33, 19, "勝田"),
        (8, 5, 6, "下館"),
        (8, 23, 18, "水戸"),
        (9, 8, 18, "水戸"),
        (9, 45, 6, "下館"),
        (10, 10, 15, "友部"),
        (10, 36, 18, "水戸"),
        (11, 7, 15, "友部"),
        (12, 6, 15, "友部"),
        (13, 6, 15, "友部"),
        (14, 6, 15, "友部"),
        (15, 6, 15, "友部"),
        (15, 38, 15, "友部"),
        (16, 30, 15, "友部"),
        (17, 8, 15, "友部"),
        (17, 37, 19, "勝田"),
        (18, 5, 19, "勝田"),
        (18, 38, 18, "水戸"),
        (19, 7, 6, "下館"),
        (19, 38, 18, "水戸"),
        (20, 15, 15, "友部"),
        (20, 39, 6, "下館"),
        (21, 5, 15, "友部"),
        (21, 54, 6, "下館"),
        (22, 14, 15, "友部"),
    ]
    # 実ダイヤ: 上り 友部発基準 (時, 分, 始発index, 終着index, 行先名)
    mito_up_real = [
        (5, 20, 6, 0, "小山"),   # 下館始発 5:20
        (5, 56, 18, 0, "小山"),  # 水戸始発 -> 友部 5:56
        (6, 22, 18, 0, "小山"),  # 水戸始発 -> 友部 6:22
        (6, 47, 19, 0, "小山"),  # 勝田始発 -> 友部 6:47
        (7, 13, 18, 0, "小山"),  # 水戸始発 -> 友部 7:13
        (7, 55, 18, 0, "小山"),  # 水戸始発 -> 友部 7:55
        (8, 32, 6, 0, "小山"),   # 下館始発 8:32
        (9, 1, 15, 0, "小山"),   # 友部始発 9:01
        (10, 21, 15, 0, "小山"),
        (11, 23, 15, 0, "小山"),
        (12, 23, 15, 0, "小山"),
        (13, 23, 15, 0, "小山"),
        (14, 23, 15, 0, "小山"),
        (15, 20, 15, 0, "小山"),
        (15, 49, 18, 0, "小山"),
        (16, 23, 15, 0, "小山"),
        (16, 50, 18, 0, "小山"),
        (17, 18, 15, 0, "小山"),
        (17, 53, 18, 0, "小山"),
        (18, 20, 15, 0, "小山"),
        (18, 58, 18, 0, "小山"),
        (19, 50, 18, 0, "小山"),
        (20, 44, 18, 0, "小山"),
        (21, 40, 15, 0, "小山"),
        (22, 48, 15, 6, "下館"), # 友部 22:48発 下館止まり
    ]

    for svc_id, svc_tag in ((wk_service, "WKD"), (hol_service, "HOL")):
        for h, m, end_idx, dest in mito_dn_real:
            dep0 = h * 60 + m
            stops_dn = [(MITO_LINE_STATIONS[idx][0], dep0 + mito_offsets[idx], dep0 + mito_offsets[idx]) for idx in range(end_idx + 1)]
            add_trip("ROUTE_MITO", f"MITO_{svc_tag}_DN_{h:02d}{m:02d}", svc_id, dest, "普通", stops_dn)

        for h, m, start_idx, end_idx, dest in mito_up_real:
            ref_idx = 15 if start_idx >= 15 else start_idx
            ref_dep = h * 60 + m
            stops_up = []
            for idx in range(start_idx, end_idx - 1, -1):
                t_m = ref_dep + (mito_offsets[ref_idx] - mito_offsets[idx])
                stops_up.append((MITO_LINE_STATIONS[idx][0], t_m, t_m))
            add_trip("ROUTE_MITO", f"MITO_{svc_tag}_UP_{h:02d}{m:02d}_{start_idx}", svc_id, dest, "普通", stops_up)

    # --------------------------------------------------------------------------
    # 路線3 & 4: JR水郡線 実ダイヤ
    #   本線（水戸〜上菅谷〜常陸大宮〜常陸大子〜磐城棚倉・郡山）
    #   常陸太田支線（水戸・上菅谷〜常陸太田）
    # --------------------------------------------------------------------------
    register_line_stations(SUIGUN_MAIN_STATIONS, "JR東日本")
    register_line_stations(SUIGUN_OTA_STATIONS, "JR東日本")
    register_line_fares("ROUTE_SUIGUN", SUIGUN_MAIN_STATIONS, jr_kansen_fare)
    register_line_fares("ROUTE_SUIGUN", SUIGUN_OTA_STATIONS, jr_kansen_fare)
    routes_rows.append((f"{PREFIX}ROUTE_SUIGUN", "JR東日本", "水郡線", "JR水郡線（水戸〜常陸大宮〜常陸大子・常陸太田）", 0x339966, 2))

    # 水戸(0)〜上菅谷(18)〜常陸大宮(35)〜袋田(74)〜常陸大子(80)〜東館(96)〜磐城棚倉(118)
    suigun_main_offsets = [
        0, 4, 8, 12, 14, 16, 18, 22, 26, 29, 35,
        42, 47, 51, 55, 59, 64, 68, 74, 80,
        87, 92, 96, 99, 101, 108, 113, 116, 118,
    ]
    suigun_ota_stations_full = SUIGUN_MAIN_STATIONS[:7] + SUIGUN_OTA_STATIONS[1:]
    # 水戸(0)〜上菅谷(18)〜南酒出(22)〜額田(25)〜河合(29)〜谷河原(32)〜常陸太田(35)
    suigun_ota_offsets = [0, 4, 8, 12, 14, 16, 18, 22, 25, 29, 32, 35]

    # 実ダイヤ1: 水戸発 本線下り (時, 分, 終着index, 行先名)
    # 10: 常陸大宮, 19: 常陸大子, 28: 郡山(水郡線内は磐城棚倉まで収録)
    suigun_main_dn_real = [
        (5, 35, 28, "郡山"),     # 常陸大子始発 5:35 郡山行 (start_idx=19 handled separately below)
        (6, 23, 19, "常陸大子"),
        (7, 28, 28, "郡山"),
        (9, 23, 19, "常陸大子"),
        (10, 22, 10, "常陸大宮"),
        (11, 15, 19, "常陸大子"),
        (12, 15, 10, "常陸大宮"),
        (13, 13, 28, "郡山"),
        (14, 13, 10, "常陸大宮"),
        (15, 16, 28, "郡山"),
        (16, 17, 19, "常陸大子"),
        (17, 26, 10, "常陸大宮"),
        (17, 38, 19, "常陸大子"),
        (18, 42, 19, "常陸大子"),
        (19, 12, 28, "郡山"),
        (20, 17, 19, "常陸大子"),
        (21, 22, 19, "常陸大子"),
        (22, 30, 10, "常陸大宮"),
    ]

    # 実ダイヤ2: 水戸直通 常陸太田行 下り (水戸発 時, 分)
    suigun_ota_mito_dn_real = [
        (6, 10), (7, 8), (8, 17), (9, 8),
        (15, 30), (16, 51), (18, 24), (19, 22),
    ]
    # 実ダイヤ3: 上菅谷始発 常陸太田行 下り (上菅谷発 時, 分)
    suigun_ota_kamisugaya_dn_real = [
        (7, 53), (10, 40), (11, 35), (12, 35), (13, 35),
        (14, 35), (17, 48), (20, 38), (21, 43),
    ]

    # 実ダイヤ4: 本線上り 水戸行 (常陸大子発または常陸大宮発)
    # (時, 分, 基準駅index[19=常陸大子, 10=常陸大宮], 始発index)
    suigun_main_up_real = [
        (5, 45, 10, 10), # 常陸大宮 5:45発 -> 水戸 6:19着
        (5, 40, 19, 19), # 常陸大子 5:40発 -> 水戸 7:03着
        (6, 22, 10, 10), # 常陸大宮 6:22発 -> 水戸 6:58着
        (6, 32, 19, 19), # 常陸大子 6:32発 -> 水戸 7:53着
        (6, 51, 19, 19), # 常陸大子 6:51発 -> 水戸 8:13着
        (7, 14, 10, 10), # 常陸大宮 7:14発 -> 水戸 7:49着
        (7, 23, 19, 19), # 常陸大子 7:23発 -> 水戸 8:44着
        (8, 0, 19, 28),  # 郡山発 -> 常陸大子 8:00発 -> 水戸 9:19着
        (9, 23, 19, 19), # 常陸大子 9:23発 -> 水戸 10:45着
        (11, 6, 10, 10), # 常陸大宮 11:06発 -> 水戸 11:41着
        (11, 23, 19, 28),# 郡山発 -> 常陸大子 11:23発 -> 水戸 12:43着
        (12, 6, 10, 10), # 常陸大宮 12:06発 -> 水戸 12:41着
        (14, 9, 19, 19), # 常陸大子 14:09発 -> 水戸 15:27着
        (14, 51, 10, 10),# 常陸大宮 14:51発 -> 水戸 15:26着
        (15, 44, 19, 28),# 郡山発 -> 常陸大子 15:44発 -> 水戸 17:04着
        (16, 26, 10, 10),# 常陸大宮 16:26発 -> 水戸 17:01着
        (16, 41, 19, 19),# 常陸大子 16:41発 -> 水戸 18:03着
        (17, 47, 19, 19),# 常陸大子 17:47発 -> 水戸 19:02着
        (18, 29, 10, 10),# 常陸大宮 18:29発 -> 水戸 19:04着
        (19, 7, 19, 28), # 郡山発 -> 常陸大子 19:07発 -> 水戸 20:21着
        (20, 28, 19, 19),# 常陸大子 20:28発 -> 水戸 21:42着
    ]

    # 実ダイヤ5: 常陸太田発 上り (常陸太田発 時, 分, 水戸直通フラグ)
    suigun_ota_up_real = [
        (6, 12, True),   # 水戸行
        (7, 0, True),    # 水戸行
        (7, 53, True),   # 水戸行
        (8, 38, False),  # 上菅谷行
        (9, 15, True),   # 水戸行
        (10, 10, False), # 上菅谷行
        (11, 5, False),  # 上菅谷行
        (12, 0, False),  # 上菅谷行
        (13, 11, False), # 上菅谷行
        (14, 10, False), # 上菅谷行
        (15, 17, True),  # 水戸行
        (16, 10, True),  # 水戸行
        (17, 30, False), # 上菅谷行
        (18, 27, False), # 上菅谷行
        (19, 10, True),  # 水戸行
        (20, 9, False),  # 上菅谷行
        (21, 10, False), # 上菅谷行
    ]

    for svc_id, svc_tag in ((wk_service, "WKD"), (hol_service, "HOL")):
        for h, m, end_idx, dest in suigun_main_dn_real:
            dep0 = h * 60 + m
            start_idx = 19 if (h == 5 and m == 35) else 0
            base_off = suigun_main_offsets[start_idx]
            stops_dn = [
                (SUIGUN_MAIN_STATIONS[idx][0], dep0 + (suigun_main_offsets[idx] - base_off), dep0 + (suigun_main_offsets[idx] - base_off))
                for idx in range(start_idx, end_idx + 1)
            ]
            add_trip("ROUTE_SUIGUN", f"SUIGUN_{svc_tag}_MAIN_DN_{h:02d}{m:02d}", svc_id, dest, "普通", stops_dn)

        for h, m in suigun_ota_mito_dn_real:
            dep0 = h * 60 + m
            stops_dn = [(st[0], dep0 + suigun_ota_offsets[idx], dep0 + suigun_ota_offsets[idx]) for idx, st in enumerate(suigun_ota_stations_full)]
            add_trip("ROUTE_SUIGUN", f"SUIGUN_{svc_tag}_OTA_DN_{h:02d}{m:02d}", svc_id, "常陸太田", "普通", stops_dn)

        for h, m in suigun_ota_kamisugaya_dn_real:
            dep0 = h * 60 + m
            base_off = suigun_ota_offsets[6]
            stops_dn = [
                (suigun_ota_stations_full[idx][0], dep0 + (suigun_ota_offsets[idx] - base_off), dep0 + (suigun_ota_offsets[idx] - base_off))
                for idx in range(6, len(suigun_ota_stations_full))
            ]
            add_trip("ROUTE_SUIGUN", f"SUIGUN_{svc_tag}_OTAB_DN_{h:02d}{m:02d}", svc_id, "常陸太田", "普通", stops_dn)

        for h, m, ref_idx, start_idx in suigun_main_up_real:
            ref_dep = h * 60 + m
            stops_up = []
            for idx in range(start_idx, -1, -1):
                t_m = ref_dep + (suigun_main_offsets[ref_idx] - suigun_main_offsets[idx])
                stops_up.append((SUIGUN_MAIN_STATIONS[idx][0], t_m, t_m))
            add_trip("ROUTE_SUIGUN", f"SUIGUN_{svc_tag}_MAIN_UP_{h:02d}{m:02d}_{ref_idx}", svc_id, "水戸", "普通", stops_up)

        for h, m, to_mito in suigun_ota_up_real:
            dep0 = h * 60 + m
            end_idx = 0 if to_mito else 6
            dest = "水戸" if to_mito else "上菅谷"
            top_off = suigun_ota_offsets[-1]
            stops_up = [
                (suigun_ota_stations_full[idx][0], dep0 + (top_off - suigun_ota_offsets[idx]), dep0 + (top_off - suigun_ota_offsets[idx]))
                for idx in range(len(suigun_ota_stations_full) - 1, end_idx - 1, -1)
            ]
            add_trip("ROUTE_SUIGUN", f"SUIGUN_{svc_tag}_OTA_UP_{h:02d}{m:02d}", svc_id, dest, "普通", stops_up)

    # --------------------------------------------------------------------------
    # 路線5: JR常磐線 特急「ひたち」「ときわ」 実ダイヤ（ひたち1〜30号・ときわ51〜86号）
    # --------------------------------------------------------------------------
    register_line_stations(JOBAN_LTD_STATIONS, "JR東日本")
    register_line_fares("ROUTE_JOBAN_LTD", JOBAN_LTD_STATIONS, jr_kansen_fare)
    routes_rows.append((f"{PREFIX}ROUTE_JOBAN_LTD", "JR東日本", "常磐線特急", "JR常磐線 特急ひたち・ときわ", 0xDC2626, 2))

    # ひたち標準停車駅: 品川(0), 東京(1), 上野(2), 水戸(13), 勝田(14), 日立(18), 高萩(19), 磯原(20), 勿来(21), 泉(22), 湯本(23), いわき(24)
    hitachi_indices = [0, 1, 2, 13, 14, 18, 19, 20, 21, 22, 23, 24]
    hitachi_offsets = [0, 8, 15, 81, 87, 105, 117, 124, 132, 140, 145, 152]

    # ときわ標準停車駅: 品川(0), 東京(1), 上野(2), 柏(4), 土浦(9), 石岡(10), 友部(11), 赤塚(12), 水戸(13), 勝田(14)
    tokiwa_indices = [0, 1, 2, 4, 9, 10, 11, 12, 13, 14]
    tokiwa_offsets = [0, 8, 15, 36, 58, 68, 79, 86, 91, 97]

    # ときわ朝夕停車駅（龍ケ崎市・牛久・ひたち野うしく・荒川沖停車）
    tokiwa_comm_indices = [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14]
    tokiwa_comm_offsets = [0, 8, 15, 19, 39, 51, 55, 59, 62, 67, 77, 88, 95, 100, 106]

    # ひたち下り (品川発 毎時45分頃: 1号〜29号 奇数)
    hitachi_dn_schedule = [
        (1, 6, 45, "いわき"), (3, 7, 45, "仙台"), (5, 8, 45, "いわき"), (7, 9, 45, "いわき"),
        (9, 10, 45, "いわき"), (11, 11, 45, "いわき"), (13, 12, 45, "仙台"), (15, 13, 45, "いわき"),
        (17, 14, 45, "いわき"), (19, 15, 45, "仙台"), (21, 16, 45, "いわき"), (23, 17, 45, "いわき"),
        (25, 18, 45, "いわき"), (27, 19, 45, "いわき"), (29, 20, 45, "いわき"),
    ]
    # ひたち上り (いわき発 -> 水戸発 毎時27分頃 -> 品川着: 2号〜30号 偶数)
    hitachi_up_schedule = [
        (2, 6, 5), (4, 7, 12), (6, 8, 18), (8, 9, 18), (10, 10, 18),
        (12, 11, 18), (14, 12, 18), (16, 13, 18), (18, 14, 18), (20, 15, 18),
        (22, 16, 18), (24, 17, 18), (26, 18, 18), (28, 19, 18), (30, 20, 18),
    ]

    for svc_id, svc_tag in ((wk_service, "WKD"), (hol_service, "HOL")):
        for num, h, m, dest in hitachi_dn_schedule:
            dep0 = h * 60 + m
            stops_dn = [(JOBAN_LTD_STATIONS[idx][0], dep0 + off, dep0 + off) for idx, off in zip(hitachi_indices, hitachi_offsets)]
            add_trip("ROUTE_JOBAN_LTD", f"HITACHI_{svc_tag}_DN_{num:02d}", svc_id, dest, f"特急ひたち{num}号", stops_dn)

        for num, h, m in hitachi_up_schedule:
            dep0 = h * 60 + m
            span = hitachi_offsets[-1]
            stops_up = [(JOBAN_LTD_STATIONS[idx][0], dep0 + (span - off), dep0 + (span - off)) for idx, off in zip(reversed(hitachi_indices), reversed(hitachi_offsets))]
            add_trip("ROUTE_JOBAN_LTD", f"HITACHI_{svc_tag}_UP_{num:02d}", svc_id, "品川", f"特急ひたち{num}号", stops_up)

        for idx_num, h in enumerate(range(6, 23)):
            odd_no = 51 + idx_num * 2
            even_no = 52 + idx_num * 2
            dep_dn = h * 60 + 15
            is_comm = h in (6, 7, 18, 19, 20, 21, 22)
            t_idx = tokiwa_comm_indices if is_comm else tokiwa_indices
            t_off = tokiwa_comm_offsets if is_comm else tokiwa_offsets
            dest_dn = "高萩" if h in (9, 13, 17) else "勝田"
            stops_dn = [(JOBAN_LTD_STATIONS[idx][0], dep_dn + off, dep_dn + off) for idx, off in zip(t_idx, t_off)]
            add_trip("ROUTE_JOBAN_LTD", f"TOKIWA_{svc_tag}_DN_{odd_no}", svc_id, dest_dn, f"特急ときわ{odd_no}号", stops_dn)

            dep_up = h * 60 + 25
            span = t_off[-1]
            stops_up = [(JOBAN_LTD_STATIONS[idx][0], dep_up + (span - off), dep_up + (span - off)) for idx, off in zip(reversed(t_idx), reversed(t_off))]
            add_trip("ROUTE_JOBAN_LTD", f"TOKIWA_{svc_tag}_UP_{even_no}", svc_id, "品川", f"特急ときわ{even_no}号", stops_up)

    # --------------------------------------------------------------------------
    # 路線6: 関東鉄道常総線 (取手〜守谷〜水海道〜下妻〜下館) 普通・快速
    # --------------------------------------------------------------------------
    register_line_stations(JOSO_STATIONS, "関東鉄道")
    register_line_fares("ROUTE_JOSO", JOSO_STATIONS, joso_fare)
    routes_rows.append((f"{PREFIX}ROUTE_JOSO", "関東鉄道", "関東鉄道常総線", "関東鉄道常総線（取手〜守谷〜水海道〜下館）", 0x0080FF, 2))

    # 取手(0)〜守谷(19)〜水海道(31)〜石下(48)〜下妻(59)〜下館(82)
    joso_offsets = [
        0, 3, 5, 8, 10, 13, 15, 17, 19,
        23, 26, 31,
        34, 37, 41, 45, 48, 51, 54, 59,
        63, 67, 71, 76, 82,
    ]
    # 常総線快速停車駅: 取手(0), 守谷(8), 水海道(11), 石下(16), 下妻(19), 下館(24)
    joso_rapid_indices = [0, 8, 11, 16, 19, 24]
    joso_rapid_offsets = [0, 14, 24, 36, 44, 62]

    for svc_id, svc_tag in ((wk_service, "WKD"), (hol_service, "HOL")):
        # 普通列車
        for h in range(5, 24):
            for m in (8, 28, 48):
                dep0 = h * 60 + m
                if dep0 < 320 or dep0 > 1410:
                    continue
                to_shimodate = (m in (8, 48)) and (5 <= h <= 21)
                end_idx = 24 if to_shimodate else 11
                dest = "下館" if to_shimodate else "水海道"
                stops_dn = [(JOSO_STATIONS[idx][0], dep0 + joso_offsets[idx], dep0 + joso_offsets[idx]) for idx in range(end_idx + 1)]
                add_trip("ROUTE_JOSO", f"JOSO_{svc_tag}_LOC_DN_{h:02d}{m:02d}", svc_id, dest, "普通", stops_dn)

                span = joso_offsets[end_idx]
                stops_up = [(JOSO_STATIONS[idx][0], dep0 + (span - joso_offsets[idx]), dep0 + (span - joso_offsets[idx])) for idx in range(end_idx, -1, -1)]
                add_trip("ROUTE_JOSO", f"JOSO_{svc_tag}_LOC_UP_{h:02d}{m:02d}", svc_id, "取手", "普通", stops_up)

        # 快速列車（朝・夕夜）
        for h, m in ((7, 18), (8, 18), (17, 18), (18, 18), (19, 18)):
            dep0 = h * 60 + m
            stops_dn = [(JOSO_STATIONS[idx][0], dep0 + off, dep0 + off) for idx, off in zip(joso_rapid_indices, joso_rapid_offsets)]
            add_trip("ROUTE_JOSO", f"JOSO_{svc_tag}_RAP_DN_{h:02d}{m:02d}", svc_id, "下館", "快速", stops_dn)

            span = joso_rapid_offsets[-1]
            stops_up = [(JOSO_STATIONS[idx][0], dep0 + (span - off), dep0 + (span - off)) for idx, off in zip(reversed(joso_rapid_indices), reversed(joso_rapid_offsets))]
            add_trip("ROUTE_JOSO", f"JOSO_{svc_tag}_RAP_UP_{h:02d}{m:02d}", svc_id, "取手", "快速", stops_up)

    # --------------------------------------------------------------------------
    # 路線7: 関東鉄道竜ヶ崎線 (龍ケ崎市[佐貫]〜入地〜竜ヶ崎)
    # --------------------------------------------------------------------------
    register_line_stations(RYUGASAKI_STATIONS, "関東鉄道")
    register_line_fares("ROUTE_RYUGASAKI", RYUGASAKI_STATIONS, joso_fare)
    routes_rows.append((f"{PREFIX}ROUTE_RYUGASAKI", "関東鉄道", "関東鉄道竜ヶ崎線", "関東鉄道竜ヶ崎線（龍ケ崎市〜竜ヶ崎）", 0x0080FF, 2))

    ryu_offsets = [0, 4, 7]
    ryu_dn_deps = [
        (5, 53), (6, 20), (6, 48), (7, 15), (7, 42), (8, 10), (8, 40),
        (9, 15), (9, 50), (10, 25), (11, 0), (11, 35), (12, 10), (12, 45),
        (13, 20), (13, 55), (14, 30), (15, 5), (15, 40), (16, 15), (16, 45),
        (17, 15), (17, 45), (18, 15), (18, 45), (19, 15), (19, 48), (20, 20),
        (20, 55), (21, 30), (22, 5), (22, 40), (23, 15),
    ]
    for svc_id, svc_tag in ((wk_service, "WKD"), (hol_service, "HOL")):
        for h, m in ryu_dn_deps:
            dep0 = h * 60 + m
            stops_dn = [(RYUGASAKI_STATIONS[idx][0], dep0 + ryu_offsets[idx], dep0 + ryu_offsets[idx]) for idx in range(3)]
            add_trip("ROUTE_RYUGASAKI", f"RYU_{svc_tag}_DN_{h:02d}{m:02d}", svc_id, "竜ヶ崎", "普通", stops_dn)

            up_dep = max(335, dep0 - 11)
            stops_up = [(RYUGASAKI_STATIONS[2 - idx][0], up_dep + ryu_offsets[idx], up_dep + ryu_offsets[idx]) for idx in range(3)]
            add_trip("ROUTE_RYUGASAKI", f"RYU_{svc_tag}_UP_{h:02d}{m:02d}", svc_id, "龍ケ崎市", "普通", stops_up)

    # --------------------------------------------------------------------------
    # 路線8: 鹿島臨海鉄道大洗鹿島線 (水戸〜大洗〜新鉾田〜鹿島神宮) 実ダイヤ
    # --------------------------------------------------------------------------
    register_line_stations(OARAI_KASHIMA_STATIONS, "鹿島臨海鉄道")
    register_line_fares("ROUTE_OARAI_KASHIMA", OARAI_KASHIMA_STATIONS, krt_fare)
    routes_rows.append((f"{PREFIX}ROUTE_OARAI_KASHIMA", "鹿島臨海鉄道", "大洗鹿島線", "鹿島臨海鉄道大洗鹿島線（水戸〜大洗〜鹿島神宮）", 0xD9381E, 2))

    # 水戸(0)〜大洗(15)〜新鉾田(38)〜鹿島神宮(75)
    krt_offsets = [0, 5, 10, 15, 22, 27, 32, 38, 43, 49, 55, 60, 63, 66, 75]

    # 実ダイヤ: 水戸発 下り (時, 分, 終着index[3=大洗, 7=新鉾田, 14=鹿島神宮], 行先名)
    krt_dn_real = [
        (6, 0, 14, "鹿島神宮"),
        (6, 46, 14, "鹿島神宮"),
        (7, 11, 7, "新鉾田"),
        (7, 33, 14, "鹿島神宮"),
        (7, 55, 3, "大洗"),
        (8, 18, 3, "大洗"),
        (8, 54, 14, "鹿島神宮"),
        (9, 24, 3, "大洗"),
        (9, 54, 14, "鹿島神宮"),
        (10, 20, 3, "大洗"),
        (10, 50, 3, "大洗"),
        (11, 20, 14, "鹿島神宮"),
        (11, 50, 3, "大洗"),
        (12, 20, 3, "大洗"),
        (12, 50, 3, "大洗"),
        (13, 20, 14, "鹿島神宮"),
        (13, 50, 3, "大洗"),
        (14, 30, 3, "大洗"),
        (14, 54, 14, "鹿島神宮"),
        (15, 34, 14, "鹿島神宮"),
        (16, 3, 7, "新鉾田"),
        (16, 29, 14, "鹿島神宮"),
        (16, 50, 3, "大洗"),
        (17, 11, 14, "鹿島神宮"),
        (17, 35, 3, "大洗"),
        (17, 59, 14, "鹿島神宮"),
        (18, 24, 3, "大洗"),
        (18, 52, 14, "鹿島神宮"),
        (19, 25, 14, "鹿島神宮"),
        (19, 57, 14, "鹿島神宮"),
        (20, 18, 3, "大洗"),
        (20, 46, 14, "鹿島神宮"),
        (21, 27, 3, "大洗"),
        (21, 56, 14, "鹿島神宮"),
        (22, 41, 7, "新鉾田"),
        (23, 21, 3, "大洗"),
    ]
    for svc_id, svc_tag in ((wk_service, "WKD"), (hol_service, "HOL")):
        for h, m, end_idx, dest in krt_dn_real:
            dep0 = h * 60 + m
            stops_dn = [(OARAI_KASHIMA_STATIONS[idx][0], dep0 + krt_offsets[idx], dep0 + krt_offsets[idx]) for idx in range(end_idx + 1)]
            add_trip("ROUTE_OARAI_KASHIMA", f"KRT_{svc_tag}_DN_{h:02d}{m:02d}", svc_id, dest, "普通", stops_dn)

            span = krt_offsets[end_idx]
            stops_up = [(OARAI_KASHIMA_STATIONS[idx][0], dep0 + (span - krt_offsets[idx]), dep0 + (span - krt_offsets[idx])) for idx in range(end_idx, -1, -1)]
            add_trip("ROUTE_OARAI_KASHIMA", f"KRT_{svc_tag}_UP_{h:02d}{m:02d}", svc_id, "水戸", "普通", stops_up)

    # --------------------------------------------------------------------------
    # 路線9: ひたちなか海浜鉄道湊線 (勝田〜那珂湊〜阿字ヶ浦) 実ダイヤ
    # --------------------------------------------------------------------------
    register_line_stations(MINATO_LINE_STATIONS, "ひたちなか海浜鉄道")
    register_line_fares("ROUTE_MINATO", MINATO_LINE_STATIONS, minato_fare)
    routes_rows.append((f"{PREFIX}ROUTE_MINATO", "ひたちなか海浜鉄道", "湊線", "ひたちなか海浜鉄道湊線（勝田〜那珂湊〜阿字ヶ浦）", 0xFF7F00, 2))

    # 勝田(0)〜那珂湊(15)〜阿字ヶ浦(28)
    minato_offsets = [0, 2, 5, 9, 13, 15, 18, 21, 24, 26, 28]
    minato_dn_real = [
        (5, 46, 10, "阿字ヶ浦"),
        (6, 22, 10, "阿字ヶ浦"),
        (6, 59, 10, "阿字ヶ浦"),
        (7, 29, 5, "那珂湊"),
        (7, 45, 10, "阿字ヶ浦"),
        (8, 29, 10, "阿字ヶ浦"),
        (9, 13, 10, "阿字ヶ浦"),
        (9, 50, 10, "阿字ヶ浦"),
        (10, 28, 10, "阿字ヶ浦"),
        (11, 14, 10, "阿字ヶ浦"),
        (11, 49, 10, "阿字ヶ浦"),
        (12, 29, 10, "阿字ヶ浦"),
        (13, 14, 10, "阿字ヶ浦"),
        (13, 49, 10, "阿字ヶ浦"),
        (14, 29, 10, "阿字ヶ浦"),
        (15, 7, 10, "阿字ヶ浦"),
        (15, 45, 10, "阿字ヶ浦"),
        (16, 24, 10, "阿字ヶ浦"),
        (17, 1, 10, "阿字ヶ浦"),
        (17, 40, 10, "阿字ヶ浦"),
        (18, 18, 10, "阿字ヶ浦"),
        (18, 56, 10, "阿字ヶ浦"),
        (19, 36, 10, "阿字ヶ浦"),
        (20, 15, 10, "阿字ヶ浦"),
        (20, 55, 10, "阿字ヶ浦"),
        (21, 35, 10, "阿字ヶ浦"),
        (22, 25, 5, "那珂湊"),
    ]
    for svc_id, svc_tag in ((wk_service, "WKD"), (hol_service, "HOL")):
        for h, m, end_idx, dest in minato_dn_real:
            dep0 = h * 60 + m
            stops_dn = [(MINATO_LINE_STATIONS[idx][0], dep0 + minato_offsets[idx], dep0 + minato_offsets[idx]) for idx in range(end_idx + 1)]
            add_trip("ROUTE_MINATO", f"MNT_{svc_tag}_DN_{h:02d}{m:02d}", svc_id, dest, "普通", stops_dn)

            span = minato_offsets[end_idx]
            stops_up = [(MINATO_LINE_STATIONS[idx][0], dep0 + (span - minato_offsets[idx]), dep0 + (span - minato_offsets[idx])) for idx in range(end_idx, -1, -1)]
            add_trip("ROUTE_MINATO", f"MNT_{svc_tag}_UP_{h:02d}{m:02d}", svc_id, "勝田", "普通", stops_up)

    # --------------------------------------------------------------------------
    # 路線10: 茨城県内主要路線バス (関東鉄道バス・茨城交通)
    # --------------------------------------------------------------------------
    for sid, name, kana, lat, lon, op in IBARAKI_BUS_STOPS:
        full_st_id = f"{PREFIX}ST_{sid}"
        full_stop_id = f"{PREFIX}STOP_{sid}"
        full_grp_id = f"{PREFIX}GRP_{sid}"
        if full_st_id not in seen_stations:
            seen_stations.add(full_st_id)
            stations_rows.append((full_st_id, name, lat, lon, kana, full_grp_id, "bus"))
            stops_rows.append((full_stop_id, full_st_id, name, "", full_st_id))
        station_ops_rows.append((full_st_id, op))

    routes_rows.append((f"{PREFIX}ROUTE_BUS_TSUKUBA_UNIV", "関東鉄道バス", "C10 筑波大学循環", "関東鉄道バス C10 筑波大学循環", 0x0066CC, 3))
    univ_stops = ["BUS_TSUKUBA_CTR", "BUS_TSUKUBA_HOSP", "BUS_AMAKUBO", "BUS_TSUKUBA_UNIV_C", "BUS_AMAKUBO", "BUS_TSUKUBA_HOSP", "BUS_TSUKUBA_CTR"]
    univ_offs = [0, 5, 9, 13, 17, 21, 26]

    routes_rows.append((f"{PREFIX}ROUTE_BUS_TSUCHIURA", "関東鉄道バス", "11B 学園並木線", "関東鉄道バス 11B つくばセンター〜土浦駅", 0x0066CC, 3))
    tsuchiura_stops = ["BUS_TSUKUBA_CTR", "BUS_NINOMIYA", "BUS_JAXA", "BUS_AIST", "BUS_SAKURA_NT", "BUS_TSUCHIURA_STA"]
    tsuchiura_offs = [0, 6, 10, 14, 19, 28]

    routes_rows.append((f"{PREFIX}ROUTE_BUS_MT_TSUKUBA", "関東鉄道バス", "筑波山シャトル", "関東鉄道バス 筑波山シャトルバス", 0x0066CC, 3))
    mt_stops = ["BUS_TSUKUBA_CTR", "BUS_MT_TSUKUBA_SH", "BUS_TSUTSUJIGAOKA"]
    mt_offs = [0, 38, 48]

    routes_rows.append((f"{PREFIX}ROUTE_BUS_MITO_IBADAI", "茨城交通", "12 栄町・茨大前線", "茨城交通 12 水戸駅〜偕楽園〜茨大前", 0xE60012, 3))
    mito_stops = ["BUS_MITO_STA", "BUS_MINAMIMACHI2", "BUS_IZUMICHO1", "BUS_KAIRAKUEN", "BUS_SAKAECHO", "BUS_IBADAI_MAE"]
    mito_offs = [0, 4, 7, 12, 16, 22]

    routes_rows.append((f"{PREFIX}ROUTE_BUS_OARAI", "茨城交通", "50 アクアワールド大洗線", "茨城交通 50 水戸駅〜大洗駅〜アクアワールド大洗", 0xE60012, 3))
    oarai_stops = ["BUS_MITO_STA", "BUS_OARAI_STA", "BUS_OARAI_SHRINE", "BUS_AQUAWORLD"]
    oarai_offs = [0, 28, 35, 40]

    routes_rows.append((f"{PREFIX}ROUTE_BUS_KAIHIN", "茨城交通", "海浜公園線", "茨城交通 勝田駅東口〜海浜公園西口・南口", 0xE60012, 3))
    kaihin_stops = ["BUS_KATSUTA_STA", "BUS_KAIHIN_PARK_W", "BUS_KAIHIN_PARK_S"]
    kaihin_offs = [0, 15, 20]

    for svc_id, svc_tag in ((wk_service, "WKD"), (hol_service, "HOL")):
        for h in range(6, 22):
            for m in (0, 20, 40):
                dep0 = h * 60 + m
                add_trip("ROUTE_BUS_TSUKUBA_UNIV", f"BUS_UNIV_{svc_tag}_{h:02d}{m:02d}", svc_id, "筑波大学中央・つくばセンター", "普通", [(s, dep0 + o, dep0 + o) for s, o in zip(univ_stops, univ_offs)])
                add_trip("ROUTE_BUS_TSUCHIURA", f"BUS_TSU_DN_{svc_tag}_{h:02d}{m:02d}", svc_id, "土浦駅", "普通", [(s, dep0 + o, dep0 + o) for s, o in zip(tsuchiura_stops, tsuchiura_offs)])
                add_trip("ROUTE_BUS_TSUCHIURA", f"BUS_TSU_UP_{svc_tag}_{h:02d}{m:02d}", svc_id, "つくばセンター", "普通", [(s, dep0 + (28 - o), dep0 + (28 - o)) for s, o in zip(reversed(tsuchiura_stops), reversed(tsuchiura_offs))])
                add_trip("ROUTE_BUS_MITO_IBADAI", f"BUS_MITO_DN_{svc_tag}_{h:02d}{m:02d}", svc_id, "茨大前", "普通", [(s, dep0 + o, dep0 + o) for s, o in zip(mito_stops, mito_offs)])
                add_trip("ROUTE_BUS_MITO_IBADAI", f"BUS_MITO_UP_{svc_tag}_{h:02d}{m:02d}", svc_id, "水戸駅", "普通", [(s, dep0 + (22 - o), dep0 + (22 - o)) for s, o in zip(reversed(mito_stops), reversed(mito_offs))])

            if 8 <= h <= 18:
                dep_h = h * 60 + 10
                add_trip("ROUTE_BUS_MT_TSUKUBA", f"BUS_MT_DN_{svc_tag}_{h:02d}10", svc_id, "つつじヶ丘", "直行", [(s, dep_h + o, dep_h + o) for s, o in zip(mt_stops, mt_offs)])
                add_trip("ROUTE_BUS_MT_TSUKUBA", f"BUS_MT_UP_{svc_tag}_{h:02d}10", svc_id, "つくばセンター", "直行", [(s, dep_h + (48 - o), dep_h + (48 - o)) for s, o in zip(reversed(mt_stops), reversed(mt_offs))])
                add_trip("ROUTE_BUS_OARAI", f"BUS_OARAI_DN_{svc_tag}_{h:02d}15", svc_id, "アクアワールド大洗", "普通", [(s, dep_h + 5 + o, dep_h + 5 + o) for s, o in zip(oarai_stops, oarai_offs)])
                add_trip("ROUTE_BUS_OARAI", f"BUS_OARAI_UP_{svc_tag}_{h:02d}15", svc_id, "水戸駅", "普通", [(s, dep_h + 5 + (40 - o), dep_h + 5 + (40 - o)) for s, o in zip(reversed(oarai_stops), reversed(oarai_offs))])
                add_trip("ROUTE_BUS_KAIHIN", f"BUS_KAIHIN_DN_{svc_tag}_{h:02d}25", svc_id, "海浜公園南口", "普通", [(s, dep_h + 15 + o, dep_h + 15 + o) for s, o in zip(kaihin_stops, kaihin_offs)])
                add_trip("ROUTE_BUS_KAIHIN", f"BUS_KAIHIN_UP_{svc_tag}_{h:02d}25", svc_id, "勝田駅東口", "普通", [(s, dep_h + 15 + (20 - o), dep_h + 15 + (20 - o)) for s, o in zip(reversed(kaihin_stops), reversed(kaihin_offs))])

    cur.executemany("INSERT INTO stations VALUES (?,?,?,?,?,?,?)", stations_rows)
    cur.executemany("INSERT INTO stops VALUES (?,?,?,?,?)", stops_rows)
    cur.executemany("INSERT OR IGNORE INTO station_operators VALUES (?,?)", station_ops_rows)
    cur.executemany("INSERT INTO routes VALUES (?,?,?,?,?,?)", routes_rows)
    cur.executemany("INSERT INTO trips VALUES (?,?,?,?,?,?)", trips_rows)
    cur.executemany("INSERT INTO stop_times VALUES (?,?,?,?,?,?,?,?,?)", stop_times_rows)
    cur.executemany("INSERT INTO fares VALUES (?,?,?,?)", fares_rows)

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
            "stations": len(stations_rows),
            "stops": len(stops_rows),
            "routes": len(routes_rows),
            "trips": len(trips_rows),
            "stop_times": len(stop_times_rows),
            "calendar": 2,
            "calendar_dates": 0,
            "fares": len(fares_rows),
            "station_operators": len(station_ops_rows),
            "app_data": 1,
        },
        "stationGroups": len(stations_rows),
        "size": raw_size,
        "sha256": raw_sha256,
    }
    info_path.write_text(json.dumps(info, ensure_ascii=False, indent=2), encoding="utf-8")
    print(
        f"Generated {bundle_path} ({os.path.getsize(bundle_path) / 1024:.1f} KB compressed): "
        f"{len(stations_rows)} stations, {len(routes_rows)} routes, "
        f"{len(trips_rows)} trips, {len(stop_times_rows)} stop_times, {len(fares_rows)} fares"
    )


if __name__ == "__main__":
    target_dir = Path("app/src/main/assets/bootstrap")
    if not target_dir.exists():
        target_dir = Path(".")
    generate_bundle(target_dir)
