package com.recon.dash.speed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSpeedRulesTest {
    // Autopista 9 de Julio Sur at Av. Juan de Garay — where "130 est." showed on a ride.
    private val frondizi = -34.6285 to -58.3810

    @Test fun cabaPoints() {
        assertTrue(LocalSpeedRules.inCaba(-34.6037, -58.3816))   // Obelisco
        assertTrue(LocalSpeedRules.inCaba(frondizi.first, frondizi.second))
        assertTrue(LocalSpeedRules.inCaba(-34.5600, -58.4560))   // Belgrano
        assertTrue(LocalSpeedRules.inCaba(-34.6600, -58.4700))   // Villa Lugano
        assertFalse(LocalSpeedRules.inCaba(-34.7060, -58.3920))  // Lanús
        assertFalse(LocalSpeedRules.inCaba(-34.5080, -58.5230))  // San Isidro
        assertFalse(LocalSpeedRules.inCaba(-34.6520, -58.6200))  // Morón
        assertFalse(LocalSpeedRules.inCaba(-34.6640, -58.3650))  // Avellaneda
        // Taken for CABA by the earlier hand-drawn outline:
        assertFalse(LocalSpeedRules.inCaba(-34.6693, -58.4182))  // Valentín Alsina (Lanús)
        assertFalse(LocalSpeedRules.inCaba(-34.6808, -58.4315))  // Villa Diamante (Lanús)
        assertFalse(LocalSpeedRules.inCaba(-34.6613, -58.5215))  // Naón (La Matanza)
        assertTrue(LocalSpeedRules.inCaba(-34.6480, -58.4150))   // Nueva Pompeya
    }

    @Test fun capsEstimatedMotorwayInCaba() {
        assertEquals(SpeedLimit(100, true),
            LocalSpeedRules.apply(SpeedLimit(130, true), frondizi.first, frondizi.second))
    }

    @Test fun leavesTaggedAndOutsideAlone() {
        assertEquals(SpeedLimit(130, false),
            LocalSpeedRules.apply(SpeedLimit(130, false), frondizi.first, frondizi.second))
        assertEquals(SpeedLimit(60, true),
            LocalSpeedRules.apply(SpeedLimit(60, true), frondizi.first, frondizi.second))
        assertEquals(SpeedLimit(130, true),
            LocalSpeedRules.apply(SpeedLimit(130, true), -34.4500, -58.7000))   // Panamericana, Pilar side
        assertNull(LocalSpeedRules.apply(null, frondizi.first, frondizi.second))
    }
}
