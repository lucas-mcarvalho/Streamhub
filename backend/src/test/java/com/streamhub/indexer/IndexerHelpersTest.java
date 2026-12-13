package com.streamhub.indexer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class IndexerHelpersTest {
    @Test
    void readsProwlarrValidationMessage() {
        String body = "[{\"isWarning\":false,\"propertyName\":\"\",\"errorMessage\":\"Unable to access 1337x.to, blocked by CloudFlare Protection.\",\"severity\":\"error\"}]";
        String msg = IndexerController.firstErrorMessage(body);
        assertEquals("Unable to access 1337x.to, blocked by CloudFlare Protection.", msg);
        assertTrue(IndexerController.isCloudflare(msg));
        assertNull(IndexerController.firstErrorMessage("Internal error"));
    }

    @Test
    void otherErrorsAreNotCloudflare() {
        assertFalse(IndexerController.isCloudflare("Unable to connect to indexer. Name does not resolve"));
    }

    @Test
    void addsTagOnlyOnce() {
        Map<String, Object> indexer = Map.of("tags", List.of(1L));
        assertEquals(List.of(1L, 3L), IndexerController.withTag(indexer, 3));
        assertEquals(List.of(1L), IndexerController.withTag(indexer, 1));
        assertEquals(List.of(3L), IndexerController.withTag(Map.of(), 3));
    }

    @Test
    void tagIdsFromJsonCompareAsNumbers() {
        assertTrue(IndexerController.hasTag(Map.of("tags", List.of(2)), 2));
    }
}
