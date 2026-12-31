package com.recon.dash.calls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneCallTest {
    private val tracker = CallTracker()

    @Test fun `an incoming call, announced with and without the number, answered and ended`() {
        tracker.ringing(null)
        assertEquals(PhoneCall(CallState.INCOMING, null), tracker.call)
        tracker.ringing("5550100")
        tracker.ringing(null)
        assertEquals(PhoneCall(CallState.INCOMING, "5550100"), tracker.call)
        tracker.lineInUse(null)
        assertEquals(PhoneCall(CallState.ACTIVE, "5550100"), tracker.call)
        tracker.free()
        assertNull(tracker.call)
    }

    @Test fun `a call that was not ringing goes out`() {
        tracker.lineInUse(null)
        tracker.lineInUse("5550100")
        assertEquals(PhoneCall(CallState.OUTGOING, "5550100"), tracker.call)
    }

    @Test fun `a missed call does not leave its number to the next one`() {
        tracker.ringing("5550100"); tracker.free(); tracker.lineInUse(null)
        assertEquals(PhoneCall(CallState.OUTGOING, null), tracker.call)
    }

    private fun event(vararg v: Int) = PhoneScreenEvent.of(ByteArray(v.size) { v[it].toByte() })

    @Test fun `what the phone screen asks for`() {
        assertEquals(PhoneScreenEvent.Show(CallList.MISSED), event(0xAA, 0xBB))
        assertEquals(PhoneScreenEvent.Show(CallList.RECEIVED), event(0xAA, 0xAA))
        assertEquals(PhoneScreenEvent.Call(CallList.MISSED, 0), event(0, 0xBB))
        assertEquals(PhoneScreenEvent.Call(CallList.FAVORITES, 4), event(4, 0x55))
        for (other in listOf(event(5, 0xBB), event(0xAA, 0x11), event(0xAA), event(0, 0xBB, 1), event())) assertNull(other)
    }

    @Test fun `a list has five people, each once, without private numbers`() {
        val calls = sequenceOf("+54 9 11 5555-0101", "", "1155550101", "5550102", "5550103", "5550102", "5550104", "5550105", "5550106")
        assertEquals(listOf("+54 9 11 5555-0101", "5550102", "5550103", "5550104", "5550105"),
            firstPeople(calls.map { Contact(null, it) }).map { it.number })
    }
}
