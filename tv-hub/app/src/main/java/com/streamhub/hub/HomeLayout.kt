package com.streamhub.hub

internal enum class HomeLayout(val id: String, val title: String, val description: String) {
    SIDE("b", "B — Menu lateral", "Menu retrátil, destaque amplo e cartazes verticais."),
    TOP("c", "C — Abas no topo", "Abas horizontais, fundo em tela cheia e cartões largos."),
    PANEL("d", "D — Nebulosa", "Menu fixo, categorias lado a lado e grade de cartazes com detalhes em janela."),
    CINEMA("e", "E — Cinema", "Arte em tela cheia, busca central e catálogo que se expande ao descer.");

    companion object {
        fun from(id: String) = entries.firstOrNull { it.id == id } ?: SIDE
    }
}
