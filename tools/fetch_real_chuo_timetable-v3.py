# -*- coding: utf-8 -*-
"""
JR中央本線（東京〜高尾〜大月〜甲府 全43駅）実ダイヤ・オフライン時刻表バンドル生成スクリプト (v3互換エントリ)
"""
from pathlib import Path
from fetch_real_chuo_timetable import generate_bundle

if __name__ == "__main__":
    target_dir = Path("app/src/main/assets/bootstrap")
    if not target_dir.exists():
        target_dir = Path(".")
    generate_bundle(target_dir)
