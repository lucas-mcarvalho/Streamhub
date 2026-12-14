package com.streamhub.hub

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject

/**
 * Um título para os cartazes e a tela de detalhes, venha do TMDB (filme ou série) ou da AniList (anime).
 * {@code id}: o id do catálogo ("tmdb:693134" ou o número da AniList).
 */
@Immutable
data class Item(
    val kind: Kind,
    val id: String,
    val title: String,
    val poster: String? = null,
    val backdrop: String? = null,
    val year: String? = null,
    val rating: String? = null,
    val description: String? = null,
    val genres: List<String> = emptyList(),
    /** detalhe curto para a linha de informações (formato do anime, "Em exibição"…) */
    val extra: String? = null,
) {
    val ref get() = "${kind.name.lowercase()}:$id"
    /** tipo no protocolo dos addons */
    val type get() = if (kind == Kind.MOVIE) "movie" else "series"

    fun toJson(): JSONObject = JSONObject().put("kind", kind.name).put("id", id).put("title", title)
        .put("poster", poster ?: JSONObject.NULL).put("backdrop", backdrop ?: JSONObject.NULL).put("year", year ?: JSONObject.NULL)
        .put("rating", rating ?: JSONObject.NULL).put("extra", extra ?: JSONObject.NULL)
        .put("genres", JSONArray(genres))

    companion object {
        fun from(o: JSONObject) = Item(
            Kind.valueOf(o.getString("kind")), o.getString("id"), o.optString("title"), o.str("poster"), o.str("backdrop"),
            o.str("year"), o.str("rating"), null, o.arr("genres").strings(), o.str("extra"),
        )

        /** Cartaz de um catálogo de addon (TMDB). */
        fun fromMeta(m: JSONObject, type: String): Item? {
            val id = m.str("id") ?: return null
            val name = m.str("name") ?: return null
            return Item(
                if ((m.str("type") ?: type) == "movie") Kind.MOVIE else Kind.SERIES, id, name,
                Images.poster(m.str("poster")), Images.backdrop(m.str("background")),
                m.str("releaseInfo")?.take(4)?.takeIf { it.isNotBlank() } ?: m.str("year")?.take(4),
                m.str("imdbRating")?.toDoubleOrNull()?.takeIf { it > 0 }?.let { Fmt.decimal(it) },
                m.str("description"), m.arr("genres").strings().ifEmpty { m.arr("genre").strings() },
            )
        }
    }
}

/**
 * Imagens no tamanho que a TV mostra: o TMDB tem cada imagem em vários tamanhos no próprio endereço, e pedir a menor
 * que serve deixa os cartazes leves (carregam e rolam mais rápido).
 */
object Images {
    private val TMDB = Regex("(image\\.tmdb\\.org/t/p/)(original|w\\d+)/")

    fun poster(url: String?) = url?.let { TMDB.replace(it, "$1w342/") }
    fun backdrop(url: String?) = url?.let { TMDB.replace(it, "$1w1280/") }
    fun still(url: String?) = url?.let { TMDB.replace(it, "$1w300/") }
    fun logo(url: String?) = url?.let { TMDB.replace(it, "$1w500/") }
}

object Fmt {
    fun decimal(v: Double) = String.format("%.1f", v).replace('.', ',')

    fun size(b: Long?): String = when {
        b == null || b <= 0 -> ""
        b >= 1L shl 30 -> String.format("%.1f GB", b / 1073741824.0).replace('.', ',')
        else -> "${b / 1048576} MB"
    }

    fun rate(bytesPerSec: Long) = String.format("%.1f MB/s", bytesPerSec / 1048576.0).replace('.', ',')

    fun minutes(min: Int?): String? = when {
        min == null || min <= 0 -> null
        min < 60 -> "$min min"
        else -> "${min / 60} h ${(min % 60).toString().padStart(2, '0')}"
    }

    /** 42:10 ou 1:02:03 */
    fun clock(sec: Double): String {
        val s = sec.toLong()
        val h = s / 3600
        val m = (s % 3600) / 60
        val x = s % 60
        return if (h > 0) "$h:${m.toString().padStart(2, '0')}:${x.toString().padStart(2, '0')}" else "$m:${x.toString().padStart(2, '0')}"
    }

    fun time(sec: Double): String {
        val s = sec.toLong()
        val h = s / 3600
        val m = (s % 3600) / 60
        return if (h > 0) "$h h ${m.toString().padStart(2, '0')} min" else "$m min"
    }
}
