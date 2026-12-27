package com.streamhub.hub

import com.streamhub.anime.DubMatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * O caminho rápido do dublado sincronizado para uma fonte dublada. {@link #seed} acha o atraso no ponto em que a
 * pessoa vai começar (o player já pode abrir); {@link #follow} confere o resto do episódio enquanto ela assiste, com
 * pedaços curtos do vídeo (o arquivo pesado), primeiro os logo à frente. Onde o atraso muda (cena a mais ou a menos),
 * acha o ponto exato por bisseção. Cada plano novo sai por {@code onPlan}.
 *
 * {@code mainRead}/{@code dubRead}: a curva de ataques (100 por segundo) de um trecho, em segundos, de cada arquivo.
 * Até duas leituras por arquivo ao mesmo tempo; as curvas do vídeo ficam guardadas.
 */
internal class DubTracker(
    private val duration: Double,
    private val dubDuration: Double,
    private val name: String,
    private val mainRead: suspend (Double, Double) -> FloatArray,
    private val dubRead: suspend (Double, Double) -> FloatArray,
    private val report: (String, Float) -> Unit = { _, _ -> },
    private val log: (String) -> Unit = {},
) {
    class Done(val r: Double, val c: Double, val plan: List<DubMatch.Segment>)

    /** Um trecho do vídeo, de {@code t} a {@code t + length}, achado na dublagem com {@code tempo_dublado = c + r · tempo}. */
    private class Point(val t: Double, val length: Double, val c: Double) {
        val end get() = t + length
    }

    @Volatile var r = DubWindows.speed(duration, dubDuration)
        private set
    private val mainSlots = Semaphore(2)
    private val dubSlots = Semaphore(2)
    private val curves = HashMap<String, FloatArray>()
    private val lock = Mutex()
    private val points = ArrayList<Point>()
    private val cuts = ArrayList<Double>()
    private val errors = AtomicInteger()
    private val far get() = min(90.0, DubWindows.wide(duration, dubDuration, r))

    private suspend fun mainCurve(t: Double, length: Double): FloatArray {
        val key = "$t/$length"
        synchronized(curves) { curves[key] }?.let { return it }
        val x = mainSlots.withPermit { mainRead(t, length) }
        synchronized(curves) { curves[key] = x }
        return x
    }

    /** O atraso do trecho do vídeo [t, t + length], procurado na dublagem com {@code c} entre lo e hi; null se não deu. */
    private suspend fun measure(t: Double, length: Double, blocks: Int, lo: Double, hi: Double): Double? {
        val from = max(0.0, lo + r * t - 1)
        val end = hi + r * (t + length) + 1
        if (end - from < r * length || t < 0 || t + length > duration) return null
        return try {
            coroutineScope {
                val x = async { mainCurve(t, length) }
                val y = dubSlots.withPermit { dubRead(from, end - from) }
                DubWindows.match(x.await(), y, t, from, blocks, r)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("leitura em ${t.toInt()} s: ${e.message}")
            if (errors.incrementAndGet() > 6) throw DubAnalyzer.Failed("a fonte parou de responder")
            null
        }
    }

    /** O atraso no ponto em que a pessoa vai começar: perto do mesmo tempo; senão, numa faixa larga e mais à frente. */
    suspend fun seed(position: Double): Double? {
        if (!duration.isFinite() || duration < 120) return null
        val s = DubWindows.seedStart(position, duration)
        val wide = DubWindows.wide(duration, dubDuration, r)
        val seed = DubWindows.SEED.toDouble()
        val tries = listOf(s to DubWindows.MARGIN.toDouble(), s to wide, s + seed to wide, s + 2 * seed to wide)
            .filter { it.first + seed < duration }
        for ((i, attempt) in tries.withIndex()) {
            val (t, m) = attempt
            report(if (i == 0) "Procurando o ponto da dublagem em $name…" else "Procurando o ponto da dublagem · tentativa ${i + 1}…", .1f + .2f * i)
            val c = measure(t, seed, 3, -m, m) ?: continue
            log("$name: ponto inicial em ${t.toInt()} s, atraso %.3f s, velocidade %.5f".format(c, r))
            lock.withLock { points += Point(t, seed, c) }
            return c
        }
        return null
    }

    private fun nearest(t: Double): Point? = points.minByOrNull { abs(it.t - t) }

    /**
     * Confere o trecho em {@code t0}: perto do atraso do vizinho, um pouco mais à frente (cena sem trilha) e, por fim,
     * numa faixa larga (cena a mais ou a menos). Um atraso diferente só entra se o trecho seguinte confirmar.
     */
    private suspend fun check(t0: Double) {
        val ref = lock.withLock { nearest(t0) } ?: return
        val len = DubWindows.CHECK.toDouble()
        val narrow = DubWindows.RADIUS.toDouble()
        var t = t0
        var c = measure(t, len, 2, ref.c - narrow, ref.c + narrow)
        if (c == null && t0 + 12 + len < duration) {
            t = t0 + 12
            c = measure(t, len, 2, ref.c - narrow, ref.c + narrow)
        }
        if (c == null) {
            t = t0
            c = measure(t, len, 2, ref.c - far, ref.c + far) ?: return
        }
        if (abs(c - ref.c) <= DubMatch.TOLERANCE) {
            lock.withLock { points += Point(t, len, c) }
            return
        }
        val next = t + len + 4
        val again = if (next + len < duration) measure(next, len, 2, c - narrow, c + narrow) else c
        if (again == null || abs(again - c) > DubMatch.TOLERANCE) {
            log("$name: atraso %.3f em ${t.toInt()} s não confirmado".format(c))
            return
        }
        lock.withLock {
            points += Point(t, len, c)
            if (next + len < duration) points += Point(next, len, again)
        }
    }

    /** Partes do episódio: trechos seguidos com o mesmo atraso. */
    private fun groups(): List<List<Point>> {
        val g = ArrayList<MutableList<Point>>()
        for (p in points.sortedBy { it.t }) {
            val last = g.lastOrNull()
            if (last != null && abs(p.c - last.sumOf { it.c } / last.size) <= DubMatch.TOLERANCE) last += p else g += mutableListOf(p)
        }
        return g
    }

    /** O plano com o que se sabe agora: entre duas partes sem o ponto exato ainda, a mudança fica no meio. */
    private fun plan(): Pair<List<Double>, List<DubMatch.Segment>> {
        val g = groups()
        val c = g.map { p -> p.sumOf { it.c } / p.size }
        val at = (0 until g.size - 1).map { i ->
            val left = g[i].last()
            val right = g[i + 1].first()
            cuts.firstOrNull { it >= left.t && it <= right.end } ?: ((left.end + right.t) / 2).coerceIn(left.t, right.t)
        }
        return c to DubMatch.plan(c, at, r)
    }

    private suspend fun publish(onPlan: (Double, List<DubMatch.Segment>) -> Unit) {
        val (c, plan) = lock.withLock { plan() }
        if (c.size <= MAX_PARTS) onPlan(r, plan)
    }

    /** O ponto exato em que o atraso muda entre {@code left0} e {@code right0}: bisseção e depois a curva do intervalo. */
    private suspend fun bisect(left0: Point, right0: Point, onPlan: (Double, List<DubMatch.Segment>) -> Unit) {
        var left = left0
        var right = right0
        val lo = min(left.c, right.c) - DubWindows.RADIUS
        val hi = max(left.c, right.c) + DubWindows.RADIUS
        val len = DubWindows.CHECK.toDouble()
        while (right.t - left.end > 24) {
            var mid = (left.end + right.t) / 2 - len / 2
            var c = measure(mid, len, 2, lo, hi)
            if (c == null && mid + 10 + len < right.t) {
                mid += 10
                c = measure(mid, len, 2, lo, hi)
            }
            if (c == null) break
            val p = Point(mid, len, c)
            lock.withLock { points += p }
            when {
                abs(c - left.c) <= DubMatch.TOLERANCE -> left = p
                abs(c - right.c) <= DubMatch.TOLERANCE -> right = p
                // uma terceira parte no meio: cada lado é resolvido na próxima volta
                else -> return
            }
        }
        if (right.t - left.end > 120) {
            // sem trechos bons no meio: a mudança fica no meio do intervalo
            lock.withLock { cuts += (left.end + right.t) / 2 }
            publish(onPlan)
            return
        }
        val from = left.t
        val to = right.end
        val dubFrom = max(0.0, min(left.c, right.c) + r * from - 2)
        val dubEnd = max(left.c, right.c) + r * to + 2
        val cut = try {
            coroutineScope {
                val x = async { mainCurve(from, to - from) }
                val y = dubSlots.withPermit { dubRead(dubFrom, dubEnd - dubFrom) }
                DubMatch.cut(x.await(), from, y, r, left.c - dubFrom, right.c - dubFrom)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("corte entre ${from.toInt()} e ${to.toInt()} s: ${e.message}")
            (left.end + right.t) / 2
        }
        lock.withLock { cuts += cut.coerceIn(left.t, right.end) }
        log("$name: muda de %.3f para %.3f em %.1f s".format(left.c, right.c, cut))
        publish(onPlan)
    }

    /** Confere o resto do episódio enquanto a pessoa assiste e devolve o plano final. */
    suspend fun follow(onPlan: (Double, List<DubMatch.Segment>) -> Unit): Done = coroutineScope {
        val start = lock.withLock { points.firstOrNull()?.t } ?: throw DubAnalyzer.Failed("sem ponto inicial")
        val times = DubWindows.schedule(start, duration)
        val gate = Semaphore(2)
        val done = AtomicInteger()
        times.map { t ->
            async {
                gate.withPermit { check(t) }
                report("Conferindo a dublagem · ${done.incrementAndGet()} de ${times.size}", .5f)
                publish(onPlan)
            }
        }.awaitAll()

        // várias partes com atrasos que crescem aos poucos: é velocidade, não corte
        lock.withLock {
            if (groups().size > 2) {
                val pts = points.map { DubMatch.Point(it.t, it.c + (r - 1) * it.t, 10.0) }
                val speed = DubMatch.speed(pts)
                if (!speed.isNaN()) {
                    val c = DubMatch.mean(pts, speed)
                    if (pts.all { abs(DubMatch.base(it, speed) - c) <= DubMatch.TOLERANCE }) {
                        log("$name: velocidade %.5f em vez de %.5f".format(speed, r))
                        r = speed
                        val fixed = points.map { Point(it.t, it.length, c) }
                        points.clear()
                        points += fixed
                    }
                }
            }
        }
        publish(onPlan)

        // o ponto exato de cada mudança de atraso
        for (round in 0 until 4) {
            val pairs = lock.withLock {
                val g = groups()
                (0 until g.size - 1).map { g[it].last() to g[it + 1].first() }
                    .filter { (l, rt) -> cuts.none { it >= l.t && it <= rt.end } }
            }
            if (pairs.isEmpty()) break
            pairs.map { (l, rt) -> async { bisect(l, rt, onPlan) } }.awaitAll()
        }

        lock.withLock {
            val (c, plan) = plan()
            if (points.size < 3) throw DubAnalyzer.Failed("poucos trechos parecidos para conferir o episódio")
            if (c.size > MAX_PARTS) throw DubAnalyzer.Failed("as versões têm cenas muito diferentes")
            log("$name: conferido com ${points.size} trechos, velocidade $r, partes $plan")
            val biggest = groups().maxBy { it.size }
            Done(r, biggest.sumOf { it.c } / biggest.size, plan)
        }
    }

    companion object {
        const val MAX_PARTS = 6
    }
}
