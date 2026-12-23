package com.streamhub.hub

import java.security.MessageDigest

/** Identidade local de uma opção, sem gravar o link temporário ou os cabeçalhos do addon. */
internal object LastSource {
    private fun digest(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        return java.math.BigInteger(1, bytes).toString(16).padStart(64, '0')
    }

    private fun id(s: Source): String {
        val file = s.hash?.let { "$it/${s.fileIdx}" } ?: listOf(s.filename, s.name, s.description,
            s.resolution, s.dub, s.codec, s.hdr, s.sizeBytes).joinToString("\u0000")
        return digest("${s.addonUrl}\u0000${s.kind}\u0000$file")
    }

    // Links assinados mudam. O caminho só desempata opções com os mesmos metadados.
    private fun path(s: Source) = digest(s.url.orEmpty().substringBefore('?').substringBefore('#'))
    private fun stamp(s: Source) = digest(s.addonUrl) + "." + id(s) + "." + path(s)

    fun needs(saved: String, addonUrl: String): Boolean {
        val addon = digest(addonUrl)
        return saved.split(':').drop(1).any { it.substringBefore('.') == addon }
    }

    fun remember(video: Source, torBox: Boolean, audio: Source? = null): String =
        (if (torBox) "box" else "direct") + ":" + stamp(video) + (audio?.let { ":" + stamp(it) } ?: "")

    data class Match(val video: Source, val torBox: Boolean, val audio: Source?)

    /** Recebe somente opções permitidas pelo perfil, do episódio correto e sem marca de erro. */
    fun resolve(saved: String, sources: List<Source>, instant: (Source) -> Boolean): Match? {
        val parts = saved.split(':')
        if (parts.size !in 2..3 || parts[0] !in listOf("box", "direct")) return null
        fun find(key: String): Source? {
            val file = key.substringAfter('.').substringBefore('.')
            val candidates = sources.filter { id(it) == file }
            return candidates.singleOrNull() ?: candidates.singleOrNull { path(it) == key.substringAfterLast('.') }
        }
        val video = find(parts[1]) ?: return null
        val box = parts[0] == "box"
        if (box && !instant(video)) return null
        val audio = if (parts.size == 3) find(parts[2]) ?: return null else null
        return Match(video, box, audio)
    }
}
