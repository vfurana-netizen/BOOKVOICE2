package ru.bookvoice.app

import android.content.Context
import android.os.Build
import android.text.Html
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.Locale
import java.util.zip.ZipFile

data class ImportedBook(val title: String, val text: String, val format: String, val author: String = "Автор не указан", val coverBytes: ByteArray? = null)

object BookImporter {
    fun import(context: Context, displayName: String, input: InputStream): ImportedBook {
        val ext = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val bytes = input.use { it.readBytes() }
        val raw = when (ext) {
            "fb2" -> parseFb2(bytes)
            "epub" -> parseEpub(context, bytes)
            "txt", "text", "log" -> decodeText(bytes)
            "html", "htm", "xhtml" -> htmlToText(decodeText(bytes))
            "rtf" -> parseRtf(decodeText(bytes))
            "docx" -> parseDocx(bytes)
            "pdf" -> parsePdf(context, bytes)
            else -> throw IllegalArgumentException("Формат .$ext пока не поддерживается")
        }
        val text = raw.replace("\u0000", "").replace(Regex("[\\t ]+"), " ")
            .replace(Regex(" *\\n *"), "\n").replace(Regex("\\n{3,}"), "\n\n").trim()
        if (text.isBlank()) {
            val hint = if (ext == "pdf") " Возможно, PDF состоит из сканов без текстового слоя." else ""
            throw IllegalArgumentException("В документе не найден текст." + hint)
        }
        val fallbackTitle = displayName.substringBeforeLast('.', displayName)
            .replace(Regex("[_]+"), " ").replace(Regex("\\s+"), " ").trim()
        val title = extractTitle(ext, bytes).ifBlank { fallbackTitle }
        return ImportedBook(title, text, ext.uppercase(Locale.ROOT), extractAuthor(ext, bytes), extractCover(context, ext, bytes))
    }


    private fun extractCover(context: Context, ext: String, bytes: ByteArray): ByteArray? = runCatching {
        when (ext) {
            "fb2" -> {
                val source = decodeText(bytes)
                val coverId = Regex("""(?is)<coverpage[^>]*>.*?href=[^#]*#([^"'\s>]+)""").find(source)?.groupValues?.get(1)
                val binary = if (coverId != null) {
                    Regex("""(?is)<binary[^>]*id=["']""" + Regex.escape(coverId) + """["'][^>]*>(.*?)</binary>""").find(source)?.groupValues?.get(1)
                } else null
                binary?.let { android.util.Base64.decode(it.filterNot { ch -> ch.isWhitespace() }, android.util.Base64.DEFAULT) }
            }
            "epub" -> {
                val file = File.createTempFile("bookvoice-cover-", ".epub", context.cacheDir)
                try {
                    file.writeBytes(bytes)
                    ZipFile(file).use { zip ->
                        val container = zip.getEntry("META-INF/container.xml") ?: return@use null
                        val cp = parser(zip.getInputStream(container).use { it.readBytes() })
                        var opf: String? = null
                        var event = cp.eventType
                        while (event != XmlPullParser.END_DOCUMENT) {
                            if (event == XmlPullParser.START_TAG && cp.name.substringAfter(':') == "rootfile") {
                                opf = cp.getAttributeValue(null, "full-path")
                                if (!opf.isNullOrBlank()) break
                            }
                            event = cp.next()
                        }
                        val opfPath = opf ?: return@use null
                        val base = opfPath.substringBeforeLast('/', "")
                        val opfEntry = zip.getEntry(opfPath) ?: return@use null
                        val p = parser(zip.getInputStream(opfEntry).use { it.readBytes() })
                        val items = mutableMapOf<String, String>()
                        var coverId: String? = null
                        event = p.eventType
                        while (event != XmlPullParser.END_DOCUMENT) {
                            if (event == XmlPullParser.START_TAG) {
                                when (p.name.substringAfter(':')) {
                                    "item" -> {
                                        val id = p.getAttributeValue(null, "id")
                                        val href = p.getAttributeValue(null, "href")
                                        val props = p.getAttributeValue(null, "properties").orEmpty()
                                        if (!id.isNullOrBlank() && !href.isNullOrBlank()) {
                                            items[id] = href
                                            if (props.split(' ').contains("cover-image")) coverId = id
                                        }
                                    }
                                    "meta" -> if (p.getAttributeValue(null, "name") == "cover") {
                                        coverId = p.getAttributeValue(null, "content")
                                    }
                                }
                            }
                            event = p.next()
                        }
                        val href = coverId?.let { items[it] } ?: return@use null
                        val coverPath = normalizePath(if (base.isBlank()) href else "$base/$href")
                        zip.getEntry(coverPath)?.let { zip.getInputStream(it).use { stream -> stream.readBytes() } }
                    }
                } finally { file.delete() }
            }
            else -> null
        }
    }.getOrNull()

    private fun extractAuthor(ext: String, bytes: ByteArray): String {
        val source = decodeText(bytes)
        val patterns = when (ext) {
            "fb2" -> listOf(
                Regex("(?is)<first-name[^>]*>(.*?)</first-name>"),
                Regex("(?is)<middle-name[^>]*>(.*?)</middle-name>"),
                Regex("(?is)<last-name[^>]*>(.*?)</last-name>")
            )
            "epub" -> listOf(Regex("(?is)<(?:[\\w.-]+:)?creator\\b[^>]*>(.*?)</(?:[\\w.-]+:)?creator\\s*>"))
            else -> emptyList()
        }
        val parts = patterns.mapNotNull { regex ->
            regex.find(source)?.groupValues?.getOrNull(1)?.let {
                Html.fromHtml(it.replace(Regex("<[^>]+>"), " "), Html.FROM_HTML_MODE_LEGACY)
                    .toString().replace(Regex("\\s+"), " ").trim()
            }?.takeIf { it.isNotBlank() }
        }
        return parts.joinToString(" ").ifBlank { "Автор не указан" }
    }

    private fun parser(bytes: ByteArray): XmlPullParser =
        XmlPullParserFactory.newInstance().newPullParser().apply { setInput(ByteArrayInputStream(bytes), null) }

    private fun parseFb2(bytes: ByteArray): String {
        val p = parser(bytes)
        val out = StringBuilder()
        var inBody = false
        var e = p.eventType
        while (e != XmlPullParser.END_DOCUMENT) {
            when (e) {
                XmlPullParser.START_TAG -> if (p.name.substringAfter(':').equals("body", true)) inBody = true
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> if (inBody) out.append(p.text.orEmpty())
                XmlPullParser.END_TAG -> {
                    val tag = p.name.substringAfter(':').lowercase(Locale.ROOT)
                    if (inBody && tag in setOf("p", "v", "subtitle", "title", "empty-line", "section")) out.append('\\n')
                    if (tag == "body") inBody = false
                }
            }
            e = p.next()
        }
        return out.toString()
    }

    private fun extractTitle(ext: String, bytes: ByteArray): String {
        if (ext !in setOf("fb2", "epub")) return ""
        val source = decodeText(bytes)
        val pattern = if (ext == "fb2") {
            Regex("(?is)<book-title\\b[^>]*>(.*?)</book-title>")
        } else {
            Regex("(?is)<(?:[\\w.-]+:)?title\\b[^>]*>(.*?)</(?:[\\w.-]+:)?title\\s*>")
        }
        return pattern.find(source)?.groupValues?.getOrNull(1)?.let {
            Html.fromHtml(it.replace(Regex("<[^>]+>"), " "), Html.FROM_HTML_MODE_LEGACY)
                .toString().replace(Regex("\\s+"), " ").trim()
        }.orEmpty()
    }

    private fun parseEpub(context: Context, bytes: ByteArray): String {
        val file = File.createTempFile("bookvoice-", ".epub", context.cacheDir)
        try {
            file.writeBytes(bytes)
            ZipFile(file).use { zip ->
                val c = zip.getEntry("META-INF/container.xml") ?: error("В EPUB отсутствует container.xml")
                val cp = parser(zip.getInputStream(c).use { it.readBytes() })
                var opf: String? = null
                var e = cp.eventType
                while (e != XmlPullParser.END_DOCUMENT) {
                    if (e == XmlPullParser.START_TAG && cp.name.substringAfter(':') == "rootfile") {
                        opf = cp.getAttributeValue(null, "full-path")
                        if (!opf.isNullOrBlank()) break
                    }
                    e = cp.next()
                }
                val opfPath = opf ?: error("Не найден OPF-файл EPUB")
                val base = opfPath.substringBeforeLast('/', "")
                val opfEntry = zip.getEntry(opfPath) ?: error("Файл OPF не найден")
                val p = parser(zip.getInputStream(opfEntry).use { it.readBytes() })
                val manifest = mutableMapOf<String, String>()
                val spine = mutableListOf<String>()
                e = p.eventType
                while (e != XmlPullParser.END_DOCUMENT) {
                    if (e == XmlPullParser.START_TAG) when (p.name.substringAfter(':')) {
                        "item" -> {
                            val id = p.getAttributeValue(null, "id")
                            val href = p.getAttributeValue(null, "href")
                            val media = p.getAttributeValue(null, "media-type").orEmpty()
                            if (!id.isNullOrBlank() && !href.isNullOrBlank() &&
                                (media.contains("html") || href.endsWith(".xhtml", true) || href.endsWith(".html", true))) {
                                manifest[id] = normalizePath(if (base.isBlank()) href else "$base/$href")
                            }
                        }
                        "itemref" -> p.getAttributeValue(null, "idref")?.let { spine.add(it) }
                    }
                    e = p.next()
                }
                val chapters = spine.mapNotNull { id ->
                    manifest[id]?.let { path -> zip.getEntry(path)?.let { entry ->
                        htmlToText(decodeText(zip.getInputStream(entry).use { it.readBytes() }))
                    } }
                }
                if (chapters.isEmpty()) error("В EPUB не найдены главы")
                return chapters.joinToString("\n\n")
            }
        } finally { file.delete() }
    }

    private fun parseDocx(bytes: ByteArray): String {
        val file = File.createTempFile("bookvoice-", ".docx")
        try {
            file.writeBytes(bytes)
            ZipFile(file).use { zip ->
                val entry = zip.getEntry("word/document.xml") ?: error("В DOCX не найден основной документ")
                val p = parser(zip.getInputStream(entry).use { it.readBytes() })
                val out = StringBuilder()
                var e = p.eventType
                while (e != XmlPullParser.END_DOCUMENT) {
                    when (e) {
                        XmlPullParser.START_TAG -> when (p.name.substringAfter(':')) {
                            "t" -> out.append(p.nextText())
                            "tab" -> out.append('\t')
                            "br", "cr" -> out.append('\n')
                        }
                        XmlPullParser.END_TAG -> if (p.name.substringAfter(':') == "p") out.append('\n')
                    }
                    e = p.next()
                }
                return out.toString()
            }
        } finally { file.delete() }
    }

    private fun parsePdf(context: Context, bytes: ByteArray): String {
        PDFBoxResourceLoader.init(context.applicationContext)
        val file = File.createTempFile("bookvoice-", ".pdf", context.cacheDir)
        try {
            file.writeBytes(bytes)
            PDDocument.load(file).use { return PDFTextStripper().getText(it) }
        } finally { file.delete() }
    }

    private fun parseRtf(source: String): String = RtfTextParser.parse(source)

    private fun htmlToText(source: String): String {
        val clean = source.replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")
        return if (Build.VERSION.SDK_INT >= 24) {
            Html.fromHtml(clean, Html.FROM_HTML_MODE_COMPACT).toString()
        } else {
            Html.fromHtml(clean).toString()
        }
    }

    private fun decodeText(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val utf8 = runCatching { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString() }.getOrNull()
        if (utf8 != null && !utf8.contains('\uFFFD')) return utf8.removePrefix("\uFEFF")
        return runCatching { java.nio.charset.Charset.forName("windows-1251").decode(ByteBuffer.wrap(bytes)).toString() }
            .getOrElse { String(bytes, Charsets.ISO_8859_1) }
    }

    private fun normalizePath(path: String): String {
        val parts = mutableListOf<String>()
        path.replace('\\', '/').split('/').forEach {
            when (it) {
                "", "." -> Unit
                ".." -> { if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex) }
                else -> parts.add(it)
            }
        }
        return parts.joinToString("/")
    }
}
