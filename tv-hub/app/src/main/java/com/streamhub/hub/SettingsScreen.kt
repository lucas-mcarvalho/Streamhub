package com.streamhub.hub

import android.app.Activity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
private fun Section(text: String) {
    Text(text, Modifier.padding(start = 4.dp, top = 22.dp, bottom = 8.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
}

/** Uma linha de ajuste: nome, explicação e o valor atual; OK troca o valor (ou abre a tela dele). */
@Composable
fun SettingRow(label: String, value: String?, key: String, hint: String? = null, first: Boolean = false, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().focusMemory(key, first),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.01f),
        colors = ClickableSurfaceDefaults.colors(containerColor = C.surface, focusedContainerColor = C.surface2, contentColor = C.fg, focusedContentColor = C.fg),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, if (panelEnabled) C.fg else MaterialTheme.colorScheme.primary), shape = RoundedCornerShape(12.dp))),
    ) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.titleSmall)
                if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = C.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (value != null) Text(value, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}

private sealed interface Dlg {
    data object Layout : Dlg
    data object Theme : Dlg
    data object TorBoxKey : Dlg
    data object OmdbKey : Dlg
    data object AddAddon : Dlg
    data object Import : Dlg
    data object Restore : Dlg
    data class AddonMenu(val a: Addon) : Dlg
}

@Composable
fun SettingsTab(section: String? = null) {
    val e = LocalEntry.current
    val s = Store.settings
    val activity = LocalContext.current as Activity
    val scope = rememberCoroutineScope()
    var dialog by remember { mutableStateOf<Dlg?>(null) }
    var account by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Store.torboxKey) {
        account = null
        if (Store.torboxKey.isNotBlank()) account = runCatching { TorBox.account(Store.torboxKey).let { "${it.plan}" + (it.expires?.let { d -> " até ${dateBr(d)}" } ?: "") } }
            .getOrElse { "chave recusada ou TorBox fora do ar" }
    }
    fun yn(b: Boolean) = if (b) "Sim" else "Não"

    ProvidePivot(120.dp) {
        LazyColumn(
            state = e.list(section?.let { "settings:$it" } ?: "settings"), modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = if (section == null) 48.dp else 16.dp, end = if (section == null) 160.dp else 20.dp, top = 8.dp, bottom = 120.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (section == null || section == "Reprodução") {
                item { Section("Reprodução") }
                item {
                    SettingRow("Áudio de filmes e séries", if (s.audioVideo == "dub") "Dublado" else "Legendado", "set:audioVideo",
                        "Dublado: versões com áudio em português na frente, sem legenda. Legendado: áudio original com legenda PT-BR.", first = true) {
                        Store.update { it.copy(audioVideo = if (it.audioVideo == "dub") "sub" else "dub") }
                    }
                }
                item {
                    SettingRow("Áudio de animes", if (s.audioAnime == "dub") "Dublado" else "Legendado (japonês)", "set:audioAnime") {
                        Store.update { it.copy(audioAnime = if (it.audioAnime == "dub") "sub" else "dub") }
                    }
                }
                item {
                    SettingRow("Retomar na mesma fonte", yn(s.reuseSource), "set:reuseSource",
                        "Ao voltar ao filme ou episódio, tenta a mesma fonte e dublagem. Se não encontrar, mostra as opções.") {
                        Store.update { it.copy(reuseSource = !it.reuseSource) }
                    }
                }
                item { SettingRow("Próximo episódio automático", yn(s.autoNext), "set:autoNext", "Ao terminar, abre o seguinte com o mesmo addon") { Store.update { it.copy(autoNext = !it.autoNext) } } }
                item { SettingRow("Pular abertura dos animes sozinho", yn(s.autoSkip), "set:autoSkip", "Com os tempos do AniSkip; sem isso aparece o botão \"Pular abertura\"") { Store.update { it.copy(autoSkip = !it.autoSkip) } } }
                item { SettingRow("Fontes de torrent", if (s.torrents) "Ligadas" else "Desligadas", "set:torrents", "Torrents tocam pela própria TV, baixando enquanto você assiste (os do TorBox tocam sempre)") { Store.update { it.copy(torrents = !it.torrents) } } }
                item {
                    SettingRow("Tamanho da legenda", when (s.subtitleSize) { "p" -> "Pequena"; "g" -> "Grande"; else -> "Média" }, "set:subs") {
                        Store.update { it.copy(subtitleSize = when (it.subtitleSize) { "p" -> "m"; "m" -> "g"; else -> "p" }) }
                    }
                }
                item { SettingRow("Traduzir as sinopses dos animes", yn(s.translate), "set:translate") { Store.update { it.copy(translate = !it.translate) } } }
            }
            if (section == null || section == "Aparência") {
                item { Section("Aparência") }
                item {
                    SettingRow("Interface da tela inicial", HomeLayout.from(s.ui).title, "set:ui",
                        "Escolha o visual deste perfil. Use as setas para comparar e OK para aplicar.") {
                        dialog = Dlg.Layout
                    }
                }
                item {
                    SettingRow("Tema de fundo", Background.from(s.theme, s.ui).label, "set:theme",
                        "Escolha a cor de fundo deste perfil ou acompanhe o tema da TV.") { dialog = Dlg.Theme }
                }
                item {
                    SettingRow("Tela de fontes", SourcesLayout.from(s.sources).title, "set:sources",
                        "Painel: addons em abas e a descrição completa de cada fonte. Clássica: filtros à esquerda e lista compacta.") {
                        Store.update { it.copy(sources = SourcesLayout.from(it.sources).next().id) }
                    }
                }
                item {
                    SettingRow("Cor de destaque", ACCENTS.firstOrNull { it.id == s.accent }?.name ?: "Menta", "set:accent") {
                        val i = ACCENTS.indexOfFirst { it.id == s.accent }
                        Store.update { it.copy(accent = ACCENTS[(i + 1) % ACCENTS.size].id) }
                    }
                }

                if (section == "Aparência") {
                    item { SettingRow("Cartazes por linha", s.panelColumns.toString(), "set:columns", "Escolha de 5 a 8 cartazes por linha.") {
                        Store.update { it.copy(panelColumns = if (it.panelColumns >= 8) 5 else it.panelColumns + 1) }
                    } }
                    item { SettingRow("Relógio", yn(s.panelClock), "set:clock") { Store.update { it.copy(panelClock = !it.panelClock) } } }
                    item { SettingRow("Efeito de fundo", if (s.panelMist) "Nebulosa" else "Liso", "set:mist") { Store.update { it.copy(panelMist = !it.panelMist) } } }
                }
            }
            if (section == null || section == "TorBox") {
                item { Section("TorBox") }
                item {
                    SettingRow("Chave do TorBox", if (Store.torboxKey.isBlank()) "Não configurada" else account ?: "Conferindo…", "set:torbox",
                        "Os torrents que já estão no TorBox (⚡) tocam na hora, por link direto. A chave fica só nesta TV.") { dialog = Dlg.TorBoxKey }
                }

                item {
                    SettingRow("Rotten Tomatoes (chave do OMDb)", if (Store.omdbKey.isBlank()) "Não configurada" else "Ligada", "set:omdb",
                        "Mostra a nota do Rotten Tomatoes ao lado da do IMDb nos filmes e séries. Chave grátis em omdbapi.com/apikey.aspx; fica só nesta TV.") { dialog = Dlg.OmdbKey }
                }
            }
            if (section == null || section == "Addons") {
                item { Section("Addons") }
                item {
                    SettingRow("Importar do StreamHub do PC", null, "set:import",
                        "Copia os addons do site (FrostStream, Torrentio TB, Comet…) pela rede de casa, com o seu login") { dialog = Dlg.Import }
                }
                item { SettingRow("Adicionar addon pelo link", null, "set:addaddon", "Link do manifest (https://…/manifest.json ou stremio://…)") { dialog = Dlg.AddAddon } }
                items(Addons.list, key = { it.url }) { a ->
                    val where = when (a.scope) { Scope.ANIME -> "animes"; Scope.VIDEO -> "filmes e séries"; Scope.ALL -> "tudo" }
                    val what = listOfNotNull(if (a.has("stream")) "fontes" else null, if (a.catalogs.isNotEmpty()) "catálogos" else null, if (a.has("subtitles")) "legendas" else null).joinToString(", ")
                    SettingRow(a.name, if (a.enabled) "Ligado" else "Desligado", "addon:${a.url}", "$what · usado em $where") { dialog = Dlg.AddonMenu(a) }
                }
            }
            if (section == null || section == "Backup") {
                item { Section("Backup") }
                item { BackupRow() }
                item {
                    SettingRow("Recuperar dados", null, "set:restore", "Traz de volta a cópia de uma instalação anterior. Nada do que já está no app é apagado.") { dialog = Dlg.Restore }
                }
            }
            if (section == null || section == "Sobre") {
                item { Section("Sobre") }
                item {
                    val st = Updates.state
                    val value = when (st) {
                        is Updates.State.Checking -> "Procurando…"
                        is Updates.State.None -> "Você tem a mais nova"
                        is Updates.State.Available -> "Instalar a ${st.r.version}"
                        is Updates.State.Downloading -> "Baixando ${if (st.total > 0) st.done * 100 / st.total else 0}%"
                        is Updates.State.Ready -> "Abrindo o instalador…"
                        is Updates.State.Permission -> "Permita e aperte de novo"
                        is Updates.State.Error -> "Erro: ${st.message}"
                        else -> "Procurar"
                    }
                    val hint = when (st) {
                        is Updates.State.Available -> st.r.notes.lines().firstOrNull { it.isNotBlank() }?.take(140)
                        is Updates.State.Permission -> "Na tela que abriu, permita instalar apps do StreamHub TV e volte"
                        else -> "Versão instalada: ${Updates.current}. A TV procura sozinha a cada 12 horas."
                    }
                    SettingRow("Atualização do app", value, "set:update", hint) {
                        scope.launch {
                            when (st) {
                                is Updates.State.Available -> Updates.install(activity, st.r)
                                is Updates.State.Permission -> Updates.install(activity, st.r)
                                is Updates.State.Ready -> Updates.install(activity, st.r)
                                is Updates.State.Error -> if (st.r != null) Updates.install(activity, st.r) else Updates.check(force = true)
                                else -> Updates.check(force = true)
                            }
                        }
                    }
                }
                item {
                    SettingRow("Limpar o cache", null, "set:cache", "Catálogos e imagens guardados; as listas e preferências ficam") {
                        Http.clearDisk(); RowCache.clear()
                        coil3.SingletonImageLoader.get(activity).let { it.memoryCache?.clear(); it.diskCache?.clear() }
                    }
                }
                item {
                    Text("TV: resolução máxima ${if (Device.maxResolution >= 2160) "4K" else "${Device.maxResolution}p"} · HEVC ${if (Device.hevc) "sim" else "não"} · Dolby Vision ${if (Device.dolbyVision) "sim" else "não"}",
                        Modifier.padding(top = 18.dp), style = MaterialTheme.typography.bodySmall, color = C.muted)
                }
            }

        }
    }

    when (val d = dialog) {
        Dlg.Theme -> BackgroundPicker(Background.from(s.theme, s.ui), onClose = { dialog = null }) {
            Store.update { old -> old.copy(theme = it.id) }
            dialog = null
        }
        Dlg.Layout -> LayoutPicker(HomeLayout.from(s.ui), onClose = { dialog = null }) { layout ->
            dialog = null
            if (layout.id != s.ui) {
                if (layout == HomeLayout.PANEL) e.panelSelections[7] = "Aparência"
                e.restore = true
                Store.update { it.copy(ui = layout.id) }
            }
        }
        Dlg.TorBoxKey -> TorBoxDialog { dialog = null }
        Dlg.OmdbKey -> OmdbDialog { dialog = null }
        Dlg.AddAddon -> AddAddonDialog { dialog = null }
        Dlg.Import -> ImportDialog { dialog = null }
        Dlg.Restore -> RestoreDialog(welcome = false) { dialog = null }
        is Dlg.AddonMenu -> AddonDialog(d.a) { dialog = null }
        null -> {}
    }
}

@Composable
fun TvDialog(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.width(620.dp).clip(RoundedCornerShape(16.dp)).background(C.surface).padding(28.dp)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, color = C.fg)
            Spacer(Modifier.height(14.dp))
            content()
        }
    }
}

@Composable
internal fun firstFocus(): FocusRequester {
    val f = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(60); runCatching { f.requestFocus() } }
    return f
}

@Composable
private fun TorBoxDialog(onClose: () -> Unit) {
    var key by remember { mutableStateOf(Store.torboxKey) }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val f = firstFocus()
    val save = remember { FocusRequester() }
    TvDialog("Chave do TorBox", onClose) {
        Text("Em torbox.app → Settings → API Key. A chave fica só nesta TV.", color = C.muted, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(12.dp))
        TvTextField(key, { key = it }, "Cole ou digite a chave", Modifier.fillMaxWidth().focusRequester(f), password = true, down = save)
        msg?.let { Text(it, Modifier.padding(top = 10.dp), color = if (it.startsWith("Pronto")) C.good else C.bad) }
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = {
                if (busy) return@Button
                busy = true; msg = null
                scope.launch {
                    runCatching { TorBox.account(key.trim()) }
                        .onSuccess { Store.setTorbox(key); msg = "Pronto: plano ${it.plan}"; delay(900); onClose() }
                        .onFailure { msg = Http.friendly(it) }
                    busy = false
                }
            }, modifier = Modifier.focusRequester(save)) { Text(if (busy) "Conferindo…" else "Salvar") }
            if (Store.torboxKey.isNotBlank()) OutlinedButton(onClick = { Store.setTorbox(""); onClose() }) { Text("Remover a chave") }
            OutlinedButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}

@Composable
private fun OmdbDialog(onClose: () -> Unit) {
    var key by remember { mutableStateOf(Store.omdbKey) }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val f = firstFocus()
    val save = remember { FocusRequester() }
    TvDialog("Chave do OMDb (Rotten Tomatoes)", onClose) {
        Text("Crie a chave grátis em omdbapi.com/apikey.aspx (chega por e-mail). Ela fica só nesta TV.", color = C.muted, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(12.dp))
        TvTextField(key, { key = it }, "Cole ou digite a chave", Modifier.fillMaxWidth().focusRequester(f), password = true, down = save)
        msg?.let { Text(it, Modifier.padding(top = 10.dp), color = if (it.startsWith("Pronto")) C.good else C.bad) }
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = {
                if (busy) return@Button
                busy = true; msg = null
                scope.launch {
                    runCatching { Ratings.check(key.trim()) }
                        .onSuccess { err -> if (err == null) { Store.setOmdb(key); msg = "Pronto: a nota do Rotten Tomatoes já aparece"; delay(900); onClose() } else msg = err }
                        .onFailure { msg = Http.friendly(it) }
                    busy = false
                }
            }, modifier = Modifier.focusRequester(save)) { Text(if (busy) "Conferindo…" else "Salvar") }
            if (Store.omdbKey.isNotBlank()) OutlinedButton(onClick = { Store.setOmdb(""); onClose() }) { Text("Remover a chave") }
            OutlinedButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}

@Composable
private fun AddAddonDialog(onClose: () -> Unit) {
    var url by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val f = firstFocus()
    val add = remember { FocusRequester() }
    TvDialog("Adicionar addon", onClose) {
        TvTextField(url, { url = it }, "https://…/manifest.json", Modifier.fillMaxWidth().focusRequester(f), uri = true, down = add)
        msg?.let { Text(it, Modifier.padding(top = 10.dp), color = C.bad) }
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = {
                if (busy) return@Button
                busy = true; msg = null
                scope.launch {
                    runCatching { Addons.verify(url) }.onSuccess { Addons.add(it); onClose() }.onFailure { msg = Http.friendly(it) }
                    busy = false
                }
            }, modifier = Modifier.focusRequester(add)) { Text(if (busy) "Conferindo…" else "Adicionar") }
            OutlinedButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}

@Composable
private fun AddonDialog(a: Addon, onClose: () -> Unit) {
    val f = firstFocus()
    TvDialog(a.name, onClose) {
        a.manifest.str("description")?.let { Text(it, color = C.muted, style = MaterialTheme.typography.bodyMedium, maxLines = 4) }
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { Addons.toggle(a); onClose() }, modifier = Modifier.focusRequester(f)) { Text(if (a.enabled) "Desligar" else "Ligar") }
            OutlinedButton(onClick = { Addons.remove(a); onClose() }) { Text("Remover") }
            OutlinedButton(onClick = onClose) { Text("Voltar") }
        }
    }
}

/** Importa os addons do StreamHub do PC: acha o servidor na rede, pede o login e copia a lista. */
@Composable
private fun ImportDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf(Store.string("web.server") ?: "") }
    var user by remember { mutableStateOf(Store.string("web.user") ?: "") }
    var pass by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var ok by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val f = firstFocus()
    val userF = remember { FocusRequester() }
    val passF = remember { FocusRequester() }
    val go = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (server.isBlank()) {
            msg = "Procurando o StreamHub na rede…"
            val found = runCatching { WebImport.find(ctx) }.getOrDefault(emptyList())
            if (server.isBlank()) server = found.firstOrNull() ?: ""
            msg = if (found.isEmpty()) "Não achei o StreamHub na rede: digite o endereço do PC (ex.: 192.168.0.10)" else null
        }
    }
    TvDialog("Importar addons do StreamHub do PC", onClose) {
        Text("Os mesmos addons do site, com a configuração de cada um. Os links ficam só nesta TV.", color = C.muted, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(12.dp))
        TvTextField(server, { server = it }, "Endereço do StreamHub (ex.: 192.168.0.10)", Modifier.fillMaxWidth().focusRequester(f), uri = true, down = userF)
        Spacer(Modifier.height(10.dp))
        TvTextField(user, { user = it }, "Usuário do site", Modifier.fillMaxWidth().focusRequester(userF), down = passF)
        Spacer(Modifier.height(10.dp))
        TvTextField(pass, { pass = it }, "Senha do site", Modifier.fillMaxWidth().focusRequester(passF), password = true, down = go)
        msg?.let { Text(it, Modifier.padding(top = 10.dp), color = if (ok) C.good else C.muted, style = MaterialTheme.typography.bodyMedium) }
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = {
                if (busy) return@Button
                if (ok) { onClose(); return@Button }
                val base = WebImport.normalize(server)
                if (base == null) { msg = "Digite o endereço do PC"; return@Button }
                busy = true; msg = "Importando…"
                scope.launch {
                    runCatching { WebImport.run(base, user.trim(), pass) }
                        .onSuccess { r ->
                            Store.putString("web.server", base); Store.putString("web.user", user.trim())
                            ok = true
                            msg = buildString {
                                append(if (r.added.isEmpty()) "Nenhum addon novo." else "Adicionados: ${r.added.joinToString(", ")}.")
                                if (r.skipped.isNotEmpty()) append(" Já estavam: ${r.skipped.joinToString(", ")}.")
                                if (r.failed.isNotEmpty()) append(" Fora do ar agora: ${r.failed.joinToString(", ")}.")
                            }
                        }
                        .onFailure { msg = Http.friendly(it) }
                    busy = false
                }
            }, modifier = Modifier.focusRequester(go)) { Text(if (busy) "Importando…" else if (ok) "Fechar" else "Importar") }
            if (!ok) OutlinedButton(onClick = {
                scope.launch {
                    msg = "Procurando o StreamHub na rede…"
                    val found = runCatching { WebImport.find(ctx) }.getOrDefault(emptyList())
                    found.firstOrNull()?.let { server = it }
                    msg = if (found.isEmpty()) "Não achei o StreamHub na rede: o PC está ligado e na mesma rede?" else "Achei: ${found.joinToString(", ")}"
                }
            }) { Text("Procurar na rede") }
            if (!ok) OutlinedButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}

@Composable
private fun LayoutPicker(current: HomeLayout, onClose: () -> Unit, choose: (HomeLayout) -> Unit) {
    TvDialog("Interface da tela inicial", onClose) {
        val focus = firstFocus()
        HomeLayout.entries.forEach { layout ->
            val selected = layout == current
            Surface(
                onClick = { choose(layout) },
                modifier = Modifier.fillMaxWidth().then(if (selected) Modifier.focusRequester(focus) else Modifier),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = C.base, contentColor = C.fg,
                    focusedContainerColor = MaterialTheme.colorScheme.primary,
                    focusedContentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.015f),
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
            ) {
                Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
                    Text(layout.title + if (selected) "   ✓ Em uso" else "", style = MaterialTheme.typography.titleMedium)
                    Text(layout.description, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun BackgroundPicker(current: Background, onClose: () -> Unit, choose: (Background) -> Unit) {
    TvDialog("Tema de fundo", onClose) {
        val focus = firstFocus()
        val darkSystem = isSystemInDarkTheme()
        Background.entries.forEach { mode ->
            val colors = palette(mode, darkSystem)
            val selected = mode == current
            val shape = RoundedCornerShape(9.dp)
            Surface(
                onClick = { choose(mode) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    .then(if (selected) Modifier.focusRequester(focus) else Modifier),
                shape = ClickableSurfaceDefaults.shape(shape),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.015f),
                border = ClickableSurfaceDefaults.border(
                    focusedBorder = Border(BorderStroke(2.dp, MaterialTheme.colorScheme.primary), shape = shape)),
                colors = ClickableSurfaceDefaults.colors(containerColor = C.base, focusedContainerColor = C.surface2,
                    contentColor = C.fg, focusedContentColor = C.fg),
            ) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(Modifier.size(72.dp, 41.dp).clip(shape).background(colors.base).border(1.dp, C.line, shape),
                        contentAlignment = Alignment.Center) {
                        Text("Aa", color = colors.fg, style = MaterialTheme.typography.titleMedium)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(mode.label, style = MaterialTheme.typography.titleMedium)
                        Text(mode.hint, color = C.muted, style = MaterialTheme.typography.bodySmall)
                    }
                    if (selected) Text("✓ Em uso", color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
