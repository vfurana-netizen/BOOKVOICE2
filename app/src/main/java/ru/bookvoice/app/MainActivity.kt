package ru.bookvoice.app

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.InputStream

class MainActivity : Activity() {
    private var bookText = ""
    private lateinit var titleView: TextView
    private lateinit var statusView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(24, 42, 24, 24)
            setBackgroundColor(0xFF111318.toInt())
        }
        fun label(text: String, size: Float) = TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(-1)
            gravity = Gravity.CENTER
        }
        root.addView(label("BOOKVOICE", 30f))
        root.addView(label("Твоя библиотека. Твой голос.", 15f))
        titleView = label("Книга пока не выбрана", 18f)
        titleView.setPadding(0, 28, 0, 12)
        root.addView(titleView)
        statusView = label("Выбери FB2-файл на телефоне", 13f)
        statusView.setPadding(0, 0, 0, 18)
        root.addView(statusView)
        button(root, "Открыть книгу FB2") { chooseBook() }
        button(root, "▶ Начать / продолжить чтение") { control(PlaybackService.ACTION_PLAY) }
        button(root, "Ⅱ Пауза") { control(PlaybackService.ACTION_PAUSE) }
        button(root, "Остановить") { control(PlaybackService.ACTION_STOP) }
        root.addView(label("Виджет 1×1 добавляется через меню виджетов Android", 12f))
        setContentView(root)
    }

    private fun button(root: LinearLayout, text: String, action: () -> Unit) {
        root.addView(Button(this).apply {
            this.text = text
            setOnClickListener { action() }
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
    }

    private fun chooseBook() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try {
            startActivityForResult(intent, 41)
        } catch (e: Exception) {
            statusView.text = "Не удалось открыть выбор файлов"
            toast("Ошибка открытия файлов: ${e.message}")
        }
    }

    @Deprecated("Legacy result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 41) return
        if (resultCode != RESULT_OK) {
            statusView.text = "Файл не выбран"
            return
        }
        val uri = data?.data
        if (uri == null) {
            statusView.text = "Android не передал выбранный файл"
            toast("Не удалось получить файл")
            return
        }

        val displayName = queryDisplayName(uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Книга FB2"
        titleView.text = displayName
        statusView.text = "Файл выбран. Загружаю книгу…"
        try {
            val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            if (flags != 0) {
                try { contentResolver.takePersistableUriPermission(uri, flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                catch (_: Exception) { /* Некоторые файловые менеджеры не выдают постоянное разрешение. */ }
            }
            val stream = contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Не удалось открыть выбранный файл")
            val parsed = stream.use { parseFb2(it) }
            if (parsed.isBlank()) {
                bookText = ""
                statusView.text = "Файл выбран, но текст FB2 не найден"
                toast("В файле не найден текст книги. Проверь, что это FB2.")
                return
            }
            bookText = parsed
            openFileOutput("current_book.txt", MODE_PRIVATE).use {
                it.write(bookText.toByteArray(Charsets.UTF_8))
            }
            getSharedPreferences(PlaybackService.PREFS, MODE_PRIVATE).edit()
                .putInt(PlaybackService.KEY_POSITION, 0)
                .putBoolean(PlaybackService.KEY_PLAYING, false)
                .apply()
            statusView.text = "Книга загружена • ${bookText.length} символов"
            BookWidget.refresh(this)
            toast("Книга загружена")
        } catch (e: Exception) {
            statusView.text = "Не удалось загрузить книгу: ${e.localizedMessage ?: e.javaClass.simpleName}"
            toast("Ошибка FB2: ${e.localizedMessage ?: e.javaClass.simpleName}")
        }
    }

    private fun queryDisplayName(uri: android.net.Uri): String? {
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (_: Exception) { null }
    }

    private fun parseFb2(input: InputStream): String {
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setInput(input, null)
        val out = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> {
                    val value = parser.text.orEmpty()
                    if (value.isNotBlank()) out.append(value)
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name.lowercase()) {
                        "p", "v", "subtitle", "title", "empty-line" -> out.append("\n")
                    }
                }
            }
            event = parser.next()
        }
        return out.toString().replace(Regex("[\\t ]+"), " ")
            .replace(Regex("\\n{3,}"), "\\n\\n").trim()
    }

    private fun control(action: String) {
        val intent = Intent(this, PlaybackService::class.java).setAction(action)
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
        } catch (_: Exception) {
            toast("Не удалось запустить воспроизведение")
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}