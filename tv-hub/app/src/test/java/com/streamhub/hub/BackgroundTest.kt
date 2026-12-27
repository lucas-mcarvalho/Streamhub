package com.streamhub.hub

import org.junit.Assert.*
import org.junit.Test

class BackgroundTest {
    @Test fun savedThemesWorkAcrossLayouts() {
        for (mode in Background.entries) for (layout in HomeLayout.entries) {
            assertEquals(mode, Background.from(mode.id, layout.id))
        }
        assertNotEquals(Background.BLACK.id, Background.AMOLED.id)
    }

    @Test fun automaticTracksSystemWithoutChangingManualChoices() {
        assertEquals(Background.DARK, Background.SYSTEM.resolve(true))
        assertEquals(Background.LIGHT, Background.SYSTEM.resolve(false))
        for (manual in Background.entries.filterNot { it == Background.SYSTEM }) {
            assertEquals(manual, manual.resolve(false))
            assertEquals(manual, manual.resolve(true))
        }
    }

    @Test fun preservesAppearanceWhenThemeHasNotBeenChosen() {
        assertEquals(Background.DARK, Background.from("", "b"))
        assertEquals(Background.DARK, Background.from("", "c"))
        assertEquals(Background.BLACK, Background.from("", "d"))
        assertEquals(Background.BLACK, Background.from("", "e"))
        assertEquals(Background.DARK, Background.from("unknown", "unknown"))
    }
}
