package com.streamhub.hub

import org.junit.Assert.*
import org.junit.Test

class LastSourceTest {
    private val video = Source("1", "Cinema", "https://addon/secret", "HTTP", "1080p", "Original",
        "https://cdn/movie?token=private", emptyMap(), null, 1080, null, null, false, false, false, null, null, emptyList())
    private val dub = video.copy(addonUrl = "https://dub", url = "https://cdn/audio", dub = true)
    private val torrent = video.copy(kind = "TORRENT", infoHash = "ABCD", fileIdx = 1, url = null)

    @Test fun refreshesLinksWithoutPersistingCredentials() {
        val saved = LastSource.remember(video, false)
        assertFalse(saved.contains("secret"))
        assertFalse(saved.contains("private"))
        assertTrue(LastSource.needs(saved, video.addonUrl))
        assertFalse(LastSource.needs(saved, dub.addonUrl))
        val fresh = video.copy(key = "2", url = "https://cdn/movie?token=new")
        assertSame(fresh, LastSource.resolve(saved, listOf(fresh)) { false }?.video)
    }

    @Test fun doesNotSilentlyChangeAddonQualityOrAudio() {
        val saved = LastSource.remember(video, false)
        val other = listOf(video.copy(addonUrl = "new"), video.copy(resolution = 720), video.copy(dub = true))
        assertNull(LastSource.resolve(saved, other) { false })
    }

    @Test fun onlyReusesTheRightPair() {
        val saved = LastSource.remember(video, false, dub)
        assertTrue(LastSource.needs(saved, dub.addonUrl))
        assertNull(LastSource.resolve(saved, listOf(video)) { false })
        assertNull(LastSource.resolve(saved, listOf(dub)) { false })
        val match = LastSource.resolve(saved, listOf(dub, video)) { false }!!
        assertSame(video, match.video)
        assertSame(dub, match.audio)
    }

    @Test fun handlesSameNamesWithoutGuessing() {
        val saved = LastSource.remember(video, false)
        val other = video.copy(url = "https://cdn/other")
        assertSame(video, LastSource.resolve(saved, listOf(other, video)) { false }?.video)
        assertNull(LastSource.resolve(saved, listOf(other, video.copy(url = "https://cdn/new"))) { false })
    }

    @Test fun respectsTorrentIndexAndTransport() {
        val saved = LastSource.remember(torrent, true)
        assertNull(LastSource.resolve(saved, listOf(torrent)) { false })
        assertNull(LastSource.resolve(saved, listOf(torrent.copy(fileIdx = 2))) { true })
        val fresh = torrent.copy(description = "Mais participantes", infoHash = "abcd")
        assertTrue(LastSource.resolve(saved, listOf(fresh)) { true }!!.torBox)
        assertFalse(LastSource.resolve(LastSource.remember(torrent, false), listOf(fresh)) { true }!!.torBox)
    }
}
