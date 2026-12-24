package com.streamhub.hub

import org.junit.Assert.*
import org.junit.Test

class AvatarImagesTest {
    private val base = AvatarImages.normalize("192.168.0.10:8099")!!

    @Test fun addressWorksWithoutTheScheme() {
        assertEquals("http://192.168.0.10:8099/", base.toString())
        assertEquals("https://site.com/a.png", AvatarImages.normalize(" https://site.com/a.png ").toString())
        assertNull(AvatarImages.normalize("  "))
    }

    @Test fun folderListsOnlyItsOwnImages() {
        val html = """<title>Directory listing for /</title><a href="Um%20Dois.jpg">x</a><a href="b.PNG">x</a>
            <a href="notas.txt">x</a><a href="http://outro.com/c.jpg">x</a><a href="b.PNG">x</a>"""
        assertEquals(listOf("http://192.168.0.10:8099/Um%20Dois.jpg", "http://192.168.0.10:8099/b.PNG"),
            AvatarImages.folderImages(html, base).map { it.toString() })
    }

    @Test fun ordinaryPagesAreNotScraped() =
        assertTrue(AvatarImages.folderImages("<html><a href=\"a.jpg\">x</a></html>", base).isEmpty())
}
