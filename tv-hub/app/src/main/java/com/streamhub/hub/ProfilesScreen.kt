package com.streamhub.hub

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.streamhub.anime.R
import kotlinx.coroutines.delay

/** Avatar pronto: um bicho, símbolo ou personagem original sobre um fundo em degradê (sem imagens de terceiros). */
@Immutable
data class Avatar(val emoji: String, val from: Color, val to: Color, val art: Int? = null)

val AVATARS = listOf(
    Avatar("🦊", Color(0xFFF97316), Color(0xFF9A3412)), Avatar("🐼", Color(0xFF64748B), Color(0xFF1E293B)),
    Avatar("🐯", Color(0xFFF59E0B), Color(0xFFB91C1C)), Avatar("🐸", Color(0xFF22C55E), Color(0xFF14532D)),
    Avatar("🐙", Color(0xFFA855F7), Color(0xFF581C87)), Avatar("🦁", Color(0xFFFACC15), Color(0xFFA16207)),
    Avatar("🐧", Color(0xFF38BDF8), Color(0xFF1E3A8A)), Avatar("🐨", Color(0xFF94A3B8), Color(0xFF334155)),
    Avatar("🦄", Color(0xFFF472B6), Color(0xFF7E22CE)), Avatar("🐲", Color(0xFF10B981), Color(0xFF064E3B)),
    Avatar("🐱", Color(0xFFFB7185), Color(0xFF9F1239)), Avatar("🐶", Color(0xFFD97706), Color(0xFF78350F)),
    Avatar("🚀", Color(0xFF6366F1), Color(0xFF1E1B4B)), Avatar("👾", Color(0xFF8B5CF6), Color(0xFF3B0764)),
    Avatar("🎮", Color(0xFF0EA5E9), Color(0xFF0C4A6E)), Avatar("⚡", Color(0xFFEAB308), Color(0xFFE50914)),
    // novos sempre no fim: o perfil guarda a posição nesta lista
    Avatar("", Color(0xFF5B3FD6), Color(0xFF1E1450), R.drawable.avatar_coruja),
    Avatar("", Color(0xFF0E7490), Color(0xFF082F49), R.drawable.avatar_cometa),
    Avatar("", Color(0xFFF59E0B), Color(0xFF7C2D12), R.drawable.avatar_robo),
    Avatar("", Color(0xFF312E81), Color(0xFF0B1026), R.drawable.avatar_astronauta),
    Avatar("", Color(0xFF14B8A6), Color(0xFF134E4A), R.drawable.avatar_ninja),
    Avatar("", Color(0xFF2563EB), Color(0xFF172554), R.drawable.avatar_cavaleiro),
    Avatar("", Color(0xFFDC2626), Color(0xFF450A0A), R.drawable.avatar_pirata),
    Avatar("", Color(0xFFDB2777), Color(0xFF4A044E), R.drawable.avatar_maga),
    Avatar("", Color(0xFF7F1D1D), Color(0xFF1C0A0A), R.drawable.avatar_vampiro),
    Avatar("", Color(0xFF0284C7), Color(0xFF0C2E4E), R.drawable.avatar_viking),
    Avatar("", Color(0xFF84CC16), Color(0xFF1A2E05), R.drawable.avatar_alien),
    Avatar("", Color(0xFFEA580C), Color(0xFF431407), R.drawable.avatar_samurai),
    Avatar("", Color(0xFF4F46E5), Color(0xFF111033), R.drawable.avatar_fantasma),
    Avatar("", Color(0xFFCA8A04), Color(0xFF3F2A04), R.drawable.avatar_mumia),
    Avatar("", Color(0xFF0F766E), Color(0xFF052E2B), R.drawable.avatar_detetive),
    Avatar("", Color(0xFF7C3AED), Color(0xFF1E0B3B), R.drawable.avatar_abobora),
)

@Composable
fun AvatarView(index: Int, size: Dp, modifier: Modifier = Modifier) {
    val a = AVATARS[index.mod(AVATARS.size)]
    Box(
        modifier.size(size).clip(RoundedCornerShape(size * 0.24f)).background(Brush.linearGradient(listOf(a.from, a.to))),
        contentAlignment = Alignment.Center,
    ) {
        if (a.art != null) Image(painterResource(a.art), null, Modifier.fillMaxSize())
        else Text(a.emoji, fontSize = (size.value * 0.5f).sp)
    }
}

/** Entra no perfil e abre a tela inicial dele. */
private fun enter(p: Profile) {
    Store.select(p)
    Nav.stack.clear()
    Nav.stack.add(Entry(Screen.Home))
}

/** "Quem está assistindo?": a primeira tela do app, e a do avatar no menu lateral. */
@Composable
fun ProfilesScreen() {
    val activity = LocalContext.current as Activity
    var managing by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Profile?>(null) }
    BackHandler {
        when {
            managing -> managing = false
            Nav.stack.size > 1 -> Nav.pop()
            else -> activity.finish()
        }
    }
    val compact = panelEnabled
    Box(
        if (compact) Modifier.fillMaxSize().nightSky(Store.settings.panelMist) else if (C.amoled) Modifier.fillMaxSize().background(C.base) else Modifier.fillMaxSize().background(Brush.radialGradient(listOf(C.surface, C.base), radius = 1400f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (!compact) Lume(if (managing) Pose.POINT else Pose.WAVE, 86.dp)
                Column {
                    if (!compact && !cinemaEnabled) Text("STREAMHUB", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
                    Text(if (managing) "Gerenciar perfis" else "Quem está assistindo?", style = if (compact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.displaySmall, color = C.fg)
                }
            }
            Spacer(Modifier.height(24.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 36.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 30.dp), verticalAlignment = Alignment.Top) {
                for (p in Store.profiles) {
                    ProfileTile(p.name, p.avatar, "profile:${p.id}", first = p.id == Store.profile.id, managing = managing) {
                        if (managing) editing = p else enter(p)
                    }
                }
                if (Store.profiles.size < 8) AddTile {
                    val used = Store.profiles.map { it.avatar }.toSet()
                    editing = Profile(Store.newProfileId(), "", AVATARS.indices.firstOrNull { it !in used } ?: 0)
                }
            }
            Spacer(Modifier.height(20.dp))
            OutlinedButton(onClick = { managing = !managing }, modifier = Modifier.focusMemory("manage")) {
                Text(if (managing) "Pronto" else "Gerenciar perfis")
            }
            Spacer(Modifier.height(12.dp))
            if (!compact) Text("Para conhecer os atalhos, abra Ajustes → Guia do Lume", style = MaterialTheme.typography.bodySmall, color = C.muted)
        }
    }
    editing?.let { p -> ProfileEditor(p, isNew = Store.profiles.none { it.id == p.id }) { saved -> editing = null; if (saved != null && !managing) enter(saved) } }
}

@Composable
private fun ProfileTile(name: String, avatar: Int, key: String, first: Boolean, managing: Boolean, onClick: () -> Unit) {
    val size = if (panelEnabled) 82.dp else 130.dp
    var focused by remember { mutableStateOf(false) }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(if (panelEnabled) 104.dp else 140.dp)) {
        Surface(
            onClick = onClick,
            modifier = Modifier.size(size).focusMemory(key, first).onFocusChanged { focused = it.isFocused },
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(size * .24f)),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.1f),
            colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.Transparent),
            border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(4.dp, MaterialTheme.colorScheme.primary), shape = RoundedCornerShape(size * .24f))),
        ) {
            Box(Modifier.fillMaxSize()) {
                AvatarView(avatar, size)
                if (managing) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                    Text("✎", color = Color.White, fontSize = 40.sp)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(name, color = if (focused) C.fg else C.muted, fontSize = if (panelEnabled) 13.sp else 18.sp, fontWeight = if (focused) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
private fun AddTile(onClick: () -> Unit) {
    val size = if (panelEnabled) 82.dp else 130.dp
    var focused by remember { mutableStateOf(false) }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(if (panelEnabled) 104.dp else 140.dp)) {
        Surface(
            onClick = onClick,
            modifier = Modifier.size(size).focusMemory("profile:add").onFocusChanged { focused = it.isFocused },
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(size * .24f)),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.1f),
            colors = ClickableSurfaceDefaults.colors(containerColor = C.surface2, focusedContainerColor = C.surface2),
            border = ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(2.dp, C.line), shape = RoundedCornerShape(size * .24f)),
                focusedBorder = Border(BorderStroke(4.dp, MaterialTheme.colorScheme.primary), shape = RoundedCornerShape(size * .24f)),
            ),
        ) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("+", color = C.fg, fontSize = 56.sp, fontWeight = FontWeight.Light) } }
        Spacer(Modifier.height(14.dp))
        Text("Adicionar perfil", color = if (focused) C.fg else C.muted, fontSize = if (panelEnabled) 13.sp else 18.sp, maxLines = 1)
    }
}

/** Criar ou editar um perfil: nome e avatar; apagar (se houver outro perfil). Devolve o perfil salvo (ou null). */
@Composable
private fun ProfileEditor(start: Profile, isNew: Boolean, onDone: (Profile?) -> Unit) {
    var name by remember { mutableStateOf(start.name) }
    var avatar by remember { mutableStateOf(start.avatar) }
    var confirmDelete by remember { mutableStateOf(false) }
    val nameF = remember { FocusRequester() }
    val firstAvatar = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(60); runCatching { nameF.requestFocus() } }
    TvDialog(if (isNew) "Novo perfil" else "Editar perfil", { onDone(null) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AvatarView(avatar, 84.dp)
            Spacer(Modifier.width(20.dp))
            TvTextField(name, { name = it }, "Nome do perfil", Modifier.fillMaxWidth().focusRequester(nameF), down = firstAvatar, limit = 20)
        }
        Spacer(Modifier.height(18.dp))
        Text("Escolha um avatar", style = MaterialTheme.typography.titleSmall, color = C.muted)
        Spacer(Modifier.height(10.dp))
        for (row in AVATARS.indices.chunked(11)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 9.dp)) {
                for (i in row) {
                    Surface(
                        onClick = { avatar = i },
                        modifier = Modifier.size(44.dp).then(if (i == 0) Modifier.focusRequester(firstAvatar) else Modifier),
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(11.dp)),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.12f),
                        colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.Transparent),
                        border = ClickableSurfaceDefaults.border(
                            border = if (i == avatar) Border(BorderStroke(3.dp, MaterialTheme.colorScheme.primary), shape = RoundedCornerShape(11.dp)) else Border.None,
                            focusedBorder = Border(BorderStroke(3.dp, C.fg), shape = RoundedCornerShape(11.dp)),
                        ),
                    ) { AvatarView(i, 44.dp) }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = {
                val p = Profile(start.id, name.trim().ifBlank { "Perfil ${Store.profiles.size + if (isNew) 1 else 0}" }, avatar)
                Store.saveProfile(p)
                onDone(if (isNew) p else null)
            }) { Text(if (isNew) "Criar perfil" else "Salvar") }
            if (!isNew && Store.profiles.size > 1) OutlinedButton(onClick = {
                if (confirmDelete) { Store.deleteProfile(start); onDone(null) } else confirmDelete = true
            }) { Text(if (confirmDelete) "Apertar de novo para apagar" else "Apagar perfil") }
            OutlinedButton(onClick = { onDone(null) }) { Text("Cancelar") }
        }
        if (confirmDelete) Text("Apaga a lista, o histórico e o progresso deste perfil.", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall, color = C.warn)
    }
}
