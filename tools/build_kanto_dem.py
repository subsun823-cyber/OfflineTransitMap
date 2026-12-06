#!/usr/bin/env python3
"""
国土地理院 基盤地図情報 数値標高モデル (dem_png) から
関東圏オフライン標高グリッド (kanto_dem.bin.gz) を生成するビルドスクリプト。

出力フォーマット (GZIP圧縮バイナリ, Big-Endian):
  - Magic: 4 bytes ("KDEM")
  - Version: uint16 (1)
  - Rows (lat steps): uint16
  - Cols (lon steps): uint16
  - MinLat (micro-deg, int32), MaxLat (micro-deg, int32)
  - MinLon (micro-deg, int32), MaxLon (micro-deg, int32)
  - Scale: uint16 (2 => 0.5m単位の int16)
  - Data: rows * cols * int16 (row 0 = minLat .. row rows-1 = maxLat, col 0 = minLon .. col cols-1 = maxLon)
          海抜0m・海域・欠損は 0。
"""

import concurrent.futures
import gzip
import math
import os
import struct
import sys
import time
import urllib.error
import urllib.request
import zlib

sys.stdout.reconfigure(encoding="utf-8")

ZOOM = 10
MIN_LAT = 35.15
MAX_LAT = 36.25
MIN_LON = 138.90
MAX_LON = 140.40
STEP_DEG = 0.002  # 約220m間隔 (551 x 751 = 413,801点)
SCALE = 2         # 0.5m刻み

OUT_PATH = sys.argv[1] if len(sys.argv) > 1 else "app/src/main/assets/bootstrap/kanto_dem.bin.gz"


def latlon_to_tile_xy(lat_deg: float, lon_deg: float, z: int):
    n = 2.0 ** z
    x = int((lon_deg + 180.0) / 360.0 * n)
    lat_rad = math.radians(lat_deg)
    y = int((1.0 - math.asinh(math.tan(lat_rad)) / math.pi) / 2.0 * n)
    return x, y


def latlon_to_tile_px(lat_deg: float, lon_deg: float, z: int):
    n = 2.0 ** z
    fx = (lon_deg + 180.0) / 360.0 * n
    lat_rad = math.radians(lat_deg)
    fy = (1.0 - math.asinh(math.tan(lat_rad)) / math.pi) / 2.0 * n
    tx, ty = int(fx), int(fy)
    px = min(255, max(0, int((fx - tx) * 256.0)))
    py = min(255, max(0, int((fy - ty) * 256.0)))
    return tx, ty, px, py


def decode_png_rgb(png_bytes: bytes):
    """純Python PNGデコーダ（8bit RGB / RGBA / Grayscale対応）"""
    if png_bytes[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("Invalid PNG signature")

    pos = 8
    width = height = bit_depth = color_type = 0
    idat_chunks = []

    while pos < len(png_bytes):
        length = struct.unpack(">I", png_bytes[pos:pos + 4])[0]
        ctype = png_bytes[pos + 4:pos + 8]
        cdata = png_bytes[pos + 8:pos + 8 + length]
        pos += 12 + length
        if ctype == b"IHDR":
            width, height, bit_depth, color_type, _, _, interlace = struct.unpack(">IIBBBBB", cdata)
            if bit_depth != 8 or interlace != 0:
                raise ValueError(f"Unsupported PNG: depth={bit_depth}, interlace={interlace}")
        elif ctype == b"IDAT":
            idat_chunks.append(cdata)
        elif ctype == b"IEND":
            break

    bpp = {2: 3, 6: 4, 0: 1}[color_type]
    raw = zlib.decompress(b"".join(idat_chunks))
    stride = width * bpp
    out = bytearray(height * stride)
    src_i = 0
    dst_i = 0

    for y in range(height):
        flt = raw[src_i]
        src_i += 1
        row_start = dst_i
        prev_start = dst_i - stride
        if flt == 0:
            out[row_start:row_start + stride] = raw[src_i:src_i + stride]
        elif flt == 1:
            for x in range(stride):
                a = out[row_start + x - bpp] if x >= bpp else 0
                out[row_start + x] = (raw[src_i + x] + a) & 0xFF
        elif flt == 2:
            for x in range(stride):
                b = out[prev_start + x] if y > 0 else 0
                out[row_start + x] = (raw[src_i + x] + b) & 0xFF
        elif flt == 3:
            for x in range(stride):
                a = out[row_start + x - bpp] if x >= bpp else 0
                b = out[prev_start + x] if y > 0 else 0
                out[row_start + x] = (raw[src_i + x] + ((a + b) >> 1)) & 0xFF
        elif flt == 4:
            for x in range(stride):
                a = out[row_start + x - bpp] if x >= bpp else 0
                b = out[prev_start + x] if y > 0 else 0
                c = out[prev_start + x - bpp] if (y > 0 and x >= bpp) else 0
                p = a + b - c
                pa = abs(p - a)
                pb = abs(p - b)
                pc = abs(p - c)
                pr = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
                out[row_start + x] = (raw[src_i + x] + pr) & 0xFF
        else:
            raise ValueError(f"Unsupported PNG filter {flt}")
        src_i += stride
        dst_i += stride

    return width, height, bpp, out


def decode_gsi_dem_tile(png_bytes: bytes):
    w, h, bpp, buf = decode_png_rgb(png_bytes)
    elev = [0.0] * (w * h)
    idx = 0
    for i in range(0, len(buf), bpp):
        r = buf[i]
        g = buf[i + 1] if bpp >= 3 else 0
        b = buf[i + 2] if bpp >= 3 else 0
        x = (r << 16) | (g << 8) | b
        if x == 0x800000:
            elev[idx] = 0.0
        elif x < 0x800000:
            elev[idx] = x * 0.01
        else:
            elev[idx] = (x - 0x1000000) * 0.01
        idx += 1
    return elev


def fetch_tile(args):
    z, tx, ty = args
    url = f"https://cyberjapandata.gsi.go.jp/xyz/dem_png/{z}/{tx}/{ty}.png"
    req = urllib.request.Request(url, headers={"User-Agent": "OfflineTransitMap/1.0"})
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            data = resp.read()
        return (tx, ty), decode_gsi_dem_tile(data)
    except urllib.error.HTTPError as e:
        if e.code == 404:
            # 海域タイル
            return (tx, ty), None
        raise


def main():
    t0 = time.time()
    x_min, y_max = latlon_to_tile_xy(MIN_LAT, MIN_LON, ZOOM)
    x_max, y_min = latlon_to_tile_xy(MAX_LAT, MAX_LON, ZOOM)

    tile_coords = [(ZOOM, tx, ty) for tx in range(x_min, x_max + 1) for ty in range(y_min, y_max + 1)]
    print(f"Fetching {len(tile_coords)} GSI dem_png tiles (z={ZOOM}, x={x_min}..{x_max}, y={y_min}..{y_max})...")

    tiles = {}
    with concurrent.futures.ThreadPoolExecutor(max_workers=6) as ex:
        for key, elev in ex.map(fetch_tile, tile_coords):
            tiles[key] = elev

    loaded = sum(1 for v in tiles.values() if v is not None)
    print(f"Decoded {loaded}/{len(tile_coords)} land tiles in {time.time() - t0:.1f}s")

    rows = int(round((MAX_LAT - MIN_LAT) / STEP_DEG)) + 1
    cols = int(round((MAX_LON - MIN_LON) / STEP_DEG)) + 1
    print(f"Sampling regular grid: {rows} x {cols} ({rows * cols:,} points)...")

    grid = bytearray(rows * cols * 2)
    pack_into = struct.pack_into
    offset = 0
    min_h = 9999.0
    max_h = -9999.0

    for r in range(rows):
        lat = MIN_LAT + r * STEP_DEG
        for c in range(cols):
            lon = MIN_LON + c * STEP_DEG
            tx, ty, px, py = latlon_to_tile_px(lat, lon, ZOOM)
            tile = tiles.get((tx, ty))
            h = tile[py * 256 + px] if tile is not None else 0.0
            if h < min_h:
                min_h = h
            if h > max_h:
                max_h = h
            val = int(round(h * SCALE))
            if val < -32767:
                val = -32767
            elif val > 32767:
                val = 32767
            pack_into(">h", grid, offset, val)
            offset += 2

    header = struct.pack(
        ">4sHHHiiiiH",
        b"KDEM",
        1,
        rows,
        cols,
        int(round(MIN_LAT * 1_000_000)),
        int(round(MAX_LAT * 1_000_000)),
        int(round(MIN_LON * 1_000_000)),
        int(round(MAX_LON * 1_000_000)),
        SCALE,
    )

    os.makedirs(os.path.dirname(OUT_PATH), exist_ok=True)
    with gzip.open(OUT_PATH, "wb", compresslevel=9) as f:
        f.write(header)
        f.write(grid)

    size_kb = os.path.getsize(OUT_PATH) / 1024.0
    print(f"Saved {OUT_PATH} ({size_kb:.1f} KB), elev range: {min_h:.1f}m .. {max_h:.1f}m in {time.time() - t0:.1f}s")

    # 既知地点のサニティチェック
    samples = [
        ("東京駅", 35.6812, 139.7671),
        ("新宿駅", 35.6896, 139.7006),
        ("国分寺駅", 35.7003, 139.4803),
        ("八王子駅", 35.6556, 139.3389),
        ("高尾山口駅", 35.6322, 139.2699),
        ("高尾山頂", 35.6252, 139.2437),
    ]
    for name, slat, slon in samples:
        r_idx = min(rows - 1, max(0, int(round((slat - MIN_LAT) / STEP_DEG))))
        c_idx = min(cols - 1, max(0, int(round((slon - MIN_LON) / STEP_DEG))))
        v = struct.unpack_from(">h", grid, (r_idx * cols + c_idx) * 2)[0] / float(SCALE)
        print(f"  Check {name}: {v:.1f}m")


if __name__ == "__main__":
    main()
