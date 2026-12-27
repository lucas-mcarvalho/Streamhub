package com.streamhub.addon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

class DubSyncTest {
    private static final int R = DubSync.RATE;

    /** "Música e efeitos": batidas curtas (ruído que some rápido, como passos e portas), em instantes aleatórios. */
    private static float[] effects(double seconds, long seed) {
        Random rnd = new Random(seed);
        float[] x = new float[(int) (seconds * R)];
        for (double t = 0.2; t < seconds - 1; t += 0.15 + rnd.nextDouble() * 0.6) {
            double gain = 0.2 + rnd.nextDouble() * 0.5;
            int at = (int) (t * R);
            for (int i = 0; i < R / 8 && at + i < x.length; i++) x[at + i] += (float) (rnd.nextGaussian() * Math.exp(-i / (R * 0.03)) * gain);
        }
        return x;
    }

    /** Vozes diferentes por cima (ruído modulado), como numa dublagem. */
    private static float[] withVoices(float[] base, long seed) {
        Random rnd = new Random(seed);
        float[] x = base.clone();
        for (int i = 0; i < x.length; i++) x[i] += (float) (rnd.nextGaussian() * 0.08 * (1 + Math.sin(i * 2 * Math.PI / (R * 1.7))));
        return x;
    }

    private static float[] slice(float[] x, double from, double len) {
        int a = (int) Math.round(from * R);
        float[] out = new float[(int) (len * R)];
        for (int i = 0; i < out.length; i++) out[i] = a + i >= 0 && a + i < x.length ? x[a + i] : 0;
        return out;
    }

    @Test
    void acharOAtrasoDeUmTrecho() {
        float[] main = effects(300, 1);
        // a versão dublada começa 1,234 s depois (um logotipo a mais no início)
        float[] dub = withVoices(slice(main, -1.234, 301.234), 2);
        float[] a = DubSync.onsets(slice(withVoices(main, 3), 100, 30));
        float[] b = DubSync.onsets(dub);
        double[] hit = DubSync.locate(a, b, 0, b.length);
        double offset = hit[0] / DubSync.FPS - 100;
        assertEquals(1.234, offset, 0.015);
        assertTrue(hit[1] >= DubSync.SHARP, "pico nítido: " + hit[1]);
    }

    @Test
    void retaComAtrasoConstante() {
        List<DubSync.Point> p = new ArrayList<>();
        for (int i = 0; i < 7; i++) p.add(new DubSync.Point(60 + i * 180, -0.02 + (i % 2 == 0 ? 0.004 : -0.004), 2));
        p.add(new DubSync.Point(500, 123, 1.05));   // trecho sem pico nítido: ignorado
        DubSync.Fit f = DubSync.fit(p);
        assertNotNull(f);
        assertEquals(-0.02, f.a(), 0.005);
        assertEquals(1.0, f.r(), 1e-9);
        assertEquals(7, f.used());
    }

    @Test
    void velocidadeDiferente() {
        // versão em 25 qps (PAL): corre 4,1% mais rápido; tempo_dublado = 2 + 0.95904 · tempo
        double r = 23.976 / 25;
        List<DubSync.Point> p = new ArrayList<>();
        for (int i = 0; i < 6; i++) { double t = 60 + i * 200; p.add(new DubSync.Point(t, 2 + (r - 1) * t, 1.8)); }
        DubSync.Fit f = DubSync.fit(p);
        assertNotNull(f);
        assertEquals(r, f.r(), 1e-4);
        assertEquals(2, f.a(), 0.01);
    }

    @Test
    void recusaVersoesComCenasDiferentes() {
        // a partir da metade, a dublada tem 12 s a mais (uma cena que a outra não tem)
        List<DubSync.Point> p = new ArrayList<>();
        for (int i = 0; i < 7; i++) { double t = 60 + i * 180; p.add(new DubSync.Point(t, t < 600 ? 0.5 : 12.5, 2)); }
        assertNull(DubSync.fit(p));
    }

    @Test
    void recusaPoucosTrechos() {
        List<DubSync.Point> p = List.of(new DubSync.Point(60, 1, 2), new DubSync.Point(300, 40, 1.1), new DubSync.Point(600, -30, 1.0));
        assertNull(DubSync.fit(p));
    }

    @Test
    void onsetsEmPartesIgualAoTodo() {
        float[] x = withVoices(effects(20, 5), 6);
        float[] whole = DubSync.onsets(x);
        DubSync.Onsets o = new DubSync.Onsets();
        for (int i = 0; i < x.length; i += 1000) {
            int n = Math.min(1000, x.length - i);
            float[] part = new float[n];
            System.arraycopy(x, i, part, 0, n);
            o.push(part, n);
        }
        float[] parts = o.finish();
        assertEquals(whole.length, parts.length);
        for (int i = 0; i < whole.length; i++) assertEquals(whole[i], parts[i], 1e-4);
    }

    /** Como o Scooby-Doo: a dublada ganha 0,34 s aos 3 min e mais 0,48 s aos 6 min (cenas um pouco mais longas). */
    @Test
    void partesComAtrasosDiferentes() {
        List<DubSync.Point> p = new ArrayList<>();
        double[][] pts = {{30, 0.451, 1.9}, {60, 0.450, 2.0}, {120, 2.79, 1.17}, {300, 0.791, 1.5}, {350, 0.790, 2.8}, {400, 1.27, 1.44},
            {500, 1.261, 1.56}, {700, 1.251, 2.46}, {900, 1.211, 5.1}, {1100, 1.211, 6.4}, {620, 5.19, 1.08}};
        for (double[] x : pts) p.add(new DubSync.Point(x[0], x[1], x[2]));
        double r = DubSync.speed(p);
        assertEquals(1.0, r, 1e-9);
        List<List<DubSync.Point>> g = DubSync.groups(p, r);
        assertEquals(3, g.size());
        assertEquals(0.45, DubSync.mean(g.get(0), r), 0.01);
        assertEquals(0.79, DubSync.mean(g.get(1), r), 0.01);
        assertEquals(1.24, DubSync.mean(g.get(2), r), 0.04);
    }

    @Test
    void trechoIsoladoQueDiscordaSai() {
        List<DubSync.Point> p = new ArrayList<>();
        for (int i = 0; i < 7; i++) p.add(new DubSync.Point(60 + i * 180, 0.5, 2.5));
        p.add(new DubSync.Point(450, 7.0, 1.6));   // encontro falso entre dois que concordam
        List<List<DubSync.Point>> g = DubSync.groups(p, 1);
        assertEquals(1, g.size());
        assertEquals(7, g.getFirst().size());
    }

    @Test
    void achaOPontoDaMudanca() {
        // o vídeo tem 200 s; a dublada tem 0,8 s a mais a partir de um ponto (0,5 s de atraso antes, 1,3 s depois)
        double worst = 0, sum = 0;
        for (int seed = 0; seed < 6; seed++) {
            double cutAt = 90 + seed * 3.7;
            float[] main = effects(200, 11 + seed);
            float[] dub = new float[(int) (201 * R)];
            int cut = (int) (cutAt * R), extra = (int) (0.8 * R);
            for (int i = 0; i < main.length; i++) {
                int j = i < cut ? i + R / 2 : i + R / 2 + extra;
                if (j < dub.length) dub[j] = main[i];
            }
            float[] noise = effects(2, 100 + seed);
            for (int i = 0; i < extra; i++) dub[cut + R / 2 + i] = noise[i];
            float[] b = DubSync.onsets(withVoices(dub, 200 + seed));
            float[] a = DubSync.onsets(slice(withVoices(main, 300 + seed), 60, 80));
            double err = Math.abs(DubSync.cut(a, 60, b, 1, 0.5, 1.3) - cutAt);
            worst = Math.max(worst, err);
            sum += err;
        }
        // menos de 1 s de áudio fora do lugar na mudança, e em média bem menos
        assertTrue(worst < 1.0, "pior erro " + worst);
        assertTrue(sum / 6 < 0.5, "erro médio " + sum / 6);
    }

    @Test
    void planoPulaOQueSobraESilenciaOQueFalta() {
        // até 100 s atraso 0,5; depois 1,3 (sobra 0,8 s na dublada); depois de 300 s, 0,3 (falta 1 s)
        List<DubSync.Segment> plan = DubSync.plan(List.of(0.5, 1.3, 0.3), List.of(100.0, 300.0), 1);
        assertEquals(4, plan.size());
        assertTrue(plan.get(2).silence());
        assertEquals(1.0, plan.get(2).to() - plan.get(2).from(), 1e-9);
        // do 90 s em diante: 90,5–100,5 da dublada; 101,3–300,8 (ponto 299,5 + 1,3); 1 s de silêncio; 300,8 em diante
        List<DubSync.Piece> ps = DubSync.pieces(plan, 1, 90);
        assertEquals(4, ps.size());
        assertEquals(90.5, ps.get(0).bFrom(), 1e-9);
        assertEquals(100.5, ps.get(0).bTo(), 1e-9);
        assertEquals(101.3, ps.get(1).bFrom(), 1e-9);
        assertTrue(ps.get(2).silence());
        assertEquals(1.0, ps.get(2).dur(), 1e-9);
        assertEquals(ps.get(1).bTo(), ps.get(3).bFrom(), 1e-9);   // a dublada continua de onde parou, sem repetir fala
        assertTrue(Double.isNaN(ps.get(3).bTo()));
        String f = DubSync.filter(ps, "[1:a:0]", ps.get(0).bFrom(), 1);
        assertTrue(f.contains("asplit=3"), f);
        assertTrue(f.contains("atrim=start=0.000:end=10.000"), f);
        assertTrue(f.contains("anullsrc"), f);
        assertTrue(f.endsWith("concat=n=4:v=0:a=1[dub]"), f);
    }

    @Test
    void dubladaQueComecaDepois() {
        // a dublada começa 2 s depois do vídeo (c = -2): do início, 2 s de silêncio e então a dublada do zero
        List<DubSync.Piece> ps = DubSync.pieces(DubSync.plan(List.of(-2.0), List.of(), 1), 1, 0);
        assertEquals(2, ps.size());
        assertTrue(ps.get(0).silence());
        assertEquals(2.0, ps.get(0).dur(), 1e-9);
        assertEquals(0.0, ps.get(1).bFrom(), 1e-9);
    }
}
