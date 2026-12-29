#!/usr/bin/env python3
"""python tools/region-build/test_add_extra_places.py (no network, no osmium)."""
import os
import sqlite3
import sys
import unittest
from unittest import mock

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
for m in ("osmium", "shapely", "shapely.geometry", "shapely.prepared", "shapely.wkb"):
    sys.modules.setdefault(m, mock.MagicMock())
import add_extra_places as extra  # noqa: E402
from build_search_index import canonical_street, normalize  # noqa: E402
from overture_geo import Index  # noqa: E402

LAT, LON = -26.0730, -65.9760


class Area:
    """Stands for AdminLookup: everything north of 40 S is inside."""
    def __init__(self, name):
        self.name = name

    def find(self, lat, lon):
        return self.name if lat > -40 else None


def index():
    db = sqlite3.connect(":memory:")
    db.executescript("""
      CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT);
      CREATE TABLE label(id INTEGER PRIMARY KEY, text TEXT);
      CREATE TABLE street(id INTEGER PRIMARY KEY, name TEXT, locality_id INT, admin_id INT, lat INT, lon INT);
      CREATE TABLE addr(street_id INT, number INT, label TEXT, lat INT, lon INT);
      CREATE TABLE interp(street_id INT, n1 INT, n2 INT, lat1 INT, lon1 INT, lat2 INT, lon2 INT);
      CREATE TABLE place(id INTEGER PRIMARY KEY, kind TEXT, name TEXT, cat TEXT, locality_id INT, admin_id INT, lat INT, lon INT);
      INSERT INTO label VALUES(1, 'Cafayate, Salta');
      INSERT INTO place VALUES(1, 'l', 'Cafayate', 'town', NULL, 1, -26073000, -65976000);
      INSERT INTO place VALUES(2, 'p', 'Hotel Asturias', 'tourism=hotel', NULL, 1, -26073100, -65976000);
    """)
    db.executemany("INSERT INTO place(kind, name, cat, lat, lon) VALUES('p', 'YPF', 'amenity=fuel', ?, -60000000)",
                   [(-30000000 - i * 1000000,) for i in range(extra.FUEL_NAME_MIN)])
    return db


def place(name, category="restaurant", lat=LAT, lon=LON, **more):
    return {"id": name, "name": name, "lat": lat, "lon": lon, "confidence": 0.95, "basic_category": category,
            "sources": ["meta"], "addresses": [{"country": "AR", "locality": "Cafayate"}], **more}


class ExtraPlacesTest(unittest.TestCase):
    def pick(self, *rows):
        db = index()
        kept, drops = extra.pick(rows, db, Index(db, normalize, canonical_street), Area("Salta"))
        return db, kept, drops

    def test_keeps_only_what_is_new_and_reliable(self):
        _, kept, drops = self.pick(
            place("Bodega Nueva"),
            place("Bodega Nueva", lat=LAT + 0.0005, id="copy", confidence=0.91),
            place("Hotel Asturias", "hotel"),
            place("Dudoso", confidence=0.8),
            place("Sin uso"),
            place("Cafayate"),
            place("Del otro lado", lat=-45.0, addresses=[{"country": "AR"}]),
            place("Lejos", lat=-31.0))
        self.assertEqual(["Bodega Nueva"], [p["name"] for p in kept])
        self.assertEqual(0.95, kept[0]["confidence"])
        self.assertEqual({"repeated": 1, "already in OpenStreetMap": 1, "source": 1, "name": 2,
                          "outside the country": 1, "far from its town": 1}, dict(drops))

    def test_a_longer_name_of_the_same_kind_is_the_same_place(self):
        near = LAT + 0.0007         # some 80 m
        _, kept, _ = self.pick(place("Asturias Gran Hotel Cafayate", "hotel", lat=near),
                               place("Asturias Viajes Cafayate", "travel_service", lat=near))
        self.assertEqual(["Asturias Viajes Cafayate"], [p["name"] for p in kept])

    def test_never_fuel_nor_emergency_by_category(self):
        _, kept, drops = self.pick(place("YPF", "cafe"), place("YPF San Cristóbal", "cafe"), place("Full YPF", "cafe"),
                                   place("Hospital Zonal", "hospital"))
        self.assertEqual(3, drops["fuel brand"])
        self.assertEqual([("Hospital Zonal", "overture=hospital")], [(p["name"], p["cat"]) for p in kept])

    def test_written_apart_from_the_checked_places(self):
        db, kept, _ = self.pick(place("Bodega Nueva"))
        before = db.execute("SELECT * FROM place").fetchall()
        for _ in range(2):      # running it again replaces them
            extra.write(db, kept, Area("Salta"), Area("Cafayate"))
        self.assertEqual(before, db.execute("SELECT * FROM place").fetchall())
        self.assertEqual([("Bodega Nueva", "Cafayate", "Cafayate, Salta")], db.execute(
            "SELECT e.name, l.text, a.text FROM extra e JOIN label l ON l.id = locality_id "
            "JOIN label a ON a.id = admin_id").fetchall())
        self.assertEqual([(1,)], db.execute(
            "SELECT docid FROM extra_search WHERE extra_search MATCH 'name:bodega* area:cafayate*'").fetchall())
        self.assertEqual([("1",)], db.execute("SELECT value FROM meta WHERE key = 'extra_version'").fetchall())


if __name__ == "__main__":
    unittest.main()
