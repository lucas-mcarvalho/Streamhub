package com.streamhub.hub

/**
 * Nota do Rotten Tomatoes, pelo OMDb (o IMDb e o Rotten Tomatoes não têm API aberta; o OMDb tem chave grátis em
 * omdbapi.com/apikey.aspx). A chave fica só na TV, em Ajustes. Sem chave, o app mostra só a nota do IMDb.
 */
object Ratings {
    val on get() = Store.omdbKey.isNotBlank()

    private fun call(imdb: String, key: String) = "https://www.omdbapi.com/?i=${Addons.enc(imdb)}&apikey=${Addons.enc(key)}"

    /** "87%" do crítico no Rotten Tomatoes, ou null se o filme não tem nota lá (ou o OMDb falhou). */
    suspend fun rottenTomatoes(imdb: String): String? {
        if (!on || !Regex("^tt\\d+$").matches(imdb)) return null
        val d = runCatching { Http.json(call(imdb, Store.omdbKey), timeoutMs = 8_000, ttlMs = 3 * 24 * 3600_000L, persist = true) }.getOrNull() ?: return null
        return d.arr("Ratings").objects().firstOrNull { it.optString("Source") == "Rotten Tomatoes" }?.str("Value")
    }

    /** Confere a chave com um filme conhecido (Matrix); devolve a mensagem de erro do OMDb, ou null se a chave vale. */
    suspend fun check(key: String): String? {
        val d = Http.json(call("tt0133093", key), timeoutMs = 10_000)
        return if (d.optString("Response") == "True") null else d.str("Error") ?: "Chave recusada"
    }
}
