package com.streamhub.subtitle;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Leitura e escrita de WebVTT (o formato que o player usa para legendas de texto). */
public final class Vtt {
    private Vtt() {}

    private static final Pattern TIMING = Pattern.compile(
        "^\\s*((?:\\d+:)?\\d{1,2}:\\d{2}[.,]\\d{1,3})\\s*-->\\s*((?:\\d+:)?\\d{1,2}:\\d{2}[.,]\\d{1,3})(.*)$");

    static long millis(String t) {
        String[] parts = t.replace(',', '.').split(":");
        double secs = Double.parseDouble(parts[parts.length - 1]);
        long total = Math.round(secs * 1000);
        if (parts.length >= 2) total += Long.parseLong(parts[parts.length - 2]) * 60_000;
        if (parts.length >= 3) total += Long.parseLong(parts[parts.length - 3]) * 3_600_000;
        return total;
    }

    static String stamp(long ms) {
        ms = Math.max(0, ms);
        return String.format("%02d:%02d:%02d.%03d", ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000);
    }

    /** Falas de um WebVTT (também aceita SRT: vírgula nos milissegundos e números de sequência). */
    public static List<Cue> parse(String text) {
        List<Cue> out = new ArrayList<>();
        String[] lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        for (int i = 0; i < lines.length; i++) {
            Matcher m = TIMING.matcher(lines[i]);
            if (!m.matches()) continue;
            long start = millis(m.group(1)), end = millis(m.group(2));
            StringBuilder body = new StringBuilder();
            while (i + 1 < lines.length && !lines[i + 1].isBlank()) {
                if (TIMING.matcher(lines[i + 1]).matches()) break;
                if (!body.isEmpty()) body.append('\n');
                body.append(lines[++i]);
            }
            if (end > start && !body.isEmpty()) out.add(new Cue(start, end, body.toString()));
        }
        return out;
    }

    public static String write(List<Cue> cues) {
        StringBuilder sb = new StringBuilder("WEBVTT\n\n");
        for (Cue c : cues) {
            if (c.end() <= 0) continue;
            sb.append(stamp(c.start())).append(" --> ").append(stamp(c.end())).append('\n')
                .append(c.text().replace("-->", "->")).append("\n\n");
        }
        return sb.toString();
    }
}
