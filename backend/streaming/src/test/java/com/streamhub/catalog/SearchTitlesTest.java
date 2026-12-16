package com.streamhub.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

class SearchTitlesTest {
    @Test
    void inglesPrimeiroSemRepetirESemOutraEscrita() {
        assertEquals(List.of("Dune: Part Two", "Duna: Parte Dois"), CatalogService.searchTitles("Dune: Part Two", "Dune: Part Two", "Duna: Parte Dois"));
        assertEquals(List.of("Spirited Away", "A Viagem de Chihiro"), CatalogService.searchTitles("Spirited Away", "千と千尋の神隠し", "A Viagem de Chihiro"));
        assertEquals(List.of("La Casa de Papel"), CatalogService.searchTitles(null, "La Casa de Papel", "la casa de papel"));
    }
}
