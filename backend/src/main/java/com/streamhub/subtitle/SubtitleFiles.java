package com.streamhub.subtitle;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Arquivo de legenda baixado: descompacta (zip/gzip), acerta a codificação e identifica o formato. */
public final class SubtitleFiles {
    private SubtitleFiles() {}

    static final int MAX_BYTES = 8 << 20;

    public enum Format { VTT, SRT, ASS }

    /** Conteúdo da legenda: tira de zip/gzip; num zip, fica com a primeira .srt/.ass/.ssa/.vtt. */
    public static byte[] unpack(byte[] raw) throws IOException {
        if (raw.length >= 2 && (raw[0] & 0xff) == 0x1f && (raw[1] & 0xff) == 0x8b) {
            try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(raw))) { return readLimited(in); }
        }
        if (raw.length >= 4 && raw[0] == 'P' && raw[1] == 'K' && raw[2] == 3 && raw[3] == 4) {
            try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(raw))) {
                ZipEntry e;
                while ((e = zip.getNextEntry()) != null) {
                    String n = e.getName().toLowerCase();
                    if (!e.isDirectory() && n.matches(".*\\.(srt|ass|ssa|vtt)$")) return readLimited(zip);
                }
            }
            throw new IOException("o arquivo compactado não tem legenda");
        }
        return raw;
    }

    private static byte[] readLimited(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (out.size() > MAX_BYTES) throw new IOException("legenda grande demais");
        }
        return out.toByteArray();
    }

    /**
     * Texto da legenda. Legendas brasileiras antigas costumam vir em Windows-1252 (ISO-8859-1): sem isso, "não"
     * aparece como "nÃ£o" ou "n�o".
     */
    public static String decode(byte[] b) { return fixMojibake(decodeRaw(b)); }

    private static String decodeRaw(byte[] b) {
        if (b.length >= 3 && (b[0] & 0xff) == 0xEF && (b[1] & 0xff) == 0xBB && (b[2] & 0xff) == 0xBF) {
            return new String(b, 3, b.length - 3, StandardCharsets.UTF_8);
        }
        if (b.length >= 2 && (b[0] & 0xff) == 0xFF && (b[1] & 0xff) == 0xFE) return new String(b, 2, b.length - 2, StandardCharsets.UTF_16LE);
        if (b.length >= 2 && (b[0] & 0xff) == 0xFE && (b[1] & 0xff) == 0xFF) return new String(b, 2, b.length - 2, StandardCharsets.UTF_16BE);
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString();
        } catch (CharacterCodingException e) {
            return new String(b, Charset.forName("windows-1252"));
        }
    }

    private static final java.util.regex.Pattern MOJIBAKE =
        java.util.regex.Pattern.compile("[ÃÂ][\u0080-\u00BF\u0152\u0153\u0160\u0161\u0178\u017D\u017E\u0192\u02C6\u02DC\u2013-\u2122]");

    private static int mojibake(String s) {
        int n = 0;
        var m = MOJIBAKE.matcher(s);
        while (m.find()) n++;
        return n;
    }

    /**
     * Desfaz texto convertido duas vezes ("tambÃ©m" no lugar de "também"): acontece quando o site trata como
     * Windows-1252 uma legenda que já era UTF-8. Corrige linha a linha e só quando o resultado é UTF-8 válido.
     */
    public static String fixMojibake(String text) {
        if (mojibake(text) == 0) return text;
        Charset cp1252 = Charset.forName("windows-1252");
        StringBuilder out = new StringBuilder(text.length());
        for (String line : text.split("\n", -1)) {
            if (!out.isEmpty()) out.append('\n');
            int before = mojibake(line);
            if (before == 0) { out.append(line); continue; }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            boolean ok = true;
            for (char c : line.toCharArray()) {
                if (c <= 0xFF) { bytes.write(c); continue; }
                byte[] b = String.valueOf(c).getBytes(cp1252);
                if (b.length != 1 || b[0] == '?') { ok = false; break; }
                bytes.write(b[0]);
            }
            String fixed = null;
            if (ok) {
                try {
                    fixed = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
                } catch (CharacterCodingException e) {
                    fixed = null;
                }
            }
            out.append(fixed != null && mojibake(fixed) < before ? fixed : line);
        }
        return out.toString();
    }

    public static Format format(String text) {
        String head = text.stripLeading();
        if (head.startsWith("WEBVTT")) return Format.VTT;
        if (head.contains("[Script Info]") || text.contains("\nDialogue:") || text.contains("[Events]")) return Format.ASS;
        return Format.SRT;
    }

    /** Limpa marcações do SRT que o player não entende ({\an8} de posicionamento, tags de fonte). */
    public static String cleanText(String t) {
        return t.replaceAll("\\{\\\\[^}]*}", "").replaceAll("(?i)</?font[^>]*>", "").strip();
    }
}
