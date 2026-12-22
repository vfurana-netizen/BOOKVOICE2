package ru.bookvoice.app

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.xmlpull.v1.XmlPullParserFactory
import java.io.InputStream

class MainActivity : Activity() {
    private var bookText = ""
    private lateinit var titleView: TextView
    private lateinit var statusView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(24, 42, 24, 24); setBackgroundColor(0xFF111318.toInt())
        }
        fun label(text: String, size: Float) = TextView(this).apply {
            this.text = text; textSize = size; setTextColor(-1); gravity = Gravity.CENTER
        }
        root.addView(label("BOOKVOICE", 30f))
        root.addView(label("Твоя библиотека. Твой голос.", 15f))
        titleView = label("Книга пока не выбрана", 18f)
        root.addView(titleView)
        statusView = label("Офлайн-озвучка через голосовой движок Android", 13f)
        root.addView(statusView)
        button(root, "Открыть книгу FB2") { chooseBook() }
        button(root, "▶ Начать / продолжить чтение") { control(PlaybackService.ACTION_PLAY) }
        button(root, "Ⅱ Пауза") { control(PlaybackService.ACTION_PAUSE) }
        button(root, "Остановить") { control(PlaybackService.ACTION_STOP) }
        root.addView(label("Виджет 1×1 добавляется через меню виджетов Android", 12f))
        setContentView(root)
    }

    private fun button(root: LinearLayout, text: String, action: () -> Unit) {
        root.addView(Button(this).apply { this.text = text; setOnClickListener { action() } },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun chooseBook() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }
        startActivityForResult(i, 41)
    }

    @Deprecated("Legacy result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 41 && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                contentResolver.openInputStream(uri)?.use { bookText = parseFb2(it) }
                if (bookText.isBlank()) { toast("В файле не найден текст книги"); return }
                openFileOutput("current_book.txt", MODE_PRIVATE).use { it.write(bookText.toByteArray(Charsets.UTF_8)) }
                getSharedPreferences(PlaybackService.PREFS, MODE_PRIVATE).edit()
                    .putInt(PlaybackService.KEY_POSITION, 0).putBoolean(PlaybackService.KEY_PLAYING, false).apply()
                titleView.text = uri.lastPathSegment?.substringAfterLast('/') ?: "Книга FB2"
                statusView.text = "Книга загружена • ${bookText.length} символов"
                BookWidget.refresh(this)
            } catch (e: Exception) { toast("Ошибка чтения FB2: ${e.message}") }
        }
    }

    private fun parseFb2(input: InputStream): String {
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setInput(input, "UTF-8")
        val out = StringBuilder()
        var event = parser.eventType
        while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (event == org.xmlpull.v1.XmlPullParser.TEXT) {
                val value = parser.text?.trim().orEmpty()
                if (value.isNotEmpty()) out.append(value).append(". ")
            }
            event = parser.next()
        }
        return out.toString()
    }

    private fun control(action: String) {
        val i = Intent(this, PlaybackService::class.java).setAction(action)
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        } catch (_: Exception) { toast("Не удалось запустить воспроизведение") }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}