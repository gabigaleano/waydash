#!/usr/bin/env python3
"""python -m unittest tools/region-build/test_official_cameras.py (no network, no osmium)."""
import json
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(__file__))
import official_cameras as oc  # noqa: E402

M = 1 / 110540.0  # degrees of latitude in a metre


class OfficialCamerasTest(unittest.TestCase):
    def test_caba_decimal_commas_and_video_cameras_by_signals(self):
        cameras = ("\ufefftipo_de_fiscalizador;ubicación;latitud;longitud;id_equipo\n"
                   "Cinemómetro;AV. X 100;-34,60;-58,40;A\n"
                   "Analítica de video;X Y Z;-34,61;-58,41;B\n"
                   "Analítica de video;LEJOS;-34,65;-58,45;C\n"
                   "Control de pesados;P;-34,62;-58,42;D\n").encode("utf-8")
        signals = "long,lat,tipo\n-58.41,-34.6102,Led\n"
        out, away = oc.parse_caba(cameras, signals)
        self.assertEqual([((-34.60, -58.40), oc.SPEED), ((-34.61, -58.41), oc.RED)], out)
        self.assertEqual(1, away)

    def test_pba_takes_fixed_and_red_light_only(self):
        doc = {"activo": True, "radares": [
            {"tipo": "FIJO", "lat": -34.8, "lon": -58.1},
            {"tipo": "CONTROLADOR DE SEMÁFORO", "lat": -34.7, "lon": -58.2},
            {"tipo": "LUCES", "lat": -34.6, "lon": -58.3},
            {"tipo": "MÓVIL", "lat": -34.5, "lon": -58.4},
        ]}
        self.assertEqual([((-34.8, -58.1), oc.SPEED), ((-34.7, -58.2), oc.RED)],
                         oc.parse_pba(json.dumps(doc).encode()))

    def test_pba_switched_off_is_a_failure_not_zero_cameras(self):
        with self.assertRaises(oc.SourceError):
            oc.parse_pba(b'{"activo": false, "radares": []}')

    def test_ansv_fixed_rows(self):
        sheet = ('"provincia Provincia","serie N° Serie","tipo Tipo","latitud Latitud","longitud Longitud"\n'
                 '"Buenos Aires","652","Fijo","-33.58894402","-60.35276201"\n'
                 '"Chaco","1","Móvil","-27.4","-59.0"\n')
        self.assertEqual([((-33.58894402, -60.35276201), oc.SPEED)], oc.parse_ansv(sheet))

    def test_both_directions_of_a_post_survive(self):
        # Province pairs: one device each way, about 30 m apart.
        a, b = (-34.80151737, -58.16480453), (-34.8016492, -58.16509177)
        added = oc.merge([], [(a, oc.SPEED), (b, oc.SPEED)])
        self.assertEqual(2, len(added))

    def test_one_already_in_openstreetmap_is_left_out(self):
        osm = [(-34.6, -58.4, oc.SPEED)]
        self.assertEqual([], oc.merge(osm, [((-34.6 + 10 * M, -58.4), oc.SPEED)]))
        # Same place, other kind: a red-light camera beside a speed camera is still news.
        self.assertEqual(1, len(oc.merge(osm, [((-34.6 + 10 * M, -58.4), oc.RED)])))
        # Far enough: another camera.
        self.assertEqual(1, len(oc.merge(osm, [((-34.6 + 40 * M, -58.4), oc.SPEED)])))

    def test_outside_argentina_is_dropped(self):
        self.assertEqual([], oc.merge([], [((40.4, -3.7), oc.SPEED)]))


if __name__ == "__main__":
    unittest.main()
