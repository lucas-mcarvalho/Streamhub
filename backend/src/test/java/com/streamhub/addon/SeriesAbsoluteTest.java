package com.streamhub.addon;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.streamhub.catalog.Season;

class SeriesAbsoluteTest {
    private final List<Season> blackClover = List.of(
        new Season(0, "Especiais", 9, null), new Season(1, "Temporada 1", 170, null), new Season(2, "Temporada 2", 26, null));

    @Test
    void countsFromTheStartOfTheSeriesIgnoringSpecials() {
        assertEquals(1, AddonService.seriesAbsolute(blackClover, 1, 1));
        assertEquals(171, AddonService.seriesAbsolute(blackClover, 2, 1));
        assertEquals(175, AddonService.seriesAbsolute(blackClover, 2, 5));
    }

    @Test
    void sequelEntryNumbersFromItsOwnFirstEpisode() {
        // "Black Clover Season 2" no AniList começa no S02E01 da série: T2 · Ep. 5 é o episódio 5 da entrada
        int base = AddonService.seriesAbsolute(blackClover, 2, 1);
        assertEquals(5, AddonService.seriesAbsolute(blackClover, 2, 5) - base + 1);
        // um episódio da temporada 1 fica antes do começo da entrada
        assertEquals(-169, AddonService.seriesAbsolute(blackClover, 1, 1) - base + 1);
    }
}
