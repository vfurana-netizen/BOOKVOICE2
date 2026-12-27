package ru.bookvoice.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechChunkerTest {
    @Test
    fun keepsCommasInsideSentenceForNaturalIntonation() {
        val source = "Первое предложение, с паузой. Второе!"
        val chunks = SpeechChunker.split(source, 200)

        assertEquals(
            listOf("Первое предложение, с паузой.", "Второе!"),
            chunks.map { it.text }
        )
        chunks.forEach { chunk ->
            assertEquals(chunk.text, source.substring(chunk.start, chunk.end))
        }
    }

    @Test
    fun keepsLongTextWithinLimitAndPreservesOffsets() {
        val source = ("длинное слово без знаков ").repeat(30)
        val chunks = SpeechChunker.split(source, 80)

        assertTrue(chunks.isNotEmpty())
        assertTrue(chunks.all { it.text.length <= 80 })
        chunks.forEach { chunk ->
            assertEquals(chunk.text, source.substring(chunk.start, chunk.end))
        }
        chunks.zipWithNext().forEach { (left, right) ->
            assertTrue(right.start >= left.end)
        }
    }

    @Test
    fun preservesQuestionAndExclamationMarks() {
        val chunks = SpeechChunker.split("Как дела? Отлично!", 100)
        assertEquals(listOf("Как дела?", "Отлично!"), chunks.map { it.text })
    }

    @Test
    fun usesCommaAsFallbackWhenSentenceExceedsChunkLimit() {
        val source = "слово ".repeat(6) + "важная запятая, продолжение длинного предложения."
        val chunks = SpeechChunker.split(source, 64)

        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.text.length <= 64 })
        assertTrue(chunks.first().text.endsWith(","))
        chunks.forEach { chunk ->
            assertEquals(chunk.text, source.substring(chunk.start, chunk.end))
        }
    }
}
