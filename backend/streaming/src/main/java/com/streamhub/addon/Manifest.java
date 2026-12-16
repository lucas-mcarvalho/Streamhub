package com.streamhub.addon;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.streamhub.config.J;

/**
 * Manifest de um addon (protocolo do Stremio, também usado pelo Nuvio). Recursos podem vir só pelo nome
 * ({@code "stream"}) ou como objeto com tipos e prefixos de id próprios; sem eles valem os do manifest.
 */
public record Manifest(String id, String name, String version, String description, String logo, List<String> types,
                       List<Resource> resources, List<Catalog> catalogs, List<String> idPrefixes, boolean configurable,
                       boolean configurationRequired, List<Catalog> addonCatalogs) {

    public record Resource(String name, List<String> types, List<String> idPrefixes) {}

    public record Extra(String name, boolean required, List<String> options) {}

    public record Catalog(String type, String id, String name, List<Extra> extra) {
        public boolean searchable() { return extra.stream().anyMatch(e -> "search".equals(e.name())); }

        /** Pode ser listado sem parâmetros (catálogos que exigem busca ou gênero não aparecem como fileira). */
        public boolean browsable() { return extra.stream().noneMatch(Extra::required); }

        public List<String> genres() {
            return extra.stream().filter(e -> "genre".equals(e.name())).findFirst().map(Extra::options).orElse(List.of());
        }
    }

    private static List<String> strings(Object o) {
        List<String> out = new ArrayList<>();
        for (Object e : J.list(o)) if (e != null) out.add(e.toString());
        return out;
    }

    private static List<Catalog> catalogs(Object raw) {
        List<Catalog> out = new ArrayList<>();
        for (Map<String, Object> c : J.maps(raw)) {
            String type = J.str(c.get("type")), id = J.str(c.get("id"));
            if (type == null || id == null) continue;
            List<Extra> extra = new ArrayList<>();
            for (Map<String, Object> e : J.maps(c.get("extra"))) {
                String n = J.str(e.get("name"));
                if (n != null) extra.add(new Extra(n, Boolean.TRUE.equals(e.get("isRequired")), strings(e.get("options"))));
            }
            // formato antigo: extraSupported / extraRequired
            List<String> required = strings(c.get("extraRequired"));
            for (String n : strings(c.get("extraSupported"))) {
                if (extra.stream().noneMatch(x -> x.name().equals(n))) extra.add(new Extra(n, required.contains(n), List.of()));
            }
            List<String> genres = strings(c.get("genres"));
            if (!genres.isEmpty()) {
                int gi = -1;
                for (int k = 0; k < extra.size(); k++) if (extra.get(k).name().equals("genre")) gi = k;
                if (gi < 0) extra.add(new Extra("genre", false, genres));
                else if (extra.get(gi).options().isEmpty()) extra.set(gi, new Extra("genre", extra.get(gi).required(), genres));
            }
            out.add(new Catalog(type, id, J.str(c.get("name")) == null ? id : J.str(c.get("name")), extra));
        }
        return out;
    }

    public static Manifest parse(Map<String, Object> m) {
        List<Resource> resources = new ArrayList<>();
        for (Object r : J.list(m.get("resources"))) {
            if (r instanceof String s) resources.add(new Resource(s, null, null));
            else if (r instanceof Map<?, ?>) {
                Map<String, Object> rm = J.map(r);
                String n = J.str(rm.get("name"));
                if (n != null) {
                    resources.add(new Resource(n, rm.containsKey("types") ? strings(rm.get("types")) : null,
                        rm.containsKey("idPrefixes") ? strings(rm.get("idPrefixes")) : null));
                }
            }
        }
        Map<String, Object> hints = J.map(m.get("behaviorHints"));
        return new Manifest(J.str(m.get("id")), J.str(m.get("name")), J.str(m.get("version")), J.str(m.get("description")),
            J.str(m.get("logo")), strings(m.get("types")), resources, catalogs(m.get("catalogs")),
            m.containsKey("idPrefixes") ? strings(m.get("idPrefixes")) : null,
            Boolean.TRUE.equals(hints.get("configurable")), Boolean.TRUE.equals(hints.get("configurationRequired")),
            catalogs(m.get("addonCatalogs")));
    }

    public boolean has(String resource) { return resources.stream().anyMatch(r -> r.name().equals(resource)); }

    /** O addon responde a {@code resource} para esse tipo e id? (id nulo: só o tipo conta). */
    public boolean supports(String resource, String type, String id) {
        for (Resource r : resources) {
            if (!r.name().equals(resource)) continue;
            List<String> ts = r.types() != null ? r.types() : types;
            if (!ts.isEmpty() && !ts.contains(type)) continue;
            if (id == null || prefixMatches(r.idPrefixes() != null ? r.idPrefixes() : idPrefixes, id)) return true;
        }
        return false;
    }

    /** Prefixos de id aceitos para o recurso (nulo: o addon não restringe). */
    public List<String> prefixes(String resource) {
        for (Resource r : resources) if (r.name().equals(resource)) return r.idPrefixes() != null ? r.idPrefixes() : idPrefixes;
        return idPrefixes;
    }

    static boolean prefixMatches(List<String> prefixes, String id) {
        if (prefixes == null || prefixes.isEmpty()) return true;
        for (String p : prefixes) if (id.startsWith(p)) return true;
        return false;
    }
}
