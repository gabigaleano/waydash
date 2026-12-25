package com.recon.dash.weather

import com.recon.dash.dash.nav.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class OpenMeteoTest {

    private val place = """{"latitude":-30.0,"hourly":{"time":[3600,7200],
        "temperature_2m":[10.5,null],"precipitation":[0.0,null],"precipitation_probability":[null,40],
        "snowfall":[0,0],"weather_code":[61,null],"wind_gusts_10m":[20.1,null]}}"""

    @Test fun `parses one object, nulls and missing arrays stay missing`() {
        val f = OpenMeteo.parse(place, 1)!!.single()
        assertEquals(listOf(3600L, 7200L), f.times)
        assertEquals(listOf(10.5, null), f.temperature)
        assertEquals(listOf(0.0, null), f.precipitation)
        assertEquals(listOf(null, 40), f.probability)
        assertEquals(listOf(61, null), f.code)
        assertEquals(listOf(20.1, null), f.gusts)
        assertEquals(listOf(null, null), f.visibility)
    }

    @Test fun `parses an array of places`() {
        assertEquals(2, OpenMeteo.parse("[$place,$place]", 2)!!.size)
    }

    @Test fun `counts the models that agree`() {
        val body = """{"hourly":{"time":[3600,7200],
            "precipitation_gfs_seamless":[0.5,null],"precipitation_ecmwf_ifs025":[0.2,1],"precipitation_icon_seamless":[0,0],
            "precipitation_gem_seamless":[0,null],"precipitation_meteofrance_seamless":[0,null],
            "weather_code_gfs_seamless":[95,null],"weather_code_icon_seamless":[3,3]}}"""
        assertEquals(mapOf(3600L to Agreement(2.0, 1), 7200L to null), OpenMeteo.parseModels(body, 1)!!.single())
        assertNull(OpenMeteo.parseModels(body, 2))
    }

    @Test fun `rejects what was not asked for`() {
        assertNull(OpenMeteo.parse("[$place,$place]", 3))
        assertNull(OpenMeteo.parse("""{"error":true,"reason":"x"}""", 1))
        assertNull(OpenMeteo.parse("<html>", 1))
    }

    @Test fun `url uses decimal points and two decimals in es-AR`() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale("es", "AR"))
            val url = OpenMeteo.url(listOf(GeoPoint(-34.6037, -58.3816), GeoPoint(-31.4201, -64.1888)))
            assertTrue(url, "latitude=-34.60,-31.42&longitude=-58.38,-64.19&" in url)
            assertTrue(url, "timeformat=unixtime&timezone=GMT" in url)
            assertTrue(url, "forecast_days=7" in url)
        } finally {
            Locale.setDefault(before)
        }
    }
}
