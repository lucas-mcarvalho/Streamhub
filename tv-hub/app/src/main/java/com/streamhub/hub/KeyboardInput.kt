package com.streamhub.hub

/** Texto local do teclado. A posição nunca fica entre as duas partes de um caractere UTF-16. */
internal data class KeyboardInput(val text: String = "", val cursor: Int = text.length) {
    fun move(step: Int): KeyboardInput {
        if (cursor == 0 && step < 0 || cursor == text.length && step > 0) return this
        return copy(cursor = text.offsetByCodePoints(cursor, step))
    }

    fun erase(): KeyboardInput {
        if (cursor == 0) return this
        val previous = move(-1).cursor
        return KeyboardInput(text.removeRange(previous, cursor), previous)
    }

    fun put(raw: String, limit: Int): KeyboardInput {
        val available = limit - text.length
        if (available <= 0) return this
        val insert = raw.filterNot { it.isISOControl() }.take(available).dropLastWhile { it.isHighSurrogate() }
        return KeyboardInput(text.replaceRange(cursor, cursor, insert), cursor + insert.length)
    }
}

internal enum class KeyPage(val keys: String) {
    LETTERS("abcdefghijklmnopqrstuvwxyzç.-@1234567890"),
    ACCENTS("áàâãäéêèíìîïóôõòúüùûçñýÿæøåœ!?1234567890"),
    SIGNS(".,:;!?@#/-_+=&%*()[]{}<>|'\u0022~^\u0060\u005c\u0024€1234567")
}
