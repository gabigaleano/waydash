package com.recon.dash.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FuelMeterTest {
    private val meter = FuelMeter()
    private var now = 0L

    /** One dash cycle: bar percent, then the range a second later. */
    private fun cycle(bar: Int, range: Int, km: Double) {
        now += 5_000
        meter.onBarPercent(bar, now, km * 1000)
        meter.onRange(range, now + 1_000, km * 1000)
    }

    /** With a 100 L tank, litres read as percent. */
    private fun percent(km: Double) = meter.use(km * 1000, 100.0)!!.litres

    @Test fun `real ride of 2026-12-12 crosses a gauge bar without refuelling`() {
        cycle(2, 147, 0.0); cycle(1, 146, 2.3); cycle(0, 144, 4.8)
        cycle(25, 142, 7.6); cycle(24, 142, 9.4); cycle(24, 140, 11.5)
        assertEquals(3.0, percent(11.5), 0.001)
    }

    @Test fun `refuelling is not counted as fuel burnt`() {
        cycle(5, 60, 0.0); cycle(3, 56, 5.0)
        now += 300_000
        cycle(20, 280, 5.0); cycle(18, 276, 10.0)
        assertEquals(4.0, percent(10.0), 0.001)
    }

    @Test fun `refuelling reported range first is not mistaken for a new bar`() {
        cycle(3, 56, 5.0)
        now += 300_000
        meter.onRange(280, now, 5_000.0)
        meter.onBarPercent(20, now + 4_000, 5_000.0)
        cycle(18, 276, 10.0)
        assertEquals(2.0, percent(5.0), 0.001)
    }

    @Test fun `slosh around a bar edge cancels out`() {
        cycle(0, 144, 0.0); cycle(25, 144, 1.0); cycle(0, 144, 2.0); cycle(24, 143, 3.0)
        assertEquals(1.0, percent(3.0), 0.001)
    }

    @Test fun `the same gauge drop is more litres in a bigger tank`() {
        cycle(20, 300, 0.0); cycle(10, 270, 30.0)
        assertEquals(1.1, meter.use(30_000.0, 11.0)!!.litres, 0.001)
        assertEquals(1.7, meter.use(30_000.0, 17.0)!!.litres, 0.001)
    }

    @Test fun `unknown when the dash was not connected for most of the ride`() {
        assertNull(meter.use(5_000.0, 11.0))
        cycle(10, 160, 8.0); cycle(9, 158, 10.0)
        assertNull(meter.use(10_000.0, 11.0))
    }
}
