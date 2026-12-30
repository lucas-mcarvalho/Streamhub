package com.streamhub.anime

/** Quando a abertura aparece, espera e sai. A mesma regra do Windows (shared/opening-rule.ts). */
object OpeningRule {
    /** daqui em diante a espera é longa: o personagem e o que está carregando */
    const val WAIT = 1500L
    /** ninguém fica preso: passou disto, entra e a própria tela mostra o erro */
    const val LIMIT = 8000L
    const val REVEAL = 400L

    enum class Step { DRAW, WAIT, REVEAL }

    /** Só com o app fechado: restaurado pelo Android ou ainda na memória, volta direto. */
    fun shows(restored: Boolean, inMemory: Boolean) = !restored && !inMemory

    fun step(elapsed: Long, ready: Boolean, failed: Boolean) = when {
        ready || failed || elapsed >= LIMIT -> Step.REVEAL
        elapsed >= WAIT -> Step.WAIT
        else -> Step.DRAW
    }
}
