package com.streamhub.subtitle;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Sincroniza uma legenda baixada com outra que já está certa no vídeo (a faixa em inglês dos releases de anime):
 * procura o atraso e a correção de velocidade (vídeos de 25 fps x 23,976 fps) que fazem as falas das duas
 * coincidirem por mais tempo. Mesma ideia do ffsubsync com legenda de referência, sem depender de Python.
 */
public final class SubtitleSync {
    private SubtitleSync() {}

    /**
     * {@code confident}: as falas coincidem bem depois do ajuste (vale aplicar). {@code coverage}: fração do tempo de
     * fala da referência coberta pela legenda ajustada.
     */
    public record Result(long shiftMs, double scale, double coverage, boolean confident, String reason) {
        public boolean changed() { return confident && (Math.abs(shiftMs) > 120 || scale != 1.0); }

        static Result none(String reason) { return new Result(0, 1, 0, false, reason); }
    }

    /** Correções de velocidade comuns: conversões entre 23,976, 24 e 25 quadros por segundo. */
    static final double[] SCALES = { 1.0, 25 / 23.976, 23.976 / 25, 24 / 23.976, 23.976 / 24, 25 / 24.0, 24 / 25.0 };
    static final long MAX_SHIFT_MS = 180_000;

    /** Trechos com fala (início/fim), unidos quando se sobrepõem; ignora falas muito curtas, longas ou vazias. */
    static long[][] speech(List<Cue> cues) {
        List<Cue> ok = new ArrayList<>();
        for (Cue c : cues) {
            long d = c.duration();
            if (d < 300 || d > 15_000) continue;
            if (c.text().replaceAll("<[^>]+>|\\{[^}]*}", "").isBlank()) continue;
            ok.add(c);
        }
        ok.sort(Comparator.comparingLong(Cue::start));
        List<long[]> merged = new ArrayList<>();
        for (Cue c : ok) {
            long[] last = merged.isEmpty() ? null : merged.get(merged.size() - 1);
            if (last != null && c.start() <= last[1]) last[1] = Math.max(last[1], c.end());
            else merged.add(new long[] { c.start(), c.end() });
        }
        long[] s = new long[merged.size()], e = new long[merged.size()];
        for (int i = 0; i < merged.size(); i++) { s[i] = merged.get(i)[0]; e[i] = merged.get(i)[1]; }
        return new long[][] { s, e };
    }

    /** Tempo em que as duas legendas têm fala ao mesmo tempo, com a candidata ajustada por {@code scale} e {@code shift}. */
    static long overlap(long[][] ref, long[][] cand, double scale, long shift) {
        long[] rs = ref[0], re = ref[1], cs = cand[0], ce = cand[1];
        long total = 0;
        int i = 0, j = 0;
        while (i < rs.length && j < cs.length) {
            long a0 = rs[i], a1 = re[i];
            long b0 = Math.round(cs[j] * scale) + shift, b1 = Math.round(ce[j] * scale) + shift;
            long lo = Math.max(a0, b0), hi = Math.min(a1, b1);
            if (hi > lo) total += hi - lo;
            if (a1 < b1) i++; else j++;
        }
        return total;
    }

    /**
     * Ajuste que leva {@code candidate} ao tempo de {@code reference}. A referência pode cobrir só o começo do vídeo
     * (enquanto ele ainda baixa): só a parte que ela cobre conta.
     */
    public static Result align(List<Cue> candidate, List<Cue> reference) {
        long[][] ref = speech(reference), cand = speech(candidate);
        if (ref[0].length < 20) return Result.none("a legenda de referência do vídeo tem poucas falas");
        if (cand[0].length < 20) return Result.none("a legenda baixada tem poucas falas");
        long refTotal = 0;
        for (int i = 0; i < ref[0].length; i++) refTotal += ref[1][i] - ref[0][i];

        long best = -1, bestShift = 0;
        double bestScale = 1;
        List<Long> baseline = new ArrayList<>();
        for (double scale : SCALES) {
            for (long shift = -MAX_SHIFT_MS; shift <= MAX_SHIFT_MS; shift += 200) {
                long o = overlap(ref, cand, scale, shift);
                if (scale == 1.0) baseline.add(o);
                // em empate, fica a velocidade original e o menor deslocamento
                if (o > best || (o == best && scale == 1.0 && bestScale == 1.0 && Math.abs(shift) < Math.abs(bestShift))) {
                    best = o; bestShift = shift; bestScale = scale;
                }
            }
        }
        // refinamento fino em volta do melhor ponto
        long coarse = bestShift;
        for (long shift = coarse - 400; shift <= coarse + 400; shift += 10) {
            long o = overlap(ref, cand, bestScale, shift);
            if (o > best || (o == best && Math.abs(shift) < Math.abs(bestShift))) { best = o; bestShift = shift; }
        }

        long[] base = baseline.stream().mapToLong(Long::longValue).toArray();
        Arrays.sort(base);
        long median = base[base.length / 2];
        double coverage = (double) best / refTotal;
        // um encaixe real se destaca do acaso (o valor típico de um deslocamento qualquer)
        boolean confident = coverage >= 0.4 && best >= Math.max(1, median) * 1.35;
        String reason = confident ? null
            : "as falas das duas legendas não coincidem o bastante (pode ser de outra versão do episódio)";
        return new Result(bestShift, bestScale, coverage, confident, reason);
    }

    public static List<Cue> apply(List<Cue> cues, long shiftMs, double scale) {
        List<Cue> out = new ArrayList<>(cues.size());
        for (Cue c : cues) {
            long s = Math.round(c.start() * scale) + shiftMs, e = Math.round(c.end() * scale) + shiftMs;
            if (e <= 0) continue;   // falas que caem antes do início do vídeo
            out.add(new Cue(Math.max(0, s), e, c.text()));
        }
        return out;
    }
}
