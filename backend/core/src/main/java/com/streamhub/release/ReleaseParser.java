package com.streamhub.release;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

public final class ReleaseParser {
    private ReleaseParser() {}

    private static boolean has(String t, String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(t).find();
    }

    public static String resolution(String t) {
        if (has(t, "2160p|\\b4k\\b|\\buhd\\b")) return "4K";
        if (has(t, "1080[pi]")) return "1080p";
        if (has(t, "720p")) return "720p";
        if (has(t, "480p|\\bsd\\b|dvdrip")) return "480p";
        return "?";
    }

    public static String source(String t) {
        if (has(t, "remux")) return "REMUX";
        if (has(t, "blu-?ray|bdrip|brrip")) return "BluRay";
        if (has(t, "web-?dl")) return "WEB-DL";
        if (has(t, "webrip")) return "WEBRip";
        if (has(t, "hdtv")) return "HDTV";
        return null;
    }

    public static String codec(String t) {
        if (has(t, "av1")) return "AV1";
        if (has(t, "x265|hevc|h\\.?265")) return "HEVC";
        if (has(t, "x264|avc|h\\.?264")) return "H.264";
        return null;
    }

    public static List<String> audio(String t) {
        List<String> out = new ArrayList<>();
        // em releases multi-legendas ("[ENG][POR-BR][SPA-LA]..."), as siglas de idioma são das legendas, não do áudio
        boolean multiSub = multiSub(t);
        if (portugueseAudio(t, multiSub)) out.add("Português");
        if (!multiSub && has(t, "multi(?!.?sub)")) out.add("Multi");
        if (!multiSub && has(t, "\\beng(lish)?\\b")) out.add("Inglês");
        if (has(t, "\\bjap(anese)?\\b|\\bjpn\\b")) out.add("Japonês");
        return out;
    }

    /** Dizem com todas as letras que o áudio é português ("Dublado", "Áudio: Português", "🌎 Português" do FrostStream). */
    private static final String PT_AUDIO = "dublad[oa]|dublagem|\\bnacional\\b|[áa]udio:?\\s*(pt|portugu)|🌎\\s*portugu";
    /** Sites brasileiros: o "DUAL" deles é português + inglês. */
    private static final String BR_SITE = "\\bcomando\\b|\\bbludv\\b|mico.?le[aã]o|🇧🇷";
    /** Sinais de que o "Dual Audio" é de outro par de idiomas (hindi + inglês, inglês + japonês dos fansubs de anime...). */
    private static final String OTHER_DUAL = "hindi|tamil|telugu|turk|\\bita\\b|\\brus\\b|\\bukr\\b|\\bjap(anese)?\\b|\\bjpn\\b|\\bkor(ean)?\\b"
        + "|\\blat(ino|am)?\\b|castellano|espa[ñn]ol|spanish|\\bcr\\b|crunchyroll|funimation|hidive"
        + "|(eng(lish)?|ger(man)?|spa(nish)?|fre(nch)?).?dub|(^|\\s)\\[[^\\]]+\\]\\s+\\S";
    /** Bandeiras de idioma (o Torrentio lista as do lançamento): se há bandeiras e nenhuma é de português, o DUAL é outro. */
    private static final Pattern FLAG = Pattern.compile("[\\x{1F1E6}-\\x{1F1FF}]{2}");

    /**
     * Áudio em português. "Dubbed" sozinho não basta (costuma ser dublagem em inglês) e "Dual" vale como o padrão
     * brasileiro (português + inglês) só quando nada indica outro par de idiomas. Legendado sem dublagem não conta.
     */
    static boolean portugueseAudio(String t, boolean multiSub) {
        if (has(t, PT_AUDIO)) return true;
        boolean subOnly = has(t, "legendad|\\bleg\\b") && !has(t, "\\bdual\\b");
        if (!multiSub && !subOnly && has(t, "pt-?br(?!.?(sub|leg))|portuguese(?!.?sub)")) return true;
        if (!has(t, "\\bdual\\b")) return false;
        if (has(t, BR_SITE)) return true;
        // o Torrentio ("⚙️ Site") sempre marca 🇵🇹 quando o lançamento é em português
        boolean otherFlags = (FLAG.matcher(t).find() || t.contains("⚙️")) && !has(t, "🇵🇹");
        return !multiSub && !otherFlags && !has(t, OTHER_DUAL);
    }

    static final String SUB_PT_BR = "Legenda PT-BR";
    static final String SUB_MULTI = "Multi-legendas (pode incluir PT-BR)";

    /**
     * Release com várias legendas: "Multi-Subs" (ToonsHub), "[Multiple Subtitle]" (Erai-raws), "MSubs" (VARYG),
     * "MultiSub". Os de anime costumam trazer as legendas oficiais da Crunchyroll, quase sempre com PT-BR.
     */
    static boolean multiSub(String t) {
        return has(t, "multi.?subs?|multiple.?sub(title)?s?|\\bm-?subs?\\b");
    }

    public static List<String> subs(String t) {
        List<String> out = new ArrayList<>();
        boolean multi = multiSub(t);
        if (has(t, "legendado|\\bleg\\b|pt-?br.?(sub|leg)|(sub|leg)s?.?pt-?br|portuguese.?sub")
            || (multi && has(t, "por.?br|pt.?br|\\bpob\\b|portuguese|brazil"))) out.add(SUB_PT_BR);
        else if (multi) out.add(SUB_MULTI);
        else if (has(t, "\\bsubs?\\b")) out.add("Legendas (idioma não informado)");
        if (has(t, "vostfr")) out.add("Francês");
        return out;
    }

    /** Temporada inicial, final (pacotes S01-S04) e episódio, quando o nome os indica; nulos se não houver. */
    public record SeasonInfo(Integer season, Integer seasonEnd, Integer episode) {}

    private static final Pattern RANGE = Pattern.compile("\\bS(\\d{1,2})\\s?[-~–]\\s?S?(\\d{1,2})\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern SXXEYY = Pattern.compile("\\bS(\\d{1,2})(?:\\s?E(\\d{1,4}))?\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern WORDS = Pattern.compile(
        "(?:\\bseason[ ._-]?(\\d{1,2})\\b|\\b(\\d{1,2})(?:st|nd|rd|th)[ ._-]season\\b|\\btemporada[ ._-]?(\\d{1,2})\\b|\\b(\\d{1,2})[ªa]?[ ._-]temporada\\b)",
        Pattern.CASE_INSENSITIVE);

    public static SeasonInfo season(String t) {
        var r = RANGE.matcher(t);
        if (r.find()) return new SeasonInfo(Integer.valueOf(r.group(1)), Integer.valueOf(r.group(2)), null);
        var m = SXXEYY.matcher(t);
        if (m.find()) {
            Integer ep = m.group(2) == null ? null : Integer.valueOf(m.group(2));
            return new SeasonInfo(Integer.valueOf(m.group(1)), null, ep);
        }
        var w = WORDS.matcher(t);
        if (w.find()) {
            for (int i = 1; i <= 4; i++) if (w.group(i) != null) return new SeasonInfo(Integer.valueOf(w.group(i)), null, null);
        }
        return new SeasonInfo(null, null, null);
    }
}
