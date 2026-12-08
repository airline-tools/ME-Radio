#!/usr/bin/env python3
"""Offline integrity checks for the bundled ME Radio station catalog."""

import json
import re
import unittest
from pathlib import Path
from urllib.parse import urlparse


ROOT = Path(__file__).resolve().parents[1]
CATALOG = ROOT / "composeApp/src/commonMain/composeResources/files/stations.json"
REMOTE_SOURCE = ROOT / "composeApp/src/commonMain/kotlin/org/onedroid/radiowave/data/network/RemoteRadioDataSourceImpl.kt"


class StationCatalogTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.raw = CATALOG.read_text(encoding="utf-8")
        cls.stations = json.loads(cls.raw)

    def test_catalog_is_non_empty_array(self):
        self.assertIsInstance(self.stations, list)
        self.assertGreater(len(self.stations), 0)

    def test_every_station_has_required_fields(self):
        required = ("id", "name", "frequency", "category")
        for index, station in enumerate(self.stations):
            with self.subTest(station_index=index):
                self.assertIsInstance(station, dict)
                for field in required:
                    self.assertIsInstance(station.get(field), str)
                    self.assertTrue(station[field].strip(), f"Missing {field}")

    def test_station_ids_are_unique(self):
        ids = [station["id"].strip() for station in self.stations]
        self.assertEqual(len(ids), len(set(ids)), "Duplicate station IDs found")

    def test_each_station_has_a_stream_or_dynamic_maspero_source(self):
        for station in self.stations:
            with self.subTest(station=station.get("id")):
                stream = station.get("stream")
                maspero_name = station.get("masperoName")
                self.assertTrue(
                    (isinstance(stream, str) and stream.strip())
                    or (isinstance(maspero_name, str) and maspero_name.strip()),
                    "Station has neither a stream URL nor a Maspero lookup name",
                )

    def test_stream_urls_are_http_urls(self):
        for station in self.stations:
            stream = station.get("stream")
            if not stream:
                continue
            with self.subTest(station=station["id"]):
                parsed = urlparse(stream)
                self.assertIn(parsed.scheme, ("http", "https"))
                self.assertTrue(parsed.netloc)

    def test_maspero_lookup_names_are_unique_after_normalization(self):
        names = [
            re.sub(r"\s+", "", station["masperoName"].strip()).replace("ـ", "")
            for station in self.stations
            if isinstance(station.get("masperoName"), str) and station["masperoName"].strip()
        ]
        self.assertEqual(len(names), len(set(names)), "Duplicate Maspero lookup names found")

    def test_app_uses_current_me_radio_catalog_endpoints(self):
        source = REMOTE_SOURCE.read_text(encoding="utf-8")
        self.assertIn(
            "https://raw.githubusercontent.com/me-radio/ME-Radio/main/composeApp/src/commonMain/composeResources/files/stations.json",
            source,
        )
        self.assertIn(
            "https://raw.githubusercontent.com/me-radio/maspero-stream-finder/main/maspero-streams.json",
            source,
        )
        self.assertNotIn("raw.githubusercontent.com/airline-tools/", source)


if __name__ == "__main__":
    unittest.main(verbosity=2)
