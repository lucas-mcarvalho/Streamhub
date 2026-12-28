package com.streamhub.anime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SeekFramesTest {
    private val movie = SeekSlots(2 * 3600_000L)

    @Test fun `grade tem no máximo 100 pontos e cobre o filme`() {
        assertEquals(720, movie.count)
        assertTrue((0 until movie.count).count(movie::isCoarse) <= 100)
        assertEquals(719, movie.slot(2 * 3600_000L))
        assertEquals(0, movie.slot(4_000))
        assertEquals(1, movie.slot(5_000))
        assertEquals(1, SeekSlots(3_000).count)
    }

    @Test fun `o ponto escolhido vem antes de tudo, mesmo sem folga`() {
        assertEquals(301, movie.next(301, true, 5, false) { true })
        assertNull(movie.next(301, true, 5, false) { it != 301 })
    }

    @Test fun `depois os vizinhos na direção em que se anda`() {
        assertEquals(302, movie.next(301, true, 5, true) { it != 301 })
        assertEquals(300, movie.next(301, false, 5, true) { it != 301 })
    }

    @Test fun `sem ninguém escolhendo, a grade à frente do vídeo, e acaba`() {
        assertNull(movie.next(-1, true, 100, false) { true })
        assertEquals(104, movie.next(-1, true, 100, true) { true })
        assertNull(movie.next(-1, true, 100, true) { !movie.isCoarse(it) })
    }

    @Test fun `cores comuns e HDR`() {
        fun rgb(y: Int, u: Int, v: Int, pq: Boolean = false) =
            SeekFrames.toRgb(intArrayOf(y), intArrayOf(u), intArrayOf(v), 0.2126f, 0.0722f, false, pq)[0] and 0xffffff
        assertEquals(0x000000, rgb(16, 128, 128))
        assertEquals(0xffffff, rgb(235, 128, 128))
        val red = rgb(63, 102, 240)
        assertTrue(red shr 16 > 250 && red shr 8 and 0xff < 5 && red and 0xff < 5)
        assertEquals(0x000000, rgb(16, 128, 128, true))
        // branco de 203 nits em PQ (58%) fica claro, sem estourar
        assertTrue((rgb(16 + 127, 128, 128, true) and 0xff) in 190..235)
    }
}
