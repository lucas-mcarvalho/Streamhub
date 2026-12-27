package com.streamhub.hub

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/** O que é cada título: define o catálogo (TMDB ou AniList), os addons consultados e a preferência de áudio. */
enum class Kind { MOVIE, SERIES, ANIME }

/** Preferências. Áudio separado: filme e série dublados por padrão; anime legendado (áudio em japonês). */
@Immutable
data class Settings(
    val audioVideo: String = "dub",
    val audioAnime: String = "sub",
    val autoNext: Boolean = true,
    val autoSkip: Boolean = false,
    val torrents: Boolean = true,
    val subtitleSize: String = "m",
    val accent: String = "menta",
    val translate: Boolean = true,
    /** Identificador de HomeLayout salvo por perfil. */
    val ui: String = HomeLayout.SIDE.id,
    val panelColumns: Int = 7,
    val panelClock: Boolean = true,
    val panelMist: Boolean = true,
    val reuseSource: Boolean = true,
    val theme: String = "",
    /** Identificador de SourcesLayout (a tela de escolher a fonte). */
    val sources: String = SourcesLayout.PANEL.id,
) {
    fun dub(kind: Kind) = (if (kind == Kind.ANIME) audioAnime else audioVideo) == "dub"

    fun toJson(): JSONObject = JSONObject().put("audioVideo", audioVideo).put("audioAnime", audioAnime).put("autoNext", autoNext)
        .put("autoSkip", autoSkip).put("torrents", torrents).put("subtitleSize", subtitleSize).put("accent", accent).put("translate", translate).put("ui", ui)
        .put("panelColumns", panelColumns).put("panelClock", panelClock).put("panelMist", panelMist).put("reuseSource", reuseSource).put("theme", theme).put("sources", sources)

    companion object {
        fun from(o: JSONObject?): Settings {
            val d = Settings()
            if (o == null) return d
            return Settings(
                o.optString("audioVideo", d.audioVideo), o.optString("audioAnime", d.audioAnime), o.optBoolean("autoNext", d.autoNext),
                o.optBoolean("autoSkip", d.autoSkip), o.optBoolean("torrents", d.torrents), o.optString("subtitleSize", d.subtitleSize),
                o.optString("accent", d.accent), o.optBoolean("translate", d.translate), o.optString("ui", d.ui),
                o.optInt("panelColumns", d.panelColumns).takeIf { it in 5..8 } ?: d.panelColumns,
                o.optBoolean("panelClock", d.panelClock), o.optBoolean("panelMist", d.panelMist), o.optBoolean("reuseSource", d.reuseSource), o.optString("theme", d.theme),
                o.optString("sources", d.sources),
            )
        }
    }
}

/** Título guardado (Minha lista), só com o necessário para o cartaz. */
@Immutable
data class Saved(val item: Item, val added: Long)

/**
 * Onde parou num título: o último episódio (temporada e número; em anime, só o número) e a posição. {@code epKey}
 * identifica o episódio: temporada × 1000 + episódio nas séries, o número em anime, 0 no filme.
 */
@Immutable
data class Progress(
    val item: Item, val epKey: Int, val season: Int?, val episode: Int?, val label: String, val thumb: String?,
    val position: Double, val duration: Double, val updated: Long, val finished: Boolean,
    val source: String? = null,
) {
    val fraction get() = if (duration > 0) (position / duration).coerceIn(0.0, 1.0).toFloat() else 0f

    fun toJson(): JSONObject = JSONObject().put("item", item.toJson()).put("epKey", epKey).put("season", season ?: JSONObject.NULL)
        .put("episode", episode ?: JSONObject.NULL).put("label", label).put("thumb", thumb ?: JSONObject.NULL).put("position", position)
        .put("duration", duration).put("updated", updated).put("finished", finished).put("source", source)

    companion object {
        fun from(o: JSONObject) = Progress(
            Item.from(o.getJSONObject("item")), o.optInt("epKey"), o.int("season"), o.int("episode"), o.optString("label"), o.str("thumb"),
            o.optDouble("position", 0.0), o.optDouble("duration", 0.0), o.optLong("updated"), o.optBoolean("finished"), o.str("source"),
        )
    }
}

/** Perfil: cada um tem a sua lista, histórico, progresso e preferências. {@code avatar}: índice em [AVATARS]; {@code image}: imagem da pessoa, em [AvatarImages]. */
@Immutable
data class Profile(val id: String, val name: String, val avatar: Int, val image: String? = null) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("avatar", avatar).put("image", image ?: JSONObject.NULL)

    companion object {
        fun from(o: JSONObject) = Profile(o.getString("id"), o.optString("name"), o.optInt("avatar"), o.str("image"))
    }
}

object Store {
    private lateinit var prefs: SharedPreferences

    /**
     * Prefixo das chaves do perfil atual. O primeiro perfil ("main") usa as chaves sem prefixo: são os dados de antes
     * de existirem perfis, e quem atualiza não perde nada.
     */
    private var pre = ""
    private fun prefixOf(id: String) = if (id == "main") "" else "p:$id:"
    private fun k(key: String) = pre + key
    private val PROFILE_KEYS = listOf("settings", "mylist", "history", "log", "watched")

    var profiles by mutableStateOf<List<Profile>>(emptyList())
        private set
    var profile by mutableStateOf(Profile("main", "Você", 0))
        private set

    var settings by mutableStateOf(Settings())
        private set
    var myList by mutableStateOf<List<Saved>>(emptyList())
        private set
    /** "Continuar assistindo": por título, o mais recente primeiro. */
    var history by mutableStateOf<List<Progress>>(emptyList())
        private set
    /** Episódios vistos até o fim, por título. */
    var watched by mutableStateOf<Map<String, Set<Int>>>(emptyMap())
        private set
    var torboxKey by mutableStateOf("")
        private set
    /** Chave do OMDb (nota do Rotten Tomatoes); fica só neste aparelho. */
    var omdbKey by mutableStateOf("")
        private set
    /** Histórico: cada episódio (ou filme) assistido, o mais recente primeiro. */
    var log by mutableStateOf<List<Progress>>(emptyList())
        private set

    /** Instalação nova: a primeira tela pergunta se é para recuperar o backup de uma instalação anterior. */
    var askRestore by mutableStateOf(false)
        private set
    const val ASK_RESTORE = "restore.ask"

    fun restoreAnswered() {
        askRestore = false
        putString(ASK_RESTORE, null)
    }

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("hub", Context.MODE_PRIVATE)
        profiles = arr("profiles").objects().mapNotNull { runCatching { Profile.from(it) }.getOrNull() }
        if (profiles.isEmpty()) {
            // A instalação nova abre em Cinema. Mantém o visual de quem está atualizando.
            if (!prefs.contains("settings") && !prefs.contains("history")) {
                putString("settings", Settings(ui = HomeLayout.CINEMA.id).toJson().toString())
                putString(ASK_RESTORE, "1")
            }
            profiles = listOf(Profile("main", "Você", 0))
            saveProfiles()
        }
        profile = profiles.firstOrNull { it.id == string("profile.last") } ?: profiles.first()
        askRestore = prefs.contains(ASK_RESTORE)
        torboxKey = prefs.getString("torbox", "") ?: ""
        omdbKey = prefs.getString("omdb", "") ?: ""
        loadProfile()
    }

    /** Lê os dados do perfil atual (lista, histórico, progresso, preferências). */
    private fun loadProfile() {
        pre = prefixOf(profile.id)
        settings = Settings.from(obj(k("settings")))
        myList = arr(k("mylist")).objects().mapNotNull { runCatching { Saved(Item.from(it.getJSONObject("item")), it.optLong("added")) }.getOrNull() }
        history = arr(k("history")).objects().mapNotNull { runCatching { Progress.from(it) }.getOrNull() }
        log = arr(k("log")).objects().mapNotNull { runCatching { Progress.from(it) }.getOrNull() }
        // quem atualizou da 1.0.0: o histórico começa com o que já estava em "Continuar assistindo"
        if (string(k("log")) == null && history.isNotEmpty()) { log = history; saveLog() }
        watched = obj(k("watched"))?.let { o -> o.keys().asSequence().associateWith { key -> o.optJSONArray(key).let { a -> (0 until (a?.length() ?: 0)).map { a!!.optInt(it) }.toSet() } } } ?: emptyMap()
    }

    // ------------------------------------------------------------------ perfis

    private fun saveProfiles() = putString("profiles", JSONArray(profiles.map { it.toJson() }).toString())

    /** Entra no perfil: a partir daqui, lista, histórico e preferências são os dele. */
    fun select(p: Profile) {
        profile = p
        putString("profile.last", p.id)
        loadProfile()
    }

    /** Cria (id novo) ou altera um perfil. */
    fun saveProfile(p: Profile) {
        profiles = if (profiles.any { it.id == p.id }) profiles.map { if (it.id == p.id) p else it } else profiles + p
        saveProfiles()
        if (profile.id == p.id) profile = p
    }

    fun newProfileId() = "u" + System.currentTimeMillis().toString(36)

    /** Apaga o perfil e os dados dele (sempre fica pelo menos um). */
    fun deleteProfile(p: Profile) {
        if (profiles.size <= 1) return
        val prefix = prefixOf(p.id)
        val e = prefs.edit()
        for (key in prefs.all.keys) {
            val mine = if (prefix.isEmpty()) key in PROFILE_KEYS || key.startsWith("pos:") else key.startsWith(prefix)
            if (mine) e.remove(key)
        }
        e.apply()
        profiles = profiles.filter { it.id != p.id }
        saveProfiles()
        if (profile.id == p.id) select(profiles.first())
    }

    // ------------------------------------------------------------------ backup

    /** Tudo o que está guardado, para o backup ([HubBackup]). */
    fun snapshot(): Map<String, Any?> = prefs.all

    /**
     * Grava os dados recuperados. Daqui até o app reabrir nada mais é gravado: uma instalação de addons em andamento
     * escreveria por cima do que voltou.
     */
    fun restore(values: Map<String, Any?>) {
        val e = prefs.edit()
        for ((key, v) in values) when (v) {
            null -> e.remove(key)
            is Float -> e.putFloat(key, v)
            is String -> e.putString(key, v)
        }
        check(e.commit()) { "Sem espaço para guardar os dados" }
        frozen = true
    }
    private var frozen = false

    // ------------------------------------------------------------------ leitura e escrita crua

    fun string(key: String): String? = prefs.getString(key, null)
    fun putString(key: String, v: String?) = if (frozen) Unit else prefs.edit().apply { if (v == null) remove(key) else putString(key, v) }.apply()
    fun long(key: String, def: Long = 0) = prefs.getLong(key, def)
    fun putLong(key: String, v: Long) = prefs.edit().putLong(key, v).apply()
    fun obj(key: String): JSONObject? = string(key)?.let { runCatching { JSONObject(it) }.getOrNull() }
    fun arr(key: String): JSONArray? = string(key)?.let { runCatching { JSONArray(it) }.getOrNull() }

    // ------------------------------------------------------------------ preferências

    fun update(f: (Settings) -> Settings) {
        settings = f(settings)
        putString(k("settings"), settings.toJson().toString())
    }

    fun setOmdb(key: String) {
        omdbKey = key.trim()
        prefs.edit().putString("omdb", omdbKey).apply()
    }

    fun setTorbox(key: String) {
        torboxKey = key.trim()
        prefs.edit().putString("torbox", torboxKey).apply()
    }

    // ------------------------------------------------------------------ Minha lista

    fun inList(ref: String) = myList.any { it.item.ref == ref }

    fun toggleList(item: Item): Boolean {
        val has = inList(item.ref)
        myList = if (has) myList.filter { it.item.ref != item.ref } else listOf(Saved(item, System.currentTimeMillis())) + myList
        putString(k("mylist"), JSONArray(myList.map { JSONObject().put("item", it.item.toJson()).put("added", it.added) }).toString())
        return !has
    }

    // ------------------------------------------------------------------ progresso

    fun progressOf(ref: String) = history.firstOrNull { it.item.ref == ref }

    fun lastSource(ref: String, episode: Int): String? =
        log.firstOrNull { it.item.ref == ref && it.epKey == episode }?.source

    fun position(ref: String, epKey: Int): Double = prefs.getFloat(k("pos:$ref:$epKey"), 0f).toDouble()

    fun saveProgress(p: Progress) {
        prefs.edit().putFloat(k("pos:${p.item.ref}:${p.epKey}"), if (p.finished) 0f else p.position.toFloat()).apply()
        history = (listOf(p) + history.filter { it.item.ref != p.item.ref }).take(80)
        putString(k("history"), JSONArray(history.map { it.toJson() }).toString())
        log = (listOf(p) + log.filter { !(it.item.ref == p.item.ref && it.epKey == p.epKey) }).take(300)
        saveLog()
        if (p.finished && p.epKey > 0) {
            val w = watched.toMutableMap()
            w[p.item.ref] = (w[p.item.ref] ?: emptySet()) + p.epKey
            watched = w
            putString(k("watched"), JSONObject(w.mapValues { JSONArray(it.value.toList()) }).toString())
        }
    }

    private fun saveLog() = putString(k("log"), JSONArray(log.map { it.toJson() }).toString())

    fun removeFromLog(p: Progress) {
        log = log.filter { !(it.item.ref == p.item.ref && it.epKey == p.epKey) }
        saveLog()
    }

    /** Tira os títulos do histórico (todos os episódios) e do Continuar assistindo. */
    fun removeTitles(refs: Set<String>) {
        if (refs.isEmpty()) return
        log = log.filter { it.item.ref !in refs }
        saveLog()
        history = history.filter { it.item.ref !in refs }
        putString(k("history"), JSONArray(history.map { it.toJson() }).toString())
    }

    fun clearLog() {
        log = emptyList()
        saveLog()
    }

    fun removeProgress(ref: String) {
        history = history.filter { it.item.ref != ref }
        putString(k("history"), JSONArray(history.map { it.toJson() }).toString())
    }
}
