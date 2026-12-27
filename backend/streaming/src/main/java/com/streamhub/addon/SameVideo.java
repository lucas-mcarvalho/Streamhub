package com.streamhub.addon;

import java.util.List;
import java.util.Locale;

/**
 * A fonte é mesmo o filme (ou episódio) escolhido? Alguns addons devolvem outro vídeo com o nome do título pedido (o
 * "Corra!" de 2017 que era outro filme, de outro estúdio, com quase a mesma duração). Trechos de 20 s do áudio da fonte
 * são procurados numa fonte de nome conferido, com a mesma técnica do {@link DubSync}: o mesmo filme tem picos nítidos
 * (4 a 7 entre arquivos do mesmo idioma; perto de 3 nas cenas de música e ação entre dublado e original), e outro
 * filme fica no nível do ruído (até ~1,25).
 */
final class SameVideo {
    private SameVideo() { }

    /** Trecho da fonte e quanto procurar em volta dele na referência (s). */
    static final double WINDOW_S = 20, SEARCH_S = 45;
    /** Onde ficam os trechos, em fração da duração (os primeiros já espalhados: o resultado costuma sair no primeiro). */
    static final double[] SPOTS = {0.22, 0.52, 0.8, 0.37, 0.66};
    /** Um trecho com esta nitidez já confirma; dois acima de {@code AGREE} com o mesmo atraso também. */
    static final double SURE = 2.0, AGREE = 1.4;
    /** Todos os trechos abaixo disto: o áudio não bate (outro vídeo). */
    static final double NOISE = 1.35;

    enum State { CHECKING, SAME, DIFFERENT, UNSURE }

    /** Trecho da fonte em {@code t} (s) achado na referência com este atraso, e a nitidez do pico. */
    record Hit(double t, double offset, double sharpness) {}

    /** Velocidade entre as versões pelas durações: 1, ou a das cópias PAL (25 / 23,976 quadros) quando bate. */
    static double speed(double main, double ref) {
        if (main <= 0 || ref <= 0) return 1;
        double r = ref / main;
        for (double c : new double[] {1, 25 / 23.976, 23.976 / 25}) if (Math.abs(r / c - 1) < 0.006) return c;
        return 1;
    }

    /** O veredito com os trechos medidos até agora ({@code planned}: quantos serão medidos ao todo). */
    static State decide(List<Hit> hits, int planned) {
        for (Hit h : hits) if (h.sharpness() >= SURE) return State.SAME;
        for (int i = 0; i < hits.size(); i++) {
            for (int j = i + 1; j < hits.size(); j++) {
                Hit a = hits.get(i), b = hits.get(j);
                if (a.sharpness() >= AGREE && b.sharpness() >= AGREE && Math.abs(a.offset() - b.offset()) <= 0.5) return State.SAME;
            }
        }
        if (hits.size() < planned) return State.CHECKING;
        if (hits.size() >= 4 && hits.stream().allMatch(h -> h.sharpness() < NOISE)) return State.DIFFERENT;
        return State.UNSURE;
    }

    /** Curva de ataques esticada para a velocidade {@code r} (a da referência em relação à fonte). */
    static float[] stretch(float[] a, double r) {
        if (r == 1 || a.length < 2) return a;
        int n = (int) (a.length * r);
        float[] out = new float[n];
        for (int i = 0; i < n; i++) {
            double x = i / r;
            int k = (int) x;
            double f = x - k;
            out[i] = k + 1 < a.length ? (float) (a[k] * (1 - f) + a[k + 1] * f) : a[a.length - 1];
        }
        return out;
    }

    /**
     * A duração do vídeo contra a do título ({@code expectedMin}, a do catálogo): filme com mais de 10 min e 15% de
     * diferença, ou episódio com menos da metade ou mais que o dobro (arquivo com dois episódios passa), não é o vídeo certo. Nulo quando bate.
     */
    static String durationMismatch(double seconds, Integer expectedMin, boolean movie) {
        if (expectedMin == null || expectedMin <= 0 || seconds <= 0) return null;
        double exp = expectedMin * 60.0, diff = Math.abs(seconds - exp);
        boolean wrong = movie ? diff > 600 && diff > exp * 0.15 : seconds < exp * 0.5 || seconds > exp * 2.3;
        return wrong ? String.format(Locale.ROOT, "O vídeo tem %s, e %s tem %s.", minutes(seconds), movie ? "o filme" : "o episódio", minutes(exp)) : null;
    }

    static String minutes(double s) {
        long m = Math.round(s / 60);
        return m >= 60 ? m / 60 + " h " + String.format(Locale.ROOT, "%02d", m % 60) + " min" : m + " min";
    }
}
