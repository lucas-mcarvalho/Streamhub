package com.streamhub.hub

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.streamhub.anime.Net
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * Imagens que a pessoa escolheu para os perfis. Vêm de um link (de uma imagem, ou da pasta que
 * scripts/avatares-da-tv.sh mostra na rede de casa) e ficam só neste aparelho: nunca no APK nem no repositório.
 */
internal object AvatarImages {
    private const val SIDE = 384
    private const val LIMIT = 15L * 1024 * 1024
    private const val MAX_IMAGES = 60
    private lateinit var dir: File

    var names by mutableStateOf<List<String>>(emptyList())
        private set

    fun init(ctx: Context) {
        dir = File(ctx.filesDir, "avatars").apply { mkdirs() }
        refresh()
        thread(name = "avatars") { seed(ctx.applicationContext) }
    }

    /** Copia as imagens do APK pessoal, uma vez cada: a que a pessoa apagar não volta. */
    private fun seed(ctx: Context) {
        val bundled = ctx.assets.list("avatars").orEmpty().sorted()
        if (bundled.isEmpty()) return
        val prefs = ctx.getSharedPreferences("avatars", Context.MODE_PRIVATE)
        val done = prefs.getStringSet("seeded", null).orEmpty()
        val now = done.toMutableSet()
        for (f in bundled) runCatching {
            val bytes = ctx.assets.open("avatars/$f").use { it.readBytes() }
            val id = nameOf(bytes)
            if (id !in done) { save(bytes); now += id }
        }
        if (now.size == done.size) return
        prefs.edit().putStringSet("seeded", now).apply()
        Handler(Looper.getMainLooper()).post { refresh() }
    }

    private fun refresh() {
        names = dir.listFiles { f -> f.extension == "jpg" }.orEmpty().sortedBy { it.lastModified() }.map { it.name }
    }

    fun file(name: String?): File? = name?.takeIf { it in names }?.let { File(dir, it) }

    private val NAME = Regex("[0-9a-f]{24}\\.jpg")

    /** As imagens guardadas, para o backup: nome → arquivo. */
    fun all(): Map<String, ByteArray> = dir.listFiles { f -> NAME.matches(f.name) }.orEmpty().sortedBy { it.name }
        .mapNotNull { f -> runCatching { f.name to f.readBytes() }.getOrNull() }.toMap()

    /** Repõe as imagens de um backup (as que já existem ficam como estão). */
    fun restore(images: Map<String, ByteArray>) {
        for ((name, bytes) in images) if (NAME.matches(name) && !File(dir, name).exists()) File(dir, name).writeBytes(bytes)
    }

    fun remove(name: String) {
        file(name)?.delete()
        refresh()
    }

    /** Guarda a imagem (ou as imagens da pasta) do link e devolve os nomes guardados. */
    suspend fun add(link: String): List<String> = withContext(Dispatchers.IO) {
        val url = normalize(link) ?: throw Http.Failure("Link inválido")
        val (type, bytes) = fetch(url)
        val saved = if (type.startsWith("text/html")) {
            val links = folderImages(bytes.decodeToString(), url)
            if (links.isEmpty()) throw Http.Failure("Este link abre uma página, não uma imagem. Copie o endereço da própria imagem.")
            links.mapNotNull { l -> runCatching { save(fetch(l).second) }.getOrNull() }
        } else listOf(save(bytes))
        if (saved.isEmpty()) throw Http.Failure("Não deu para abrir as imagens desta pasta")
        withContext(Dispatchers.Main) { refresh() }
        saved.distinct()
    }

    /** Aceita o endereço sem "http://", como 192.168.0.10:8099. */
    fun normalize(link: String): HttpUrl? {
        val text = link.trim()
        if (text.isEmpty()) return null
        return (if ("://" in text) text else "http://$text").toHttpUrlOrNull()
    }

    private val HREF = Regex("href=\"([^\"]+\\.(?:jpe?g|png|webp))\"", RegexOption.IGNORE_CASE)

    /** Imagens de uma listagem de pasta (a do script), sem sair do mesmo endereço. Outras páginas não são lidas. */
    fun folderImages(html: String, base: HttpUrl): List<HttpUrl> {
        if ("Directory listing for" !in html) return emptyList()
        return HREF.findAll(html).mapNotNull { base.resolve(it.groupValues[1].replace("&amp;", "&")) }
            .filter { it.host == base.host && it.port == base.port }.distinct().take(MAX_IMAGES).toList()
    }

    private fun fetch(url: HttpUrl): Pair<String, ByteArray> {
        val req = Request.Builder().url(url).header("User-Agent", Net.USER_AGENT).build()
        Net.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw Http.Failure("O endereço respondeu ${r.code}")
            val body = r.body ?: throw Http.Failure("O endereço não enviou nada")
            val source = body.source()
            if (source.request(LIMIT + 1)) throw Http.Failure("Imagem grande demais (até 15 MB)")
            return (r.header("Content-Type") ?: "").lowercase() to source.readByteArray()
        }
    }

    private fun nameOf(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).take(12).joinToString("") { "%02x".format(it) } + ".jpg"

    /** Recorta o quadrado do centro e reduz: o arquivo fica leve e aparece na hora. */
    private fun save(bytes: ByteArray): String {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        if (size.outWidth <= 0 || size.outHeight <= 0) throw Http.Failure("Este link não é de uma imagem que a TV abra")
        var sample = 1
        while (minOf(size.outWidth, size.outHeight) / (sample * 2) >= SIDE) sample *= 2
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw Http.Failure("Este link não é de uma imagem que a TV abra")
        val side = minOf(raw.width, raw.height)
        val x = (raw.width - side) / 2
        val y = (raw.height - side) / 2
        val out = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(out).apply {
            drawColor(android.graphics.Color.BLACK)
            drawBitmap(raw, Rect(x, y, x + side, y + side), Rect(0, 0, SIDE, SIDE), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        }
        // o nome vem do conteúdo: adicionar a mesma imagem de novo não duplica
        val name = nameOf(bytes)
        val temp = File(dir, "$name.tmp")
        temp.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        if (!temp.renameTo(File(dir, name))) throw Http.Failure("Sem espaço para guardar a imagem")
        return name
    }
}
