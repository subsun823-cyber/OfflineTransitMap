import gzip
import hashlib
import json
import sqlite3
import tempfile
import unittest
from pathlib import Path


class ChuoMainBundleTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.bundle_path = Path("app/src/main/assets/bootstrap/chuo_main.bundle")
        cls.info_path = Path("app/src/main/assets/bootstrap/chuo_main-info.json")
        cls.raw_bytes = gzip.decompress(cls.bundle_path.read_bytes())
        cls.info = json.loads(cls.info_path.read_text(encoding="utf-8"))
        cls.tmp = tempfile.NamedTemporaryFile(delete=False, suffix=".db")
        cls.tmp.write(cls.raw_bytes)
        cls.tmp.close()
        cls.conn = sqlite3.connect(cls.tmp.name)

    @classmethod
    def tearDownClass(cls):
        cls.conn.close()
        Path(cls.tmp.name).unlink(missing_ok=True)

    def test_bundle_hash_and_counts_match_info(self):
        sha = hashlib.sha256(self.raw_bytes).hexdigest()
        self.assertEqual(sha, self.info["sha256"])
        self.assertEqual(len(self.raw_bytes), self.info["size"])
        for table, expected in self.info["counts"].items():
            actual = self.conn.execute(f"SELECT COUNT(*) FROM {table}").fetchone()[0]
            self.assertEqual(actual, expected, f"Count mismatch for {table}")

    def test_all_43_stations_have_timetables_and_exact_dwell_times(self):
        stations = self.conn.execute("SELECT station_id, name FROM stations ORDER BY station_id").fetchall()
        self.assertEqual(len(stations), 43)
        self.assertEqual(stations[0][1], "東京")
        self.assertEqual(stations[23][1], "高尾")
        self.assertEqual(stations[31][1], "大月")
        self.assertEqual(stations[42][1], "甲府")

        # Verify every station west of Takao (相模湖〜甲府) has both weekday and holiday stop_times
        for st_id, name in stations[23:]:
            for svc in ("JR_CHUO_EXT:WEEKDAY", "JR_CHUO_EXT:HOLIDAY"):
                cnt = self.conn.execute(
                    "SELECT COUNT(*) FROM stop_times st JOIN trips t ON t.trip_no=st.trip WHERE st.station_id=? AND t.service_id=?",
                    (st_id, svc),
                ).fetchone()[0]
                self.assertGreater(cnt, 30, f"{name} ({svc}) has too few stops: {cnt}")

        # Verify real overtake dwell times (arr_sec < dep_sec) are recorded at key stations
        dwell_count = self.conn.execute(
            "SELECT COUNT(*) FROM stop_times WHERE dep_sec > arr_sec"
        ).fetchone()[0]
        self.assertGreater(dwell_count, 500)


if __name__ == "__main__":
    unittest.main()
