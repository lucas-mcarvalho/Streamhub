package com.streamhub.hub

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import org.json.JSONArray
import org.json.JSONObject

/** Ator (ou atriz) do elenco, com o personagem e a foto, quando o catálogo traz. */
class Person(val name: String, val role: String?, val photo: String?)

/** Nomes de uma lista do meta: pode vir como array ou como texto "A, B". */
private fun names(v: Any?): List<String> = when (v) {
    is JSONArray -> (0 until v.length()).mapNotNull { v.optString(it).trim().takeIf { s -> s.isNotEmpty() } }
    is String -> v.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    else -> emptyList()
}

/** Elenco do meta do TMDB (`app_extras.cast`); sem ele, cai nos nomes de `links` ("Cast") e do `cast` do Stremio. */
fun castOf(m: JSONObject?): List<Person> {
    if (m == null) return emptyList()
    val rich = m.optJSONObject("app_extras")?.optJSONArray("cast")
    if (rich != null && rich.length() > 0) {
        return (0 until rich.length()).mapNotNull { i ->
            val o = rich.optJSONObject(i) ?: return@mapNotNull null
            val n = o.optString("name").trim().ifEmpty { return@mapNotNull null }
            Person(n, o.optString("character").trim().ifEmpty { null }, o.optString("photo").ifEmpty { null })
        }
    }
    val links = m.optJSONArray("links")
    val fromLinks = (0 until (links?.length() ?: 0)).mapNotNull { links!!.optJSONObject(it) }
        .filter { it.optString("category").equals("Cast", true) }.map { it.optString("name") }
    return (fromLinks.ifEmpty { names(m.opt("cast")) }).map { Person(it, null, null) }
}

private fun linkNames(m: JSONObject, category: String): List<String> {
    val links = m.optJSONArray("links") ?: return emptyList()
    return (0 until links.length()).mapNotNull { links.optJSONObject(it) }
        .filter { it.optString("category").equals(category, true) }.map { it.optString("name") }
}

/** "Direção: …" (ou "Roteiro: …" quando o catálogo não informa o diretor, comum em séries). */
fun creditsLine(m: JSONObject?): String? {
    if (m == null) return null
    val directors = names(m.opt("director")).ifEmpty { linkNames(m, "Directors") }
    if (directors.isNotEmpty()) return "Direção: " + directors.joinToString(", ")
    val writers = names(m.opt("writer")).ifEmpty { linkNames(m, "Writers") }
    return if (writers.isNotEmpty()) "Roteiro: " + writers.joinToString(", ") else null
}

/** Fileira "Elenco": foto redonda, nome e personagem. OK abre os filmes e séries da pessoa. */
@Composable
fun CastRow(people: List<Person>) {
    if (people.isEmpty()) return
    val e = LocalEntry.current
    Column {
        Spacer(Modifier.height(20.dp))
        RowTitle("Elenco", "OK mostra os filmes e séries")
        LazyRow(state = e.list("cast"), contentPadding = PaddingValues(horizontal = 48.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            itemsIndexed(people.take(20), key = { i, p -> "$i:${p.name}" }) { i, p ->
                Column(Modifier.width(112.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Card(
                        onClick = { Nav.push(Screen.Person(p.name, p.photo)) }, modifier = Modifier.size(96.dp).glide(48.dp, 1.1f, 3.dp, C.fg).focusMemory("cast:$i"),
                        shape = CardDefaults.shape(CircleShape), scale = CardDefaults.scale(focusedScale = 1.1f),
                        border = CardDefaults.border(focusedBorder = glideBorder(Border(BorderStroke(3.dp, C.fg), shape = CircleShape))),
                        colors = CardDefaults.colors(containerColor = C.surface2),
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            Text(p.name.firstOrNull()?.uppercase() ?: "?", Modifier.align(Alignment.Center), style = MaterialTheme.typography.headlineMedium, color = C.muted)
                            Img(p.photo, 96.dp, 96.dp, Modifier.fillMaxSize())
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(p.name, style = MaterialTheme.typography.labelLarge, color = C.fg, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    if (p.role != null) Text(p.role, style = MaterialTheme.typography.bodySmall, color = C.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
            }
        }
    }
}
