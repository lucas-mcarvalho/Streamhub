package com.streamhub.hub

import android.app.Activity
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.streamhub.anime.Updater
import kotlinx.coroutines.delay
import org.json.JSONObject

/**
 * Atualização pelas releases do GitHub: acha a mais nova com o APK do StreamHub TV, compara com a versão instalada,
 * baixa (conferindo o SHA-256 que o GitHub informa) e abre o instalador do Android. As releases dos apps de celular
 * (outros APKs) ficam de fora.
 */
object Updates {
    private const val REPO = "lucas-mcarvalho/Streamhub"
    private val APK = Regex("^StreamHub-TV.*\\.apk$", RegexOption.IGNORE_CASE)
    private const val CHECKED = "update.checked"
    private const val EVERY = 12 * 3600_000L

    @Immutable
    data class Release(val version: String, val tag: String, val notes: String, val url: String, val size: Long, val sha256: String?)

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object None : State
        data class Available(val r: Release) : State
        data class Downloading(val r: Release, val done: Long, val total: Long) : State
        data class Ready(val r: Release) : State
        data class Permission(val r: Release) : State
        data class Error(val message: String, val r: Release?) : State
    }

    var state by mutableStateOf<State>(State.Idle)
        private set
    var current = "0"

    /** "v0.7.0", "tv-v1.2.0", "0.7" → [0, 7, 0]. */
    fun versionOf(text: String): List<Int>? = Regex("(\\d+)\\.(\\d+)(?:\\.(\\d+))?").find(text)?.groupValues?.let {
        listOf(it[1].toInt(), it[2].toInt(), it[3].ifEmpty { "0" }.toInt())
    }

    fun compare(a: String, b: String): Int {
        val x = versionOf(a)
        val y = versionOf(b)
        if (x == null || y == null) return if (x != null) 1 else if (y != null) -1 else 0
        for (i in 0..2) if (x[i] != y[i]) return x[i] - y[i]
        return 0
    }

    private suspend fun latest(): Release? {
        val list = Http.jsonArray("https://api.github.com/repos/$REPO/releases?per_page=30", 20_000,
            headers = mapOf("Accept" to "application/vnd.github+json", "X-GitHub-Api-Version" to "2022-11-28"))
        return list.objects()
            .filter { r -> !r.optBoolean("draft") && !r.optBoolean("prerelease") && versionOf(r.optString("tag_name")) != null && r.arr("assets").objects().any { APK.matches(it.optString("name")) } }
            .sortedWith { a, b -> compare(b.optString("tag_name"), a.optString("tag_name")) }
            .firstOrNull()?.let { r ->
                val a = r.arr("assets").objects().first { APK.matches(it.optString("name")) }
                Release(versionOf(r.optString("tag_name"))!!.joinToString("."), r.optString("tag_name"), r.optString("body").trim(),
                    a.optString("browser_download_url"), a.optLong("size"), a.str("digest")?.takeIf { it.startsWith("sha256:") }?.substring(7))
            }
    }

    /** Procura atualização. Sem {@code force}, no máximo a cada 12 h (a abertura do app chama assim). */
    suspend fun check(force: Boolean = false) {
        if (!force && System.currentTimeMillis() - Store.long(CHECKED) < EVERY) return
        if (state is State.Checking || state is State.Downloading) return
        state = State.Checking
        state = try {
            val r = latest()
            Store.putLong(CHECKED, System.currentTimeMillis())
            if (r != null && compare(r.version, current) > 0) State.Available(r) else State.None
        } catch (e: Exception) {
            if (force) State.Error(Http.friendly(e), null) else State.Idle
        }
    }

    /** Baixa o APK e abre o instalador. */
    suspend fun install(a: Activity, r: Release) {
        if (state is State.Downloading) return
        try {
            if (state !is State.Ready && state !is State.Permission) {
                state = State.Downloading(r, 0, r.size)
                Updater.download(a, JSONObject().put("url", r.url).put("size", r.size).put("sha256", r.sha256 ?: ""))
                while (true) {
                    delay(400)
                    val st = Updater.status()
                    when (st.optString("state")) {
                        "downloading" -> state = State.Downloading(r, st.optLong("done"), st.optLong("total").takeIf { it > 0 } ?: r.size)
                        "ready" -> break
                        else -> throw Http.Failure(st.str("error") ?: "Falha ao baixar a atualização")
                    }
                }
                state = State.Ready(r)
            }
            val res = Updater.install(a)
            state = when {
                res.optBoolean("permission") -> State.Permission(r)
                !res.optBoolean("ok") -> State.Error(res.str("error") ?: "Não deu para abrir o instalador", r)
                else -> State.Ready(r)
            }
        } catch (e: Exception) {
            state = State.Error(Http.friendly(e), r)
        }
    }
}
