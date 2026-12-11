package com.recon.dash.dash.nav

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Locks the dash glyph codes verified by the rider's in-app calibration (Settings → Dash →
 * Calibrar flechas) so the type -> glyph mapping can't silently regress.
 */
class ManeuverDashCodeTest {

    private fun m(type: ManeuverType, exit: Int = 0) = Maneuver(
        type = type, instruction = "", location = GeoPoint(0.0, 0.0),
        cumulativeMeters = 0.0, roundaboutExitCount = exit,
    )

    @Test fun continueAndDepartAreStraight() {
        assertEquals(0x09, m(ManeuverType.CONTINUE).dashCode)
        assertEquals(0x09, m(ManeuverType.DEPART).dashCode)
    }

    // Codes from the rider's calibration on this bike (2026-12-10). 0x14 draws LEFT.
    @Test fun turns() {
        assertEquals(0x14, m(ManeuverType.TURN_LEFT).dashCode)
        assertEquals(0x15, m(ManeuverType.TURN_RIGHT).dashCode)
        assertEquals(0x16, m(ManeuverType.SHARP_LEFT).dashCode)
        assertEquals(0x17, m(ManeuverType.SHARP_RIGHT).dashCode)
        assertEquals(0x18, m(ManeuverType.SLIGHT_LEFT).dashCode)
        assertEquals(0x19, m(ManeuverType.SLIGHT_RIGHT).dashCode)
        assertEquals(0x3D, m(ManeuverType.UTURN).dashCode)
        assertEquals(0x3E, m(ManeuverType.FERRY).dashCode)
    }

    @Test fun keepForkUsesDedicatedGlyphs_notSlightTurn() {
        assertEquals(0x28, m(ManeuverType.KEEP_LEFT).dashCode)
        assertEquals(0x27, m(ManeuverType.KEEP_RIGHT).dashCode)
    }

    @Test fun mergesUseCalibratedGlyphs() {
        assertEquals(0x23, m(ManeuverType.MERGE_RIGHT).dashCode)
        assertEquals(0x24, m(ManeuverType.MERGE_LEFT).dashCode)
        assertEquals(ManeuverType.MERGE_RIGHT, ManeuverType.fromOsrm("merge", "slight right"))
        assertEquals(ManeuverType.MERGE_LEFT, ManeuverType.fromOsrm("merge", "left"))
    }

    @Test fun roundaboutsUseCounterClockwiseGlyph() {
        assertEquals(0x31, m(ManeuverType.ROUNDABOUT, exit = 0).dashCode)
        assertEquals(0x32, m(ManeuverType.ROUNDABOUT, exit = 1).dashCode)
        assertEquals(0x39, m(ManeuverType.ROUNDABOUT, exit = 8).dashCode)
        assertEquals(0x3A, m(ManeuverType.ROUNDABOUT, exit = 9).dashCode)
        assertEquals(0x31, m(ManeuverType.ROUNDABOUT, exit = 12).dashCode)
    }
}
