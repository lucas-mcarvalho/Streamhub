package com.streamhub.subtitle;

/** Uma fala da legenda: início e fim em milissegundos. */
public record Cue(long start, long end, String text) {
    public long duration() { return end - start; }
}
