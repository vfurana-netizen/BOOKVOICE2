package ru.bookvoice.app

import java.nio.ByteBuffer
import java.nio.charset.Charset

/** Extracts readable text from RTF while ignoring non-text destinations. */
internal object RtfTextParser {
    private val skippedDestinations = setOf(
        "fonttbl", "colortbl", "stylesheet", "info", "pict", "object", "header",
        "headerl", "headerr", "footer", "footerl", "footerr", "generator",
        "filetbl", "listtable", "listoverridetable", "revtbl", "xmlnstbl"
    )

    fun parse(source: String): String {
        val out = StringBuilder()
        val groupSkip = ArrayDeque<Boolean>()
        var skip = false
        var skipNextDestination = false
        var unicodeFallback = 1
        var fallbackRemaining = 0
        var i = 0

        fun appendHexByte(first: Char, second: Char) {
            val a = first.digitToIntOrNull(16) ?: return
            val b = second.digitToIntOrNull(16) ?: return
            if (!skip) out.append(Charset.forName("windows-1251").decode(ByteBuffer.wrap(byteArrayOf((a * 16 + b).toByte()))))
        }

        while (i < source.length) {
            when (val ch = source[i]) {
                '{' -> {
                    groupSkip.addLast(skip)
                    skip = skip || skipNextDestination
                    skipNextDestination = false
                    i++
                }
                '}' -> {
                    if (groupSkip.isNotEmpty()) skip = groupSkip.removeLast()
                    i++
                }
                '\\' -> {
                    if (i + 1 >= source.length) { i++; continue }
                    val next = source[i + 1]
                    when {
                        next == '\\' || next == '{' || next == '}' -> {
                            if (fallbackRemaining > 0) fallbackRemaining-- else if (!skip) out.append(next)
                            i += 2
                        }
                        next == '\'' && i + 3 < source.length -> {
                            if (fallbackRemaining > 0) fallbackRemaining--
                            else appendHexByte(source[i + 2], source[i + 3])
                            i += 4
                        }
                        next == '*' -> { skipNextDestination = true; i += 2 }
                        next == '~' -> { if (!skip && fallbackRemaining == 0) out.append('\u00A0'); i += 2 }
                        next == '_' -> { if (!skip && fallbackRemaining == 0) out.append('\u2011'); i += 2 }
                        next == '-' -> i += 2
                        next == '\n' || next == '\r' -> i += 2
                        next.isLetter() -> {
                            var end = i + 1
                            while (end < source.length && source[end].isLetter()) end++
                            val word = source.substring(i + 1, end).lowercase()
                            val numberStart = end
                            if (end < source.length && (source[end] == '-' || source[end].isDigit())) {
                                end++
                                while (end < source.length && source[end].isDigit()) end++
                            }
                            val parameter = source.substring(numberStart, end).toIntOrNull()
                            if (end < source.length && source[end] == ' ') end++
                            if (skipNextDestination) {
                                if (word in skippedDestinations) skip = true
                                skipNextDestination = false
                            }
                            if (!skip) when (word) {
                                "par", "line" -> if (fallbackRemaining == 0) out.append('\n')
                                "tab" -> if (fallbackRemaining == 0) out.append('\t')
                                "u" -> parameter?.let {
                                    val code = if (it < 0) it + 65536 else it
                                    if (fallbackRemaining == 0) out.append(code.toChar())
                                    fallbackRemaining = unicodeFallback
                                }
                                "uc" -> unicodeFallback = (parameter ?: 1).coerceIn(0, 16)
                                "emdash" -> if (fallbackRemaining == 0) out.append('\u2014')
                                "endash" -> if (fallbackRemaining == 0) out.append('\u2013')
                                "bullet" -> if (fallbackRemaining == 0) out.append('\u2022')
                            }
                            i = end
                        }
                        else -> {
                            if (fallbackRemaining > 0) fallbackRemaining--
                            i += 2
                        }
                    }
                }
                '\r', '\n' -> i++
                else -> {
                    if (fallbackRemaining > 0) fallbackRemaining-- else if (!skip) out.append(ch)
                    i++
                }
            }
        }
        return out.toString()
    }
}
