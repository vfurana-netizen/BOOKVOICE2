package ru.bookvoice.app

/**
 * Shared text splitting for the reader and speech engine.
 * Each chunk keeps exact offsets into the original source string.
 */
internal object TextChunker {
    data class Chunk(val text: String, val start: Int, val end: Int)

    fun split(source: String, limit: Int, baseOffset: Int = 0): List<Chunk> {
        require(limit > 0) { "limit must be positive" }
        if (source.isBlank()) return emptyList()

        var cursor = 0
        var sourceEnd = source.length
        while (cursor < sourceEnd && source[cursor].isWhitespace()) cursor++
        while (sourceEnd > cursor && source[sourceEnd - 1].isWhitespace()) sourceEnd--
        if (cursor >= sourceEnd) return emptyList()

        val marks = charArrayOf('.', '!', '?', '…', ';', ':', '\n', '\r')
        val result = mutableListOf<Chunk>()

        while (cursor < sourceEnd) {
            val remainingLength = sourceEnd - cursor
            var rawEnd = if (remainingLength <= limit) {
                sourceEnd
            } else {
                val searchEnd = (cursor + limit).coerceAtMost(sourceEnd - 1)
                var punctuation = -1
                for (i in searchEnd downTo cursor) {
                    if (marks.any { it == source[i] }) {
                        punctuation = i
                        break
                    }
                }
                if (punctuation >= cursor + limit / 2) {
                    punctuation + 1
                } else {
                    var space = -1
                    for (i in searchEnd downTo cursor) {
                        if (source[i] == ' ') {
                            space = i
                            break
                        }
                    }
                    if (space >= cursor + limit / 2) space else cursor + limit
                }
            }.coerceIn(cursor + 1, sourceEnd)

            // Never split a UTF-16 surrogate pair across speech chunks.
            if (rawEnd < sourceEnd && rawEnd > cursor &&
                Character.isHighSurrogate(source[rawEnd - 1]) &&
                Character.isLowSurrogate(source[rawEnd])) {
                rawEnd = if (rawEnd - 1 > cursor) rawEnd - 1
                else (rawEnd + 1).coerceAtMost(sourceEnd)
            }

            var chunkStart = cursor
            var chunkEnd = rawEnd
            while (chunkStart < chunkEnd && source[chunkStart].isWhitespace()) chunkStart++
            while (chunkEnd > chunkStart && source[chunkEnd - 1].isWhitespace()) chunkEnd--

            if (chunkStart < chunkEnd) {
                result.add(
                    Chunk(
                        text = source.substring(chunkStart, chunkEnd),
                        start = baseOffset + chunkStart,
                        end = baseOffset + chunkEnd
                    )
                )
            }

            cursor = rawEnd
            while (cursor < sourceEnd && source[cursor].isWhitespace()) cursor++
        }
        return result
    }
}
