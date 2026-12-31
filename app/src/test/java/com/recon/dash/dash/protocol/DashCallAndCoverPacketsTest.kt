package com.recon.dash.dash.protocol

import com.recon.dash.dash.DashText
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Against what the official app sends (10.1.29): its fixed packets are written here as they are in it. */
class DashCallAndCoverPacketsTest {
    private fun ByteArray.hex() = joinToString("") { "%02X".format(it) }

    @Test fun `zoom limits`() {
        assertEquals("0016000200000000020100054B31472000060C000130", DashCommands.zoomLimits(canZoomIn = true, canZoomOut = true).hex())
        assertEquals("0016000200000000020100054B31472000060C000120", DashCommands.zoomLimits(canZoomIn = false, canZoomOut = true).hex())
        assertEquals("0016000200000000020100054B31472000060C000110", DashCommands.zoomLimits(canZoomIn = true, canZoomOut = false).hex())
    }

    @Test fun `call state is followed by its companion`() {
        assertEquals(
            listOf("0016000200000000020100054B31472000052100010A", "0016000200000000020100054B31472000054D000132"),
            DashCommands.callState(0x0A).map { it.hex() },
        )
    }

    @Test fun `heartbeat carries the call and nothing else changes`() {
        val quiet = DashCommands.heartbeat()
        assertTrue(quiet.hex().endsWith("0521000132054D000132"))
        val ringing = DashCommands.heartbeat(callState = 0x0A)
        assertTrue(ringing.hex().endsWith("052100010A054D000132"))
        assertEquals(1, quiet.indices.count { quiet[it] != ringing[it] })
        assertEquals(65, quiet[quiet.hex().indexOf("06100001") / 2 + 4].toInt())
    }

    @Test fun `a list has its five places and closes with its code`() {
        val packets = DashCommands.callList(0xBB, List(5) { ByteArray(32) { 7 } }).map { it.hex().drop(34) }
        assertEquals(6, packets.size)
        assertEquals(listOf("051C0020", "051D0020", "051E0020", "051F0020", "05200020"), packets.take(5).map { it.take(8) })
        assertEquals("05230001BB", packets.last())
        assertTrue(DashCommands.missedCalls(3).hex().endsWith("060A00020003"))
    }

    private val key = ByteArray(32) { it.toByte() }

    private fun read(sent: ByteArray): ByteArray = Cipher.getInstance("AES/CBC/PKCS5Padding").run {
        init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(sent.copyOf(16)))
        doFinal(sent, 16, sent.size - 16)
    }

    @Test fun `a name goes encrypted, one byte per letter and closed by a zero`() {
        val sent = DashText.encrypt("Peña", key)
        assertArrayEquals(byteArrayOf('P'.code.toByte(), 'e'.code.toByte(), 0xF1.toByte(), 'a'.code.toByte(), 0), read(sent))
        assertFalse("the first block must not repeat", sent.contentEquals(DashText.encrypt("Peña", key)))
        assertArrayEquals(byteArrayOf(0), read(DashText.encrypt("", key)))
    }

    @Test fun `a name keeps what the dash can write`() {
        assertEquals("Ana Peña", DashText.readable("Ana 🏍️ Peña ❤", "123"))
        assertEquals("+54 11 5555-0100", DashText.readable("🏍️", "+54 11 5555-0100"))
        assertEquals("Desconocido", DashText.readable(null, null, "Desconocido"))
        assertEquals("Taller mecánico del", DashText.readable("Taller mecánico del centro"))
        assertEquals("", DashText.readable(null))
    }

    /** What the dash does with the pieces: the length first, then all of them in order. */
    private fun assemble(packets: List<ByteArray>): ByteArray {
        val values = packets.map { packet ->
            assertEquals(packet.size, ((packet[0].toInt() and 0xFF) shl 8) or (packet[1].toInt() and 0xFF))
            assertEquals("0540", packet.hex().substring(34, 38))
            val length = ((packet[19].toInt() and 0xFF) shl 8) or (packet[20].toInt() and 0xFF)
            packet.copyOfRange(21, packet.size).also { assertEquals(length, it.size) }
        }
        assertEquals(0, values.first()[0].toInt())
        assertEquals(0xFF, values.last()[0].toInt() and 0xFF)
        values.drop(1).dropLast(1).forEachIndexed { i, piece -> assertEquals(i + 1, piece[0].toInt()) }
        val whole = values.first().drop(3) + values.drop(1).flatMap { it.drop(1) }
        assertEquals(whole.size, ((values.first()[1].toInt() and 0xFF) shl 8) or (values.first()[2].toInt() and 0xFF))
        return whole.toByteArray()
    }

    @Test fun `a cover arrives whole whatever its size`() {
        for (size in listOf(1, 999, 1000, 1001, 2000, 2350, 4096)) {
            val jpeg = ByteArray(size) { (it * 31).toByte() }
            val packets = DashCommands.cover(jpeg)
            assertEquals(maxOf(2, (size + 999) / 1000), packets.size)
            assertArrayEquals(jpeg, assemble(packets))
        }
    }
}
