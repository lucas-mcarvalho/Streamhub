package com.streamhub.hub

internal enum class Background(val id: String, val label: String, val hint: String) {
    LIGHT("light", "Branco", "Fundo claro e texto escuro"),
    DARK("dark", "Escuro", "Azul escuro do StreamHub"),
    BLACK("black", "Preto", "Preto suave com painéis em grafite"),
    AMOLED("amoled", "Preto (AMOLED)", "Fundo totalmente preto"),
    SYSTEM("system", "Automático", "Acompanha o modo claro ou escuro da TV");

    fun resolve(darkSystem: Boolean) = when (this) {
        SYSTEM -> if (darkSystem) DARK else LIGHT
        else -> this
    }

    companion object {
        fun from(id: String, layout: String): Background =
            entries.firstOrNull { it.id == id } ?: when (HomeLayout.from(layout)) {
                HomeLayout.PANEL, HomeLayout.CINEMA -> BLACK
                else -> DARK
            }
    }
}
