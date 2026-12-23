package com.streamhub.hub

import org.junit.Assert.*
import org.junit.Test

class SourcesLayoutTest {
    @Test fun savedChoiceIsKeptAndUnknownFallsBackToPanel() {
        for (layout in SourcesLayout.entries) assertEquals(layout, SourcesLayout.from(layout.id))
        assertEquals(SourcesLayout.PANEL, SourcesLayout.from(""))
        assertEquals(SourcesLayout.PANEL, SourcesLayout.from("outro"))
    }

    @Test fun togglingReturnsToTheStart() {
        assertEquals(SourcesLayout.CLASSIC, SourcesLayout.PANEL.next())
        assertEquals(SourcesLayout.PANEL, SourcesLayout.CLASSIC.next())
    }

    @Test fun sideKeysWalkTheTabsAndStopAtTheEnds() {
        val tabs = listOf(null, "a", "b")
        assertEquals("a", neighborTab(tabs, null, 1))
        assertEquals("b", neighborTab(tabs, "a", 1))
        assertEquals("b", neighborTab(tabs, "b", 1))
        assertNull(neighborTab(tabs, "a", -1))
        assertNull(neighborTab(tabs, null, -1))
        assertEquals("a", neighborTab(tabs, "sumiu", 1))
        assertNull(neighborTab(listOf(null), null, 1))
    }
}
