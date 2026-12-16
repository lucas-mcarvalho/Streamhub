package com.streamhub.search;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

class SearchCategoriesTest {
    @Test
    void animeIncludesMovieAndTvSourcesByDefault() {
        assertEquals(List.of(5070, 5000, 2000), SearchController.categories("ANIME", true));
    }

    @Test
    void animeOnlyKeepsAnimeCategory() {
        assertEquals(List.of(5070), SearchController.categories("anime", false));
    }

    @Test
    void moviesAndSeriesIgnoreTheOption() {
        assertEquals(List.of(2000), SearchController.categories("MOVIE", false));
        assertEquals(List.of(5000), SearchController.categories("SERIES", true));
    }
}
