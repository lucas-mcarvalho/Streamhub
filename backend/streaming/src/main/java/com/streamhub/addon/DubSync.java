package com.streamhub.addon;

import java.util.ArrayList;
import java.util.List;

/**
 * Alinhamento de dois áudios do mesmo episódio (o da fonte com a melhor imagem e o dublado de outra fonte).
 *
 * <p>A dublagem troca as vozes, mas a trilha de música e efeitos por baixo é a mesma. Por isso a comparação usa os
 * "ataques" do som (o quanto cada faixa de frequência sobe de um instante para o outro: batidas, passos, portas,
 * notas), e não as vozes. Trechos da fonte principal são procurados no áudio dublado; os atrasos encontrados formam
 * uma reta {@code tempo_dublado = a + r · tempo_principal}: {@code a} é o atraso, {@code r} a diferença de velocidade
 * (versões em 25 quadros por segundo correm 4% mais rápido que as de 23,976).
 */
final class DubSync {
    private DubSync() { }

    /** Taxa do áudio analisado e quadros de análise por segundo (um a cada 10 ms). */
    static final int RATE = 8000, FPS = 100;
    private static final int HOP = RATE / FPS, WIN = 512;
    /** Pico mínimo (em relação ao segundo melhor ponto, a mais de 2 s dele) para um trecho contar. */
    static final double SHARP = 1.3;
    /** Diferença máxima entre o atraso de um trecho e a reta (s): 60 ms ainda passa por sincronizado. */
    static final double TOLERANCE = 0.06;
    /** Nitidez mínima de um trecho que, sozinho, indica uma parte com outro atraso. */
    static final double LONE = 1.8;

    /** Um trecho da fonte principal ({@code t}, em segundos) encontrado no dublado com este atraso. */
    record Point(double t, double offset, double sharpness) {}

    /** Resultado: {@code tempo_dublado = a + r · tempo_principal}; {@code used} trechos confirmaram. */
    record Fit(double a, double r, int used, int confident) {}

    /**
     * Pedaço do vídeo, de {@code from} a {@code to} (s), em que {@code tempo_dublado = c + r · tempo_do_vídeo}. {@code c}
     * NaN: silêncio (cena que a versão dublada não tem). Quando uma versão tem alguns segundos a mais ou a menos (outra
     * abertura, uma cena estendida), cada parte do episódio tem o seu atraso.
     */
    record Segment(double from, double to, double c) {
        boolean silence() { return Double.isNaN(c); }
    }

    /** O que tocar do áudio dublado: de {@code bFrom} a {@code bTo} (NaN: até o fim) ou {@code dur} segundos de silêncio. */
    record Piece(boolean silence, double bFrom, double bTo, double dur) {}

    /** Curva de ataques do som, normalizada (média zero local, desvio 1), com {@link #FPS} valores por segundo. */
    static float[] onsets(float[] pcm) {
        Onsets o = new Onsets();
        o.push(pcm, pcm.length);
        return o.finish();
    }

    /**
     * Calcula a curva de ataques enquanto o áudio chega, sem guardar o áudio inteiro (um filme de 2 h a 8 kHz teria
     * centenas de MB; a curva, 100 valores por segundo, fica em poucos MB).
     */
    static final class Onsets {
        private static final int BANDS = 24;
        private final double[] hann = new double[WIN];
        private final int[] edge = new int[BANDS + 1];
        private final float[] ring = new float[WIN];
        private final double[] re = new double[WIN], im = new double[WIN];
        private double[] prev, cur = new double[BANDS];
        private long samples;
        private float[] flux = new float[1 << 12];
        private int n;

        Onsets() {
            for (int i = 0; i < WIN; i++) hann[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / (WIN - 1));
            // 24 faixas em escala logarítmica, de 60 Hz a 3,8 kHz
            for (int b = 0; b <= BANDS; b++) edge[b] = (int) Math.round(60 * Math.pow(3800.0 / 60, (double) b / BANDS) * WIN / RATE);
        }

        void push(float[] buf, int len) {
            for (int i = 0; i < len; i++) {
                ring[(int) (samples % WIN)] = buf[i];
                samples++;
                if (samples >= WIN && (samples - WIN) % HOP == 0) frame();
            }
        }

        private void frame() {
            int first = (int) (samples % WIN);   // a amostra mais antiga da janela
            for (int i = 0; i < WIN; i++) { re[i] = ring[(first + i) % WIN] * hann[i]; im[i] = 0; }
            fft(re, im);
            for (int b = 0; b < BANDS; b++) {
                double e = 0;
                for (int i = edge[b]; i < Math.max(edge[b + 1], edge[b] + 1); i++) e += Math.hypot(re[i], im[i]);
                cur[b] = Math.log1p(e * 10);
            }
            double f = 0;
            if (prev != null) for (int b = 0; b < BANDS; b++) f += Math.max(0, cur[b] - prev[b]);
            if (n == flux.length) flux = java.util.Arrays.copyOf(flux, n * 2);
            flux[n++] = (float) f;
            double[] t = prev == null ? new double[BANDS] : prev;
            prev = cur;
            cur = t;
        }

        /** Tira a média móvel de meio segundo (o volume geral muda entre as versões) e normaliza. */
        float[] finish() {
            if (n < 3) return new float[0];
            float[] out = new float[n];
            double[] acc = new double[n + 1];
            for (int i = 0; i < n; i++) acc[i + 1] = acc[i] + flux[i];
            double sum = 0;
            int half = 25;
            for (int i = 0; i < n; i++) {
                int lo = Math.max(0, i - half), hi = Math.min(n, i + half);
                out[i] = (float) (flux[i] - (acc[hi] - acc[lo]) / (hi - lo));
                sum += out[i] * (double) out[i];
            }
            double sd = Math.sqrt(sum / n) + 1e-9;
            for (int i = 0; i < n; i++) out[i] /= (float) sd;
            return out;
        }
    }

    /** FFT complexa no lugar (tamanho potência de 2). */
    static void fft(double[] re, double[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                double t = re[i]; re[i] = re[j]; re[j] = t;
                t = im[i]; im[i] = im[j]; im[j] = t;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2 * Math.PI / len;
            double wr = Math.cos(ang), wi = Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                double cr = 1, ci = 0;
                for (int k = 0; k < len / 2; k++) {
                    int a = i + k, b = a + len / 2;
                    double xr = re[b] * cr - im[b] * ci, xi = re[b] * ci + im[b] * cr;
                    re[b] = re[a] - xr; im[b] = im[a] - xi;
                    re[a] += xr; im[a] += xi;
                    double t = cr * wr - ci * wi;
                    ci = cr * wi + ci * wr;
                    cr = t;
                }
            }
        }
    }

    /**
     * Procura o trecho {@code a} (curva de ataques) dentro de {@code b}, só entre as posições {@code from}..{@code to}
     * de {@code b}. Devolve {posição com fração de quadro, nitidez}; nitidez 0 quando não há onde procurar.
     */
    static double[] locate(float[] a, float[] b, int from, int to) {
        from = Math.max(0, from);
        to = Math.min(b.length - a.length, to);
        if (a.length == 0 || to <= from) return new double[] {0, 0};
        double[] c = new double[to - from + 1];
        int best = 0;
        for (int k = from; k <= to; k++) {
            double s = 0;
            for (int i = 0; i < a.length; i++) s += a[i] * b[k + i];
            c[k - from] = s;
            if (s > c[best]) best = k - from;
        }
        double second = 0;
        for (int k = 0; k < c.length; k++) if (Math.abs(k - best) > 2 * FPS) second = Math.max(second, c[k]);
        double peak = c[best];
        double sharp = second <= 0 ? (peak > 0 ? 10 : 0) : peak / second;
        // pico por parábola nos vizinhos: precisão abaixo de 10 ms
        double frac = 0;
        if (best > 0 && best < c.length - 1) {
            double l = c[best - 1], r = c[best + 1], den = l - 2 * peak + r;
            if (den < 0) frac = Math.max(-0.5, Math.min(0.5, 0.5 * (l - r) / den));
        }
        return new double[] {from + best + frac, sharp};
    }

    /**
     * A reta que passa pelo maior número de trechos nítidos. {@code null} quando não dá para confiar: poucos trechos,
     * velocidade fora do razoável ou dois grupos de trechos com atrasos diferentes (cenas a mais ou a menos numa versão).
     */
    static Fit fit(List<Point> points) {
        List<Point> ok = confident(points);
        if (ok.size() < 2) return null;
        List<Point> bestIn = bestLine(ok);
        if (bestIn.isEmpty()) return null;
        // com só 2 trechos nítidos não há como conferir uma diferença de velocidade: eles precisam ter o mesmo atraso
        boolean twoAgree = bestIn.size() == 2 && ok.size() == 2
            && Math.abs(bestIn.get(0).offset() - bestIn.get(1).offset()) <= TOLERANCE;
        if (bestIn.size() < 3 && !twoAgree) return null;
        // trechos que ficaram de fora e concordam entre si: a outra versão tem cenas a mais ou a menos
        List<Point> out = new ArrayList<>(ok);
        out.removeAll(bestIn);
        for (int i = 0; i < out.size(); i++)
            for (int j = i + 1; j < out.size(); j++)
                if (Math.abs(out.get(i).offset() - out.get(j).offset()) <= TOLERANCE) return null;
        if (bestIn.size() * 3 < ok.size() * 2) return null;
        // mínimos quadrados só com os trechos que concordam
        double[] ls = leastSquares(bestIn);
        if (Math.abs(ls[1]) > 0.05) return null;
        return new Fit(ls[0], 1 + ls[1], bestIn.size(), ok.size());
    }

    /**
     * A velocidade do dublado em relação ao vídeo, pelo maior grupo de trechos que formam uma reta (os outros podem ter
     * outro atraso, por cenas a mais ou a menos, mas a velocidade é a mesma no episódio todo). NaN quando não há grupo.
     */
    static double speed(List<Point> points) {
        List<Point> ok = confident(points);
        List<Point> in = bestLine(ok);
        if (in.size() < 2) return Double.NaN;
        if (in.size() == 2 && Math.abs(in.get(0).offset() - in.get(1).offset()) > TOLERANCE) return Double.NaN;
        double[] ls = leastSquares(in);
        return Math.abs(ls[1]) > 0.05 ? Double.NaN : 1 + ls[1];
    }

    /** O atraso de um trecho sem a parte da velocidade: {@code tempo_dublado = c + r · tempo_do_vídeo}. */
    static double base(Point p, double r) {
        return p.t() + p.offset() - r * p.t();
    }

    /**
     * Agrupa os trechos nítidos, em ordem, pelo atraso: cada grupo é uma parte do episódio com o mesmo atraso. Um trecho
     * sozinho que discorda dos vizinhos (que concordam entre si) é um falso encontro e sai, assim como um trecho sozinho
     * pouco nítido.
     */
    static List<List<Point>> groups(List<Point> points, double r) {
        List<Point> ok = confident(points);
        ok.sort(java.util.Comparator.comparingDouble(Point::t));
        List<List<Point>> g = new ArrayList<>();
        for (Point p : ok) {
            if (!g.isEmpty() && Math.abs(base(p, r) - mean(g.getLast(), r)) <= TOLERANCE) g.getLast().add(p);
            else g.add(new ArrayList<>(List.of(p)));
        }
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int i = 0; i < g.size() && !changed; i++) {
                List<Point> x = g.get(i);
                if (x.size() != 1) continue;
                boolean between = i > 0 && i < g.size() - 1 && Math.abs(mean(g.get(i - 1), r) - mean(g.get(i + 1), r)) <= TOLERANCE;
                if (between || x.getFirst().sharpness() < LONE && g.size() > 1) {
                    g.remove(i);
                    changed = true;
                }
            }
            // grupos vizinhos que ficaram com o mesmo atraso viram um só
            for (int i = 0; i + 1 < g.size(); i++) {
                if (Math.abs(mean(g.get(i), r) - mean(g.get(i + 1), r)) <= TOLERANCE) {
                    g.get(i).addAll(g.remove(i + 1));
                    changed = true;
                    break;
                }
            }
        }
        return g;
    }

    static double mean(List<Point> g, double r) {
        double s = 0;
        for (Point p : g) s += base(p, r);
        return s / g.size();
    }

    /**
     * Onde a versão muda de atraso, entre uma parte com {@code c1} e a seguinte com {@code c2}: {@code a} é a curva de
     * ataques do vídeo a partir de {@code aStart} (s), cobrindo a mudança; {@code b}, a do dublado inteiro. O ponto é o
     * que faz o começo combinar com {@code c1} e o resto com {@code c2}. Devolve o tempo do vídeo.
     */
    static double cut(float[] a, double aStart, float[] b, double r, double c1, double c2) {
        int n = a.length;
        double[] p1 = new double[n + 1], p2 = new double[n + 1];
        for (int i = 0; i < n; i++) {
            double ta = aStart + (double) i / FPS;
            int j1 = (int) Math.round((c1 + r * ta) * FPS), j2 = (int) Math.round((c2 + r * ta) * FPS);
            p1[i + 1] = p1[i] + (j1 >= 0 && j1 < b.length ? a[i] * b[j1] : 0);
            p2[i + 1] = p2[i] + (j2 >= 0 && j2 < b.length ? a[i] * b[j2] : 0);
        }
        double[] score = new double[n + 1];
        int best = 0;
        for (int k = 0; k <= n; k++) {
            score[k] = p1[k] + (p2[n] - p2[k]);
            if (score[k] > score[best]) best = k;
        }
        // num trecho sem sons marcantes as duas hipóteses empatam: fica o meio da faixa empatada
        int lo = best, hi = best;
        while (lo > 0 && score[lo - 1] >= score[best] - 1) lo--;
        while (hi < n && score[hi + 1] >= score[best] - 1) hi++;
        return aStart + (lo + hi) / 2.0 / FPS;
    }

    /**
     * As partes do episódio a partir dos atrasos ({@code c}) e dos pontos em que mudam ({@code cuts}, um a menos).
     * Quando o atraso sobe, o dublado tem algo a mais ali e esse pedaço é pulado; quando desce, falta algo no dublado e
     * entra silêncio no lugar, sem repetir fala.
     */
    static List<Segment> plan(List<Double> c, List<Double> cuts, double r) {
        List<Segment> out = new ArrayList<>();
        double from = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < c.size(); i++) {
            double to = i < cuts.size() ? cuts.get(i) : Double.POSITIVE_INFINITY;
            if (i < cuts.size() && c.get(i + 1) < c.get(i)) {
                // falta (c1 - c2) / r segundos no dublado: silêncio em volta do corte, e o dublado continua de onde parou
                double gap = (c.get(i) - c.get(i + 1)) / r;
                double s0 = Math.max(from, to - gap / 2);
                out.add(new Segment(from, s0, c.get(i)));
                out.add(new Segment(s0, s0 + gap, Double.NaN));
                from = s0 + gap;
                // o próximo pedaço começa depois do silêncio: o atraso dele já conta a falta
                continue;
            }
            out.add(new Segment(from, to, c.get(i)));
            from = to;
        }
        return out;
    }

    /** O que tocar do dublado a partir do ponto {@code start} do vídeo. */
    static List<Piece> pieces(List<Segment> plan, double r, double start) {
        List<Piece> out = new ArrayList<>();
        for (Segment s : plan) {
            if (s.to() <= start) continue;
            double from = Math.max(start, s.from());
            if (s.silence()) { add(out, new Piece(true, 0, 0, s.to() - from)); continue; }
            double bFrom = s.c() + r * from;
            double bTo = Double.isInfinite(s.to()) ? Double.NaN : s.c() + r * s.to();
            if (bFrom < 0) {
                // o dublado começa depois deste ponto: silêncio até ele
                if (!Double.isNaN(bTo) && bTo <= 0) { add(out, new Piece(true, 0, 0, (bTo - bFrom) / r)); continue; }
                add(out, new Piece(true, 0, 0, -bFrom / r));
                bFrom = 0;
            }
            add(out, new Piece(false, bFrom, bTo, 0));
        }
        return out;
    }

    private static void add(List<Piece> out, Piece p) {
        if (p.silence() && p.dur() < 0.005) return;
        if (!out.isEmpty()) {
            Piece last = out.getLast();
            if (p.silence() && last.silence()) { out.set(out.size() - 1, new Piece(true, 0, 0, last.dur() + p.dur())); return; }
            if (!p.silence() && !last.silence() && !Double.isNaN(last.bTo()) && Math.abs(last.bTo() - p.bFrom()) < 0.002) {
                out.set(out.size() - 1, new Piece(false, last.bFrom(), p.bTo(), 0));
                return;
            }
        }
        out.add(p);
    }

    /**
     * Filtro do ffmpeg que monta o áudio dublado a partir dos pedaços ({@code input}: a entrada já posicionada no início
     * do primeiro pedaço do dublado, em {@code origin}); a saída é {@code [dub]}.
     */
    static String filter(List<Piece> pieces, String input, double origin, double r) {
        String fmt = "aformat=sample_fmts=fltp:sample_rates=48000:channel_layouts=stereo";
        long audio = pieces.stream().filter(p -> !p.silence()).count();
        StringBuilder f = new StringBuilder();
        if (audio > 0) {
            f.append(input).append("aresample=48000:async=1:first_pts=0,").append(fmt);
            f.append(audio > 1 ? ",asplit=" + audio : "");
            for (int i = 0; i < audio; i++) f.append("[s").append(i).append(']');
            f.append(';');
        }
        int k = 0;
        String tempo = Math.abs(r - 1) > 1e-4 ? String.format(java.util.Locale.ROOT, ",atempo=%.6f", r) : "";
        for (int i = 0; i < pieces.size(); i++) {
            Piece p = pieces.get(i);
            if (p.silence()) {
                f.append(String.format(java.util.Locale.ROOT, "anullsrc=r=48000:cl=stereo,atrim=duration=%.3f,%s[p%d];", p.dur(), fmt, i));
            } else {
                f.append("[s").append(k++).append(']')
                    .append(String.format(java.util.Locale.ROOT, "atrim=start=%.3f", p.bFrom() - origin))
                    .append(Double.isNaN(p.bTo()) ? "" : String.format(java.util.Locale.ROOT, ":end=%.3f", p.bTo() - origin))
                    .append(",asetpts=PTS-STARTPTS").append(tempo).append(String.format("[p%d];", i));
            }
        }
        for (int i = 0; i < pieces.size(); i++) f.append("[p").append(i).append(']');
        f.append("concat=n=").append(pieces.size()).append(":v=0:a=1[dub]");
        return f.toString();
    }

    private static List<Point> confident(List<Point> points) {
        List<Point> ok = new ArrayList<>();
        for (Point p : points) if (p.sharpness() >= SHARP) ok.add(p);
        return ok;
    }

    /** Os trechos da reta que passa pelo maior número deles (vazio sem trechos). */
    private static List<Point> bestLine(List<Point> ok) {
        double[] best = null;
        List<Point> bestIn = List.of();
        for (int i = 0; i < ok.size(); i++) {
            for (int j = i; j < ok.size(); j++) {
                Point p = ok.get(i), q = ok.get(j);
                double slope = i == j || Math.abs(q.t() - p.t()) < 1 ? 0 : (q.offset() - p.offset()) / (q.t() - p.t());
                if (Math.abs(slope) > 0.05) continue;
                double icpt = p.offset() - slope * p.t();
                List<Point> in = inliers(ok, icpt, slope);
                // empate: a reta mais "parada" (partes com atrasos em degraus parecem uma inclinação)
                if (in.size() > bestIn.size() || in.size() == bestIn.size() && best != null && Math.abs(slope) < Math.abs(best[1])) {
                    bestIn = in;
                    best = new double[] {icpt, slope};
                }
            }
        }
        return best == null ? List.of() : bestIn;
    }

    private static List<Point> inliers(List<Point> ok, double icpt, double slope) {
        List<Point> in = new ArrayList<>();
        for (Point p : ok) if (Math.abs(p.offset() - (icpt + slope * p.t())) <= TOLERANCE) in.add(p);
        return in;
    }

    private static double[] leastSquares(List<Point> in) {
        int n = in.size();
        double mt = 0, mo = 0;
        for (Point p : in) { mt += p.t(); mo += p.offset(); }
        mt /= n;
        mo /= n;
        double num = 0, den = 0;
        for (Point p : in) { num += (p.t() - mt) * (p.offset() - mo); den += (p.t() - mt) * (p.t() - mt); }
        double slope = den < 1 || n < 3 ? 0 : num / den;
        // sem variação de velocidade perceptível (menos de 0,05%): fica só o atraso
        if (Math.abs(slope) < 5e-4) slope = 0;
        return new double[] {mo - slope * mt, slope};
    }
}
