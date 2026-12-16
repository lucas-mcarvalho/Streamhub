package com.streamhub.hub

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text

/** Uma parte do app: o nome, para que serve e como usar com o controle. */
private class Topic(val title: String, val summary: String, val points: List<Pair<String, String>>)

private val TOPICS = listOf(
    Topic("Controle e menu", "Como andar pelo app", listOf(
        "Setas e OK" to "as setas movem o destaque (a borda no item) e OK abre ou aciona.",
        "Voltar" to "volta para a tela anterior. Na tela inicial, leva do conteúdo ao menu, do menu ao Início e, no Início, sai do app.",
        "Menu" to "Buscar, Início, Filmes, Séries, Animes, Minha lista, Histórico e Ajustes. Fica na lateral (interface B) ou no topo (interface C).",
    )),
    Topic("Perfis", "Quem está assistindo", listOf(
        "Escolher" to "cada perfil tem a sua lista, o seu histórico e o seu progresso.",
        "Adicionar perfil" to "dê um nome e escolha um avatar.",
        "Gerenciar perfis" to "para trocar o nome e o avatar ou apagar um perfil.",
        "Trocar de perfil" to "aperte no avatar do menu.",
    )),
    Topic("Início", "De onde você parou e o que assistir", listOf(
        "Destaque" to "o topo mostra o título em foco, com os botões para assistir, guardar na lista e ver detalhes.",
        "Continuar assistindo" to "OK abre direto as fontes de onde você parou. Segure OK para tirar da fileira.",
        "Minha lista" to "os títulos que você guardou.",
        "Recomendados" to "sugestões a partir do que você assistiu e guardou.",
        "Fileiras" to "em alta, lançamentos e outras; andando para a direita, carregam mais.",
    )),
    Topic("Filmes, Séries e Animes", "Os catálogos e as categorias", listOf(
        "Explorar por categoria" to "escolha um gênero (Ação, Comédia, Terror…) para ver todos os títulos dele.",
        "Dentro da categoria" to "troque a ordem (como Populares ou Lançamentos) ou o gênero pelos botões do topo.",
        "Fileiras" to "os catálogos de cada tipo, logo abaixo das categorias.",
    )),
    Topic("Buscar", "Achar pelo nome", listOf(
        "Digitar" to "escreva o nome em português ou no original e aperte OK no teclado.",
        "Resultados" to "aparecem separados em Filmes, Séries e Animes.",
    )),
    Topic("Tela do filme ou série", "Informações, episódios e elenco", listOf(
        "Assistir ou Continuar" to "abre as fontes do filme, ou do episódio em que você parou.",
        "Minha lista" to "guarda ou tira o título.",
        "Informações" to "nota, ano, duração, sinopse e direção (ou roteiro, quando não há o diretor).",
        "Temporadas e episódios" to "escolha a temporada e o episódio; ✓ Visto marca os que você terminou.",
        "Elenco" to "atores com foto e personagem.",
        "Parecidos" to "no fim da tela, outros títulos do mesmo tema.",
    )),
    Topic("Tela do anime", "Episódios e temporadas", listOf(
        "Assistir ou Continuar" to "abre o próximo episódio que você ainda não viu.",
        "Episódios" to "séries longas são divididas em blocos.",
        "Relacionados" to "outras temporadas, filmes e especiais.",
        "Animes parecidos" to "no fim da tela.",
    )),
    Topic("Fontes e player", "Escolher de onde assistir", listOf(
        "Fontes" to "os addons são consultados ao mesmo tempo; “Consultando” mostra quem ainda não respondeu.",
        "Filtros" to "Todas, Dublado, Português, ⚡ TorBox e 1080p ou mais.",
        "Selos" to "Dublado e Legenda PT indicam o português da fonte.",
        "Consultar de novo" to "use se veio pouca coisa ou um addon estava fora do ar.",
        "Torrent" to "a TV baixa enquanto você assiste; “Abrir já” não espera o começo terminar de carregar.",
    )),
    Topic("Minha lista e Histórico", "O que você guardou e já viu", listOf(
        "Minha lista" to "todos os títulos guardados neste perfil.",
        "Histórico" to "um cartaz por título, mostrando até onde você assistiu. Filtre por Tudo, Filmes, Séries ou Animes.",
        "Editar" to "marque vários títulos e apague; segurar OK num título já entra nesse modo.",
        "Limpar tudo" to "apaga o histórico (aperte duas vezes para confirmar).",
    )),
    Topic("Ajustes", "Reprodução, aparência e addons", listOf(
        "Áudio" to "Dublado ou Legendado, separado para filmes e séries e para animes.",
        "Reprodução" to "próximo episódio automático, pular abertura, torrents, tamanho da legenda e tradução das sinopses.",
        "Aparência" to "interface B (menu lateral) ou C (abas no topo) e a cor de destaque.",
        "TorBox e Rotten Tomatoes" to "as chaves ficam só nesta TV.",
        "Addons" to "importar do PC, adicionar pelo link, ligar, desligar ou remover.",
    )),
    Topic("Atualização e problemas", "Versão nova e o que fazer quando falha", listOf(
        "Atualizar" to "Ajustes → Atualização do app. A instalação mantém a lista, o histórico e os addons.",
        "Sem fontes" to "aperte “Consultar de novo” e veja em Ajustes se há addons de fontes ligados.",
        "Vídeo travando" to "escolha outra fonte ou uma resolução menor.",
        "Algo desatualizado" to "Ajustes → Limpar o cache.",
    )),
)

/** Guia: as partes do app à esquerda; a parte em foco é explicada à direita. */
@Composable
fun GuideScreen() {
    var selected by remember { mutableStateOf(0) }
    val e = LocalEntry.current
    Row(Modifier.fillMaxSize().background(C.base).padding(start = 48.dp, end = 48.dp, top = 28.dp)) {
        Column(Modifier.width(300.dp).fillMaxHeight()) {
            Text("Guia do aplicativo", style = MaterialTheme.typography.headlineSmall, color = C.fg)
            Spacer(Modifier.height(14.dp))
            LazyColumn(state = e.list("guide"), contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(TOPICS.size, key = { it }) { i ->
                    Surface(
                        onClick = { selected = i },
                        modifier = Modifier.fillMaxWidth().focusMemory("guide:$i", first = i == 0).onFocusChanged { if (it.isFocused) selected = i },
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = if (i == selected) C.surface2 else C.surface, focusedContainerColor = C.surface2,
                            contentColor = C.fg, focusedContentColor = C.fg,
                        ),
                        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, MaterialTheme.colorScheme.primary), shape = RoundedCornerShape(10.dp))),
                    ) {
                        Text(TOPICS[i].title, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
        }
        Spacer(Modifier.width(32.dp))
        val t = TOPICS[selected]
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(C.surface).padding(24.dp)) {
            Text(t.title, style = MaterialTheme.typography.headlineSmall, color = C.fg)
            Text(t.summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            for ((name, text) in t.points) {
                Spacer(Modifier.height(14.dp))
                Text(name, style = MaterialTheme.typography.titleSmall, color = C.fg, fontWeight = FontWeight.Bold)
                Text(text, style = MaterialTheme.typography.bodyMedium, color = C.muted)
            }
        }
    }
}
