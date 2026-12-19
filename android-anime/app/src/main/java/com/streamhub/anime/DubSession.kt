package com.streamhub.anime

import java.util.UUID
import kotlin.math.abs

/** A prévia vale só no intervalo medido. O token liga as duas Activities no mesmo processo.
 * Se o Android recriar o player sem a análise, ele deve rejeitar a prévia. */
class DubSession(val fromMs: Long, val untilMs: Long, private val offset: Double, private val cancel: () -> Unit) {
    sealed interface State {
        data object Checking : State
        data object Rejected : State
        class Ready(val speed: Double, val parts: List<DubMatch.Segment>) : State
    }

    val token = UUID.randomUUID().toString()
    @Volatile var state: State = State.Checking
        private set

    // Reserva de tempo para pausar mesmo em reprodução acelerada.
    fun covers(posMs: Long) = posMs >= fromMs && posMs < untilMs - 800L

    fun finish(speed: Double, parts: List<DubMatch.Segment>) {
        val start = fromMs / 1000.0
        val end = untilMs / 1000.0
        val segment = parts.firstOrNull { it.from <= start && it.to >= end }
        fun agrees(t: Double) = segment != null && abs(segment.c + (speed - 1) * t - offset) <= DubMatch.TOLERANCE
        state = if (agrees(start) && agrees(end)) State.Ready(speed, parts) else State.Rejected
    }

    fun reject() { state = State.Rejected }

    fun close() {
        if (pending === this) pending = null
        if (state === State.Checking) {
            reject()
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
