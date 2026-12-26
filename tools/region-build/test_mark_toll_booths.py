"""python -m unittest test_mark_toll_booths (needs osmium)"""
import os
import tempfile
import unittest

import osmium

import mark_toll_booths as m

LAT = 1 / 111194.93  # a metre of latitude, in degrees


def build(path, ways, booths, restrictions=()):
    """ways: {id: (tags, [(node, metres north)])}"""
    nodes = {n: y for _, line in ways.values() for n, y in line}
    with osmium.SimpleWriter(path, overwrite=True) as w:
        for n in sorted(nodes):
            w.add_node(osmium.osm.mutable.Node(id=n, location=(-58.0, -35 + nodes[n] * LAT), version=1,
                                               tags={"barrier": "toll_booth"} if n in booths else {}))
        for i in sorted(ways):
            w.add_way(osmium.osm.mutable.Way(id=i, nodes=[n for n, _ in ways[i][1]], tags=ways[i][0], version=1))
        for i, members in enumerate(restrictions, 1):
            w.add_relation(osmium.osm.mutable.Relation(id=i, version=1, members=members,
                                                       tags={"type": "restriction", "restriction": "no_left_turn"}))


FIXES = "estado,nombre,ruta,lat,lon,desde,fuente,nota\n"


def fix(state, metres, road="RN2"):
    return f"{state},Uno,{road},{-35 + metres * LAT:.6f},-58.0,2026-10-01,x,\n"


def booths_in(path):
    return {o.id: round((o.lat + 35) / LAT) for o in osmium.FileProcessor(path, osmium.osm.NODE) if m.is_booth(o.tags)}


def read(path):
    ways, rels, order = {}, {}, []
    for o in osmium.FileProcessor(path).with_locations():
        order.append((("n", "w", "r").index(o.type_str()), o.id))
        if o.is_way():
            ys = [(n.lat + 35) / LAT for n in o.nodes]
            ways[o.id] = (o.tags.get("toll"), [n.ref for n in o.nodes], round(ys[0]), round(ys[-1]), o.tags.get("ref"))
        elif o.is_relation():
            rels[o.id] = [(x.type, x.ref, x.role) for x in o.members]
    return ways, rels, order


class MarkTollBooths(unittest.TestCase):
    def run_on(self, *a, **k):
        with tempfile.TemporaryDirectory() as d:
            src, dst = os.path.join(d, "a.osm.pbf"), os.path.join(d, "b.osm.pbf")
            build(src, *a, **k)
            m.main(src, dst)
            return read(dst)

    def fixed(self, rows, *a):
        """The roads and the booths left, with those corrections."""
        with tempfile.TemporaryDirectory() as d:
            src, dst, csv = (os.path.join(d, n) for n in ("a.osm.pbf", "b.osm.pbf", "c.csv"))
            build(src, *a)
            with open(csv, "w", encoding="utf-8") as f:
                f.write(FIXES + rows)
            m.main(src, dst, csv)
            return (*read(dst), booths_in(dst))

    def test_long_road_is_marked_only_around_the_booth(self):
        road = ({"highway": "trunk", "ref": "RN2"}, [(1, 0), (2, 5000), (3, 20000)])
        ways, _, order = self.run_on({10: road}, {2})
        toll = [w for w in ways.values() if w[0] == "yes"]
        self.assertEqual([(w[2], w[3]) for w in toll], [(4900, 5100)])
        self.assertIn(2, toll[0][1])
        rest = sorted((w[2], w[3]) for w in ways.values() if w[0] is None)
        self.assertEqual(rest, [(0, 4900), (5100, 20000)])
        self.assertTrue(all(w[4] == "RN2" for w in ways.values()))
        # Joined end to end, and in the order the format asks for.
        ends = sorted((w[2], w[1][0], w[1][-1]) for w in ways.values())
        self.assertEqual([e[2] for e in ends[:-1]], [e[1] for e in ends[1:]])
        self.assertEqual(order, sorted(order))

    def test_short_road_is_marked_whole_and_keeps_its_id(self):
        ways, _, _ = self.run_on({10: ({"highway": "motorway"}, [(1, 0), (2, 20), (3, 40)])}, {2})
        self.assertEqual({k: v[0] for k, v in ways.items()}, {10: "yes"})

    def test_known_booths_parking_and_roads_without_booth_are_left_alone(self):
        ways, _, _ = self.run_on({
            10: ({"highway": "trunk", "toll": "yes"}, [(1, 0), (2, 5000)]),
            11: ({"highway": "trunk"}, [(2, 5000), (3, 9000)]),
            12: ({"highway": "service"}, [(4, 0), (5, 10), (6, 20)]),
            13: ({"highway": "trunk"}, [(3, 9000), (7, 9900)]),
        }, {2, 5})
        self.assertEqual({k: v[0] for k, v in ways.items()}, {10: "yes", 11: None, 12: None, 13: None})

    def test_a_turn_restriction_stays_at_its_junction(self):
        ways, rels, _ = self.run_on({
            10: ({"highway": "trunk"}, [(1, 0), (2, 5000), (3, 20000)]),
            11: ({"highway": "trunk"}, [(3, 20000), (4, 21000)]),
        }, {2}, restrictions=[[("w", 10, "from"), ("n", 3, "via"), ("w", 11, "to")]])
        frm = rels[1][0]
        self.assertEqual(ways[frm[1]][1][-1], 3)
        self.assertNotEqual(frm[1], 10)
        self.assertEqual(rels[1][1:], [("n", 3, "via"), ("w", 11, "to")])

    def test_a_closed_station_loses_its_booth_and_the_next_one_stays(self):
        road = ({"highway": "trunk", "ref": "RN2"}, [(1, 0), (2, 5000), (3, 9000), (4, 20000)])
        ways, _, order, booths = self.fixed(fix("cerrado", 5050), {10: road}, {2, 3})
        self.assertEqual(booths, {3: 9000})
        self.assertEqual([(w[2], w[3]) for w in ways.values() if w[0]], [(8900, 9100)])
        self.assertEqual(order, sorted(order))

    def test_a_new_station_gets_a_booth_on_each_carriageway_of_that_road_only(self):
        ways, _, order, booths = self.fixed(fix("abierto", 5000), {
            10: ({"highway": "trunk", "ref": "RP1;RN2", "oneway": "yes"}, [(1, 0), (2, 20000)]),
            11: ({"highway": "trunk", "ref": "RN2", "oneway": "yes"}, [(4, 20000), (3, 0)]),
            12: ({"highway": "service", "ref": "RN2"}, [(5, 0), (6, 20000)]),
            13: ({"highway": "trunk", "ref": "RN22"}, [(7, 0), (8, 20000)]),
        }, set())
        self.assertEqual(list(booths.values()), [5000, 5000])
        toll = [w for w in ways.values() if w[0] == "yes"]
        self.assertEqual(sorted((w[2], w[3]) for w in toll), [(4900, 5100), (5100, 4900)])
        self.assertTrue(all(set(booths) & set(w[1]) for w in toll))
        self.assertEqual(order, sorted(order))

    def test_a_station_the_map_already_has_is_not_put_twice(self):
        road = ({"highway": "trunk", "ref": "RN2"}, [(1, 0), (2, 5000), (3, 20000)])
        self.assertEqual(self.fixed(fix("abierto", 5600), {10: road}, {2})[3], {2: 5000})
        self.assertEqual(self.fixed(fix("cerrado", 9000), {10: road}, {2})[3], {2: 5000})

    def test_a_new_station_away_from_its_road_stops_the_build(self):
        with self.assertRaises(SystemExit):
            self.fixed(fix("abierto", 5000, "RN9"), {10: ({"highway": "trunk", "ref": "RN2"}, [(1, 0), (2, 20000)])}, set())


if __name__ == "__main__":
    unittest.main()
