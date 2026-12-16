package com.streamhub.addon;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Resultado da verificação feita antes de tocar uma fonte. {@code verdict}: ESTAVEL, ATENCAO, INSTAVEL ou OFFLINE.
 * {@code tier}: ALTA, BOA, MEDIA ou BAIXA (qualidade da imagem pela resolução e pela taxa de bits).
 */
public record StreamCheck(String kind, String verdict, String headline, List<String> issues, List<String> notes,
                          Long ttfbMs, Double mbps, Double requiredMbps, Boolean seekable, Long sizeBytes, Integer stalls,
                          String resolution, String claimedResolution, Integer width, Integer height, String videoCodec,
                          String hdr, Double fps, Double bitrateMbps, Double duration, String tier, String tierNote,
                          List<String> audio, List<String> subtitles, Boolean browserPlayable, Integer seeders) {

    public record Verdict(String level, List<String> issues) {}

    static String headline(String verdict) {
        return switch (verdict) {
            case "ESTAVEL" -> "Fonte estável";
            case "ATENCAO" -> "Fonte com ressalvas";
            case "INSTAVEL" -> "Fonte instável";
            default -> "Fonte fora do ar";
        };
    }

    static String mbps(double v) { return String.format(Locale.ROOT, "%.1f", v).replace('.', ',') + " Mb/s"; }

    /**
     * Estabilidade de uma fonte HTTP a partir do teste de conexão. {@code requiredMbps}: taxa de bits do vídeo
     * (o que precisa chegar por segundo para não travar); {@code cv}: variação da velocidade durante o teste.
     */
    static Verdict verdict(Double mbps, Double requiredMbps, long ttfbMs, int stalls, double cv, Boolean seekable, Boolean seekOk) {
        int level = 0;
        List<String> issues = new ArrayList<>();
        if (mbps != null && requiredMbps != null && requiredMbps > 0) {
            double ratio = mbps / requiredMbps;
            if (ratio < 1.0) {
                level = 2;
                issues.add("A fonte entrega " + mbps(mbps) + " e o vídeo precisa de cerca de " + mbps(requiredMbps) + ": deve parar para carregar.");
            } else if (ratio < 1.5) {
                level = Math.max(level, 1);
                issues.add("Velocidade no limite: " + mbps(mbps) + " para um vídeo de " + mbps(requiredMbps) + ". Pode travar se a conexão oscilar.");
            }
        } else if (mbps != null && mbps < 4) {
            level = Math.max(level, 1);
            issues.add("Velocidade baixa (" + mbps(mbps) + ").");
        }
        if (stalls >= 2) {
            level = 2;
            issues.add("A conexão parou " + stalls + " vezes durante o teste.");
        } else if (stalls == 1) {
            level = Math.max(level, 1);
            issues.add("A conexão parou uma vez durante o teste.");
        }
        if (cv > 0.8) {
            level = Math.max(level, 1);
            issues.add("A velocidade oscilou muito durante o teste.");
        }
        if (ttfbMs > 5000) {
            level = Math.max(level, 1);
            issues.add(String.format(Locale.ROOT, "A fonte demora %.1f s para responder: o início e os saltos vão demorar.", ttfbMs / 1000.0).replace('.', ','));
        }
        if (Boolean.FALSE.equals(seekable)) {
            level = Math.max(level, 1);
            issues.add("A fonte não permite pular trechos: avançar o vídeo pode demorar ou recomeçar.");
        } else if (Boolean.TRUE.equals(seekable) && Boolean.FALSE.equals(seekOk)) {
            level = Math.max(level, 1);
            issues.add("Pular para o meio do vídeo falhou no teste.");
        }
        return new Verdict(level == 0 ? "ESTAVEL" : level == 1 ? "ATENCAO" : "INSTAVEL", issues);
    }

    /** Estabilidade de um torrent pelos seeders informados pelo addon. */
    static Verdict torrentVerdict(Integer seeders) {
        if (seeders == null) return new Verdict("ATENCAO", List.of("O addon não informou quantas pessoas compartilham este torrent."));
        if (seeders == 0) return new Verdict("INSTAVEL", List.of("Ninguém está compartilhando este torrent agora: provavelmente não vai carregar."));
        if (seeders < 5) return new Verdict("INSTAVEL", List.of("Só " + seeders + (seeders == 1 ? " pessoa compartilha" : " pessoas compartilham") + " este torrent: deve ficar lento e travar."));
        if (seeders < 20) return new Verdict("ATENCAO", List.of(seeders + " pessoas compartilham este torrent: costuma funcionar, mas pode demorar para começar."));
        return new Verdict("ESTAVEL", List.of());
    }

    /** Resoluções em que uma taxa de bits muito baixa denuncia um vídeo menor ampliado ou comprimido demais. */
    static final java.util.Set<String> HIGH_RES = java.util.Set.of("4K", "1440p", "1080p");

    /** HEVC, AV1 e VP9 guardam a mesma imagem em cerca de 2/3 dos bits do H.264. */
    static double efficiency(String codec) {
        String c = codec == null ? "" : codec.toLowerCase(Locale.ROOT);
        return c.contains("hevc") || c.contains("265") || c.contains("av1") || c.contains("vp9") ? 1.5 : 1.0;
    }

    /**
     * Taxa de bits média pelo tamanho do arquivo e a duração. Sem um dos dois, ou com um valor impossível para um único
     * vídeo (o addon informou o tamanho do pacote inteiro), não estima.
     */
    static Double estimatedMbps(Long sizeBytes, Integer runtimeMin) {
        if (sizeBytes == null || sizeBytes <= 0 || runtimeMin == null || runtimeMin <= 0) return null;
        double mbps = sizeBytes * 8.0 / (runtimeMin * 60.0) / 1e6;
        return mbps > 100 ? null : mbps;
    }

    /**
     * Confere se a qualidade anunciada faz sentido: o nome do arquivo diz a mesma resolução e o tamanho comporta essa
     * resolução. {@code fileResolution}: resolução lida só do nome do arquivo ("?" ou null quando não diz).
     */
    static Verdict claimCheck(String claimed, String fileResolution, Double estimatedMbps, String codec) {
        List<String> issues = new ArrayList<>();
        if (claimed != null && fileResolution != null && !"?".equals(fileResolution) && !claimed.equals(fileResolution)) {
            issues.add("O addon anuncia " + claimed + ", mas o nome do arquivo diz " + fileResolution + ".");
        }
        if (claimed != null && estimatedMbps != null) {
            double eff = estimatedMbps * efficiency(codec);
            double min = switch (claimed) {
                case "4K" -> 4;
                case "1440p" -> 2;
                case "1080p" -> 1.2;
                case "720p" -> 0.5;
                default -> 0;
            };
            if (eff < min) {
                issues.add("Arquivo pequeno demais para " + claimed + " (cerca de " + mbps(estimatedMbps)
                    + "): a qualidade real deve ser bem menor que a anunciada.");
            }
        }
        return new Verdict(issues.isEmpty() ? "ESTAVEL" : "ATENCAO", issues);
    }

    /** Qualidade da imagem: resolução e quanta informação por segundo o vídeo tem (HEVC/AV1 comprimem melhor). */
    static String[] tier(String resolution, Double bitrateMbps, String codec) {
        if (resolution == null) return new String[] {null, null};
        if (bitrateMbps == null || bitrateMbps <= 0) {
            return new String[] {switch (resolution) { case "4K", "1440p", "1080p" -> "BOA"; case "720p" -> "MEDIA"; default -> "BAIXA"; },
                "Avaliada só pela resolução (a taxa de bits não foi informada)."};
        }
        double eff = bitrateMbps * efficiency(codec);
        double[] t = switch (resolution) {
            case "4K" -> new double[] {8, 15, 30};
            case "1440p" -> new double[] {5, 9, 16};
            case "1080p" -> new double[] {3, 6, 10};
            case "720p" -> new double[] {1.5, 3, 5};
            default -> new double[] {0.8, 1.5, 2.5};
        };
        if (eff < t[0]) return new String[] {"BAIXA", "Muito comprimido para " + resolution + ": pode ter blocos e borrões em cenas escuras ou rápidas."};
        if (eff < t[1]) return new String[] {"MEDIA", "Compressão alta para " + resolution + ": boa em telas pequenas, com perda de detalhes na TV."};
        if (eff < t[2]) return new String[] {"BOA", "Boa taxa de bits para " + resolution + "."};
        return new String[] {"ALTA", "Taxa de bits alta para " + resolution + ": imagem perto da original."};
    }
}
