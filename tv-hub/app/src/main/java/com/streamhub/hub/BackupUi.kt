package com.streamhub.hub

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION
import android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import com.streamhub.anime.Backup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private fun dateTime(at: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale("pt", "BR")).format(Date(at))

/** Ajustes → Apagar todos os dados: inclusive a cópia em Documentos/StreamHub, depois de confirmar. */
@Composable
internal fun WipeDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun wipe() {
        if (working) return
        working = true
        error = null
        scope.launch {
            // dando certo, o Android fecha o app
            withContext(Dispatchers.IO) { runCatching { Backup.wipe(ctx.applicationContext) } }.onFailure {
                error = it.message ?: "Não deu para apagar"
                working = false
            }
        }
    }
    TvDialog("Apagar todos os dados?", { if (!working) onClose() }) {
        val f = firstFocus()
        Text(
            if (working) "Apagando…" else "Perfis, listas, histórico, ajustes, addons, chaves e a cópia em Documentos/StreamHub serão apagados. Não dá para desfazer. O app vai fechar.",
            Modifier.padding(bottom = 18.dp), color = C.muted, style = MaterialTheme.typography.bodyMedium,
        )
        error?.let { Text(it, Modifier.padding(bottom = 18.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        // o foco começa em Cancelar: um OK a mais no controle não apaga nada
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { if (!working) onClose() }, modifier = Modifier.focusRequester(f)) { Text("Cancelar") }
            OutlinedButton(onClick = { wipe() }) { Text("Apagar tudo") }
        }
    }
}

private sealed interface Step {
    data object Ask : Step
    data object Permission : Step
    data object Working : Step
    data class Choose(val files: List<JSONObject>) : Step
    data class Done(val addAgain: List<String>) : Step
    data class Failed(val message: String) : Step
}

/**
 * Recuperar os dados de uma instalação anterior. A TV não tem seletor de arquivos: o app procura sozinho em
 * Documentos/StreamHub, depois que a pessoa libera o acesso. Aparece só na primeira abertura, com "Começar do zero".
 */
@Composable
internal fun RestoreDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<Step>(Step.Ask) }
    var noScreen by remember { mutableStateOf(false) }

    fun search() {
        if (!Backup.canSearch(ctx)) { step = Step.Permission; return }
        step = Step.Working
        scope.launch { step = Step.Choose(withContext(Dispatchers.IO) { Backup.search(ctx) }) }
    }
    val storage = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { search() }
    // ao voltar da tela de permissão da TV, continua sozinho
    val screen = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { if (Backup.canSearch(ctx)) search() }
    fun allow() {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) { storage.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE); return }
        val app = Intent(ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + ctx.packageName))
        noScreen = runCatching { screen.launch(app) }.recoverCatching { screen.launch(Intent(ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }.isFailure
    }
    fun restore(file: JSONObject) {
        step = Step.Working
        scope.launch {
            step = withContext(Dispatchers.IO) { runCatching { HubBackup.restore(file) } }
                .fold({ Step.Done(it) }, { Step.Failed(it.message ?: "Não deu para recuperar") })
        }
    }

    // com os dados já gravados, só resta reabrir
    val close = { if (step is Step.Done) HubBackup.restart(ctx) else if (step != Step.Working) onClose() }
    TvDialog(if (step is Step.Done) "Dados recuperados" else "Já usava o StreamHub TV?", close) {
        // cada passo começa com o foco no primeiro botão
        key(step) {
            val f = firstFocus()
            Column {
                @Composable fun Say(text: String) = Text(text, Modifier.padding(bottom = 18.dp), color = C.muted, style = MaterialTheme.typography.bodyMedium)
                @Composable fun Buttons(content: @Composable () -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { content() }
                when (val s = step) {
                    Step.Ask -> {
                        Say("Recupere os perfis, as listas, o histórico e os ajustes da instalação anterior.")
                        Buttons {
                            Button(onClick = { search() }, modifier = Modifier.focusRequester(f)) { Text("Recuperar") }
                            OutlinedButton(onClick = { Store.restoreAnswered(); onClose() }) { Text("Começar do zero") }
                        }
                    }
                    Step.Permission -> {
                        Say("O Android só deixa ler a cópia da instalação anterior com a sua permissão. Na próxima tela, ache StreamHub TV na lista, ligue o acesso aos arquivos e aperte Voltar. Depois de recuperar, você pode tirar a permissão.")
                        if (noScreen) Say("Esta TV não abriu a tela sozinha: vá em Configurações → Apps → Acesso especial → Acesso a todos os arquivos, permita o StreamHub TV e volte aqui.")
                        Buttons {
                            Button(onClick = { if (Backup.canSearch(ctx)) search() else allow() }, modifier = Modifier.focusRequester(f)) { Text(if (noScreen) "Já permiti" else "Continuar") }
                            OutlinedButton(onClick = onClose) { Text("Agora não") }
                        }
                    }
                    Step.Working -> Say("Um momento…")
                    is Step.Choose -> if (s.files.isEmpty()) {
                        Say("Não achei nenhuma cópia em Documentos/StreamHub. Se ela está em outro aparelho, copie o arquivo “StreamHub-TV-backup” para essa pasta ou para Download.")
                        Buttons {
                            Button(onClick = { search() }, modifier = Modifier.focusRequester(f)) { Text("Procurar de novo") }
                            OutlinedButton(onClick = { Store.restoreAnswered(); onClose() }) { Text("Começar do zero") }
                        }
                    } else {
                        Say("Escolha a cópia:")
                        s.files.take(4).forEachIndexed { i, file ->
                            val (profiles, titles) = remember(file) { HubBackup.summary(file.getJSONObject("data")) }
                            Button(onClick = { restore(file) }, modifier = Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(f) else Modifier)) {
                                Text("${dateTime(file.optLong("createdAt"))} · ${if (profiles == 1) "1 perfil" else "$profiles perfis"} · ${if (titles == 1) "1 título" else "$titles títulos"}")
                            }
                            Spacer(Modifier.height(10.dp))
                        }
                        OutlinedButton(onClick = onClose) { Text("Cancelar") }
                    }
                    is Step.Done -> {
                        Say("Perfis, listas, histórico e ajustes voltaram. Se você usa o TorBox, ponha a chave de novo em Ajustes → TorBox.")
                        if (s.addAgain.isNotEmpty()) Say("Addons de link pessoal para adicionar de novo: ${s.addAgain.joinToString(", ")}.")
                        Buttons { Button(onClick = { HubBackup.restart(ctx) }, modifier = Modifier.focusRequester(f)) { Text("Reabrir o app") } }
                    }
                    is Step.Failed -> {
                        Say(s.message)
                        Buttons { Button(onClick = onClose, modifier = Modifier.focusRequester(f)) { Text("Fechar") } }
                    }
                }
            }
        }
    }
}
