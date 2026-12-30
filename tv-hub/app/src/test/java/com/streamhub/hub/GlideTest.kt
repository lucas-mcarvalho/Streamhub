package com.streamhub.hub

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GlideTest {
    private fun card(i: Int) = Rect(100f * i, 0f, 100f * i + 90f, 50f)

    @Test fun chegaAoItem() {
        val s = GlideSpring(); s.jump(card(0))
        var frames = 0
        while (!s.step(card(1), 1 / 60f)) { frames++; assertTrue("não assentou", frames < 90) }
        assertEquals(card(1), s.now)
    }

    @Test fun segurarASetaNaoAcumulaAtraso() {
        val s = GlideSpring(); s.jump(card(0))
        // um item a cada 3 quadros (50 ms), 60 itens
        for (i in 1..60) repeat(3) { s.step(card(i), 1 / 60f); assertTrue(abs(s.now.left - card(i).left) <= 109f) }
        // ao soltar, chega no tempo de um passo só
        var frames = 0
        while (!s.step(card(60), 1 / 60f)) frames++
        assertTrue("levou $frames quadros", frames < 45)
    }

    @Test fun quadroLongoNaoExplode() {
        val s = GlideSpring(); s.jump(card(0))
        repeat(40) { s.step(card(3), .05f) }
        assertEquals(card(3), s.now)
    }
}
