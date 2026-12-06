#!/usr/bin/env python3
"""
国土地理院 (GSI) の公式 Noto Sans CJK JP Regular (SIL OFL) SDF PBF グリフ全BMP範囲
(0-255.pbf 〜 65280-65535.pbf) を app/src/main/assets/NotoSansRegular/ へ一括取得する。
これにより端末フォントに依存せず、完全オフラインで地図上の全文字を Noto Sans JP で描画できる。
"""
import concurrent.futures
import os
import urllib.request

BASE_URL = "https://maps.gsi.go.jp/xyz/noto-jp/NotoSansCJKjp-Regular"
OUT_DIR = "app/src/main/assets/NotoSansRegular"
os.makedirs(OUT_DIR, exist_ok=True)

ranges = [(i * 256, i * 256 + 255) for i in range(256)]

def fetch_one(rng):
    s, e = rng
    fname = f"{s}-{e}.pbf"
    url = f"{BASE_URL}/{fname}"
    out_path = os.path.join(OUT_DIR, fname)
    req = urllib.request.Request(url, headers={"User-Agent": "OfflineTransitMap/1.1"})
    try:
        with urllib.request.urlopen(req, timeout=15) as r:
            data = r.read()
        with open(out_path, "wb") as f:
            f.write(data)
        return (fname, len(data), None)
    except Exception as ex:
        return (fname, 0, str(ex))

total_bytes = 0
ok = 0
errors = []
with concurrent.futures.ThreadPoolExecutor(max_workers=16) as pool:
    for fname, sz, err in pool.map(fetch_one, ranges):
        if err:
            errors.append((fname, err))
        else:
            ok += 1
            total_bytes += sz

print(f"Downloaded {ok}/256 PBF ranges, total size: {total_bytes / (1024 * 1024):.2f} MB")
if errors:
    print(f"Errors ({len(errors)}):", errors[:10])
