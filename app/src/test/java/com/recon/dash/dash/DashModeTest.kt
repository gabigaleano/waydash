package com.recon.dash.dash

import com.recon.dash.dash.protocol.K1GPacket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Packets captured from a Guerrilla 450 on 2026-12-12, at connect. */
class DashModeTest {
    private fun styleOf(hex: String): DashMode? {
        val bytes = hex.split(" ").map { it.toInt(16).toByte() }.toByteArray()
        val tlv = K1GPacket.parseIncoming(bytes).first { it.type == 0x09 && it.sub == 0x07 }
        return DashMode.fromStyleFlag(tlv.value.firstOrNull())
    }

    private val head = "00 46 00 0B 00 00 00 00 0F 04 00 01 55 09 07 00 01"
    private val tail = "09 08 00 01 55 03 03 00 01 55 03 04 00 01 55 03 05 00 01 55 03 06 00 01 10 " +
        "03 08 00 01 55 03 09 00 01 03 03 0A 00 05 AA AA AA AA AA 03 0B 00 04 55 55 55 55"

    @Test fun `55 is analogue`() = assertEquals(DashMode.ANALOGUE, styleOf("$head 55 $tail"))
    @Test fun `AA is digital`() = assertEquals(DashMode.DIGITAL, styleOf("$head AA $tail"))
    @Test fun `anything else is unknown`() {
        assertNull(DashMode.fromStyleFlag(0x00))
        assertNull(DashMode.fromStyleFlag(null))
    }
}
