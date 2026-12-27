package ru.bookvoice.app

/**
 * Speech-only phrase splitting. Keep a complete sentence together whenever it
 * fits the engine limit: neural voices need sentence context for natural
 * intonation. Split at commas only when a sentence is too long for one chunk.
 */
internal object SpeechChunker {
    data class Chunk(val text: String, val start: Int, val end: Int)

    private val sentenceMarks = charArrayOf('.', '!', '?', '…', '。', '！', '？', '\n', '\r')
    private val pauseMarks = charArrayOf(',', ';', ':', '،', '؛')

    fun split(source: String, limit: Int, baseOffset: Int = 0): List<Chunk> {
        require(limit > 0) { "limit must be positive" }
        if (source.isBlank()) return emptyList()

        val result = mutableListOf<Chunk>()
        var cursor = 0
        while (cursor < source.length && source[cursor].isWhitespace()) cursor++

        while (cursor < source.length) {
            val hardEnd = (cursor + limit).coerceAtMost(source.length)
            val sentenceEnd = (cursor until hardEnd)
                .firstOrNull { index -> sentenceMarks.any { it == source[index] } }
                ?.plus(1)

            val boundary = when {
                sentenceEnd != null -> sentenceEnd
                hardEnd == source.length -> source.length
                else -> {
                    val pauseEnd = (cursor until hardEnd)
                        .lastOrNull { index -> pauseMarks.any { it == source[index] } }
                        ?.plus(1)
                    val minPreferred = cursor + (limit / 2)
                    when {
                        pauseEnd != null && pauseEnd >= minPreferred -> pauseEnd
                        else -> source.lastIndexOf(' ', hardEnd - 1)
                            .takeIf { it >= minPreferred }
                            ?: hardEnd
                    }
                }
            }.coerceIn(cursor + 1, source.length)

            var end = boundary
            while (end > cursor && source[end - 1].isWhitespace()) end--
            if (end > cursor) {
                result += Chunk(
                    text = source.substring(cursor, end),
                    start = baseOffset + cursor,
                    end = baseOffset + end
                )
            }
            cursor = boundary
            while (cursor < source.length && source[cursor].isWhitespace()) cursor++
        }
        return result
    }
}
