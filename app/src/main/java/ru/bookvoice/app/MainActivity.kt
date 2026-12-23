package ru.bookvoice.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.widget.Button
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

class MainActivity : Activity(), TextToSpeech.OnInitListener {
    private var voiceTestTts: TextToSpeech? = null
    private var engineDiscoveryTts: TextToSpeech? = null

    private lateinit var page: LinearLayout
    private lateinit var countView: TextView
    private lateinit var currentView: TextView
    private lateinit var libraryGrid: GridLayout
    private lateinit var statusView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        renderLibrary()
    }

    private fun buildScreen() {
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(28))
            setBackgroundColor(0xFF0B1016.toInt())
        }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(page) }
        val brandRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        brandRow.addView(TextView(this).apply {
            text = "BOOKVOICE"; textSize = 24f; letterSpacing = 0.12f
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
            setTextColor(0xFFF4F0E8.toInt())
        }, LinearLayout.LayoutParams(0, dp(42), 1f))
        brandRow.addView(TextView(this).apply {
            text = "YOUR LIBRARY"; textSize = 9f; letterSpacing = 0.1f
            setTextColor(0xFFE4C48F.toInt()); background = rounded(0xFF202B36.toInt(), dp(12))
            setPadding(dp(10), dp(7), dp(10), dp(7))
        })
        page.addView(brandRow)
        page.addView(TextView(this).apply {
            text = "ТВОЯ БИБЛИОТЕКА. ТВОЙ ГОЛОС."
            textSize = 10f; letterSpacing = 0.16f; setTextColor(0xFF8293A3.toInt())
        }, margin(top = 4))

        val nowCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(17), dp(15), dp(17), dp(15))
            background = rounded(0xFF17212B.toInt(), dp(18), 0xFF2B3946.toInt())
        }
        nowCard.addView(TextView(this).apply {
            text = "СЕЙЧАС В ПЛЕЕРЕ"; textSize = 9f; letterSpacing = 0.14f
            setTextColor(0xFFE2C18A.toInt())
        })
        currentView = TextView(this).apply {
            text = "Выберите книгу из библиотеки"; textSize = 16f; maxLines = 2
            typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
            setTextColor(0xFFF4F0E8.toInt())
        }
        nowCard.addView(currentView, margin(top = 7))
        page.addView(nowCard, margin(top = 22))

        val heading = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        heading.addView(TextView(this).apply {
            text = "Моя библиотека"; textSize = 22f
            typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
            setTextColor(0xFFF4F0E8.toInt())
        }, LinearLayout.LayoutParams(0, -2, 1f))
        countView = TextView(this).apply { textSize = 12f; setTextColor(0xFF9BAAB7.toInt()) }
        heading.addView(countView)
        page.addView(heading, margin(top = 28, bottom = 12))

        page.addView(Button(this).apply {
            text = "＋   Добавить книги"; textSize = 15f; isAllCaps = false
            typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
            setTextColor(0xFF111820.toInt()); background = rounded(0xFFE2C18A.toInt(), dp(15))
            setOnClickListener { chooseBooks() }
        }, LinearLayout.LayoutParams(-1, dp(54)))

        statusView = TextView(this).apply {
            text = "Можно выбрать сразу несколько файлов: FB2, EPUB, TXT, PDF, DOCX, HTML, RTF"
            textSize = 11f; setTextColor(0xFF8999A8.toInt())
        }
        page.addView(statusView, margin(top = 9, bottom = 16))
        libraryGrid = GridLayout(this).apply { columnCount = 2; useDefaultMargins = false }
        page.addView(libraryGrid, LinearLayout.LayoutParams(-1, -2))

        page.addView(TextView(this).apply {
            text = "УПРАВЛЕНИЕ ВОСПРОИЗВЕДЕНИЕМ"; textSize = 9f; letterSpacing = 0.14f
            setTextColor(0xFFE2C18A.toInt())
        }, margin(top = 26, bottom = 10))
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        controls.addView(playerButton("▶  Читать") { control(PlaybackService.ACTION_PLAY) },
            LinearLayout.LayoutParams(0, dp(50), 1f))
        controls.addView(playerButton("Ⅱ  Пауза") { control(PlaybackService.ACTION_PAUSE) },
            LinearLayout.LayoutParams(0, dp(50), 1f).apply { leftMargin = dp(8) })
        controls.addView(playerButton("■") { control(PlaybackService.ACTION_STOP) },
            LinearLayout.LayoutParams(dp(54), dp(50)).apply { leftMargin = dp(8) })
        page.addView(controls)
        page.addView(playerButton("Выбрать движок озвучки") {
            showEnginePicker()
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
        page.addView(playerButton("Выбрать русский голос") {
            showVoicePicker()
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
        page.addView(playerButton("Проверить русский голос") {
            startVoiceTest()
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
        page.addView(playerButton("Настройки голосов Android") {
            try { startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
            catch (_: Exception) { toast("Открой настройки Android → Синтез речи") }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
        page.addView(TextView(this).apply {
            text = "ОФЛАЙН-ЧТЕНИЕ  ·  БЕЗ РЕКЛАМЫ"; textSize = 9f; letterSpacing = 0.12f
            gravity = Gravity.CENTER; setTextColor(0xFF637484.toInt())
        }, margin(top = 26))
        setContentView(scroll)
    }

    private fun renderLibrary() {
        libraryGrid.removeAllViews()
        val books = BookLibrary.all(this)
        countView.text = books.size.toString() + " книг"
        if (books.isEmpty()) {
            libraryGrid.addView(TextView(this).apply {
                text = "Здесь пока пусто. Добавь сразу несколько книг, и они появятся на полках."
                textSize = 14f; setTextColor(0xFF9BAAB7.toInt()); gravity = Gravity.CENTER
                setPadding(dp(20), dp(30), dp(20), dp(30))
                background = rounded(0xFF151E27.toInt(), dp(16))
            }, GridLayout.LayoutParams().apply { width = resources.displayMetrics.widthPixels - dp(40); height = -2 })
            return
        }
        val cardWidth = (resources.displayMetrics.widthPixels - dp(52)) / 2
        books.forEachIndexed { index, book ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(11), dp(11), dp(11), dp(13))
                background = rounded(0xFF17212B.toInt(), dp(16), 0xFF263441.toInt())
                isClickable = true; isFocusable = true
                setOnClickListener { selectBook(book) }
                setOnLongClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Удалить книгу?")
                        .setMessage("«" + book.title + "» будет удалена из библиотеки.")
                        .setNegativeButton("Отмена", null)
                        .setPositiveButton("Удалить") { _, _ -> BookLibrary.delete(this@MainActivity, book); renderLibrary() }
                        .show()
                    true
                }
            }
            card.addView(TextView(this).apply {
                text = monogram(book.title); textSize = 34f; gravity = Gravity.CENTER
                typeface = android.graphics.Typeface.create("serif", android.graphics.Typeface.BOLD)
                setTextColor(0xFFF0D7AA.toInt())
                background = android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    intArrayOf(coverColor(index), 0xFF172B3A.toInt())
                ).apply { cornerRadius = dp(11).toFloat() }
            }, LinearLayout.LayoutParams(-1, dp(132)))
            card.addView(TextView(this).apply {
                text = book.title; textSize = 14f; maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
                setTextColor(0xFFF4F0E8.toInt())
            }, margin(top = 10))
            card.addView(TextView(this).apply {
                text = book.author; textSize = 11f; maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(0xFF9BAAB7.toInt())
            }, margin(top = 4))
            card.addView(TextView(this).apply {
                text = book.format; textSize = 9f; letterSpacing = 0.1f
                setTextColor(0xFFE2C18A.toInt())
            }, margin(top = 7))
            libraryGrid.addView(card, GridLayout.LayoutParams().apply {
                width = cardWidth; height = -2
                setMargins(if (index % 2 == 0) 0 else dp(8), 0, 0, dp(10))
            })
        }
    }

    private fun selectBook(book: LibraryBook) {
        try {
            val text = BookLibrary.loadText(this, book)
            // Destroy the previous playback session so its cached chunks cannot continue the old book.
            stopService(Intent(this, PlaybackService::class.java))
            openFileOutput("current_book.txt", MODE_PRIVATE).use { it.write(text.toByteArray(Charsets.UTF_8)) }
            getSharedPreferences(PlaybackService.PREFS, MODE_PRIVATE).edit()
                .putInt(PlaybackService.KEY_POSITION, 0)
                .putBoolean(PlaybackService.KEY_PLAYING, false).apply()
            currentView.text = book.title
            BookWidget.refresh(this)
            statusView.text = "Выбрана книга «" + book.title + "» • " + text.length + " символов"
            toast("Книга готова к чтению")
        } catch (e: Exception) { toast("Не удалось открыть книгу: " + e.localizedMessage) }
    }

    private fun chooseBooks() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try { startActivityForResult(intent, 42) }
        catch (e: Exception) { toast("Не удалось открыть выбор файлов: " + e.message) }
    }

    @Deprecated("Legacy result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 42 || resultCode != RESULT_OK || data == null) return
        val uris = linkedSetOf<android.net.Uri>()
        data.clipData?.let { clip -> for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris.add(it) } }
        data.data?.let { uris.add(it) }
        if (uris.isEmpty()) { toast("Файлы не выбраны"); return }
        var importedCount = 0
        val errors = mutableListOf<String>()
        uris.forEach { uri ->
            try {
                val name = queryDisplayName(uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Книга"
                val flags = data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION
                if (flags != 0) runCatching { contentResolver.takePersistableUriPermission(uri, flags) }
                val stream = contentResolver.openInputStream(uri) ?: error("Не удалось открыть файл")
                val imported = BookImporter.import(this, name, stream)
                BookLibrary.add(this, imported.title, imported.author, imported.format, imported.text)
                importedCount++
            } catch (e: Exception) {
                errors.add((uri.lastPathSegment ?: "Файл") + ": " + (e.localizedMessage ?: "ошибка импорта"))
            }
        }
        renderLibrary()
        statusView.text = "Добавлено: " + importedCount + " из " + uris.size +
            if (errors.isEmpty()) " • библиотека обновлена" else " • ошибок: " + errors.size
        if (importedCount > 0) toast("Добавлено книг: " + importedCount)
        if (errors.isNotEmpty()) AlertDialog.Builder(this).setTitle("Некоторые файлы не импортированы")
            .setMessage(errors.take(6).joinToString("\n")).setPositiveButton("Понятно", null).show()
    }


    private fun showEnginePicker() {
        statusView.text = "Ищем установленные движки озвучки…"
        engineDiscoveryTts?.shutdown()
        engineDiscoveryTts = TextToSpeech(this, TextToSpeech.OnInitListener { status ->
            runOnUiThread {
                if (status != TextToSpeech.SUCCESS) {
                    statusView.text = "Не удалось получить список движков озвучки."
                    toast("Список TTS-движков недоступен")
                    return@runOnUiThread
                }
                val engines = runCatching { engineDiscoveryTts?.engines.orEmpty() }
                    .getOrDefault(emptyList())
                val labels = mutableListOf("Системный движок по умолчанию")
                labels.addAll(engines.map { it.label + " (" + it.name + ")" })
                val saved = getSharedPreferences(PlaybackService.PREFS, MODE_PRIVATE)
                    .getString(PlaybackService.KEY_TTS_ENGINE, "").orEmpty()
                val selected = if (saved.isBlank()) 0 else
                    (engines.indexOfFirst { it.name == saved } + 1).coerceAtLeast(0)
                AlertDialog.Builder(this)
                    .setTitle("Движок озвучки")
                    .setSingleChoiceItems(labels.toTypedArray(), selected) { dialog, which ->
                        val packageName = if (which == 0) "" else engines[which - 1].name
                        getSharedPreferences(PlaybackService.PREFS, MODE_PRIVATE).edit()
                            .putString(PlaybackService.KEY_TTS_ENGINE, packageName).apply()
                        engineDiscoveryTts?.shutdown()
                        engineDiscoveryTts = null
                        voiceTestTts?.stop()
                        voiceTestTts?.shutdown()
                        startVoiceTest()
                        statusView.text = if (packageName.isBlank())
                            "Выбран системный движок. Проверь русский голос."
                        else "Выбран движок: " + engines[which - 1].label
                        dialog.dismiss()
                    }
                    .setNegativeButton("Отмена") { _, _ ->
                        engineDiscoveryTts?.shutdown()
                        engineDiscoveryTts = null
                    }
                    .show()
            }
        })
    }

    private fun showVoicePicker() {
        statusView.text = "Загружаем русские голоса выбранного движка…"
        engineDiscoveryTts?.shutdown()
        val selectedEngine = getSharedPreferences(PlaybackService.PREFS, MODE_PRIVATE)
            .getString(PlaybackService.KEY_TTS_ENGINE, "").orEmpty()
        val listener = TextToSpeech.OnInitListener { status ->
            runOnUiThread {
                if (status != TextToSpeech.SUCCESS) {
                    statusView.text = "Не удалось открыть список голосов."
                    return@runOnUiThread
                }
                val voices = runCatching {
                    engineDiscoveryTts?.voices.orEmpty()
                        .filter { it.locale.language.equals("ru", true) }
                        .sortedWith(compareBy<Voice> { it.isNetworkConnectionRequired }.thenBy { it.name })
                }.getOrDefault(emptyList())
                if (voices.isEmpty()) {
                    statusView.text = "Этот движок не предоставляет русские голоса. Выбери другой движок или установи русский пакет."
                    engineDiscoveryTts?.shutdown()
                    engineDiscoveryTts = null
                    toast("Русские голоса не найдены")
                    return@runOnUiThread
                }
                val labels = voices.map {
                    it.name + if (it.isNetworkConnectionRequired) " · онлайн" else " · офлайн"
                }.toTypedArray()
                val saved = getSharedPreferences(PlaybackService.PREFS, MODE_PRIVATE)
                    .getString(PlaybackService.KEY_TTS_VOICE, "").orEmpty()
                val selected = voices.indexOfFirst { it.name == saved }.coerceAtLeast(0)
                AlertDialog.Builder(this)
                    .setTitle("Русский голос")
                    .setSingleChoiceItems(labels, selected) { dialog, which ->
                        getSharedPreferences(PlaybackService.PREFS, MODE_PRIVATE).edit()
                            .putString(PlaybackService.KEY_TTS_VOICE, voices[which].name).apply()
                        engineDiscoveryTts?.shutdown()
                        engineDiscoveryTts = null
                        startVoiceTest()
                        dialog.dismiss()
                    }
                    .setNegativeButton("Отмена") { _, _ ->
                        engineDiscoveryTts?.shutdown()
                        engineDiscoveryTts = null
                    }
                    .show()
            }
        }
        engineDiscoveryTts = if (selectedEngine.isBlank()) TextToSpeech(this, listener)
            else TextToSpeech(this, listener, selectedEngine)
    }

    private fun startVoiceTest() {
        voiceTestTts?.stop()
        voiceTestTts?.shutdown()
        val selectedEngine = getSharedPreferences(PlaybackService.PREFS, MODE_PRIVATE)
            .getString(PlaybackService.KEY_TTS_ENGINE, "").orEmpty()
        voiceTestTts = if (selectedEngine.isBlank()) {
            TextToSpeech(this, this)
        } else {
            TextToSpeech(this, this, selectedEngine)
        }
        statusView.text = "Проверяем русский голос выбранного движка…"
    }

    override fun onInit(status: Int) {
        val engine = voiceTestTts ?: return
        if (status != TextToSpeech.SUCCESS) {
            statusView.text = "Не удалось запустить движок синтеза речи Android."
            toast("Ошибка запуска синтеза речи")
            return
        }
        val voicePrefs = getSharedPreferences(PlaybackService.PREFS, MODE_PRIVATE)
        val savedVoice = voicePrefs.getString(PlaybackService.KEY_TTS_VOICE, "").orEmpty()
        val russianVoices = runCatching {
            engine.voices?.filter { it.locale.language.equals("ru", true) }
                ?.sortedBy { it.isNetworkConnectionRequired }
                .orEmpty()
        }.getOrDefault(emptyList())
        val russianVoice = russianVoices.firstOrNull { it.name == savedVoice }
            ?: russianVoices.firstOrNull()
        val result = runCatching {
            if (russianVoice != null) {
                // Some engines reset the selected voice when setLanguage is called.
                val languageStatus = engine.setLanguage(russianVoice.locale)
                if (languageStatus >= TextToSpeech.LANG_AVAILABLE) engine.voice = russianVoice
                languageStatus
            } else engine.setLanguage(Locale("ru", "RU"))
        }.getOrElse { TextToSpeech.LANG_NOT_SUPPORTED }
        if (result < TextToSpeech.LANG_AVAILABLE) {
            statusView.text = "Русские голосовые данные не установлены. Открой настройки голосов Android и установи русский язык."
            toast("Русский голос не найден. Нужна установка голосовых данных.")
            runCatching { startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)) }
            return
        }
        engine.setSpeechRate(1.0f)
        engine.setPitch(1.0f)
        val sample = "Проверка русского голоса. BOOKVOICE готов читать книги на русском языке."
        val speakResult = engine.speak(sample, TextToSpeech.QUEUE_FLUSH, null, "bookvoice_russian_test")
        val activeVoice = runCatching { engine.voice?.name ?: "системный голос" }.getOrDefault("неизвестен")
        statusView.text = if (speakResult == TextToSpeech.SUCCESS)
            "Тест отправлен в движок. Голос: $activeVoice"
        else "Русский голос найден, но Android не начал воспроизведение."
    }

    override fun onDestroy() {
        voiceTestTts?.stop()
        voiceTestTts?.shutdown()
        voiceTestTts = null
        engineDiscoveryTts?.shutdown()
        engineDiscoveryTts = null
        super.onDestroy()
    }

    private fun queryDisplayName(uri: android.net.Uri): String? = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    } catch (_: Exception) { null }

    private fun playerButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label; textSize = 12f; isAllCaps = false; setTextColor(0xFFE8EDF2.toInt())
        background = rounded(0xFF202B36.toInt(), dp(13)); setOnClickListener { action() }
    }

    private fun control(action: String) {
        val intent = Intent(this, PlaybackService::class.java).setAction(action)
        try { if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent) }
        catch (_: Exception) { toast("Не удалось запустить воспроизведение") }
    }

    private fun monogram(title: String): String = title.trim().split(Regex("\\s+"))
        .take(2).mapNotNull { it.firstOrNull()?.uppercaseChar() }.joinToString("").ifBlank { "BV" }

    private fun coverColor(index: Int): Int {
        val colors = intArrayOf(0xFF455B72.toInt(), 0xFF655044.toInt(), 0xFF485E55.toInt(),
            0xFF5B4C68.toInt(), 0xFF70584A.toInt(), 0xFF3E5D68.toInt())
        return colors[index % colors.size]
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun margin(top: Int = 0, bottom: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = dp(top); bottomMargin = dp(bottom)
    }
    private fun rounded(color: Int, radius: Int, stroke: Int? = null) =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(color); cornerRadius = radius.toFloat()
            if (stroke != null) setStroke(dp(1), stroke)
        }
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
