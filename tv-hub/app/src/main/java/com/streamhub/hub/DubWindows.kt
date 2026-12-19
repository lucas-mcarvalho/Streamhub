package com.streamhub.hub

import com.streamhub.anime.DubMatch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** Medidas em segundos. A busca local só aprova versões com atraso constante.
 * Qualquer dúvida transfere a decisão ao alinhador completo (velocidade e cortes). */
internal object DubWindows {
    const val BLOCK = 20
    const val SEED = 3 * BLOCK
    const val CHECK = 30
    const val MARGIN = 16
    const val RADIUS = 8
    const val MAX_ERROR = .035

    fun seedStart(position: Double, duration: Double) =
        (position - 2.0).coerceIn(0.0, max(0.0, duration - SEED - 1.0))

    fun checks(duration: Double): List<Double> {
        val span = duration - CHECK - 10
        return (0..6).map { 5 + span * (.04 + .92 * it / 6) }
    }

    /** Picos isolados, sequências silenciosas, falas sem trilha comum ou cortes não bastam.
     * Além da nitidez, verifica energia e correlação normalizada em cada pedaço. */
    fun match(main: FloatArray, dub: FloatArray, start: Double, dubStart: Double, seed: Boolean): Double? {
        val fps = DubMatch.FPS
        val count = if (seed) 3 else 2
        val size = (if (seed) BLOCK else CHECK / 2) * fps
        if (main.size < size * count - 10 || dub.size < size) return null
        val offsets = DoubleArray(count)
        for (part in 0 until count) {
            val at = part * size
            val slice = main.copyOfRange(at, at + size - 10)
            val hit = DubMatch.locate(slice, dub, 0, dub.size)
            if (hit[1] < DubMatch.LONE) return null
            val index = Math.round(hit[0]).toInt()
            var x = 0.0
            var y = 0.0
            var xy = 0.0
            for (i in slice.indices) {
                val a = slice[i].toDouble()
                val b = dub[index + i].toDouble()
                x += a * a
                y += b * b
                xy += a * b
            }
            if (x < 1 || y < 1 || xy < .22 * sqrt(x * y)) return null
            offsets[part] = dubStart - start + (hit[0] - at) / fps
        }
        if (offsets.max() - offsets.min() > MAX_ERROR) return null
        return offsets.average()
    }

    fun consistent(offset: Double, samples: List<Double>): Boolean =
        samples.size == 7 && samples.all { abs(it - offset) <= MAX_ERROR } &&
            samples.max() - samples.min() <= MAX_ERROR
}
