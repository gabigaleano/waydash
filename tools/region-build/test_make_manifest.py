import os
import sqlite3
import tempfile
import unittest

from make_manifest import FUEL, OFFICIAL_CAMERAS, OVERTURE, attribution


class AttributionTest(unittest.TestCase):
    def test_overture_is_credited_only_when_its_places_are_in(self):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "s.sqlite")
            db = sqlite3.connect(path)
            db.execute("CREATE TABLE meta(key TEXT, value TEXT)")
            db.commit()
            self.assertEqual("© OpenStreetMap contributors, © OpenMapTiles; " + OFFICIAL_CAMERAS,
                             attribution("argentina", path))
            db.execute("INSERT INTO meta VALUES('fuel_version', '1')")
            db.commit()
            self.assertTrue(attribution("uruguay", path).endswith("; " + FUEL))
            db.execute("DELETE FROM meta")
            db.execute("INSERT INTO meta VALUES('extra_version', '1')")
            db.commit()
            db.close()
            self.assertEqual("© OpenStreetMap contributors, © OpenMapTiles; " + OVERTURE, attribution("uruguay", path))
            self.assertTrue(attribution("argentina", path).endswith(OFFICIAL_CAMERAS + "; " + OVERTURE))


if __name__ == "__main__":
    unittest.main()
