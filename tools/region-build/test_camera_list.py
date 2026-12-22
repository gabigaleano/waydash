#!/usr/bin/env python3
"""python tools/region-build/test_camera_list.py (no network, no osmium)."""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(__file__))
from camera_list import build, geo, rows  # noqa: E402
from camera_list.interp import Addresses  # noqa: E402

M = 1 / 110540.0  # degrees of latitude in a metre


class RowsTest(unittest.TestCase):
    def test_route_and_km(self):
        self.assertEqual(('RN 14', 602.2), rows.route_km('Ruta Nacional N° 14 - km 602,2, en jurisdicción de Alvear', 'W'))
        self.assertEqual(('B:RP 46', 10.6), rows.route_km('Ruta Provincial N° 46 km 10.6, carril 1', 'B'))
        self.assertEqual(('B:RP 65', 172.2), rows.route_km('Ruta Provicial 65, km 172,2, carril 1', 'B'))
        self.assertEqual(('RN 9', 141.5), rows.route_km('uta Nacional N° 9, km 141,5 - Baradero', 'B'))
        self.assertIsNone(rows.route_km('Av. Monteverde 4408 - Descendente', 'B'))

    def test_route_formats_of_other_provinces(self):
        self.assertEqual(('RN 9', 1461.3), rows.route_km('Ruta Nacional N° 9/34 - km 1461,3, en jurisdicción', 'A'))
        self.assertEqual(('RN 89', 188.9), rows.route_km('Ruta Nacional nº 89 km - 188,9 - Carril', 'H'))
        self.assertEqual(('RN A12', 0.6), rows.route_km('Ruta Nacional N° A012 - km 0,6, en jurisdicción', 'S'))
        self.assertEqual(('S:AP 1', 78.9), rows.route_km('Autopista AP 01 "Brigadier Estanislao López" - km 78,9', 'S'))
        self.assertEqual(('S:AP 1', 10.8), rows.route_km('Autopista AP01 Brigadier Estanislao López - km 10,8 (carril', 'S'))
        self.assertEqual(('H:RP 90', 70.0), rows.route_km('Ruta Provincial N.º 90 - km 70, en jurisdicción', 'H'))
        # Lettered and zero-padded refs give one key, as OSM and ANSV write them.
        self.assertEqual(geo.route_key('RN', 'A012', 'S'), geo.route_key('RN', 'A12', 'S'))

    def test_street_and_number(self):
        cases = {
            'Av. Monteverde 4408 - Descendente - Carril 1 y Carril 2 - Almirante Brown': ('Av. Monteverde', 4408),
            'Avenida Narciso Laprida N°1398 – Carril 1 sentido de circulación ascendente': ('Avenida Narciso Laprida', 1398),
            'Av. 66, N° 4260 - Carril 1 y Carril 2 - Sentido ascendente - La Plata': ('Av. 66', 4260),
            'Av. Néstor C. Kirchner - 22260 - C1 y C2 - 60 Km/h - Carril 1': ('Av. Néstor C. Kirchner', 22260),
            'Mariano Moreno 740 - Carril 1 - sentido descendente - Coronel Brandsen': ('Mariano Moreno', 740),
            'Carril 1 y carril 2 ascendente. - Av. San Martín 242, en la Localidad de Almirante Brown': ('Av. San Martín', 242),
        }
        for text, (street, number) in cases.items():
            self.assertEqual({'street': street, 'number': number}, rows.street_part(text), text)

    def test_crossing(self):
        self.assertEqual({'street': 'Acceso Sudeste', 'cross': 'Polonia'},
                         rows.street_part('Acceso Sudeste y Polonia, Carril 2 sentido Ascendente, Avellaneda'))

    def test_keep(self):
        row = {'estado_verificacion': 'vigente', 'tipo_equipo': 'Cinemómetro fijo', 'ubicacion': 'Av. X 100'}
        self.assertIsNone(rows.keep(row))
        # A verification that ran out counts like one still valid; an unnamed type too.
        self.assertIsNone(rows.keep({**row, 'estado_verificacion': 'vencida'}))
        self.assertIsNone(rows.keep({**row, 'tipo_equipo': 'No especificado'}))
        self.assertEqual('Cinemómetro portátil', rows.keep({**row, 'tipo_equipo': 'Cinemómetro portátil'}))
        self.assertEqual('Cinemómetro móvil', rows.keep({**row, 'tipo_equipo': 'Cinemómetro móvil'}))
        # ...but not one that ran out more than two years ago: taken as gone.
        old = {**row, 'estado_verificacion': 'vencida', 'vencimiento_verificacion': '2024-12-21'}
        self.assertEqual('vencida hace más de 2 años', rows.keep(old, '2024-12-22'))
        self.assertIsNone(rows.keep({**old, 'vencimiento_verificacion': '2024-12-22'}, '2024-12-22'))
        self.assertEqual('2024-12-22', rows.cutoff(__import__('datetime').date(2026, 12, 22)))
        self.assertEqual('2026-02-28', rows.cutoff(__import__('datetime').date(2028, 2, 29)))
        self.assertEqual('autorización retirada', rows.keep(
            {**row, 'observacion': 'La ANSV retiró la autorización de este radar (Disposición 276/2026).'}))
        self.assertEqual('sin ubicación', rows.keep({**row, 'ubicacion': 'Rango Velocidad: 30 km/h; Velocidad máxima permitida: 60'}))


class OfficialTwinTest(unittest.TestCase):
    # Guaminí, RN 33: the province lists km 233 and 233,6, the INTI list 232,3 and 233,8.
    BY_KM = {'RN 33': [(233.0, 'asc'), (233.6, 'desc')]}

    def row(self, km, text):
        return {'route': 'RN 33', 'km': km, 'sentido': rows.sentido(text)}

    def test_same_way_within_a_km_is_the_same_device(self):
        self.assertEqual((233.0, 'asc'), build.official_twin(self.row(232.3, 'sentido ascendente'), self.BY_KM))
        self.assertEqual((233.6, 'desc'), build.official_twin(self.row(233.8, 'sentido descendente'), self.BY_KM))

    def test_other_way_or_further_is_another_camera(self):
        self.assertIsNone(build.official_twin(self.row(232.3, 'sentido descendente'), {'RN 33': [(233.0, 'asc')]}))
        self.assertIsNone(build.official_twin(self.row(231.5, 'sentido ascendente'), self.BY_KM))
        self.assertIsNone(build.official_twin({**self.row(233.0, ''), 'route': 'RN 3'}, self.BY_KM))

    def test_direction_not_said_matches_either(self):
        self.assertEqual('asc', build.official_twin(self.row(233.2, 'carril 1 ascendente, carril 2 descendente'), self.BY_KM)[1])
        self.assertIsNone(rows.sentido('Carril 1 con sentido ascendente y carril 2 con sentido descendente'))


class GeoTest(unittest.TestCase):
    def test_same_street(self):
        self.assertTrue(geo.same_street('Av. Pte. J. D. Perón', 'Avenida Presidente Juan Domingo Perón'))
        self.assertTrue(geo.same_street('Hipolito Yrigoyen', 'Avenida Hipólito Irigoyen'))
        self.assertFalse(geo.same_street('Av. Monteverde', 'Avenida Hipólito Yrigoyen'))

    def test_province_code(self):
        self.assertEqual('B', geo.province_code('Buenos Aires'))
        self.assertEqual('W', geo.province_code('corrientes'))
        self.assertIsNone(geo.province_code('Montevideo'))


class InterpolationTest(unittest.TestCase):
    O = (-34.8, -58.4)

    def at(self, metres_north):
        return self.O[0] + metres_north * M, self.O[1]

    def test_between_two_numbers(self):
        a = Addresses([('Avenida Monteverde', 4000, *self.at(0)), ('Avenida Monteverde', 4200, *self.at(240))])
        (lat, lon), how = a.interpolate('Av. Monteverde', 4100, self.O)
        self.assertEqual('interpolated', how)
        self.assertLess(geo.dist((lat, lon), self.at(120)), 2)

    def test_same_street_elsewhere_is_ambiguous(self):
        far = (self.O[0] + 3000 * M, self.O[1])
        a = Addresses([('Avenida Monteverde', 4000, *self.at(0)), ('Avenida Monteverde', 4200, *self.at(240)),
                       ('Avenida Monteverde', 4000, *far), ('Avenida Monteverde', 4200, far[0] + 240 * M, far[1])])
        self.assertEqual((None, 'ambiguous'), a.interpolate('Av. Monteverde', 4100, self.O))

    def test_pair_not_on_one_stretch_is_not_used(self):
        # 200 numbers 5 km apart: two pieces of the street, no interpolation between them.
        a = Addresses([('Calle Falsa', 100, *self.at(0)), ('Calle Falsa', 300, *self.at(5000))])
        self.assertEqual((None, 'no addresses close in number'), a.interpolate('Calle Falsa', 200, self.O))


if __name__ == '__main__':
    unittest.main()
