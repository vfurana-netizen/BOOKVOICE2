package ru.bookvoice.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextChunkerTest {
    @Test
    fun splitsReaderAndSpeechAtSamePunctuationBoundaries() {
        val source = "Первое предложение, с паузой. Второе! " + "Третье предложение без конца ".repeat(20)
        val chunks = TextChunker.split(source, 40)

        assertTrue(chunks.size > 1)
        chunks.forEach { chunk ->
            assertEquals(chunk.text, source.substring(chunk.start, chunk.end))
        }
        assertTrue(chunks.any { it.text.endsWith(",") || it.text.endsWith(".") || it.text.endsWith("!") })
    }

    @Test
    fun keepsLongTextWithinLimitAndPreservesOffsets() {
        val source = ("длинное слово без знаков ").repeat(30)
        val chunks = TextChunker.split(source, 80)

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
        val source = "Как дела? Отлично! " + "Следующее предложение. ".repeat(20)
        val chunks = TextChunker.split(source, 10)
        assertTrue(chunks.any { it.text.endsWith("?") })
        assertTrue(chunks.any { it.text.endsWith("!") })
    }
}
