package io.github.mcmahobt.golfswing.club

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ClubTrackBridgeTest {
    @Test fun fillsHoleOnAStraightLine() {
        val t = Array<TrackedClub?>(20) { TrackedClub(0.1f + it * 0.01f, 0.5f, false) }
        for (k in 6..12) t[k] = null
        val b = ClubTrack.bridged(t, 0.5625f)
        for (k in 6..12) {
            val p = assertNotNullP(b[k])
            assertEquals(0.1f + k * 0.01f, p.x, 1e-4f); assertEquals(0.5f, p.y, 1e-4f)
            assert(p.estimated)
        }
        assertEquals(false, b[5]!!.estimated)
    }

    @Test fun dropsStallAfterImpact() {
        // Fast to impact (frame 10), then it slows to a stop on something still, breaks, and picks up the club again.
        val n = 60
        val us = LongArray(n) { it * 4167L }
        val t = arrayOfNulls<TrackedClub>(n)
        var x = 0.2f
        for (k in 0..30) { x += if (k <= 12) 0.03f else 0.002f; t[k] = TrackedClub(x, 0.8f, false) }
        for (k in 33 until n) t[k] = TrackedClub(0.5f, 0.2f - (k - 33) * 0.002f, false)
        val b = ClubTrack.bridged(t, 0.5625f, impact = 10, timesUs = us)
        // The fast part before it slowed stays as tracked; the stalled part is replaced by the curve.
        assertEquals(t[12]!!.x, b[12]!!.x, 1e-6f)
        for (k in 14..32) { val p = assertNotNullP(b[k]); assert(p.estimated) }
        // Without impact, the stall stays and only the 2-frame hole is filled.
        val plain = ClubTrack.bridged(t, 0.5625f)
        assertEquals(t[20]!!.x, plain[20]!!.x, 1e-6f)
        assertNull(t[31])
    }

    private fun assertNotNullP(p: TrackedClub?): TrackedClub { assertNotNull(p); return p!! }
}
