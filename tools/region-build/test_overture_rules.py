#!/usr/bin/env python3
"""python tools/region-build/test_overture_rules.py (no network)."""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(__file__))
from overture_rules import CATEGORY, is_junk_name, osm_category, source_ok  # noqa: E402


def cat(basic, primary=None, name="X y Z", hierarchy=()):
    return osm_category({"name": name, "basic_category": basic,
                         "taxonomy": {"primary": primary or basic, "hierarchy": list(hierarchy)}})


class CategoryTest(unittest.TestCase):
    def test_app_values(self):
        self.assertEqual("amenity=restaurant", CATEGORY["restaurant"])
        self.assertEqual("tourism=hotel", cat("hotel"))
        self.assertEqual("shop=car_parts", cat("vehicle_parts_store", "auto_parts_store"))
        self.assertEqual("amenity=pharmacy", cat("pharmacy_and_drug_store", "pharmacy"))
        self.assertEqual("amenity=ice_cream", cat("casual_eatery", "ice_cream_shop"))
        self.assertEqual("tourism=hostel", cat("lodging", "hostel"))

    def test_hospital_only_by_name(self):
        self.assertEqual("amenity=hospital", cat("hospital", name="Hospital Zonal"))
        self.assertEqual("amenity=hospital", cat("hospital", name="Sanatorio del Sur"))
        self.assertEqual("amenity=clinic", cat("hospital", name="Clínica del Sur"))
        self.assertEqual("amenity=doctors", cat("hospital", name="Consultorio de Kinesiología"))
        self.assertEqual("amenity=veterinary", cat("hospital", name="Hospital Veterinario"))
        self.assertEqual("overture=hospital", cat("hospital", name="Fundación Hospital Zonal"))

    def test_police_only_by_name(self):
        self.assertEqual("amenity=police", cat("police_station", name="Comisaría 5ª"))
        self.assertEqual("overture=police_station", cat("police_station", name="Círculo de Suboficiales"))
        self.assertEqual("overture=police_station", cat("police_station", name="Seguridad Privada"))

    def test_workshops_and_tyres(self):
        self.assertEqual("shop=car_repair", cat("automotive_service", "automotive_repair"))
        self.assertEqual("shop=motorcycle_repair", cat("automotive_service", "automotive_repair", "Taller de motos"))
        self.assertEqual("shop=motorcycle_repair", cat("vehicle_service", "motorcycle_repair"))
        self.assertEqual("shop=tyres", cat("automotive_service", "tire_dealer_and_repair"))
        self.assertEqual("shop=tyres", cat("technical_service", "machine_shop", "La Casa del Gomero"))
        self.assertEqual("overture=automotive_service", cat("automotive_service"))
        self.assertEqual("shop=bicycle", cat("technical_service", "bike_repair_maintenance"))

    def test_dropped(self):
        for basic in ("gas_station", "fueling_station", "ev_charging_station", "radio_station",
                      "atm", "b2b_service", "home_service", "lake", None):
            self.assertIsNone(cat(basic), basic)
        self.assertIsNone(cat("specialty_store", hierarchy=["travel", "gas_station"]))
        self.assertIsNone(cat("travel_and_transportation", name="Parada 168"))
        self.assertEqual("shop=locksmith", cat("home_service", "key_and_locksmith"))
        self.assertEqual("overture=some_new_thing", cat("some_new_thing"))

    def test_generic_names_are_not_trusted(self):
        self.assertEqual("shop=mall", cat("shopping_mall", name="Galería Central"))
        self.assertEqual("overture=shopping_mall", cat("shopping_mall", name="Pinturería"))
        self.assertEqual("overture=campground", cat("campground", name="Casa de Campo"))
        self.assertEqual("tourism=camp_site", cat("campground", name="Camping del Lago"))
        self.assertEqual("overture=fire_station", cat("fire_station", name="Salón de Eventos"))

    def test_places_to_ride_to(self):
        self.assertEqual("natural=beach", cat("beach"))
        self.assertEqual("man_made=bridge", cat("bridge"))
        self.assertEqual("leisure=sports_centre", cat("sport_league", name="Club Atlético"))
        self.assertIsNone(cat("sport_league", name="Liga del Sur"))
        self.assertEqual("tourism=hotel", cat("resort", name="Hotel de las Sierras"))

    def test_holiday_rentals(self):
        self.assertEqual("tourism=chalet", cat("private_lodging", "holiday_rental_home", "Cabañas del Río"))
        self.assertIsNone(cat("private_lodging", "holiday_rental_home", "Depto céntrico"))

    def test_grocery_and_parts_by_name(self):
        grocery = lambda n: cat("food_and_beverage_store", "grocery_store", n)
        self.assertEqual("shop=supermarket", grocery("Supermercado La Fruta"))
        self.assertEqual("shop=supermarket", grocery("Autoservicio Sur"))
        self.assertEqual("shop=butcher", grocery("Pollería Mini"))
        self.assertEqual("shop=greengrocer", grocery("Frutas y Verduras"))
        self.assertEqual("shop=convenience", grocery("Minimarket Sol"))
        self.assertEqual("shop=motorcycle", cat("vehicle_parts_store", "auto_parts_store", "Sur Motos"))
        self.assertEqual("shop=car_parts", cat("vehicle_parts_store", "auto_parts_store", "Repuestos del Automotor"))

    def test_station_under_another_category(self):
        self.assertIsNone(cat("coffee_shop", name="Estación de Servicio Ruta 3"))
        self.assertEqual("amenity=dentist", cat("dental_clinic", name="Frente a la estación de servicio"))


class NameTest(unittest.TestCase):
    def test_junk(self):
        for name in (None, "", "  ", "Sin uso", "SIN NOMBRE", "Cerrado", "test", "Prueba", "1183",
                     "1234566", "4813.3392", "---", "⭐⭐", "A", "Tel: 4756-6371", "www.algo.com.ar",
                     "http://algo.com/", "juan@correo.com", "Av. Santa Fe 4860", "Calle 24",
                     "Av. Santa Fe y Riobamba", "Bar Uno (cerrado)", "Se vende", "Dueño alquila",
                     "Dpto en alquiler", "Alquiler temporario", "Departamento", "Buenos Aires"):
            self.assertTrue(is_junk_name(name), name)

    def test_odd_but_real(self):
        for name in ("Paris Burger", "1810", "El 22", "La Prueba", "Test & Drive", "DIA", "H&M", "YPF",
                     "Warner 421", "Testa & Carmona Abogados", "Sin Vergüenzas", "La Ventana",
                     "Residencia Estudiantil Sin Nombre", "Alquiler de Autos Centro",
                     "Compra y Venta de Oro", "Barrio Cerrado Los Alamos", "Hostel Ruta 40",
                     "Ruta Jardín Café", "Ruta 40", "Avenida de Mayo Hostel", "Farmacia", "日本庭園",
                     "Heladería sin tacc", "Nor.com.ar"):
            self.assertFalse(is_junk_name(name), name)


class SourceTest(unittest.TestCase):
    def ok(self, **changes):
        place = {"confidence": 0.95, "sources": ["meta"], "addresses": [{"country": "AR"}]}
        place.update(changes)
        return source_ok(place)

    def test_rules(self):
        self.assertTrue(self.ok())
        self.assertTrue(self.ok(confidence=0.9, operating_status="open"))
        self.assertTrue(self.ok(addresses=[]))
        self.assertTrue(self.ok(addresses=[{"country": None}]))
        self.assertFalse(self.ok(sources=["meta", "fourSquare"]))
        self.assertFalse(self.ok(confidence=0.899))
        self.assertFalse(self.ok(confidence=None))
        self.assertFalse(self.ok(operating_status="temporarily_closed"))
        self.assertFalse(self.ok(addresses=[{"country": "UY"}]))


if __name__ == "__main__":
    unittest.main()
