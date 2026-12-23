package ru.bookvoice.app

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.Locale

/**
 * Read-only, memory-mapped Russian accent dictionary (.sacc v1).
 * The file is sorted by UTF-8 key and binary-searched without loading
 * hundreds of thousands of entries into the Java heap.
 */
class RussianStressDictionary private constructor(
    private val file: RandomAccessFile,
    private val data: ByteBuffer,
    private val count: Int,
    private val offsetsOffset: Long,
    private val dataOffset: Long
) : Closeable {
    private val wordPattern = Regex("[+\\p{L}\\p{M}]+")

    fun apply(text: String): String {
        return wordPattern.replace(text) { match ->
            val word = match.value
            if ('+' in word) return@replace word
            if ('\u0301' in word) return@replace toPiperStress(word)
            // An explicit ё already identifies the stressed vowel.
            if (word.any { it == 'ё' || it == 'Ё' }) return@replace word
            val stressed = lookup(word.lowercase(Locale.ROOT)) ?: return@replace word
            if (stressed.replace("\\u0301", "").length == word.length) {
                toPiperStress(restoreCase(word, stressed))
            } else word
        }
    }

    private fun toPiperStress(value: String): String =
        Regex("([аеёиоуыэюяАЕЁИОУЫЭЮЯ])\\u0301").replace(value) { "+${it.groupValues[1]}" }

    private fun restoreCase(source: String, stressed: String): String {
        if (source.isEmpty()) return stressed
        if (source.all { !it.isLetter() || it.isUpperCase() }) return stressed.uppercase(Locale.ROOT)
        if (source.first().isUpperCase()) return stressed.replaceFirstChar { it.uppercaseChar() }
        return stressed
    }

    private fun lookup(word: String): String? {
        val query = word.toByteArray(Charsets.UTF_8)
        if (query.isEmpty() || count == 0) return null
        var low = 0
        var high = count - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val entry = dataOffset.toInt() + (data.getInt(offsetsOffset.toInt() + mid * 4).toLong() and 0xffffffffL).toInt()
            val keyLength = data.getShort(entry).toInt() and 0xffff
            val keyStart = entry + 4
            var cmp = 0
            val n = minOf(keyLength, query.size)
            for (i in 0 until n) {
                val a = data.get(keyStart + i).toInt() and 0xff
                val b = query[i].toInt() and 0xff
                if (a != b) { cmp = a - b; break }
            }
            if (cmp == 0) cmp = keyLength - query.size
            when {
                cmp < 0 -> low = mid + 1
                cmp > 0 -> high = mid - 1
                else -> {
                    val valueLength = data.getShort(entry + 2).toInt() and 0xffff
                    val bytes = ByteArray(valueLength)
                    val view = data.duplicate()
                    view.position(keyStart + keyLength)
                    view.get(bytes)
                    return String(bytes, Charsets.UTF_8)
                }
            }
        }
        return null
    }

    override fun close() {
        runCatching { file.close() }
    }

    companion object {
        private const val HEADER_SIZE = 28
        private val MAGIC = byteArrayOf(83, 65, 67, 67)

        fun open(file: File): RussianStressDictionary? {
            if (!file.isFile || file.length() < HEADER_SIZE || file.length() > Int.MAX_VALUE) return null
            return runCatching {
                val raf = RandomAccessFile(file, "r")
                val mapped = raf.channel.map(FileChannel.MapMode.READ_ONLY, 0L, file.length())
                    .order(ByteOrder.LITTLE_ENDIAN)
                val magic = ByteArray(4) { mapped.get(it) }
                require(magic.contentEquals(MAGIC))
                require(mapped.getInt(4) == 1)
                val count = mapped.getInt(8)
                val offsetsOffset = mapped.getLong(12)
                val dataOffset = mapped.getLong(20)
                require(count > 0 && offsetsOffset >= HEADER_SIZE)
                require(dataOffset >= offsetsOffset + count.toLong() * 4 && dataOffset <= file.length())
                RussianStressDictionary(raf, mapped, count, offsetsOffset, dataOffset)
            }.getOrNull()
        }
    }
}
