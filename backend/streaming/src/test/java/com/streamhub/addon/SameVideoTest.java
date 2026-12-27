package com.streamhub.addon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.streamhub.addon.SameVideo.Hit;
import com.streamhub.addon.SameVideo.State;

/** Números medidos no "Corra!" (2017): fontes boas, a dublada contra a original e o filme errado de um addon. */
class SameVideoTest {
    @Test
    void mesmoArquivoOuMesmoIdiomaConfirmaNoPrimeiroTrecho() {
        assertEquals(State.SAME, SameVideo.decide(List.of(new Hit(1380, 0, 7.07)), 5));
    }

    @Test
    void dubladoContraOriginalConfirmaPelaCenaDeMusica() {
        // diálogo dublado quase não bate (1,22 e 1,12); a cena com música bate (2,99)
        List<Hit> h = List.of(new Hit(600, 44.2, 1.22), new Hit(2400, 22.1, 1.12));
        assertEquals(State.CHECKING, SameVideo.decide(h, 5));
        assertEquals(State.SAME, SameVideo.decide(List.of(h.get(0), h.get(1), new Hit(4200, 0.14, 2.99)), 5));
    }

    @Test
    void doisTrechosMedianosComOMesmoAtrasoConfirmam() {
        assertEquals(State.SAME, SameVideo.decide(List.of(new Hit(600, 1.10, 1.5), new Hit(2400, 1.32, 1.45)), 5));
        assertEquals(State.CHECKING, SameVideo.decide(List.of(new Hit(600, 1.10, 1.5), new Hit(2400, 9.0, 1.45)), 5));
    }

    @Test
    void outroFilmeFicaNoRuidoEmTodosOsTrechos() {
        List<Hit> amazon = List.of(new Hit(1380, -73.8, 1.10), new Hit(3260, -24.7, 1.25), new Hit(5010, -35.8, 1.06),
            new Hit(2320, 12.0, 1.13), new Hit(4130, -61.5, 1.05));
        assertEquals(State.DIFFERENT, SameVideo.decide(amazon, 5));
        // um trecho no meio do caminho: não dá para afirmar
        assertEquals(State.UNSURE, SameVideo.decide(List.of(amazon.get(0), amazon.get(1), new Hit(5010, 3, 1.38), amazon.get(3), amazon.get(4)), 5));
        // poucos trechos chegaram: não acusa
        assertEquals(State.UNSURE, SameVideo.decide(amazon.subList(0, 3), 3));
    }

    @Test
    void velocidadeDasCopiasPal() {
        assertEquals(1, SameVideo.speed(6245, 6270), 1e-9);
        assertEquals(25 / 23.976, SameVideo.speed(6000, 6000 * 25 / 23.976 + 5), 1e-9);
        assertEquals(1, SameVideo.speed(6000, 0), 1e-9);
    }

    @Test
    void esticaACurvaDeAtaques() {
        float[] a = {0, 1, 2, 3};
        assertEquals(8, SameVideo.stretch(a, 2).length);
        assertEquals(1.5f, SameVideo.stretch(a, 2)[3], 1e-6);
    }

    @Test
    void duracaoMuitoDiferenteDoCatalogo() {
        assertNull(SameVideo.durationMismatch(6270, 104, true));
        assertNull(SameVideo.durationMismatch(5895, 104, true));   // 6 min a menos: ainda passa
        assertNotNull(SameVideo.durationMismatch(22 * 60, 104, true));
        assertEquals("O vídeo tem 22 min, e o filme tem 1 h 44 min.", SameVideo.durationMismatch(22 * 60, 104, true));
        assertNull(SameVideo.durationMismatch(44 * 60, 22, false));   // episódio duplo
        assertNotNull(SameVideo.durationMismatch(104 * 60, 22, false));
        assertNull(SameVideo.durationMismatch(6000, null, true));
    }
}
