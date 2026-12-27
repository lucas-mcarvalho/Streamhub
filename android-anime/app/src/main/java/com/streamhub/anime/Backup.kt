package com.streamhub.anime

import android.Manifest
import android.app.ActivityManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Backup dos dados do app (listas, histórico, progresso e ajustes), usado pelos três apps. Ao sair, uma cópia vai para
 * `Documentos/StreamHub`, pasta que o Android não apaga ao desinstalar. Cada app monta e junta os próprios dados; aqui
 * fica só o arquivo: um JSON compactado (gzip). Chaves (TorBox, OMDb, links pessoais de addons) não entram, porque
 * outros apps podem ler essa pasta. Não há o que ajustar nem exportar: a única opção nos ajustes é apagar tudo ([wipe]).
 */
object Backup {
    const val FORMAT = 1
    const val FOLDER = "StreamHub"
    private const val MIME = "application/octet-stream"
    private const val EXT = ".shbak"
    private const val TAG = "Backup"
    /** Um backup normal tem poucos MB: acima disso o arquivo não é nosso. */
    private const val LIMIT = 64 * 1024 * 1024

    class Failure(message: String) : Exception(message)

    /** Dados desta instalação (onde está a cópia), que não entram no backup. */
    private fun device(ctx: Context) = ctx.getSharedPreferences("device", Context.MODE_PRIVATE)

    private fun prefix(pkg: String) = when (pkg) {
        "com.streamhub.hub" -> "StreamHub-TV"
        "com.streamhub.filmes" -> "Filmes-e-Series"
        else -> "Animes"
    } + "-backup"

    private fun fileName(ctx: Context) = "${prefix(ctx.packageName)}-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}$EXT"

    // ------------------------------------------------------------------ formato do arquivo

    fun encode(app: String, version: String, data: JSONObject, createdAt: Long): ByteArray {
        val text = JSONObject().put("format", FORMAT).put("app", app).put("version", version).put("createdAt", createdAt).put("data", data).toString()
        return ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.toByteArray()) } }.toByteArray()
    }

    /** Lê o arquivo e confere se é um backup deste app. Devolve o conteúdo inteiro (os dados ficam em "data"). */
    fun decode(app: String, input: InputStream): JSONObject {
        val o = try {
            val out = ByteArrayOutputStream()
            GZIPInputStream(input).use { gz ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = gz.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    check(out.size() <= LIMIT)
                }
            }
            JSONObject(String(out.toByteArray(), Charsets.UTF_8)).also { it.getJSONObject("data"); it.getInt("format") }
        } catch (_: Exception) {
            throw Failure("Este arquivo não é um backup do StreamHub ou está danificado.")
        }
        if (o.getInt("format") > FORMAT) throw Failure("Este backup é de uma versão mais nova do app. Atualize o app e tente de novo.")
        if (o.optString("app") != app) throw Failure("Este backup é de outro app. Escolha um arquivo que comece com “${prefix(app)}”.")
        return o
    }

    private fun version(ctx: Context) = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""

    fun read(ctx: Context, uri: Uri): JSONObject =
        (ctx.contentResolver.openInputStream(uri) ?: throw Failure("Não foi possível abrir o arquivo.")).use { decode(ctx.packageName, it) }

    // ------------------------------------------------------------------ cópia automática

    /** Até o Android 10 a pasta Documentos é usada direto e pede permissão; do 11 em diante o app grava nela sem pedir. */
    private val direct get() = Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q

    fun needsPermission(ctx: Context) = direct &&
        ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED

    /** Se é hora de pedir a permissão sozinho: uma vez por instalação. */
    fun takePermissionPrompt(ctx: Context): Boolean {
        if (!needsPermission(ctx) || device(ctx).getBoolean("asked", false)) return false
        device(ctx).edit().putBoolean("asked", true).apply()
        return true
    }

    /** Os dados estão sendo apagados: nada mais é gravado até o Android fechar o app. */
    private var wiping = false

    /** Atualiza a cópia em `Documentos/StreamHub`, se algo mudou. Nunca lança: na próxima saída ele tenta de novo. */
    @Synchronized
    fun autoSave(ctx: Context, data: JSONObject) {
        if (wiping || needsPermission(ctx)) return
        val d = device(ctx)
        try {
            val hash = MessageDigest.getInstance("SHA-256").digest(data.toString().toByteArray()).joinToString("") { "%02x".format(it) }
            val current = d.getString("uri", null)?.let(Uri::parse)
            if (current != null && hash == d.getString("hash", null) && exists(ctx, current)) return
            val bytes = encode(ctx.packageName, version(ctx), data, System.currentTimeMillis())
            val uri = current?.takeIf { exists(ctx, it) && write(ctx, it, bytes) }
                ?: newFile(ctx).also { if (!write(ctx, it, bytes)) throw Failure("sem acesso à pasta Documentos") }
            d.edit().putString("uri", uri.toString()).putString("hash", hash).apply()
        } catch (e: Exception) {
            Log.w(TAG, "Backup automático falhou", e)
        }
    }

    private fun exists(ctx: Context, uri: Uri) =
        runCatching { ctx.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false }.getOrDefault(false)

    private fun write(ctx: Context, uri: Uri, bytes: ByteArray): Boolean = runCatching {
        if (uri.scheme == "file") {
            // troca o arquivo inteiro de uma vez: se o Android matar o app no meio, o backup anterior continua lá
            val f = File(uri.path!!)
            val tmp = File(f.path + ".tmp")
            tmp.writeBytes(bytes)
            tmp.renameTo(f)
        } else ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } != null
    }.getOrDefault(false)

    /** Cada instalação tem o seu arquivo: o da instalação anterior fica como estava. */
    private fun newFile(ctx: Context): Uri {
        val name = fileName(ctx)
        if (direct) {
            val dir = folder().apply { mkdirs() }
            return Uri.fromFile(generateSequence(1) { it + 1 }.map { File(dir, if (it == 1) name else name.removeSuffix(EXT) + " ($it)$EXT") }.first { !it.exists() })
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, MIME)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/$FOLDER")
        }
        return ctx.contentResolver.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: throw Failure("não foi possível criar o arquivo")
    }

    @Suppress("DEPRECATION")
    private fun folder() = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), FOLDER)

    /**
     * O arquivo recuperado passa a ser o desta instalação: a pasta fica com um arquivo só, e [wipe] consegue apagá-lo.
     * Vale só para o que está em `Documentos/StreamHub`; de outro lugar (Download, Google Drive) o app só lê.
     */
    fun adopt(ctx: Context, uri: Uri) {
        if (device(ctx).contains("uri")) return
        runCatching {
            if (uri.authority != "com.android.externalstorage.documents" || !DocumentsContract.getDocumentId(uri).startsWith("primary:Documents/$FOLDER/")) return
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            device(ctx).edit().putString("uri", uri.toString()).remove("hash").apply()
        }.onFailure { Log.w(TAG, "O arquivo recuperado não pôde ser reaproveitado", it) }
    }

    // ------------------------------------------------------------------ apagar tudo

    /**
     * Apaga as cópias deste app em `Documentos/StreamHub` e todos os dados dele, como "Limpar dados" nas configurações
     * do Android, que fecha o app em seguida. As cópias de instalações anteriores só saem se o app puder vê-las.
     */
    @Synchronized
    fun wipe(ctx: Context) {
        wiping = true
        try {
            device(ctx).getString("uri", null)?.let(Uri::parse)?.let { uri ->
                if (exists(ctx, uri) && !delete(ctx, uri)) throw Failure("A cópia em Documentos/$FOLDER não pôde ser apagada. Nada mais foi apagado.")
            }
            if (canSearch(ctx)) copies(ctx, folder()).forEach { it.delete() }
            if (!ctx.getSystemService(ActivityManager::class.java).clearApplicationUserData()) throw Failure("O Android não deixou apagar os dados do app.")
        } catch (e: Exception) {
            wiping = false
            throw e
        }
    }

    private fun delete(ctx: Context, uri: Uri): Boolean = runCatching {
        when {
            uri.scheme == "file" -> File(uri.path!!).delete()
            DocumentsContract.isDocumentUri(ctx, uri) -> DocumentsContract.deleteDocument(ctx.contentResolver, uri)
            else -> ctx.contentResolver.delete(uri, null, null) > 0
        }
    }.getOrDefault(false)

    // ------------------------------------------------------------------ achar os backups sozinho (TV, que não tem seletor de arquivos)

    /** Se o app consegue ler os arquivos de uma instalação anterior sem a pessoa apontar cada um. */
    fun canSearch(ctx: Context) = if (direct) !needsPermission(ctx) else Environment.isExternalStorageManager()

    private fun copies(ctx: Context, dir: File) =
        dir.listFiles { f -> f.name.startsWith(prefix(ctx.packageName)) && f.name.contains(EXT) && !f.name.endsWith(".tmp") }.orEmpty().toList()

    /** Os backups deste app em Documentos/StreamHub e em Download, do mais novo ao mais antigo, já lidos e conferidos. */
    @Suppress("DEPRECATION")
    fun search(ctx: Context): List<JSONObject> =
        listOf(folder(), Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS))
            .flatMap { copies(ctx, it) }
            .sortedByDescending { it.lastModified() }.take(8)
            .mapNotNull { f -> runCatching { f.inputStream().use { decode(ctx.packageName, it) } }.getOrNull() }
            .sortedByDescending { it.optLong("createdAt") }
}
