package com.streamhub.hub

import com.streamhub.anime.OpeningRule
import com.streamhub.anime.OpeningRule.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpeningTest {
    @Test fun soComOAppFechado() {
        assertTrue(OpeningRule.shows(restored = false, inMemory = false))
        assertFalse(OpeningRule.shows(restored = true, inMemory = false))
        assertFalse(OpeningRule.shows(restored = false, inMemory = true))
    }

    @Test fun prontoAntesVaiDiretoParaARevelacao() {
        assertEquals(Step.REVEAL, OpeningRule.step(0, ready = true, failed = false))
        assertEquals(Step.DRAW, OpeningRule.step(400, ready = false, failed = false))
    }

    @Test fun esperaLongaErroELimite() {
        assertEquals(Step.DRAW, OpeningRule.step(1499, ready = false, failed = false))
        assertEquals(Step.WAIT, OpeningRule.step(1500, ready = false, failed = false))
        assertEquals(Step.REVEAL, OpeningRule.step(1600, ready = false, failed = true))
        assertEquals(Step.REVEAL, OpeningRule.step(3000, ready = true, failed = false))
        assertEquals(Step.REVEAL, OpeningRule.step(8000, ready = false, failed = false))
    }

    @Test fun okDuranteAAberturaNaoEscolheOPerfil() {
        val g = OkGuard()
        assertTrue(g.swallows(open = true, down = true, repeat = 0))
        // a tecla continua apertada quando a abertura acaba
        assertTrue(g.swallows(open = false, down = true, repeat = 4))
        assertTrue(g.swallows(open = false, down = false, repeat = 0))
        // o próximo toque já vale
        assertFalse(g.swallows(open = false, down = true, repeat = 0))
        assertFalse(g.swallows(open = false, down = false, repeat = 0))
    }

    @Test fun okSoltoDepoisDaAberturaNaoPrendeOProximo() {
        val g = OkGuard()
        assertTrue(g.swallows(open = true, down = true, repeat = 0))
        assertTrue(g.swallows(open = true, down = false, repeat = 0))
        assertFalse(g.swallows(open = false, down = true, repeat = 0))
    }
}
