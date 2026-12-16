package com.streamhub.addon;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.streamhub.config.J;
import com.streamhub.release.ReleaseParser;

/**
 * Converte os objetos "stream" dos addons numa forma única. O protocolo não tem campos para qualidade, tamanho ou
 * seeders: os addons escrevem isso no nome/descrição (ex.: "👤 42 💾 2.1 GB"), e daqui sai o que der para ler.
 */
public final class StreamParser {
    private StreamParser() {}

    /** Fonte como a interface vê; {@code url} e os cabeçalhos ficam só no servidor (podem ter chaves). */
    public record AddonStream(String key, long addonId, String addonName, String name, String description, String kind,
                              String infoHash, Integer fileIdx, String magnet, String filename, String resolution,
                              String source, String codec, String hdr, Long sizeBytes, Integer seeders,
                              List<String> audioHints, List<String> subtitleHints, boolean notWebReady, String bingeGroup,
                              String externalUrl) {}

    /** Parte privada da fonte: o que o servidor usa para tocar. */
    public record Target(String url, Map<String, String> headers, String filename, List<ExtSub> subtitles) {}

    public record ExtSub(String url, String lang, String source) {}

    public record Parsed(AddonStream stream, Target target) {}

    private static final Pattern SIZE = Pattern.compile("(?:💾|📦)?\\s*(\\d+(?:[.,]\\d+)?)\\s*(TB|GB|MB|KB|TiB|GiB|MiB|KiB)\\b(?!\\s*/\\s*s)",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern SEEDERS = Pattern.compile("(?:👤|🌱|⬆️?|👥)\\s*(\\d+)|\\bseed(?:er)?s?\\s*[:=]?\\s*(\\d+)",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern DOLBY = Pattern.compile("\\b(DV|DoVi|Dolby[ .]?Vision)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern HDR = Pattern.compile("\\b(HDR10\\+|HDR10|HDR|HLG)(?=\\b|\\+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern HASH = Pattern.compile("^[0-9a-fA-F]{40}$");

    static Long size(String text) {
        Matcher m = SIZE.matcher(text);
        Long best = null;
        while (m.find()) {
            double n;
            try { n = Double.parseDouble(m.group(1).replace(',', '.')); } catch (NumberFormatException e) { continue; }
            String u = m.group(2).toUpperCase(Locale.ROOT);
            double mult = switch (u.charAt(0)) {
                case 'T' -> 1024d * 1024 * 1024 * 1024;
                case 'G' -> 1024d * 1024 * 1024;
                case 'M' -> 1024d * 1024;
                default -> 1024d;
            };
            long bytes = (long) (n * mult);
            if (bytes < 5L << 20) continue;   // "5.1 MB/s", bitrates etc. não são o tamanho do vídeo
            if (best == null) best = bytes;   // o primeiro tamanho costuma ser o do arquivo (o do pacote vem depois)
        }
        return best;
    }

    static Integer seeders(String text) {
        Matcher m = SEEDERS.matcher(text);
        if (!m.find()) return null;
        try { return Integer.valueOf(m.group(1) != null ? m.group(1) : m.group(2)); } catch (NumberFormatException e) { return null; }
    }

    /** Dolby Vision vence (releases "DV HDR10" têm as duas camadas); depois o HDR mais específico citado. */
    static String hdr(String text) {
        if (DOLBY.matcher(text).find()) return "Dolby Vision";
        Matcher m = HDR.matcher(text);
        String best = null;
        while (m.find()) {
            String h = m.group(1).toUpperCase(Locale.ROOT);
            if (best == null || h.length() > best.length()) best = h;
        }
        return best;
    }

    private static String sha(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))).substring(0, 24);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Trackers públicos estáveis (o do Nyaa primeiro, para anime). Sem tracker, o qBittorrent depende só da DHT para achar
     * quem compartilha e os dados do torrent, o que pode levar dezenas de segundos; com eles o começo do vídeo chega antes.
     */
    static final List<String> DEFAULT_TRACKERS = List.of(
        "http://nyaa.tracker.wf:7777/announce",
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://exodus.desync.com:6969/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://open.demonii.com:1337/announce");

    static String magnet(String infoHash, List<String> sources, String title) {
        StringBuilder sb = new StringBuilder("magnet:?xt=urn:btih:").append(infoHash.toLowerCase(Locale.ROOT));
        if (title != null && !title.isBlank()) sb.append("&dn=").append(AddonClient.enc(title));
        java.util.Set<String> trackers = new java.util.LinkedHashSet<>();
        for (String s : sources) {
            if (s.startsWith("tracker:")) trackers.add(s.substring(8).trim());
        }
        trackers.addAll(DEFAULT_TRACKERS);
        for (String t : trackers) sb.append("&tr=").append(AddonClient.enc(t));
        return sb.toString();
    }

    /** Uma fonte do addon; nulo se não der para tocar (YouTube, formato desconhecido). */
    public static Parsed parse(long addonId, String addonName, Map<String, Object> s) {
        String url = J.str(s.get("url")), infoHash = J.str(s.get("infoHash")), external = J.str(s.get("externalUrl"));
        String name = J.str(s.get("name")), desc = J.str(s.get("description"));
        if (desc == null) desc = J.str(s.get("title"));
        Map<String, Object> hints = J.map(s.get("behaviorHints"));
        String filename = J.str(hints.get("filename"));
        String text = String.join("\n", name == null ? "" : name, desc == null ? "" : desc, filename == null ? "" : filename);

        String kind;
        if (infoHash != null && HASH.matcher(infoHash).matches()) kind = "TORRENT";
        else if (url != null && url.matches("(?i)^https?://.+")) kind = "HTTP";
        else if (url != null && url.startsWith("magnet:?")) { kind = "TORRENT"; }
        else if (external != null && external.matches("(?i)^https?://.+")) kind = "EXTERNAL";
        else return null;

        Integer fileIdx = J.integer(s.get("fileIdx"));
        String magnet = null;
        if ("TORRENT".equals(kind)) {
            List<String> sources = new ArrayList<>();
            for (Object o : J.list(s.get("sources"))) if (o != null) sources.add(o.toString());
            String firstLine = desc == null ? null : desc.split("\n")[0];
            magnet = url != null && url.startsWith("magnet:?") ? url : magnet(infoHash, sources, filename != null ? filename : firstLine);
            if (infoHash == null) {
                Matcher m = Pattern.compile("btih:([0-9a-fA-F]{40})").matcher(url);
                infoHash = m.find() ? m.group(1).toLowerCase(Locale.ROOT) : null;
            }
            url = null;
        }

        Map<String, String> headers = new LinkedHashMap<>();
        Map<String, Object> proxy = J.map(J.at(hints, "proxyHeaders", "request"));
        proxy.forEach((k, v) -> { if (v != null) headers.put(k, v.toString()); });

        List<ExtSub> subs = new ArrayList<>();
        for (Map<String, Object> sub : J.maps(s.get("subtitles"))) {
            String su = J.str(sub.get("url"));
            if (su != null && su.matches("(?i)^https?://.+")) subs.add(new ExtSub(su, J.str(sub.get("lang")), addonName));
        }

        Long size = J.lng(hints.get("videoSize"));
        if (size == null || size <= 0) size = size(text);
        String res = ReleaseParser.resolution(text);
        String key = sha(addonId + "|" + kind + "|" + (url != null ? url : infoHash + "|" + fileIdx) + "|" + external);
        AddonStream view = new AddonStream(key, addonId, addonName, name, desc, kind, infoHash, fileIdx, magnet, filename,
            res, ReleaseParser.source(text), ReleaseParser.codec(text), hdr(text), size, seeders(text),
            ReleaseParser.audio(text), ReleaseParser.subs(text), Boolean.TRUE.equals(hints.get("notWebReady")),
            J.str(hints.get("bingeGroup")), "EXTERNAL".equals(kind) ? external : null);
        return new Parsed(view, new Target(url, headers, filename, subs));
    }
}
