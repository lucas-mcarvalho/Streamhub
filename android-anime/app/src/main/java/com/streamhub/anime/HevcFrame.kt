package com.streamhub.anime

import java.io.Closeable

/**
 * Quadro-chave HEVC decodificado em software, de 8 ou 10 bits (tv-hub/native/hevcframe.c). O decodificador em software do
 * Android só faz 8 bits. A biblioteca vai só no app de TV; sem ela, {@link #create} devolve nulo.
 */
internal class HevcFrame private constructor(private var handle: Long) : Closeable {
    /** Imagem reduzida ({@code width}×{@code height}) em YUV de 8 bits; cores nos números do H.273 (os do Android são outros). */
    class Picture(val width: Int, val height: Int, val y: IntArray, val u: IntArray, val v: IntArray, val transfer: Int, val matrix: Int, val full: Boolean)

    fun decode(data: ByteArray, size: Int, width: Int): Picture {
        val maxH = width
        val y = IntArray(width * maxH); val u = IntArray(width * maxH); val v = IntArray(width * maxH)
        val info = IntArray(4)
        val r = decode(handle, data, size, width, maxH, y, u, v, info)
        if (r != 0) throw IllegalStateException("HEVC: erro $r")
        val n = width * info[0]
        return Picture(width, info[0], y.copyOf(n), u.copyOf(n), v.copyOf(n), info[1], info[2], info[3] == 2)
    }

    override fun close() { if (handle != 0L) close(handle); handle = 0 }

    companion object {
        private val loaded by lazy { runCatching { System.loadLibrary("hevcframe") }.isSuccess }

        fun create(): HevcFrame? = if (!loaded) null else open().takeIf { it != 0L }?.let { HevcFrame(it) }

        @JvmStatic private external fun open(): Long
        @JvmStatic private external fun close(handle: Long)
        @JvmStatic private external fun decode(handle: Long, data: ByteArray, size: Int, width: Int, maxH: Int,
                                               y: IntArray, u: IntArray, v: IntArray, info: IntArray): Int
    }
}
