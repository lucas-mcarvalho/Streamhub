package com.streamhub.hub

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Recomendações da tela inicial, a partir do que o perfil assistiu (como nos serviços de streaming):
 * "Recomendados para você" (mistura de todas) e "Porque você assistiu …" para os títulos mais recentes.
 * Anime: recomendações da comunidade da AniList. Filmes e séries: o catálogo do TMDB pelos gêneros do título, com os
 * que têm mais gêneros em comum primeiro (o protocolo dos addons não tem "títulos parecidos").
 */
object Recs {
    private const val SOURCES = 4

    /** Os títulos mais recentes do histórico, no máximo um por título e variando entre animes e o resto. */
    fun sources(): List<Item> {
        val seen = HashSet<String>()
        val all = Store.log.map { it.item }.filter { seen.add(it.ref) }
        // os dois mais recentes de cada grupo (anime / filmes e séries), na ordem em que foram assistidos
        val picked = all.filter { it.kind == Kind.ANIME }.take(2) + all.filter { it.kind != Kind.ANIME }.take(2)
        return all.filter { it in picked }.take(SOURCES)
    }

    /** O que o perfil já viu ou guardou: não volta como sugestão. */
    private fun known(): Set<String> = (Store.log.map { it.item.ref } + Store.myList.map { it.item.ref }).toHashSet()

    private fun forTitle(src: Item) = RowDef("rec:${src.ref}", "Porque você assistiu ${src.title}", 20) { page ->
        if (page > 0) emptyList() else load(src)
    }

    /** Títulos parecidos com {@code src} (mesmo tema/gêneros), para a tela do título. */
    suspend fun similar(src: Item): List<Item> = load(src).filter { !it.title.equals(src.title, ignoreCase = true) }.take(20)

    /** As sugestões para um título (já sem o que o perfil conhece). */
    private suspend fun load(src: Item): List<Item> {
        val skip = known() + src.ref
        val got = if (src.kind == Kind.ANIME) {
            val id = src.id.toIntOrNull() ?: return emptyList()
            AniList.recommendations(id).map { it.item() }
        } else similarVideo(src)
        return got.filter { it.ref !in skip }
    }

    private suspend fun similarVideo(src: Item): List<Item> {
        val mine = src.genres.map { it.lowercase() }.toSet()
        if (mine.isEmpty()) return emptyList()
        val (a, c) = Addons.findCatalog(src.type, "tmdb.top") ?: return emptyList()
        // os gêneros que o catálogo aceita, na ordem dos do título
        val offered = src.genres.mapNotNull { g -> c.genres.firstOrNull { it.equals(g, ignoreCase = true) } }
        if (offered.isEmpty()) return emptyList()
        val pool = coroutineScope {
            offered.take(2).flatMap { g -> listOf(0, 20).map { skip -> async { runCatching { Addons.catalog(a, c, genre = g, skip = skip) }.getOrDefault(emptyList()) } } }
                .awaitAll().flatten()
        }
        return pool.mapNotNull { Item.fromMeta(it, src.type) }.distinctBy { it.ref }
            .sortedByDescending { it.genres.count { g -> g.lowercase() in mine } }
    }

    /** As fileiras da tela inicial; vazia enquanto não há nada assistido. */
    fun rows(): List<RowDef> {
        val src = sources()
        if (src.isEmpty()) return emptyList()
        val per = src.map { forTitle(it) }
        val mix = RowDef("rec:mix:" + src.joinToString(",") { it.ref }, "Recomendados para você", 24,
            subtitle = "Porque você assistiu " + src.take(2).joinToString(" e ") { it.title }) { page ->
            if (page > 0) return@RowDef emptyList()
            val lists = coroutineScope { src.map { s -> async { runCatching { load(s) }.getOrDefault(emptyList()) } }.awaitAll() }
            // um de cada fileira por vez, para misturar animes, filmes e séries
            val out = ArrayList<Item>()
            val seen = HashSet<String>()
            for (i in 0 until (lists.maxOfOrNull { it.size } ?: 0)) for (l in lists) l.getOrNull(i)?.let { if (seen.add(it.ref)) out += it }
            out.take(24)
        }
        return listOf(mix) + per
    }
}
