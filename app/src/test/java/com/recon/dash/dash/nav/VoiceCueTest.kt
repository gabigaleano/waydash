package com.recon.dash.dash.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceCueTest {

    private val shape = "_k_e`@__dptCo}@?o}@?"

    private fun trip(): String = """
    { "trip": { "legs": [ {
        "shape": "$shape",
        "maneuvers": [
          { "type": 1, "instruction": "Diríjase al norte.", "begin_shape_index": 0, "length": 0.0 },
          { "type": 10, "begin_shape_index": 1, "length": 0.111,
            "verbal_transition_alert_instruction": "Gire a la derecha en Avenida Corrientes.",
            "verbal_pre_transition_instruction": "Gire a la derecha en Avenida Corrientes. Luego, gire a la izquierda.",
            "verbal_multi_cue": true },
          { "type": 4, "instruction": "Llegó.", "begin_shape_index": 2, "length": 0.0 }
        ]
      } ],
      "summary": { "length": 0.222, "time": 30.0 }
    } }
    """.trimIndent()

    private fun turn() = ValhallaTripParser.parse(trip()).first().maneuvers[1]

    @Test
    fun `the parser keeps Valhalla's spoken cues`() {
        val m = turn()
        assertEquals("Gire a la derecha en Avenida Corrientes.", m.verbalAlert)
        assertEquals("Gire a la derecha en Avenida Corrientes. Luego, gire a la izquierda.", m.verbalPre)
    }

    @Test
    fun `the approach names the street and fits after the distance`() {
        assertEquals("Gire a la derecha en Avenida Corrientes", VoiceManager.farCue(turn(), true))
    }

    @Test
    fun `the turn cue also names the turn right after it`() {
        assertEquals("Gire a la derecha en Avenida Corrientes. Luego, gire a la izquierda", VoiceManager.nearCue(turn(), true))
    }

    @Test
    fun `a route without Valhalla cues falls back to the app's own phrases`() {
        val osrm = Maneuver(ManeuverType.TURN_LEFT, "Turn left onto X", GeoPoint(0.0, 0.0), 100.0)
        assertNull(VoiceManager.farCue(osrm, true))
        assertNull(VoiceManager.nearCue(osrm, true))
    }

    @Test
    fun `only the final period goes`() {
        val m = Maneuver(ManeuverType.CONTINUE, "", GeoPoint(0.0, 0.0), 0.0, verbalAlert = "Avenida Rivadavia se convierte en Avenida Gaona.")
        assertEquals("Avenida Rivadavia se convierte en Avenida Gaona", VoiceManager.farCue(m, true))
    }

    // The sentences below are what Valhalla 3.5.1 says on real Argentine routes.

    @Test
    fun `road numbers are said as words, not spelled`() {
        assertEquals("Manténgase a la izquierda para tomar Ruta Nacional 1, Autopista Doctor Ricardo Balbín.",
            VoiceManager.speakable("Manténgase a la izquierda para tomar RN1, Autopista Doctor Ricardo Balbín.", true))
        assertEquals("Tome la vía de salida Autopista 1.", VoiceManager.speakable("Tome la vía de salida AU1.", true))
    }

    @Test
    fun `a road is said once when its number and name are the same`() {
        assertEquals("Mantengase a la derecha para permanecer en Ruta Nacional 5.",
            VoiceManager.speakable("Mantengase a la derecha para permanecer en RN5, Ruta Nacional 5.", true))
        assertEquals("Haga la rotonda y tome la primera salida hacia Ruta Provincial 7.",
            VoiceManager.speakable("Haga la rotonda y tome la salida 1.ª hacia Ruta Provincial 7, RP7.", true))
    }

    @Test
    fun `roundabout exits are ordinals`() {
        assertEquals("Incorpórese a Plaza Italia y tome la cuarta salida hacia Diagonal 74.",
            VoiceManager.speakable("Incorpórese a Plaza Italia y tome la salida 4.ª hacia Diagonal 74.", true))
    }

    @Test
    fun `nothing that sounds like a house number is said`() {
        fun said(s: String) = VoiceManager.speakable(s, true)
        assertEquals("Gire a la derecha hacia Avenida Hipólito Yrigoyen.", said("Gire a la derecha hacia Avenida Hipólito Yrigoyen, 004-10."))
        assertEquals("Gire a la izquierda hacia Avenida 32.", said("Gire a la izquierda hacia 055-10, Avenida 32."))
        assertEquals("Manténgase a la izquierda.", said("Manténgase a la izquierda para tomar 025-04."))
        assertEquals("Gire a la derecha hacia Comandante Luis Piedrabuena.", said("Gire a la derecha hacia 805- Comandante Luis Piedrabuena."))
        assertEquals("Gire a la izquierda hacia 9 de Julio.", said("Gire a la izquierda hacia 101 - 9 de Julio."))
        assertEquals("Gire a la derecha hacia Diagonal J. V. González.", said("Gire a la derecha hacia Diagonal 55 - J. V. González."))
        assertEquals("Gire hacia Avenida Eva Perón.", said("Gire hacia Av. 892 - Eva Perón."))
        assertEquals("Gire hacia Pasaje Cuyo.", said("Gire hacia Pasaje 104 - Cuyo."))
        assertEquals("Turn right onto Avenida Calihue.", VoiceManager.speakable("Turn right onto Avenida Calihue, 103-08.", false))
        // Numbers that are the street's or the road's name stay.
        for (s in listOf("Gire a la derecha hacia Calle 143.", "Gire a la derecha hacia 12 de Octubre.", "Gire hacia Ruta Provincial 36."))
            assertEquals(s, said(s))
    }

    @Test
    fun `street numbering before a name is dropped`() {
        assertEquals("Siga por la derecha en dirección a Avenida Constitución.",
            VoiceManager.speakable("Siga por la derecha en dirección a 1000 - Avenida Constitución.", true))
        assertEquals("Diagonal 74", VoiceManager.speakable("Diagonal 74", true))
        assertEquals("Avenida 9 de Julio", VoiceManager.speakable("Avenida 9 de Julio", true))
    }

    @Test
    fun `a pause before the next turn`() {
        assertEquals("Gire a la derecha hacia Arroyo. Después, gire a la izquierda hacia Carlos Pellegrini.",
            VoiceManager.speakable("Gire a la derecha hacia Arroyo. Después Gire a la izquierda hacia Carlos Pellegrini.", true))
    }

    @Test
    fun `leaving a roundabout uses the turn sentence for the approach too`() {
        val m = Maneuver(ManeuverType.ROUNDABOUT, "", GeoPoint(0.0, 0.0), 0.0, verbalPre = "Salga de la rotonda hacia Colectora Sur.")
        assertEquals("Salga de la rotonda hacia Colectora Sur", VoiceManager.farCue(m, true))
    }

    @Test
    fun `English text is left alone`() {
        assertEquals("Take the RN1 exit.", VoiceManager.speakable("Take the RN1 exit.", false))
    }

    @Test
    fun `Valhalla's masculine ordinal sign is read too`() {
        assertEquals("Haga la rotonda y tome la tercera salida hacia Colectora Sur.",
            VoiceManager.speakable("Haga la rotonda y tome la salida 3.º hacia Colectora Sur.", true))
    }

    @Test
    fun `a repeated road followed by more words is said once`() {
        assertEquals("Tome la salida Kilómetro 60 hacia Ruta Provincial 6 en dirección a Open Door, Campana.",
            VoiceManager.speakable("Tome la salida Kilómetro 60 hacia RP6, Ruta Provincial 6 en dirección a Open Door, Campana.", true))
        assertEquals("Calle 1, Calle 14", VoiceManager.speakable("Calle 1, Calle 14", true))
    }

    @Test
    fun `only Valhalla's leave-the-roundabout step counts as an exit`() {
        val leave = Maneuver(ManeuverType.ROUNDABOUT, "", GeoPoint(0.0, 0.0), 0.0, verbalPre = "Salga de la rotonda hacia Diagonal 74.")
        val enter = Maneuver(ManeuverType.ROUNDABOUT, "", GeoPoint(0.0, 0.0), 0.0, roundaboutExitCount = 3,
            verbalAlert = "Incorpórese a Plaza Italia y tome la salida 3.º.", verbalPre = "Incorpórese a Plaza Italia y tome la salida 3.º.")
        val osrm = Maneuver(ManeuverType.ROUNDABOUT, "Enter the roundabout", GeoPoint(0.0, 0.0), 0.0)
        assertEquals(true, VoiceManager.isRoundaboutExit(leave))
        assertEquals(false, VoiceManager.isRoundaboutExit(enter))
        assertEquals(false, VoiceManager.isRoundaboutExit(osrm))
    }

    // From Valhalla 3.9.2 on the same Argentine routes.

    @Test
    fun `a road number before its name stays`() {
        assertEquals("Siga por la derecha hacia Ruta Provincial 34 - Jorge Raúl Recalde.",
            VoiceManager.speakable("Siga por la derecha hacia RP34 - Jorge Raúl Recalde.", true))
        assertEquals("Conduzca hacia el este por Bartolomé Mitre.",
            VoiceManager.speakable("Conduzca hacia el este por 17 - Bartolomé Mitre.", true))
    }

    @Test
    fun `abbreviations are said in full`() {
        assertEquals("Haga la rotonda y tome la primera salida en dirección a Avenida 27 de Febrero.",
            VoiceManager.speakable("Haga la rotonda y tome la salida 1.º en dirección a Av. 27 de Febrero.", true))
        assertEquals("Gire a la derecha hacia General Paz.", VoiceManager.speakable("Gire a la derecha hacia Gral. Paz.", true))
    }
}
