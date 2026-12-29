package ru.bookvoice.app

import org.junit.Assert.assertEquals
import org.junit.Test

class RtfTextParserTest {
    @Test fun keepsTextAndParagraphs() {
        assertEquals("Первая\nВторая", RtfTextParser.parse("{\\rtf1 Первая\\par Вторая}"))
    }

    @Test fun decodesUnicodeAndFallback() {
        assertEquals("Привет", RtfTextParser.parse("{\\rtf1\\ansi\\uc1 \\u1055?\\u1088?\\u1080?\\u1074?\\u1077?\\u1090?}"))
    }

    @Test fun ignoresMetadataAndPictures() {
        val source = "{\\rtf1{\\fonttbl{\\f0 Arial;}}Текст{\\*\\unknown Скрыто}{\\pict abcdef} конец}"
        assertEquals("Текст конец", RtfTextParser.parse(source))
    }

    @Test fun preservesEscapedBraces() {
        assertEquals("Текст {да}", RtfTextParser.parse("{\\rtf1 Текст \\{да\\}}"))
    }
}
