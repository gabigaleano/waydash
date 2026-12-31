import unittest

from fuel_rules import (GAS_ONLY, GENERIC, decide, describe, is_brand_only, is_gas_only_name, parse_address,
                        same_street, shown_flag)

SHELL = {"flag": "shell", "last": "2025-05-01 13:19:00", "recent": True}
UBER = [(3, "shell", True), (65, "axion", False)]
AXION = {"name": "Axion", "brand": "Axion"}


class DescribeTest(unittest.TestCase):
    def test_a_station_without_name_is_shown_by_its_brand(self):
        self.assertEqual(("YPF", "YPF"), describe({"brand": "YPF", "operator": "Opessa"}))

    def test_independents_get_the_generic_name_and_no_brand(self):
        self.assertEqual((GENERIC, None), describe({"brand": "Bandera Blanca", "operator": "X SRL"}))

    def test_the_name_wins_over_the_brand_tag(self):
        self.assertEqual(("Gulf", "Gulf"), describe({"name": "Gulf", "brand": "YPF"}))
        self.assertEqual(("La 197", "Shell"), describe({"name": "La 197", "brand": "Shell"}))

    def test_cng_only_keeps_a_name_the_app_leaves_out_of_fuel_stops(self):
        for tags, products in (({"brand": "Bandera Blanca", "fuel:cng": "yes"}, None),
                               ({"brand": "Bandera Blanca"}, {"GNC"}), ({"brand": "Aspro", "fuel:cng": "yes"}, None)):
            name, brand = describe(tags, products)
            self.assertTrue(is_gas_only_name(name), (tags, name))
        self.assertEqual((GAS_ONLY, None), describe({"fuel:cng": "yes"}))

    def test_cng_plus_petrol_is_a_stop(self):
        self.assertEqual((GENERIC, None), describe({"fuel:cng": "yes", "fuel:octane_95": "yes"}))
        self.assertEqual("YPF", describe({"brand": "YPF", "fuel:cng": "yes"})[0])


class DecideTest(unittest.TestCase):
    def test_both_sources_against_openstreetmap(self):
        self.assertEqual(("shell", None), decide(AXION, "2023-01-24", SHELL, UBER, False))

    def test_left_for_review(self):
        for official, overture, edited, rivals in (
                (SHELL, [], "2023-01-01", False), (SHELL, [(5, "axion", False)], "2023-01-01", False),
                (SHELL, [(5, "shell", False), (9, "axion", False)], "2023-01-01", False),
                (dict(SHELL, recent=False), UBER, "2023-01-01", False), (SHELL, UBER, "2026-01-01", False),
                (SHELL, UBER, "2023-01-01", True), (dict(SHELL, flag=None), UBER, "2023-01-01", False)):
            new, why = decide(AXION, edited, official, overture, rivals)
            self.assertIsNone(new)
            self.assertTrue(why)

    def test_overture_must_confirm_close_by(self):
        self.assertIsNone(decide(AXION, "2023-01-24", SHELL, [(43, "shell", True)], False)[0])

    def test_a_name_that_says_more_than_the_brand_is_not_rewritten(self):
        self.assertIsNone(decide({"name": "Axion San Cristóbal"}, "2020-01-01", SHELL, UBER, False)[0])
        self.assertTrue(is_brand_only("Axion Energy", "axion"))

    def test_agreement_with_openstreetmap_says_nothing(self):
        self.assertEqual((None, None), decide({"name": "Shell"}, "2020-01-01", SHELL, UBER, False))
        self.assertEqual("gulf", shown_flag({"name": "Gulf", "brand": "YPF"}))


class AddressTest(unittest.TestCase):
    def test_number_and_typos(self):
        self.assertEqual(("AV. HIPOLITO YRIGOYEN", 5450), parse_address("AV. HIPOLITO YRIGOYEN 5450"))
        self.assertEqual(("AV H. YRIGOYEN", 8504), parse_address("AV H. YRIGOYEN 8504 Y P. LUCENA"))
        self.assertIsNone(parse_address("RUTA 210 KM 29792")[1])
        for official in ("Hilpolito Yrigoyen", "HIPOLITO IRIGOYEN", "AV. H. YRIGOYEN"):
            self.assertGreater(same_street(official, "Avenida Hipólito Yrigoyen"), 0, official)
        self.assertEqual(0, same_street("MALABIA", "Avenida Hipólito Yrigoyen"))


if __name__ == "__main__":
    unittest.main()
