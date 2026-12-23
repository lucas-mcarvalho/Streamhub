package com.streamhub.hub

/** Visual da tela de escolher a fonte, salvo por perfil. */
internal enum class SourcesLayout(val id: String, val title: String) {
    PANEL("panel", "Painel"),
    CLASSIC("classic", "Clássica");

    fun next() = entries[(ordinal + 1) % entries.size]

    companion object {
        fun from(id: String) = entries.firstOrNull { it.id == id } ?: PANEL
    }
}

/** O addon ao lado do atual na faixa de abas (null = Todas). Sem vizinho desse lado, fica no mesmo. */
internal fun neighborTab(tabs: List<String?>, current: String?, step: Int): String? {
    val at = tabs.indexOf(current).coerceAtLeast(0)
    return tabs[(at + step).coerceIn(0, tabs.lastIndex)]
}
