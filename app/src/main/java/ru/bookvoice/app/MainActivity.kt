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
import android.widget.SeekBar
import android.os.Handler
import android.os.Looper
import android.widget.TextView
import android.widget.Toast
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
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
    private lateinit var seekBar: SeekBar
    private lateinit var elapsedView: TextView
    private lateinit var remainingView: TextView
    private val progressHandler = Handler(Looper.getMainLooper())
    private var userSeeking = false
    private val progressTick = object : Runnable { override fun run() { updatePlayerProgress(); progressHandler.postDelayed(this, 1000) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        renderLibrary()
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF071B22.toInt()) }
        val player = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(14), dp(18), dp(14))
            background = gradient(intArrayOf(0xFF123B45.toInt(), 0xFF0D2B35.toInt()), dp(22), 0xFF34717A.toInt())
            elevation = dp(9).toFloat()
        }
        player.addView(TextView(this).apply {
            text = "BOOKVOICE  ·  СЕЙЧАС ЧИТАЕМ"; textSize = 10f; letterSpacing = 0.14f; setTextColor(0xFF78D9D0.toInt())
        })
        currentView = TextView(this).apply {
            text = "Выберите книгу из библиотеки"; textSize = 16f; maxLines = 2
            typeface = android.graphics.Typeface.create("sans-serif-medium", 0); setTextColor(0xFFE7FAF8.toInt())
        }
        player.addView(currentView, margin(top = 5, bottom = 8))
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        controls.addView(playerButton("▶  Пуск") { control(PlaybackService.ACTION_PLAY) }, LinearLayout.LayoutParams(0, dp(46), 1f))
        controls.addView(playerButton("Ⅱ  Пауза") { control(PlaybackService.ACTION_PAUSE) }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { leftMargin = dp(7) })
        controls.addView(playerButton("■  Стоп") { control(PlaybackService.ACTION_STOP) }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { leftMargin = dp(7) })
        player.addView(controls)
        seekBar = SeekBar(this).apply {
            max = 1000
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar?) { userSeeking = true }
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) { }
                override fun onStopTrackingTouch(bar: SeekBar?) {
                    userSeeking = false
                    val totalChunks = getCurrentChunkCount()
                    if (totalChunks > 0) {
                        val target = ((bar?.progress ?: 0) * totalChunks / 1000).coerceIn(0, totalChunks - 1)
                        val intent = Intent(this@MainActivity, PlaybackService::class.java)
                            .setAction(PlaybackService.ACTION_SEEK).putExtra(PlaybackService.EXTRA_SEEK_INDEX, target)
                        try { if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent) }
                        catch (_: Exception) { toast("Не удалось перемотать книгу") }
                    }
                }
            })
        }
        player.addView(seekBar, margin(top = 3))
        val timeRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        elapsedView = TextView(this).apply { text = "00:00"; textSize = 11f; setTextColor(0xFFA4C7C8.toInt()) }
        remainingView = TextView(this).apply { text = "Осталось --:--  ·  Всего --:--"; textSize = 11f; setTextColor(0xFFA4C7C8.toInt()) }
        timeRow.addView(elapsedView)
        timeRow.addView(remainingView, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12) })
        player.addView(timeRow)
        root.addView(player, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(10), dp(12), dp(8)) })

        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(28)); setBackgroundColor(0xFF071B22.toInt())
        }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(page) }
        val heading = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        heading.addView(TextView(this).apply {
            text = "Моя библиотека"; textSize = 22f
            typeface = android.graphics.Typeface.create("sans-serif-medium", 0); setTextColor(0xFFE7FAF8.toInt())
        }, LinearLayout.LayoutParams(0, dp(42), 1f))
        countView = TextView(this).apply { textSize = 12f; setTextColor(0xFF9FC3C5.toInt()) }
        heading.addView(countView)
        page.addView(heading)
        page.addView(playerButton("＋   Добавить книги") { chooseBooks() }.apply {
            textSize = 15f; setTextColor(0xFFE8FFFF.toInt())
            background = gradient(intArrayOf(0xFF1D9A9A.toInt(), 0xFF116B79.toInt()), dp(16), 0xFF55D7CE.toInt())
            elevation = dp(7).toFloat()
            applyPressFeedback(this, dp(16))
        }, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(8) })
        statusView = TextView(this).apply {
            text = "Выбирай сразу несколько книг: FB2, EPUB, TXT, PDF, DOCX, HTML, RTF"
            textSize = 11f; setTextColor(0xFF8FB4B8.toInt())
        }
        page.addView(statusView, margin(top = 9, bottom = 16))
        libraryGrid = GridLayout(this).apply { columnCount = 2; useDefaultMargins = false }
        page.addView(libraryGrid, LinearLayout.LayoutParams(-1, -2))
        page.addView(playerButton("Настройки русского голоса") { showVoiceSettings() },
            LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(18) })
        page.addView(TextView(this).apply {
            text = "ОФЛАЙН-ЧТЕНИЕ  ·  БЕЗ РЕКЛАМЫ"; textSize = 9f; letterSpacing = 0.12f
            gravity = Gravity.CENTER; setTextColor(0xFF637484.toInt())
        }, margin(top = 22))
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        progressHandler.removeCallbacks(progressTick); progressHandler.post(progressTick)
    }

    private fun showVoiceSettings() {
        val prefs = getSharedPreferences(PlaybackService.PREFS, MODE_PRIVATE)
        val voices = arrayOf("Мужской · G6000 (Piper)", "Женский · Mari (Piper)")
        val saved = prefs.getString(PlaybackService.KEY_PIPER_VOICE, PiperSpeechEngine.RUSLAN)
        val selected = if (saved == PiperSpeechEngine.IRINA) 1 else 0
        AlertDialog.Builder(this)
            .setTitle("Русский нейроголос")
            .setSingleChoiceItems(voices, selected) { dialog, which ->
                val voiceId = if (which == 1) PiperSpeechEngine.IRINA else PiperSpeechEngine.RUSLAN
                prefs.edit().putString(PlaybackService.KEY_PIPER_VOICE, voiceId).apply()
                statusView.text = "Выбран голос: " + voices[which] + ". Скачивание начнётся при первом чтении."
                dialog.dismiss()
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun getCurrentTextLength(): Int = runCatching {
        java.io.File(filesDir, "current_book.txt").takeIf { it.exists() }?.readText()?.length ?: 0
    }.getOrDefault(0)

    // Keep the progress/seek calculation identical to PlaybackService.splitText().
    // The previous implementation used Android TTS' input limit, while Piper
    // reads 350-character paragraph chunks. That made the seek bar jump to the
    // wrong position in long books.
    private fun getCurrentChunkCount(): Int {
        val text = runCatching {
            java.io.File(filesDir, "current_book.txt").takeIf { it.exists() }?.readText()
        }.getOrNull().orEmpty()
        if (text.isBlank()) return 0
        var count = 0
        text.split(Regex("\\s*\\n+\\s*")).filter { it.isNotBlank() }.forEach { paragraph ->
            var rest = paragraph.trim()
            while (rest.length > 350) {
                var cut = rest.lastIndexOf(' ', 350)
                if (cut < 175) cut = 350
                count++
                rest = rest.substring(cut).trim()
            }
            if (rest.isNotBlank()) count++
        }
        return count
    }

    private fun formatTime(seconds: Long): String {
        val safe = seconds.coerceAtLeast(0)
        val hours = safe / 3600
        return if (hours > 0) String.format(Locale.getDefault(), "%d:%02d:%02d", hours, (safe % 3600) / 60, safe % 60)
        else String.format(Locale.getDefault(), "%02d:%02d", safe / 60, safe % 60)
    }

    private fun updatePlayerProgress() {
        if (!::seekBar.isInitialized || !::elapsedView.isInitialized) return
        val length = getCurrentTextLength()
        val chunks = getCurrentChunkCount()
        if (length <= 0 || chunks <= 0) {
            if (!userSeeking) seekBar.progress = 0
            elapsedView.text = "00:00"; remainingView.text = "Осталось --:--  ·  Всего --:--"; return
        }
        val prefs = getSharedPreferences(PlaybackService.PREFS, MODE_PRIVATE)
        val position = prefs.getInt(PlaybackService.KEY_POSITION, 0).coerceIn(0, chunks)
        val totalSeconds = (length / 900.0 * 60.0).toLong().coerceAtLeast(1)
        val elapsed = (totalSeconds * position / chunks).toLong()
        if (!userSeeking) seekBar.progress = (position * 1000 / chunks).coerceIn(0, 1000)
        elapsedView.text = formatTime(elapsed)
        remainingView.text = "Осталось " + formatTime(totalSeconds - elapsed) + "  ·  Всего " + formatTime(totalSeconds)
    }

    private fun renderLibrary() {
        libraryGrid.removeAllViews()
        val books = BookLibrary.all(this)
        countView.text = books.size.toString() + " книг"
        if (books.isEmpty()) {
            libraryGrid.addView(TextView(this).apply {
                text = "Здесь пока пусто. Добавь сразу несколько книг, и они появятся на полках."
                textSize = 14f; setTextColor(0xFF9FC3C5.toInt()); gravity = Gravity.CENTER
                setPadding(dp(20), dp(30), dp(20), dp(30))
                background = gradient(intArrayOf(0xFF10323B.toInt(), 0xFF0B252E.toInt()), dp(18), 0xFF24515A.toInt())
                elevation = dp(4).toFloat()
            }, GridLayout.LayoutParams().apply { width = resources.displayMetrics.widthPixels - dp(40); height = -2 })
            return
        }
        val cardWidth = (resources.displayMetrics.widthPixels - dp(52)) / 2
        books.forEachIndexed { index, book ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(11), dp(11), dp(11), dp(13))
                background = gradient(intArrayOf(0xFF123943.toInt(), 0xFF0D2933.toInt()), dp(18), 0xFF28545D.toInt())
                elevation = dp(5).toFloat()
                isClickable = true; isFocusable = true
                applyPressFeedback(this, dp(18))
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
                setTextColor(0xFF9CF0E5.toInt())
                background = android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    intArrayOf(coverColor(index), 0xFF172B3A.toInt())
                ).apply { cornerRadius = dp(11).toFloat() }
            }, LinearLayout.LayoutParams(-1, dp(132)))
            card.addView(TextView(this).apply {
                text = book.title; textSize = 14f; maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
                setTextColor(0xFFE7FAF8.toInt())
            }, margin(top = 10))
            card.addView(TextView(this).apply {
                text = book.author; textSize = 11f; maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(0xFF9FC3C5.toInt())
            }, margin(top = 4))
            card.addView(TextView(this).apply {
                text = book.format; textSize = 9f; letterSpacing = 0.1f
                setTextColor(0xFF6ED4CA.toInt())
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
        // Do not trust LANG_AVAILABLE alone: some OEM engines report Russian support
        // while leaving the active synthesis locale set to English or Chinese.
        val verifiedLocale = runCatching { engine.voice?.locale ?: engine.language }.getOrNull()
            ?: russianVoice?.locale
        if (verifiedLocale?.language?.equals("ru", ignoreCase = true) != true) {
            val actual = verifiedLocale?.toLanguageTag() ?: "не определён"
            statusView.text = "Озвучивание остановлено: движок выбрал язык $actual вместо русского. Выбери другой TTS-движок или установи русский голос."
            toast("Движок не переключился на русский язык")
            return
        }
        engine.setSpeechRate(1.0f)
        engine.setPitch(1.0f)
        val sample = "Проверка русского голоса. Сейчас приложение читает текст на русском языке. Один, два, три. Проверка связи."
        val activeVoice = runCatching { engine.voice?.name ?: "системный голос" }.getOrDefault("неизвестен")
        val activeLocale = runCatching { (engine.voice?.locale ?: engine.language).toLanguageTag() }.getOrDefault("неизвестен")
        val engineName = runCatching { engine.defaultEngine ?: "системный движок" }.getOrDefault("неизвестен")
        val details = "Движок: $engineName · Голос: $activeVoice · Язык: $activeLocale"
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {
                runOnUiThread { statusView.text = "Русский голос работает. $details" }
            }
            override fun onDone(id: String?) {
                runOnUiThread {
                    statusView.text = "Проверка завершена успешно. $details"
                    releaseVoiceTestEngine()
                }
            }
            override fun onError(id: String?) {
                runOnUiThread {
                    statusView.text = "Движок не смог озвучить русский текст. Проверь голос и его языковые данные. $details"
                    releaseVoiceTestEngine()
                }
            }
            override fun onError(id: String?, errorCode: Int) {
                runOnUiThread {
                    statusView.text = "Ошибка русского голоса: $errorCode. Проверь языковые данные TTS. $details"
                    releaseVoiceTestEngine()
                }
            }
        })
        statusView.text = "Отправили русскую фразу на озвучивание… $details"
        val speakResult = engine.speak(sample, TextToSpeech.QUEUE_FLUSH, null, "bookvoice_russian_test")
        if (speakResult != TextToSpeech.SUCCESS) {
            statusView.text = "Android не принял команду озвучивания. $details"
        }
    }

    private fun releaseVoiceTestEngine() {
        voiceTestTts?.let { engine ->
            runCatching { engine.stop() }
            runCatching { engine.shutdown() }
        }
        voiceTestTts = null
    }

    override fun onDestroy() {
        progressHandler.removeCallbacks(progressTick)
        releaseVoiceTestEngine()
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
        text = label; textSize = 12f; isAllCaps = false
        typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
        setTextColor(0xFFE5FFFF.toInt())
        background = gradient(intArrayOf(0xFF205B66.toInt(), 0xFF123B46.toInt()), dp(14), 0xFF3D858A.toInt())
        elevation = dp(6).toFloat()
        applyPressFeedback(this, dp(14))
        setOnClickListener { action() }
    }

    private fun gradient(colors: IntArray, radius: Int, stroke: Int? = null) =
        android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, colors
        ).apply {
            cornerRadius = radius.toFloat()
            if (stroke != null) setStroke(dp(1), stroke)
        }

    private fun applyPressFeedback(view: android.view.View, radius: Int) {
        val mask = rounded(0xFFFFFFFF.toInt(), radius)
        view.foreground = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x667CFFF0.toInt()),
            null,
            mask
        )
        view.isClickable = true
        view.isFocusable = true
        view.setOnTouchListener { target, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    target.animate().scaleX(0.97f).scaleY(0.97f).setDuration(85).start()
                    target.elevation = dp(2).toFloat()
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    target.animate().scaleX(1f).scaleY(1f).setDuration(110).start()
                    target.elevation = dp(6).toFloat()
                }
            }
            false
        }
    }

    private fun control(action: String) {
        // Release the settings/test TTS client before the playback service creates
        // its own TTS instance. Keeping two clients alive can stall OEM engines.
        releaseVoiceTestEngine()
        engineDiscoveryTts?.let { runCatching { it.shutdown() } }
        engineDiscoveryTts = null
        statusView.text = when (action) {
            PlaybackService.ACTION_PLAY -> "Запускаем чтение…"
            PlaybackService.ACTION_PAUSE -> "Останавливаем чтение…"
            else -> "Останавливаем воспроизведение…"
        }
        val intent = Intent(this, PlaybackService::class.java).setAction(action)
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
        } catch (e: Exception) {
            statusView.text = "Не удалось запустить сервис чтения: ${e.localizedMessage ?: "ошибка Android"}"
            toast("Не удалось запустить воспроизведение")
        }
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
