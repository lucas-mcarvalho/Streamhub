package com.streamhub.anime

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln1p
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Alinhamento de dois áudios do mesmo episódio (o da fonte com a melhor imagem e o dublado de outra fonte): a mesma
 * conta do servidor (backend/.../addon/DubSync.java), feita na TV.
 *
 * A dublagem troca as vozes, mas a música e os efeitos por baixo são os mesmos: a comparação usa os "ataques" do som
 * (o quanto cada faixa de frequência sobe de um instante para o outro). Trechos do vídeo são procurados no dublado; cada
 * parte do episódio fica com o seu atraso ({@code tempo_dublado = c + r · tempo_do_vídeo}), porque uma versão pode ter
 * alguns segundos a mais ou a menos em algum ponto.
 */
object DubMatch {
    /** Taxa do áudio analisado e quadros de análise por segundo (um a cada 10 ms). */
    const val RATE = 8000
    const val FPS = 100
    private const val HOP = RATE / FPS
    private const val WIN = 512
    /** Pico mínimo (em relação ao segundo melhor ponto, a mais de 2 s dele) para um trecho contar. */
    const val SHARP = 1.3
    /** Diferença máxima de atraso dentro de uma parte (s): 60 ms ainda passa por sincronizado. */
    const val TOLERANCE = 0.06
    /** Nitidez mínima de um trecho que, sozinho, indica uma parte com outro atraso. */
    const val LONE = 1.8

    /** Um trecho do vídeo ({@code t}, em segundos) encontrado no dublado com este atraso. */
    class Point(val t: Double, val offset: Double, val sharpness: Double)

    /** Parte do vídeo de {@code from} a {@code to} (s) com {@code tempo_dublado = c + r · tempo}; {@code c} NaN: silêncio. */
    class Segment(val from: Double, val to: Double, val c: Double) {
        val silence get() = c.isNaN()
        override fun toString() = "[%.1f–%.1f: %s]".format(from, to, if (silence) "silêncio" else "%+.3f".format(c))
    }

    /** Curva de ataques do som, calculada enquanto o áudio chega (8 kHz, mono); normalizada no fim. */
    class Onsets {
        private val bands = 24
        private val hann = DoubleArray(WIN) { 0.5 - 0.5 * cos(2 * PI * it / (WIN - 1)) }
        // 24 faixas em escala logarítmica, de 60 Hz a 3,8 kHz
        private val edge = IntArray(bands + 1) { b -> (60 * (3800.0 / 60).pow(b.toDouble() / bands) * WIN / RATE).roundToInt() }
        private val ring = FloatArray(WIN)
        private val re = DoubleArray(WIN)
        private val im = DoubleArray(WIN)
        private var prev: DoubleArray? = null
        private var cur = DoubleArray(bands)
        private var samples = 0L
        private var flux = FloatArray(1 shl 12)
        private var n = 0

        fun push(buf: FloatArray, len: Int) {
            for (i in 0 until len) {
                ring[(samples % WIN).toInt()] = buf[i]
                samples++
                if (samples >= WIN && (samples - WIN) % HOP == 0L) frame()
            }
        }

        private fun frame() {
            val first = (samples % WIN).toInt()
            for (i in 0 until WIN) { re[i] = ring[(first + i) % WIN] * hann[i]; im[i] = 0.0 }
            fft(re, im)
            for (b in 0 until bands) {
                var e = 0.0
                for (i in edge[b] until max(edge[b + 1], edge[b] + 1)) e += sqrt(re[i] * re[i] + im[i] * im[i])
                cur[b] = ln1p(e * 10)
            }
            var f = 0.0
            prev?.let { p -> for (b in 0 until bands) f += max(0.0, cur[b] - p[b]) }
            if (n == flux.size) flux = flux.copyOf(n * 2)
            flux[n++] = f.toFloat()
            val t = prev ?: DoubleArray(bands)
            prev = cur
            cur = t
        }

        /** Tira a média móvel de meio segundo (o volume muda entre as versões) e normaliza. */
        fun finish(): FloatArray {
            if (n < 3) return FloatArray(0)
            val out = FloatArray(n)
            val acc = DoubleArray(n + 1)
            for (i in 0 until n) acc[i + 1] = acc[i] + flux[i]
            var sum = 0.0
            val half = 25
            for (i in 0 until n) {
                val lo = max(0, i - half)
                val hi = min(n, i + half)
                out[i] = (flux[i] - (acc[hi] - acc[lo]) / (hi - lo)).toFloat()
                sum += out[i] * out[i].toDouble()
            }
            val sd = sqrt(sum / n) + 1e-9
            for (i in 0 until n) out[i] = (out[i] / sd).toFloat()
            return out
        }
    }

    /** FFT complexa no lugar (tamanho potência de 2). */
    fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang)
            val wi = kotlin.math.sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0
                var ci = 0.0
                for (k in 0 until len / 2) {
                    val a = i + k
                    val b = a + len / 2
                    val xr = re[b] * cr - im[b] * ci
                    val xi = re[b] * ci + im[b] * cr
                    re[b] = re[a] - xr; im[b] = im[a] - xi
                    re[a] += xr; im[a] += xi
                    val t = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = t
                }
                i += len
            }
            len = len shl 1
        }
    }

    // Convolução com a amostra invertida. Só usamos os deslocamentos em que ela cabe
    // inteira: o retorno circular da FFT fica antes do primeiro índice consultado.
    private fun correlations(a: FloatArray, b: FloatArray, from: Int, to: Int): DoubleArray {
        val count = to - from + 1
        val span = count - 1 + a.size
        if (a.size.toLong() * count < 1_000_000L || span > 131072) {
            return DoubleArray(count) { k ->
                var sum = 0.0
                for (i in a.indices) sum += a[i] * b[from + k + i]
                sum
            }
        }
        val n = Integer.highestOneBit(span - 1) shl 1
        val x = DoubleArray(n)
        val xi = DoubleArray(n)
        val y = DoubleArray(n)
        val yi = DoubleArray(n)
        for (i in a.indices) x[i] = a[a.lastIndex - i].toDouble()
        for (i in 0 until span) y[i] = b[from + i].toDouble()
        fft(x, xi)
        fft(y, yi)
        for (i in 0 until n) {
            val real = x[i] * y[i] - xi[i] * yi[i]
            xi[i] = -(x[i] * yi[i] + xi[i] * y[i])
            x[i] = real
        }
        fft(x, xi)
        return DoubleArray(count) { x[it + a.lastIndex] / n }
    }

    /** Procura {@code a} dentro de {@code b}, entre as posições {@code from}..{@code to}: {posição com fração, nitidez}. */
    fun locate(a: FloatArray, b: FloatArray, from0: Int, to0: Int): DoubleArray {
        val from = max(0, from0)
        val to = min(b.size - a.size, to0)
        if (a.isEmpty() || to <= from) return doubleArrayOf(0.0, 0.0)
        val c = correlations(a, b, from, to)
        var best = 0
        for (i in 1 until c.size) if (c[i] > c[best]) best = i
        var second = 0.0
        for (k in c.indices) if (abs(k - best) > 2 * FPS) second = max(second, c[k])
        val peak = c[best]
        val sharp = if (peak <= 1e-7) 0.0 else if (second <= 0) (if (peak > 0) 10.0 else 0.0) else peak / second
        var frac = 0.0
        if (best > 0 && best < c.size - 1) {
            val l = c[best - 1]
            val r = c[best + 1]
            val den = l - 2 * peak + r
            if (den < 0) frac = (0.5 * (l - r) / den).coerceIn(-0.5, 0.5)
        }
        return doubleArrayOf(from + best + frac, sharp)
    }

    private fun confident(points: List<Point>) = points.filter { it.sharpness >= SHARP }

    /** Os trechos da reta que passa pelo maior número deles; no empate, a mais "parada" (degraus parecem inclinação). */
    private fun bestLine(ok: List<Point>): List<Point> {
        var best: DoubleArray? = null
        var bestIn = emptyList<Point>()
        for (i in ok.indices) for (j in i until ok.size) {
            val p = ok[i]
            val q = ok[j]
            val slope = if (i == j || abs(q.t - p.t) < 1) 0.0 else (q.offset - p.offset) / (q.t - p.t)
            if (abs(slope) > 0.05) continue
            val icpt = p.offset - slope * p.t
            val inl = ok.filter { abs(it.offset - (icpt + slope * it.t)) <= TOLERANCE }
            if (inl.size > bestIn.size || inl.size == bestIn.size && best != null && abs(slope) < abs(best[1])) {
                bestIn = inl
                best = doubleArrayOf(icpt, slope)
            }
        }
        return bestIn
    }

    private fun leastSquares(inl: List<Point>): DoubleArray {
        val n = inl.size
        val mt = inl.sumOf { it.t } / n
        val mo = inl.sumOf { it.offset } / n
        var num = 0.0
        var den = 0.0
        for (p in inl) { num += (p.t - mt) * (p.offset - mo); den += (p.t - mt) * (p.t - mt) }
        var slope = if (den < 1 || n < 3) 0.0 else num / den
        if (abs(slope) < 5e-4) slope = 0.0
        return doubleArrayOf(mo - slope * mt, slope)
    }

    /** A velocidade do dublado em relação ao vídeo (versões em 25 qps correm 4% mais rápido); NaN quando não dá para saber. */
    fun speed(points: List<Point>): Double {
        val inl = bestLine(confident(points))
        if (inl.size < 2) return Double.NaN
        if (inl.size == 2 && abs(inl[0].offset - inl[1].offset) > TOLERANCE) return Double.NaN
        val ls = leastSquares(inl)
        return if (abs(ls[1]) > 0.05) Double.NaN else 1 + ls[1]
    }

    /** O atraso de um trecho sem a parte da velocidade. */
    fun base(p: Point, r: Double) = p.t + p.offset - r * p.t

    fun mean(g: List<Point>, r: Double) = g.sumOf { base(it, r) } / g.size

    /**
     * Agrupa os trechos nítidos, em ordem, pelo atraso: cada grupo é uma parte do episódio. Um trecho sozinho que discorda
     * dos vizinhos (que concordam entre si) é um falso encontro e sai, assim como um trecho sozinho pouco nítido.
     */
    fun groups(points: List<Point>, r: Double): List<MutableList<Point>> {
        val g = ArrayList<MutableList<Point>>()
        for (p in confident(points).sortedBy { it.t }) {
            if (g.isNotEmpty() && abs(base(p, r) - mean(g.last(), r)) <= TOLERANCE) g.last().add(p) else g.add(mutableListOf(p))
        }
        var changed = true
        while (changed) {
            changed = false
            for (i in g.indices) {
                val x = g[i]
                if (x.size != 1) continue
                val between = i > 0 && i < g.size - 1 && abs(mean(g[i - 1], r) - mean(g[i + 1], r)) <= TOLERANCE
                if (between || x[0].sharpness < LONE && g.size > 1) { g.removeAt(i); changed = true; break }
            }
            if (changed) continue
            for (i in 0 until g.size - 1) {
                if (abs(mean(g[i], r) - mean(g[i + 1], r)) <= TOLERANCE) { g[i].addAll(g.removeAt(i + 1)); changed = true; break }
            }
        }
        return g
    }

    /**
     * Onde a versão muda de atraso, entre uma parte com {@code c1} e a seguinte com {@code c2}: {@code a} é a curva do
     * vídeo a partir de {@code aStart} (s), cobrindo a mudança; {@code b}, a do dublado inteiro. Devolve o tempo do vídeo.
     */
    fun cut(a: FloatArray, aStart: Double, b: FloatArray, r: Double, c1: Double, c2: Double): Double {
        val n = a.size
        val p1 = DoubleArray(n + 1)
        val p2 = DoubleArray(n + 1)
        for (i in 0 until n) {
            val ta = aStart + i.toDouble() / FPS
            val j1 = ((c1 + r * ta) * FPS).roundToInt()
            val j2 = ((c2 + r * ta) * FPS).roundToInt()
            p1[i + 1] = p1[i] + if (j1 >= 0 && j1 < b.size) a[i] * b[j1].toDouble() else 0.0
            p2[i + 1] = p2[i] + if (j2 >= 0 && j2 < b.size) a[i] * b[j2].toDouble() else 0.0
        }
        val score = DoubleArray(n + 1) { k -> p1[k] + (p2[n] - p2[k]) }
        var best = 0
        for (k in 0..n) if (score[k] > score[best]) best = k
        // num trecho sem sons marcantes as duas hipóteses empatam: fica o meio da faixa empatada
        var lo = best
        var hi = best
        while (lo > 0 && score[lo - 1] >= score[best] - 1) lo--
        while (hi < n && score[hi + 1] >= score[best] - 1) hi++
        return aStart + (lo + hi) / 2.0 / FPS
    }

    /**
     * As partes do episódio a partir dos atrasos ({@code c}) e dos pontos de mudança ({@code cuts}, um a menos). Atraso
     * que sobe: o dublado tem algo a mais ali, e esse pedaço é pulado. Atraso que desce: falta algo no dublado, e entra
     * silêncio no lugar, sem repetir fala.
     */
    fun plan(c: List<Double>, cuts: List<Double>, r: Double): List<Segment> {
        val out = ArrayList<Segment>()
        var from = Double.NEGATIVE_INFINITY
        for (i in c.indices) {
            val to = if (i < cuts.size) cuts[i] else Double.POSITIVE_INFINITY
            if (i < cuts.size && c[i + 1] < c[i]) {
                val gap = (c[i] - c[i + 1]) / r
                val s0 = max(from, to - gap / 2)
                out += Segment(from, s0, c[i])
                out += Segment(s0, s0 + gap, Double.NaN)
                from = s0 + gap
                continue
            }
            out += Segment(from, to, c[i])
            from = to
        }
        return out
    }
}
