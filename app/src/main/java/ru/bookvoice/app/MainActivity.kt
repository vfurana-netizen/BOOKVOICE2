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

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(24), dp(22), dp(28))
            setBackgroundColor(0xFF0B0F14.toInt())
        }
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            addView(page)
        }

        val brandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brand = TextView(this).apply {
            text = "BOOKVOICE"
            textSize = 23f
            letterSpacing = 0.13f
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
            setTextColor(0xFFF4F0E8.toInt())
        }
        brandRow.addView(brand, LinearLayout.LayoutParams(0, dp(42), 1f))
        val version = TextView(this).apply {
            text = "BETA  ·  0.2"
            textSize = 10f
            letterSpacing = 0.08f
            setTextColor(0xFF9AABBA.toInt())
            background = rounded(0xFF1A2530.toInt(), dp(12))
            setPadding(dp(11), dp(7), dp(11), dp(7))
        }
        brandRow.addView(version)
        page.addView(brandRow)

        val tagline = TextView(this).apply {
            text = "ТВОЯ БИБЛИОТЕКА. ТВОЙ ГОЛОС."
            textSize = 10f
            letterSpacing = 0.16f
            setTextColor(0xFF8C9AA8.toInt())
        }
        val taglineParams = LinearLayout.LayoutParams(-1, -2)
        taglineParams.topMargin = dp(5)
        page.addView(tagline, taglineParams)

        val section = TextView(this).apply {
            text = "СЕЙЧАС ЧИТАЕМ"
            textSize = 10f
            letterSpacing = 0.15f
            setTextColor(0xFFB7A078.toInt())
        }
        val sectionParams = LinearLayout.LayoutParams(-1, -2)
        sectionParams.topMargin = dp(34)
        page.addView(section, sectionParams)

        val bookCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            background = rounded(0xFF151D26.toInt(), dp(22), 0xFF26313D.toInt())
        }
        val bookTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val cover = TextView(this).apply {
            text = "Aa"
            textSize = 30f
            gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.create("serif", android.graphics.Typeface.BOLD)
            setTextColor(0xFFE6C78D.toInt())
            background = rounded(0xFF293746.toInt(), dp(14))
        }
        bookTop.addView(cover, LinearLayout.LayoutParams(dp(66), dp(88)))
        val bookInfo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), 0, 0, 0)
        }
        val eyebrow = TextView(this).apply {
            text = "ВАША КНИГА"
            textSize = 9f
            letterSpacing = 0.13f
            setTextColor(0xFF8797A7.toInt())
        }
        bookInfo.addView(eyebrow)
        titleView = TextView(this).apply {
            text = "Книга пока не выбрана"
            textSize = 18f
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setTextColor(0xFFF4F0E8.toInt())
        }
        val titleParams = LinearLayout.LayoutParams(-1, -2)
        titleParams.topMargin = dp(8)
        bookInfo.addView(titleView, titleParams)
        bookTop.addView(bookInfo, LinearLayout.LayoutParams(0, -2, 1f))
        bookCard.addView(bookTop)

        statusView = TextView(this).apply {
            text = "Выбери файл FB2, который хранится на телефоне"
            textSize = 12f
            setTextColor(0xFF9AA8B5.toInt())
        }
        val statusParams = LinearLayout.LayoutParams(-1, -2)
        statusParams.topMargin = dp(18)
        bookCard.addView(statusView, statusParams)

        val openButton = Button(this).apply {
            text = "＋   Открыть книгу FB2"
            textSize = 14f
            isAllCaps = false
            typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
            setTextColor(0xFF101820.toInt())
            background = rounded(0xFFE2C18A.toInt(), dp(14))
            setOnClickListener { chooseBook() }
        }
        val openParams = LinearLayout.LayoutParams(-1, dp(54))
        openParams.topMargin = dp(18)
        bookCard.addView(openButton, openParams)

        val cardParams = LinearLayout.LayoutParams(-1, -2)
        cardParams.topMargin = dp(14)
        page.addView(bookCard, cardParams)

        val controlsLabel = TextView(this).apply {
            text = "УПРАВЛЕНИЕ"
            textSize = 10f
            letterSpacing = 0.15f
            setTextColor(0xFFB7A078.toInt())
        }
        val controlsParams = LinearLayout.LayoutParams(-1, -2)
        controlsParams.topMargin = dp(30)
        page.addView(controlsLabel, controlsParams)

        val playButton = Button(this).apply {
            text = "▶     Начать чтение"
            textSize = 16f
            isAllCaps = false
            typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
            setTextColor(0xFF101820.toInt())
            background = rounded(0xFFE2C18A.toInt(), dp(16))
            setOnClickListener { control(PlaybackService.ACTION_PLAY) }
        }
        val playParams = LinearLayout.LayoutParams(-1, dp(62))
        playParams.topMargin = dp(14)
        page.addView(playButton, playParams)

        val secondary = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val pauseButton = Button(this).apply {
            text = "Ⅱ  Пауза"
            textSize = 13f
            isAllCaps = false
            setTextColor(0xFFE8EDF2.toInt())
            background = rounded(0xFF202B36.toInt(), dp(14))
            setOnClickListener { control(PlaybackService.ACTION_PAUSE) }
        }
        val stopButton = Button(this).apply {
            text = "■  Стоп"
            textSize = 13f
            isAllCaps = false
            setTextColor(0xFFE8EDF2.toInt())
            background = rounded(0xFF202B36.toInt(), dp(14))
            setOnClickListener { control(PlaybackService.ACTION_STOP) }
        }
        secondary.addView(pauseButton, LinearLayout.LayoutParams(0, dp(52), 1f))
        val stopParams = LinearLayout.LayoutParams(0, dp(52), 1f)
        stopParams.leftMargin = dp(10)
        secondary.addView(stopButton, stopParams)
        val secondaryParams = LinearLayout.LayoutParams(-1, -2)
        secondaryParams.topMargin = dp(10)
        page.addView(secondary, secondaryParams)

        val footer = TextView(this).apply {
            text = "ОФЛАЙН-ЧТЕНИЕ  ·  БЕЗ РЕКЛАМЫ"
            textSize = 9f
            letterSpacing = 0.12f
            gravity = Gravity.CENTER
            setTextColor(0xFF687887.toInt())
        }
        val footerParams = LinearLayout.LayoutParams(-1, -2)
        footerParams.topMargin = dp(34)
        page.addView(footer, footerParams)

        setContentView(scroll)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radius: Int, stroke: Int? = null): android.graphics.drawable.GradientDrawable {
        return android.graphics.drawable.GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius.toFloat()
            if (stroke != null) setStroke(dp(1), stroke)
        }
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