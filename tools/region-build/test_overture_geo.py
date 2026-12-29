#!/usr/bin/env python3
"""python tools/region-build/test_overture_geo.py (no network, no osmium)."""
import importlib
import os
import sqlite3
import sys
import unittest
from unittest import mock

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
# build_search_index imports these at the top; only its two text functions are used here.
for _name in ("osmium", "shapely", "shapely.wkb", "shapely.geometry", "shapely.prepared"):
    try:
        importlib.import_module(_name)
    except ImportError:
        sys.modules[_name] = mock.MagicMock()
from build_search_index import canonical_street, normalize  # noqa: E402
from overture_geo import Index, repeats  # noqa: E402

M = 1 / 111320.0  # degrees of latitude in a metre
LAT, LON = -35.0, -60.0


def u(deg):
    return round(deg * 1e6)


def index():
    db = sqlite3.connect(":memory:")
    db.executescript("""
      CREATE TABLE label(id INTEGER PRIMARY KEY, text TEXT);
      CREATE TABLE street(id INTEGER PRIMARY KEY, name TEXT, locality_id INT, admin_id INT, lat INT, lon INT);
      CREATE TABLE addr(street_id INT, number INT, label TEXT, lat INT, lon INT,
                        PRIMARY KEY(street_id, number, lat, lon)) WITHOUT ROWID;
      CREATE TABLE interp(street_id INT, n1 INT, n2 INT, lat1 INT, lon1 INT, lat2 INT, lon2 INT,
                          PRIMARY KEY(street_id, n1, n2, lat1, lon1)) WITHOUT ROWID;
      CREATE TABLE place(id INTEGER PRIMARY KEY, kind TEXT, name TEXT, cat TEXT, locality_id INT,
                         admin_id INT, lat INT, lon INT);
    """)
    db.execute("insert into label values(1, 'Partido de Las Flores, Buenos Aires')")

    def street(sid, name, north):
        db.execute("insert into street values(?,?,0,1,?,?)", (sid, name, u(LAT + north * M), u(LON)))

    def addr(sid, number, north):
        db.execute("insert into addr values(?,?,'',?,?)", (sid, number, u(LAT + north * M), u(LON)))

    street(1, "Avenida 25 de Mayo", 0)
    addr(1, 340, 100)
    street(2, "Calle 50", 0)
    addr(2, 1234, 50)
    # Two streets of one name: interpolation on the near one, an exact number on the far one.
    street(3, "Mitre", 0)
    db.execute("insert into interp values(3, 200, 100, ?, ?, ?, ?)",       # numbered backwards
               (u(LAT + 200 * M), u(LON), u(LAT), u(LON)))
    street(4, "Mitre", 8000)
    addr(4, 150, 8000)
    # The near street has no numbers at all.
    street(5, "Belgrano", 30)
    street(6, "Belgrano", 8000)
    addr(6, 500, 8000)
    # The near street is written longer in OSM; a short-named one is in the next town.
    street(7, "General José María Paz", 0)
    addr(7, 95, 40)
    street(8, "General Paz", 6000)
    addr(8, 95, 6000)

    street(9, "Ituzaingó", 5000)
    addr(9, 10, 5000)

    def place(kind, name, cat, north):
        db.execute("insert into place(kind, name, cat, admin_id, lat, lon) values(?,?,?,1,?,?)",
                   (kind, name, cat, u(LAT + north * M), u(LON)))

    place("l", "Rauch", "town", 0)
    place("l", "San Carlos de Bariloche", "city", 500000)
    place("l", "Villa Sola", "neighbourhood", 100000)
    place("l", "Merlo", "town", 700000)
    place("l", "Veinticinco de Mayo", "town", 0)
    place("l", "Villa de Merlo", "village", 0)
    place("p", "Banco Santa Fe", "amenity=bank", 0)
    place("p", "Farmacia", "amenity=pharmacy", 0)
    place("p", "Escuela 12", "amenity=school", 0)
    place("p", "Hotel Austral", "tourism=hotel", 0)
    return Index(db, normalize, canonical_street)


class AddressTest(unittest.TestCase):
    def setUp(self):
        self.geo = index()

    def dist(self, freeform):
        d = self.geo.address_distance(LAT, LON, freeform)
        return None if d is None else round(d)

    def test_numbers_inside_street_names(self):
        self.assertEqual(100, self.dist("Av. 25 de Mayo 340"))
        self.assertEqual(50, self.dist("Calle 50 1234"))
        self.assertEqual(50, self.dist("Calle 50 N° 1.234, Centro"))
        self.assertEqual(100, self.dist("340 Av. 25 de Mayo"))
        self.assertEqual(100, self.dist("606, BAQ, Av. 25 de Mayo 340"))
        self.assertIsNone(self.dist("Calle 50"))
        self.assertIsNone(self.dist("Ruta 50 km 1234"))
        self.assertIsNone(self.dist("Sin nombre 10"))

    def test_tiers_are_per_street(self):
        self.assertEqual(100, self.dist("Mitre 150"))           # interpolated, not the far exact one
        self.assertEqual(100, self.dist("25 de Mayo 355"))      # a number within 20

    def test_near_street_without_numbers(self):
        self.assertIsNone(self.dist("Belgrano 500"))

    def test_match_outside_the_declared_town(self):
        # The only "Ituzaingo 10" is 5 km away, out of the town the place is in.
        self.assertEqual(5000, self.dist("Ituzaingo 10"))
        self.assertIsNone(self.geo.address_distance(LAT, LON, "Ituzaingo 10", "Rauch"))
        self.assertEqual(5000, round(self.geo.address_distance(LAT + 5000 * M * 2, LON, "Ituzaingo 10",
                                                               "Rauch")))

    def test_longer_name_nearby(self):
        self.assertEqual(40, self.dist("Gral. Paz 95"))


class TownTest(unittest.TestCase):
    def setUp(self):
        self.geo = index()

    def km(self, name, north=0):
        d = self.geo.town_distance(LAT + north * M, LON, name)
        return None if d is None else round(d)

    def test_distance_and_unknown(self):
        self.assertEqual(0, self.km("Rauch"))
        self.assertEqual(500, self.km("Bariloche"))
        self.assertIsNone(self.km("Efy"))
        self.assertIsNone(self.km("Villa Sola"))                # a neighbourhood cannot condemn
        self.assertIsNone(self.km("Las Flores"))                # the partido the place is in
        self.assertIsNone(self.km("Partido de Las Flores"))
        self.assertEqual(0, self.km("25 de Mayo"))
        self.assertIsNone(self.km("Merlo"))                     # here it is "Villa de Merlo"


class DuplicateTest(unittest.TestCase):
    def setUp(self):
        self.geo = index()

    def dup(self, name, north=0):
        return self.geo.is_osm_duplicate(name, LAT + north * M, LON)

    def test_generic_words(self):
        self.assertTrue(self.dup("Farmacia"))
        self.assertFalse(self.dup("Farmacia Lopez"))
        self.assertTrue(self.dup("Escuela N° 12"))
        self.assertFalse(self.dup("Escuela 15"))
        self.assertTrue(self.dup("Austral Apart Hotel"))
        self.assertFalse(self.dup("Farmacia Austral"))
        self.assertFalse(self.dup("Hotel Austral", 400))
        self.assertTrue(self.dup("Banco de Santa Fe"))
        self.assertFalse(self.dup("Peatonal Santa Fe"))

    def test_looser_matches_need_to_be_closer(self):
        self.assertTrue(self.dup("Austral Apart Hotel", 50))
        self.assertFalse(self.dup("Austral Apart Hotel", 200))
        self.assertTrue(self.dup("Hotel Austral", 200))

    def test_repeats_keep_the_surest_and_real_branches(self):
        def p(name, north, confidence):
            return {"name": name, "lat": LAT + north * M, "lon": LON, "confidence": confidence}

        places = [p("Panaderia La Espiga", 0, 0.91), p("La Espiga", 50, 0.99),
                  p("La Espiga", 1000, 0.92), p("Farmacia San Juan", 0, 0.9),
                  p("Farmacia San Jose", 10, 0.9)]
        self.assertEqual({0}, repeats(places, normalize))


if __name__ == "__main__":
    unittest.main()
