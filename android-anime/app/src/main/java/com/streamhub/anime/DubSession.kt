package com.streamhub.anime

import java.util.UUID

/**
 * Dublagem que começa antes do fim da análise: o player abre com o plano do trecho inicial e a análise, que continua
 * no app, troca o plano conforme confere o resto do episódio. O token liga as duas Activities no mesmo processo; se o
 * Android recriar o player sem a análise, ele segue com o plano que recebeu.
 */
class DubSession(r: Double, parts: List<DubMatch.Segment>, private val cancel: () -> Unit) {
    sealed interface State {
        data object Checking : State
        data object Ready : State
        class Failed(val message: String) : State
    }

    class Plan(val speed: Double, val parts: List<DubMatch.Segment>)

    val token = UUID.randomUUID().toString()
    @Volatile var plan = Plan(r, parts)
        private set
    /** muda a cada plano novo */
    @Volatile var version = 0
        private set
    @Volatile var state: State = State.Checking
        private set

    fun update(r: Double, parts: List<DubMatch.Segment>) {
        if (state !== State.Checking) return
        plan = Plan(r, parts)
        version++
    }

    fun finish(r: Double, parts: List<DubMatch.Segment>) {
        if (state !== State.Checking) return
        plan = Plan(r, parts)
        version++
        state = State.Ready
    }

    /** A conferência não terminou: o player segue com o último plano e avisa. */
    fun fail(message: String) {
        if (state === State.Checking) state = State.Failed(message)
    }

    fun close() {
        if (pending === this) pending = null
        if (state === State.Checking) {
            state = State.Failed("fechado")
            cancel()
        }
    }

    // Abertura, retirada e encerramento são executados na thread principal.
    companion object {
        private var pending: DubSession? = null
        fun publish(session: DubSession) {
            pending?.close()
            pending = session
        }
        fun take(token: String): DubSession? {
            val session = pending?.takeIf { it.token == token } ?: return null
            pending = null
            return session
        }
    }
}
