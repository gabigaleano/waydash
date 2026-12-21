package com.recon.dash.dash

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DashHangWatchTest {
    private val watch = DashHangWatch()

    @Test fun `silence followed by a refused join is a hang`() {
        watch.onSilent(0)
        assertFalse(watch.hung)
        watch.onSeen(3_000)
        watch.onJoinFailed()
        assertTrue(watch.hung)
    }

    @Test fun `a failed join without a silence is not a hang`() {
        watch.onSeen(0)
        watch.onJoinFailed()
        assertFalse(watch.hung)
    }

    @Test fun `stays up between tries a minute apart`() {
        watch.onSilent(0)
        watch.onJoinFailed()
        watch.tick(63_000)
        assertTrue(watch.hung)
    }

    @Test fun `bike switched off clears it, and the next start begins afresh`() {
        watch.onSilent(0)
        watch.onJoinFailed()
        watch.tick(DashHangWatch.GONE_MS + 1)
        assertFalse(watch.hung)
        watch.onJoinFailed()
        assertFalse(watch.hung)
    }

    @Test fun `connecting again clears it`() {
        watch.onSilent(0)
        watch.onJoinFailed()
        watch.clear()
        assertFalse(watch.hung)
    }
}
