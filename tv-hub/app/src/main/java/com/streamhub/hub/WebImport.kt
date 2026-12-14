package com.streamhub.hub

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray

/**
 * Importa os addons do StreamHub do PC (a versão web), pela rede de casa. Os endereços podem trazer a configuração
 * do addon (chave de debrid, conta pessoal): por isso vêm do servidor, com login, e ficam só neste aparelho — nunca
 * no APK nem no repositório.
 */
object WebImport {
    data class Outcome(val added: List<String>, val skipped: List<String>, val failed: List<String>)

    /** Endereços de StreamHub encontrados na rede (a mesma busca do app de TV do servidor). */
    suspend fun find(ctx: Context): List<String> = withContext(Dispatchers.IO) { ServerFinder.scan(ctx.applicationContext) }

    fun normalize(input: String) = ServerFinder.normalize(input)

    suspend fun run(base: String, user: String, pass: String): Outcome = coroutineScope {
        val auth = "Basic " + Base64.encodeToString("$user:$pass".toByteArray(), Base64.NO_WRAP)
        val (code, body) = Http.raw("$base/api/addons/export", headers = mapOf("Authorization" to auth, "Accept" to "application/json"))
        when {
            code == 401 || code == 403 -> throw Http.Failure("Usuário ou senha do StreamHub incorretos")
            code == 404 -> throw Http.Failure("O StreamHub do PC está desatualizado: atualize o servidor para importar")
            code !in 200..299 -> throw Http.Failure("O StreamHub respondeu $code")
        }
        val list = try { JSONArray(body).objects() } catch (_: Exception) { throw Http.Failure("Resposta inválida do StreamHub") }
        val todo = list.filter { it.optBoolean("enabled", true) }.sortedBy { it.optInt("position") }
        val existing = Addons.list
        val skipped = ArrayList<String>()
        // já instalado: mesmo endereço, ou o mesmo addon com o mesmo nome (os de anime que vêm com o app)
        val fresh = todo.filter { o ->
            val url = runCatching { Addons.normalize(o.optString("url")) }.getOrNull()
            val dup = existing.any { it.url == url || (it.id == o.optString("manifestId") && it.name == o.optString("name")) }
            if (dup) skipped += o.optString("name")
            !dup && url != null
        }
        val results: List<Pair<String, Addon?>> = fresh.map { o ->
            async {
                val name = o.optString("name")
                name to runCatching { scopeFor(Addons.verify(o.optString("url"), Scope.ALL, "web:" + o.optString("manifestId"))) }.getOrNull()
            }
        }.awaitAll()
        val addons = results.mapNotNull { it.second }
        // na ordem do site, depois dos que já estavam
        if (addons.isNotEmpty()) Addons.save(Addons.list + addons.filter { a -> Addons.list.none { it.url == a.url } })
        Outcome(results.filter { it.second != null }.map { it.first }, skipped, results.filter { it.second == null }.map { it.first })
    }

    /** Addon só de anime (ids do Kitsu/AniList, tipo "anime"): consultado só nos animes. */
    private fun scopeFor(a: Addon): Addon {
        val prefixes = (a.idPrefixes ?: emptyList()) + a.resources.flatMap { it.idPrefixes ?: emptyList() }
        val animeOnly = (a.types.isNotEmpty() && a.types.all { it == "anime" }) ||
            (prefixes.isNotEmpty() && prefixes.all { it.startsWith("kitsu") || it.startsWith("anilist") || it.startsWith("mal") })
        return if (animeOnly) Addon(a.url, a.manifest, true, Scope.ANIME, a.sid) else a
    }
}
