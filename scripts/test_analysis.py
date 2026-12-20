"""Checks that censored observations and invalid raw data cannot look successful."""
import csv
import tempfile
import unittest
from pathlib import Path

from analyze import validate


class MeasurementValidationTests(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.path = Path(self.directory.name) / "sample.csv"
        self.row = dict(run="r1", nodes="2", live="2", reached="1", coverage="0.5", duration_ms="1000",
                        t50_ms="2", t90_ms="", t99_ms="", messages="1", bytes="13", received="0",
                        dropped="0", duplicates="0", errors="0")
        self.nodes = [dict(run="r1", node=str(i), first_ms="2" if i == 0 else "", sent="1" if i == 0 else "0",
                           bytes="13" if i == 0 else "0", received="0", dropped="0", duplicates="0", errors="0", failed="0")
                      for i in range(2)]

    def check(self):
        with self.path.with_name("sample-nodes.csv").open("w", newline="", encoding="utf-8") as file:
            writer = csv.DictWriter(file, fieldnames=self.nodes[0].keys())
            writer.writeheader()
            writer.writerows(self.nodes)
        validate([self.row], self.path)

    def test_censored_threshold_is_valid(self):
        self.check()

    def test_missing_threshold_cannot_be_zero(self):
        self.row["t99_ms"] = "0"
        with self.assertRaisesRegex(ValueError, "Threshold mismatch"):
            self.check()

    def test_duplicate_node_is_rejected(self):
        self.nodes[1]["node"] = "0"
        with self.assertRaisesRegex(ValueError, "duplicate nodes"):
            self.check()

    def test_failed_node_cannot_send(self):
        self.nodes[0]["failed"] = "1"
        with self.assertRaisesRegex(ValueError, "Failed node participated"):
            self.check()

    def test_summary_must_match_raw_counters(self):
        self.row["messages"] = "999"
        with self.assertRaisesRegex(ValueError, "Counter mismatch"):
            self.check()


if __name__ == "__main__":
    unittest.main()
