package ru.bookvoice.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class LibraryBook(
    val id: String,
    val title: String,
    val author: String,
    val format: String,
    val textFile: String,
    val addedAt: Long,
    val coverFile: String? = null
)

object BookLibrary {
    private const val PREFS = "bookvoice_library"
    private const val KEY_BOOKS = "books"

    fun all(context: Context): List<LibraryBook> {
        val json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_BOOKS, "[]") ?: "[]"
        val array = runCatching { JSONArray(json) }.getOrElse { JSONArray() }
        return (0 until array.length()).mapNotNull { i ->
            runCatching {
                val o = array.getJSONObject(i)
                LibraryBook(
                    o.getString("id"), o.getString("title"),
                    o.optString("author", "Автор не указан"),
                    o.optString("format", ""), o.getString("textFile"),
                    o.optLong("addedAt"), o.optString("coverFile").takeIf { it.isNotBlank() }
                )
            }.getOrNull()
        }.filter { File(context.filesDir, it.textFile).exists() }
            .sortedByDescending { it.addedAt }
    }

    fun add(context: Context, title: String, author: String, format: String, text: String, coverBytes: ByteArray? = null): LibraryBook {
        val id = UUID.randomUUID().toString()
        val fileName = "book_$id.txt"
        File(context.filesDir, fileName).writeText(text, Charsets.UTF_8)
        val books = all(context).toMutableList()
        val coverFile = coverBytes?.takeIf { it.isNotEmpty() }?.let { bytes ->
            val ext = when {
                bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "jpg"
                bytes.size > 8 && bytes[0] == 0x89.toByte() -> "png"
                else -> "img"
            }
            "cover_$id.$ext".also { File(context.filesDir, it).writeBytes(bytes) }
        }
        val book = LibraryBook(id, title, author.ifBlank { "Автор не указан" }, format, fileName, System.currentTimeMillis(), coverFile)
        books.add(0, book)
        save(context, books)
        return book
    }

    fun loadText(context: Context, book: LibraryBook): String =
        File(context.filesDir, book.textFile).readText(Charsets.UTF_8)

    fun delete(context: Context, book: LibraryBook) {
        File(context.filesDir, book.textFile).delete()
        book.coverFile?.let { File(context.filesDir, it).delete() }
        save(context, all(context).filterNot { it.id == book.id })
    }

    private fun save(context: Context, books: List<LibraryBook>) {
        val array = JSONArray()
        books.forEach { b ->
            array.put(JSONObject().apply {
                put("id", b.id); put("title", b.title); put("author", b.author)
                put("format", b.format); put("textFile", b.textFile); put("addedAt", b.addedAt); put("coverFile", b.coverFile)
            })
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_BOOKS, array.toString()).apply()
    }
}
