package ru.bookvoice.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Portable BOOKVOICE backup. Contains the library index, book text, covers,
 * current reading text and playback preferences. Restore validates the whole
 * archive before replacing any existing user data.
 */
object LibraryBackup {
    private const val LIBRARY_PREFS = "bookvoice_library"
    private const val PLAYBACK_PREFS = "bookvoice"
    private const val MANIFEST = "backup.json"
    private const val DATA_DIR = "data/"
    private const val MAX_BACKUP_BYTES = 512L * 1024L * 1024L
    private const val MAX_MANIFEST_BYTES = 4L * 1024L * 1024L
    private const val MAX_ENTRIES = 10000

    fun export(context: Context, output: OutputStream) {
        val prefs = JSONObject().apply {
            put(LIBRARY_PREFS, encodePreferences(context.getSharedPreferences(LIBRARY_PREFS, Context.MODE_PRIVATE).all))
            put(PLAYBACK_PREFS, encodePreferences(context.getSharedPreferences(PLAYBACK_PREFS, Context.MODE_PRIVATE).all))
        }
        val files = context.filesDir.listFiles().orEmpty()
            .filter { it.isFile && isUserDataFile(it.name) }
            .sortedBy { it.name }
        val manifest = JSONObject().apply {
            put("format", "BOOKVOICE_BACKUP")
            put("version", 1)
            put("createdAt", System.currentTimeMillis())
            put("preferences", prefs)
            put("files", JSONArray().apply { files.forEach { put(it.name) } })
        }

        ZipOutputStream(output.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(manifest.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            files.forEach { file ->
                zip.putNextEntry(ZipEntry(DATA_DIR + file.name))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    fun restore(context: Context, input: InputStream) {
        val staged = File(context.cacheDir, "bookvoice-restore-${System.currentTimeMillis()}")
        if (!staged.mkdirs()) error("Не удалось подготовить восстановление")
        try {
            var manifest: JSONObject? = null
            val seenEntries = linkedSetOf<String>()
            var totalBytes = 0L
            ZipInputStream(input.buffered()).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (seenEntries.size >= MAX_ENTRIES) error("В архиве слишком много файлов")
                    if (!seenEntries.add(entry.name)) error("В архиве повторяется элемент: ${entry.name}")
                    if (entry.isDirectory) {
                        zip.closeEntry()
                        entry = zip.nextEntry
                        continue
                    }
                    when {
                        entry.name == MANIFEST -> {
                            if (manifest != null) error("В архиве повторяется манифест")
                            val bytes = zip.readLimited(MAX_MANIFEST_BYTES)
                            totalBytes += bytes.size
                            manifest = JSONObject(bytes.toString(Charsets.UTF_8))
                        }
                        entry.name.startsWith(DATA_DIR) -> {
                            val name = entry.name.removePrefix(DATA_DIR)
                            if (!isUserDataFile(name) || name.contains('/') || name.contains('\\')) {
                                error("В архиве найден недопустимый файл")
                            }
                            val target = File(staged, name)
                            target.outputStream().use { output ->
                                val buffer = ByteArray(8192)
                                while (true) {
                                    val count = zip.read(buffer)
                                    if (count < 0) break
                                    totalBytes += count
                                    if (totalBytes > MAX_BACKUP_BYTES) error("Резервная копия слишком большая")
                                    output.write(buffer, 0, count)
                                }
                            }
                        }
                        else -> error("В архиве найден неизвестный элемент: ${entry.name}")
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }

            val data = manifest ?: error("Резервная копия не содержит манифест")
            if (data.optString("format") != "BOOKVOICE_BACKUP" || data.optInt("version") != 1) {
                error("Формат резервной копии не поддерживается")
            }
            val expectedFiles = data.optJSONArray("files") ?: error("В манифесте нет списка файлов")
            val expectedNames = linkedSetOf<String>()
            for (i in 0 until expectedFiles.length()) {
                val name = expectedFiles.getString(i)
                if (!isUserDataFile(name) || !expectedNames.add(name) || !File(staged, name).isFile) {
                    error("Список файлов в резервной копии повреждён: $name")
                }
            }
            val actualNames = seenEntries.filter { it.startsWith(DATA_DIR) }.map { it.removePrefix(DATA_DIR) }.toSet()
            if (actualNames != expectedNames) error("Состав файлов архива не совпадает с манифестом")
            val prefs = data.optJSONObject("preferences") ?: error("В копии нет настроек")
            val libraryValues = decodePreferences(prefs.optJSONObject(LIBRARY_PREFS) ?: JSONObject())
            val libraryJson = libraryValues["books"] as? String ?: "[]"
            val libraryIndex = JSONArray(libraryJson)
            for (i in 0 until libraryIndex.length()) {
                val book = libraryIndex.optJSONObject(i) ?: error("Повреждена запись книги в библиотеке")
                val textName = book.optString("textFile")
                val coverName = book.optString("coverFile")
                if (!textName.matches(Regex("book_[0-9a-fA-F-]+\\.txt")) || !File(staged, textName).isFile) {
                    error("В копии отсутствует текст книги: $textName")
                }
                if (coverName.isNotBlank() && (!isUserDataFile(coverName) || !File(staged, coverName).isFile)) {
                    error("В копии отсутствует обложка: $coverName")
                }
            }

            val playbackValues = decodePreferences(prefs.optJSONObject(PLAYBACK_PREFS) ?: JSONObject())
            val libraryPrefs = context.getSharedPreferences(LIBRARY_PREFS, Context.MODE_PRIVATE)
            val playbackPrefs = context.getSharedPreferences(PLAYBACK_PREFS, Context.MODE_PRIVATE)
            val oldLibraryValues = decodePreferences(encodePreferences(libraryPrefs.all))
            val oldPlaybackValues = decodePreferences(encodePreferences(playbackPrefs.all))
            val rollback = File(context.cacheDir, "bookvoice-rollback-${System.currentTimeMillis()}")
            if (!rollback.mkdirs()) error("Не удалось подготовить защитную копию")
            var preserveRollback = false
            try {
                // Finish the safety snapshot before changing any live user data.
                context.filesDir.listFiles().orEmpty()
                    .filter { it.isFile && isUserDataFile(it.name) }
                    .forEach { old ->
                        old.copyTo(File(rollback, old.name), overwrite = true)
                    }
                try {
                    context.filesDir.listFiles().orEmpty()
                        .filter { it.isFile && isUserDataFile(it.name) }
                        .forEach { if (!it.delete()) error("Не удалось заменить файл ${it.name}") }
                    staged.listFiles().orEmpty().forEach { source ->
                        source.copyTo(File(context.filesDir, source.name), overwrite = true)
                    }
                    writePreferences(libraryPrefs, libraryValues)
                    writePreferences(playbackPrefs, playbackValues)
                } catch (failure: Throwable) {
                    try {
                        context.filesDir.listFiles().orEmpty()
                            .filter { it.isFile && isUserDataFile(it.name) }
                            .forEach { if (!it.delete()) error("Не удалось очистить файл при откате: ${it.name}") }
                        rollback.listFiles().orEmpty().forEach { saved ->
                            saved.copyTo(File(context.filesDir, saved.name), overwrite = true)
                        }
                        writePreferences(libraryPrefs, oldLibraryValues)
                        writePreferences(playbackPrefs, oldPlaybackValues)
                    } catch (rollbackFailure: Throwable) {
                        // Keep the recovery snapshot on disk if automatic rollback itself fails.
                        preserveRollback = true
                        failure.addSuppressed(rollbackFailure)
                        throw IllegalStateException(
                            "Восстановление прервано, защитная копия сохранена: ${rollback.absolutePath}",
                            failure
                        )
                    }
                    throw failure
                }
            } finally {
                if (!preserveRollback) rollback.deleteRecursively()
            }
        } finally {
            staged.deleteRecursively()
        }
    }

    private fun InputStream.readLimited(limit: Long): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            val count = read(buffer)
            if (count < 0) break
            total += count
            if (total > limit) error("Слишком большой манифест резервной копии")
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun isUserDataFile(name: String): Boolean =
        name == "current_book.txt" ||
            name.matches(Regex("book_[0-9a-fA-F-]+\\.txt")) ||
            name.matches(Regex("cover_[0-9a-fA-F-]+\\.(jpg|png|img)"))

    private fun encodePreferences(values: Map<String, *>): JSONObject = JSONObject().apply {
        values.forEach { (key, value) ->
            val encoded = JSONObject()
            when (value) {
                is String -> encoded.put("type", "string").put("value", value)
                is Boolean -> encoded.put("type", "boolean").put("value", value)
                is Int -> encoded.put("type", "int").put("value", value)
                is Long -> encoded.put("type", "long").put("value", value)
                is Float -> encoded.put("type", "float").put("value", value.toDouble())
                is Set<*> -> encoded.put("type", "strings").put("value", JSONArray(value.filterIsInstance<String>()))
                else -> return@forEach
            }
            put(key, encoded)
        }
    }

    private fun decodePreferences(json: JSONObject): Map<String, Any> {
        val result = linkedMapOf<String, Any>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = json.optJSONObject(key) ?: continue
            when (value.optString("type")) {
                "string" -> result[key] = value.optString("value")
                "boolean" -> result[key] = value.optBoolean("value")
                "int" -> result[key] = value.optInt("value")
                "long" -> result[key] = value.optLong("value")
                "float" -> result[key] = value.optDouble("value").toFloat()
                "strings" -> {
                    val array = value.optJSONArray("value") ?: JSONArray()
                    result[key] = (0 until array.length()).map { array.getString(it) }.toSet()
                }
            }
        }
        return result
    }

    private fun writePreferences(
        preferences: android.content.SharedPreferences,
        values: Map<String, Any>
    ) {
        val editor = preferences.edit().clear()
        values.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            }
        }
        check(editor.commit()) { "Не удалось сохранить настройки резервной копии" }
    }
}
