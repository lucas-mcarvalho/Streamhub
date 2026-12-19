package com.streamhub.hub

import com.streamhub.anime.DubMatch
import com.streamhub.anime.DubSession
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.math.min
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

    @Test fun findsSeedWithNoisyDub() {
        val main = noise(2400)
        val dub = noise(5200, 43)
        for (i in main.indices) dub[i + 1450] += main[i]
        assertEquals(-1.5, DubWindows.match(main, dub, 600.0, 584.0, 3)!!, .003)
        assertEquals(14.5, DubWindows.match(main, dub, 0.0, 0.0, 3)!!, .003)
        assertEquals(0.0, DubWindows.match(main, main, 0.0, 0.0, 3)!!, .003)
    }

    @Test fun findsSeedAtOtherSpeed() {
        val r = 25 / (24000.0 / 1001)
        val main = noise(2400)
        val stretched = DubWindows.stretch(main, r)
        val dub = noise(stretched.size + 3000, 44)
        for (i in stretched.indices) dub[i + 1000] += stretched[i]
        // a dublagem começa em 10 s e corre r vezes mais devagar: tempo_dublado = 10 + r · (tempo - 300)
        assertEquals(10.0 - r * 300, DubWindows.match(main, dub, 300.0, 0.0, 3, r)!!, .02)
    }

    @Test fun rejectsSilenceWrongEpisodeRepetitionAndTruncation() {
        val a = noise(2400)
        assertNull(DubWindows.match(a, noise(5200, 75), 0.0, 0.0, 3))
        assertNull(DubWindows.match(a, FloatArray(5200), 0.0, 0.0, 3))
        assertNull(DubWindows.match(a.copyOf(1500), a, 0.0, 0.0, 3))
        val loop = FloatArray(5000) { a[it % 400] }
        assertNull(DubWindows.match(loop, loop, 0.0, 0.0, 3))
    }

    @Test fun rejectsCutInsideSeed() {
        val a = noise(2400)
        val b = noise(4000, 76)
        a.copyInto(b, 100, 0, 1200)
        a.copyInto(b, 1500, 1200)
        assertNull(DubWindows.match(a, b, 0.0, 0.0, 3))
    }

    @Test fun scheduleStaysInsideVideoAndStartsAhead() {
        for ((start, duration) in listOf(0.0 to 360.0, 0.0 to 1320.0, 700.0 to 2700.0, 7000.0 to 7200.0)) {
            val times = DubWindows.schedule(start, duration)
            assertTrue(times.all { it >= 10 && it + DubWindows.CHECK < duration })
            assertTrue(times.first() > start)
            assertTrue(times.size in 1..30)
            assertEquals(0.0, DubWindows.seedStart(0.0, duration), .001)
        }
        assertTrue(DubWindows.schedule(700.0, 2700.0).any { it < 60 })
    }

    @Test fun guessesSpeedFromDurations() {
        assertEquals(1.0, DubWindows.speed(2700.0, 2690.0), 0.0)
        assertEquals(1.0, DubWindows.speed(2700.0, 0.0), 0.0)
        assertEquals(24000.0 / 1001 / 25, DubWindows.speed(2700.0, 2700 * 24000.0 / 1001 / 25), 1e-9)
    }

    // ------------------------------------------------------------------ conferência enquanto a pessoa assiste

    private val FPS = DubMatch.FPS

    /** Um episódio sintético: a dublagem tem a mesma trilha, com outras vozes por cima (ruído). */
    private class Episode(val main: FloatArray, val dub: FloatArray, val reads: MutableList<Double> = ArrayList()) {
        fun read(a: FloatArray, from: Double, length: Double): FloatArray {
            val i = (from * 100).toInt().coerceIn(0, a.size)
            return a.copyOfRange(i, min(a.size, i + (length * 100).toInt()))
        }
        fun tracker() = DubTracker(main.size / 100.0, dub.size / 100.0, "teste",
            mainRead = { f, l -> synchronized(reads) { reads += l }; read(main, f, l) }, dubRead = { f, l -> read(dub, f, l) })
    }

    private fun voices(dub: FloatArray, seed: Int): FloatArray {
        val v = noise(dub.size, seed)
        return FloatArray(dub.size) { dub[it] + .6f * v[it] }
    }

    private fun at(plan: List<DubMatch.Segment>, t: Double) = plan.first { t >= it.from && t < it.to }

    @Test fun followsExtraSceneInDub() = runBlocking {
        val main = noise(1500 * FPS, 1)
        // a dublagem começa 2,5 s depois e tem 30 s a mais em 600 s
        val dub = voices(noise(250, 2) + main.copyOfRange(0, 600 * FPS) + noise(30 * FPS, 3) + main.copyOfRange(600 * FPS, main.size), 4)
        val ep = Episode(main, dub)
        val t = ep.tracker()
        assertEquals(2.5, t.seed(0.0)!!, .02)
        val plans = ArrayList<List<DubMatch.Segment>>()
        val done = t.follow { _, p -> plans += p }
        assertEquals(1.0, done.r, 0.0)
        assertEquals(2.5, at(done.plan, 100.0).c, .02)
        assertEquals(32.5, at(done.plan, 1000.0).c, .02)
        val cut = done.plan.first { abs(it.c - 32.5) < .1 }.from
        assertEquals(600.0, cut, 1.0)
        assertTrue(plans.isNotEmpty())
        // muito menos vídeo lido que o episódio inteiro
        assertTrue("lidos ${ep.reads.sum()} s", ep.reads.sum() < 400)
    }

    @Test fun followsMissingSceneWithSilence() = runBlocking {
        val main = noise(1400 * FPS, 5)
        // falta na dublagem a cena de 900 a 920 s
        val dub = voices(main.copyOfRange(0, 900 * FPS) + main.copyOfRange(920 * FPS, main.size), 6)
        val t = Episode(main, dub).tracker()
        assertEquals(0.0, t.seed(0.0)!!, .02)
        val done = t.follow { _, _ -> }
        assertEquals(0.0, at(done.plan, 300.0).c, .02)
        assertEquals(-20.0, at(done.plan, 1200.0).c, .02)
        assertTrue(done.plan.any { it.silence && it.from > 870 && it.to < 930 })
    }

    @Test fun followsOtherSpeedAndResumeInTheMiddle() = runBlocking {
        val r = 25 / (24000.0 / 1001)
        val main = noise(1300 * FPS, 7)
        val dub = voices(DubWindows.stretch(main, r), 8)
        val t = Episode(main, dub).tracker()
        assertEquals(r, t.r, 1e-9)
        assertEquals(0.0, t.seed(700.0)!!, .03)
        val done = t.follow { _, _ -> }
        assertEquals(1, done.plan.size)
        assertEquals(0.0, done.plan[0].c, .03)
    }

    @Test fun skipsQuietScenes() = runBlocking {
        val main = noise(1200 * FPS, 9)
        val dub = voices(main.copyOf(), 10)
        // cena sem som em comum: de 100 a 400 s a dublagem é outra coisa
        noise(300 * FPS, 11).copyInto(dub, 100 * FPS)
        val t = Episode(main, dub).tracker()
        assertEquals(0.0, t.seed(0.0)!!, .02)
        val done = t.follow { _, _ -> }
        assertEquals(1, done.plan.size)
        assertEquals(0.0, done.plan[0].c, .02)
    }

    @Test fun startFailsOnWrongEpisode() = runBlocking {
        val t = Episode(noise(900 * FPS, 12), noise(900 * FPS, 13)).tracker()
        assertNull(t.seed(0.0))
    }

    // ------------------------------------------------------------------ sessão entre a análise e o player

    @Test fun sessionCarriesPlansUntilFinished() {
        val session = DubSession(1.0, DubMatch.plan(listOf(1.0), emptyList(), 1.0)) {}
        assertEquals(0, session.version)
        session.update(1.0, DubMatch.plan(listOf(1.0, 3.0), listOf(105.0), 1.0))
        assertEquals(1, session.version)
        assertEquals(2, session.plan.parts.size)
        session.finish(1.0, DubMatch.plan(listOf(1.0, 3.0), listOf(104.0), 1.0))
        assertSame(DubSession.State.Ready, session.state)
        session.update(1.0, emptyList())
        assertEquals(2, session.version)
        session.fail("x")
        assertSame(DubSession.State.Ready, session.state)
    }

    @Test fun failureKeepsLastPlan() {
        val session = DubSession(1.0, DubMatch.plan(listOf(1.0), emptyList(), 1.0)) {}
        session.fail("sem rede")
        assertTrue(session.state is DubSession.State.Failed)
        assertEquals(1, session.plan.parts.size)
    }

    @Test fun tokensAreSingleUseAndCancellationIsIsolated() {
        var count = 0
        val plan = DubMatch.plan(listOf(0.0), emptyList(), 1.0)
        val first = DubSession(1.0, plan) { count++ }
        val second = DubSession(1.0, plan) { count++ }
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
