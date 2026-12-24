package ru.bookvoice.app

/**
 * Speech-only phrase splitting. Unlike reader pages, phrases end at punctuation
 * so the voice engine can insert natural pauses without changing page navigation.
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
            var boundary = -1
            for (i in cursor until hardEnd) {
                if (sentenceMarks.any { it == source[i] } || pauseMarks.any { it == source[i] }) {
                    boundary = i + 1
                    break
                }
            }

            if (boundary < 0) {
                if (hardEnd == source.length) {
                    boundary = source.length
                } else {
                    val space = source.lastIndexOf(' ', hardEnd - 1).takeIf { it > cursor }
                    boundary = space ?: hardEnd
                }
            }

            boundary = boundary.coerceIn(cursor + 1, source.length)
            var end = boundary
            while (end > cursor && source[end - 1].isWhitespace()) end--
            if (end > cursor) {
                result += Chunk(source.substring(cursor, end), baseOffset + cursor, baseOffset + end)
            }
            cursor = boundary
            while (cursor < source.length && source[cursor].isWhitespace()) cursor++
        }
        return result
    }
}
