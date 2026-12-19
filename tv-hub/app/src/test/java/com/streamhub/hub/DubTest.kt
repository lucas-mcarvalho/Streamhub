package com.streamhub.hub

import com.streamhub.anime.DubMatch
import com.streamhub.anime.DubSession
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class DubTest {
    private fun noise(n: Int, seed: Int = 41): FloatArray {
        val generator = Random(seed)
        return FloatArray(n) { generator.nextFloat() * 2 - 1 }
    }

    @Test fun fftMatchesDirectSearchWithBoundariesAndNonzeroStart() {
        for (offset in listOf(300, 967, 4350)) {
            val b = noise(6000)
            val a = b.copyOfRange(offset, offset + 1500)
            val ref = DoubleArray(4051) { k -> a.indices.sumOf { (a[it] * b[k + 300 + it]).toDouble() } }
            val peak = ref.indices.maxBy { ref[it] }
            val second = ref.indices.filter { abs(it - peak) > 200 }.maxOf { ref[it] }
            val result = DubMatch.locate(a, b, 300, 4350)
            assertEquals(offset.toDouble(), result[0], .05)
            assertEquals(ref[peak] / second, result[1], 1e-4)
        }
    }

    @Test fun validatesNoisyLeadAndResume() {
        val main = noise(6000)
        val dub = noise(9200, 43)
        for (i in main.indices) dub[i + 1450] += main[i]
        assertEquals(-1.5, DubWindows.match(main, dub, 600.0, 584.0, true)!!, .003)
        assertEquals(14.5, DubWindows.match(main, dub, 0.0, 0.0, true)!!, .003)
        assertEquals(0.0, DubWindows.match(main, main, 0.0, 0.0, true)!!, .003)
    }

    @Test fun rejectsSilenceWrongEpisodeRepetitionAndTruncation() {
        val a = noise(6000)
        assertNull(DubWindows.match(a, noise(9200, 75), 0.0, 0.0, true))
        assertNull(DubWindows.match(a, FloatArray(9200), 0.0, 0.0, true))
        assertNull(DubWindows.match(a.copyOf(5500), a, 0.0, 0.0, true))
        val loop = FloatArray(9000) { a[it % 400] }
        assertNull(DubWindows.match(loop, loop, 0.0, 0.0, true))
    }

    @Test fun rejectsCutInsideSeedAndDriftingOffsets() {
        val a = noise(6000)
        val b = noise(7600, 76)
        a.copyInto(b, 100, 0, 3000)
        a.copyInto(b, 3300, 3000)
        assertNull(DubWindows.match(a, b, 0.0, 0.0, true))
        assertFalse(DubWindows.consistent(0.0, List(7) { it * .009 }))
        assertFalse(DubWindows.consistent(0.0, List(6) { 0.0 }))
        assertTrue(DubWindows.consistent(0.0, List(7) { .002 }))
    }

    @Test fun checksStayWithinVideo() {
        for (duration in listOf(360.0, 1320.0, 7200.0)) {
            assertTrue(DubWindows.checks(duration).all { it >= 0 && it + DubWindows.CHECK < duration })
            assertEquals(0.0, DubWindows.seedStart(0.0, duration), .001)
            assertEquals(duration - 61, DubWindows.seedStart(duration - 2, duration), .001)
        }
    }

    @Test fun cannotSeekOutsideConfirmedPreview() {
        val session = DubSession(10000, 70000, 1.0) {}
        assertFalse(session.covers(9999))
        assertTrue(session.covers(10000))
        assertTrue(session.covers(69000))
        assertFalse(session.covers(69500))
        assertFalse(session.covers(1000000))
        session.finish(1.0, DubMatch.plan(listOf(1.01, 3.0), listOf(105.0), 1.0))
        assertTrue(session.state is DubSession.State.Ready)
    }

    @Test fun rejectsContradictoryPlans() {
        for (parts in listOf(
            DubMatch.plan(listOf(1.1), emptyList(), 1.0),
            DubMatch.plan(listOf(1.0, 2.0), listOf(28.0), 1.0),
            DubMatch.plan(listOf(1.0, -1.0), listOf(45.0), 1.0)
        )) {
            val session = DubSession(0, 60000, 1.0) {}
            session.finish(1.0, parts)
            assertSame(DubSession.State.Rejected, session.state)
        }
    }

    @Test fun tokensAreSingleUseAndCancellationIsIsolated() {
        var count = 0
        val first = DubSession(0, 60000, 0.0) { count++ }
        val second = DubSession(0, 60000, 0.0) { count++ }
        DubSession.publish(first)
        DubSession.publish(second)
        assertEquals(1, count)
        assertNull(DubSession.take(first.token))
        assertSame(second, DubSession.take(second.token))
        assertNull(DubSession.take(second.token))
        second.close()
        second.close()
        assertEquals(2, count)
    }
}
