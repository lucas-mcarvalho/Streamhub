package com.streamhub.hub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class SourceMatchTest {
    private fun source(file: String, hash: String? = null) = Source(
        key = "a|$file", addon = "Addon", addonUrl = "a", kind = if (hash == null) "HTTP" else "TORRENT", name = "Addon", description = file,
        url = if (hash == null) "https://exemplo/v" else null, headers = emptyMap(), filename = file, resolution = 1080, sizeBytes = null, seeders = null,
        ptbr = false, dub = false, noPtbr = false, hdr = null, codec = null, subtitles = emptyList(),
        magnet = hash?.let { "magnet:?xt=urn:btih:$it&dn=x" },
    )

    private val series = SourceMatch.Expect(listOf("Breaking Bad"), 2008, 1, 5, movie = false)
    private val movie = SourceMatch.Expect(listOf("Corra!", "Get Out"), 2017, null, null, movie = true)

    private fun of(file: String, e: SourceMatch.Expect) = SourceMatch.verdict(source(file), e, emptyMap()).verdict

    @Test fun episode() {
        assertEquals(SourceMatch.Verdict.OK, of("Breaking.Bad.S01E05.1080p.mkv", series))
        assertEquals(SourceMatch.Verdict.OK, of("Breaking Bad 1x05 720p.mkv", series))
        assertEquals(SourceMatch.Verdict.BAD, of("Breaking.Bad.S01E06.1080p.mkv", series))
        assertEquals(SourceMatch.Verdict.UNKNOWN, of("1080p.mkv", series))
    }

    @Test fun year() {
        assertEquals(SourceMatch.Verdict.OK, of("Get.Out.2017.1080p.BluRay.mkv", movie))
        assertEquals(SourceMatch.Verdict.BAD, of("Corra.Querida.Corra.2022.1080p.mkv", movie))
    }

    @Test fun checkedOnceAndMarksStillWin() {
        val s = source("Breaking.Bad.S01E05.1080p.mkv")
        assertSame(SourceMatch.check(s, series), SourceMatch.check(s, series))
        assertEquals(SourceMatch.Verdict.BAD, SourceMatch.verdict(s, series, mapOf(SourceMatch.ident(s) to "bad")).verdict)
        assertEquals(SourceMatch.Verdict.OK, SourceMatch.verdict(s, series, emptyMap()).verdict)
    }

    @Test fun identKeepsTheTorrentHash() {
        val hash = "ABCDEF0123456789ABCDEF0123456789ABCDEF01"
        assertEquals("Addon|${hash.lowercase()}|", SourceMatch.ident(source("x.mkv", hash)))
    }
}
