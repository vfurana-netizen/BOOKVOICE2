package ru.bookvoice.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextChunkerTest {

    @Test
    fun chunksKeepExactOffsetsIntoOriginalText() {
        val source = "  Первая фраза. Вторая фраза! Третья фраза?  "
        val baseOffset = 200

        val chunks = TextChunker.split(source, limit = 18, baseOffset = baseOffset)

        assertTrue(chunks.isNotEmpty())
        chunks.forEachIndexed { index, chunk ->
            val localStart = chunk.start - baseOffset
            val localEnd = chunk.end - baseOffset
            assertEquals(chunk.text, source.substring(localStart, localEnd))
            assertFalse(chunk.text.isBlank())
            if (index > 0) {
                val previous = chunks[index - 1]
                assertTrue(previous.end <= chunk.start)
                val gapStart = previous.end - baseOffset
                val gapEnd = chunk.start - baseOffset
                assertTrue(source.substring(gapStart, gapEnd).all { it.isWhitespace() })
            }
        }
    }

    @Test
    fun shortTextRemainsOneChunk() {
        val source = "Короткий текст."
        val chunks = TextChunker.split(source, limit = 100, baseOffset = 17)

        assertEquals(1, chunks.size)
        assertEquals(source, chunks.single().text)
        assertEquals(17, chunks.single().start)
        assertEquals(17 + source.length, chunks.single().end)
    }


    @Test
    fun neverSplitsUnicodeSurrogatePairs() {
        val source = "1234😀5678🚀90"
        val chunks = TextChunker.split(source, limit = 5)

        assertTrue(chunks.isNotEmpty())
        chunks.forEach { chunk ->
            assertFalse(chunk.text.first().isLowSurrogate())
            assertFalse(chunk.text.last().isHighSurrogate())
        }
        assertEquals(source, chunks.joinToString(separator = "") { it.text })
    }

    @Test
    fun blankTextProducesNoChunks() {
        assertTrue(TextChunker.split(" \n  ", limit = 20).isEmpty())
    }
}
