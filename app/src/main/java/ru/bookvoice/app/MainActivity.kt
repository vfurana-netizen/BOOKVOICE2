package ru.bookvoice.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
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
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class MainActivity : Activity(), TextToSpeech.OnInitListener {
    private var voiceTestTts: TextToSpeech? = null
    private var engineDiscoveryTts: TextToSpeech? = null

    private lateinit var page: LinearLayout
    private lateinit var countView: TextView
    private lateinit var currentView: TextView
    private lateinit var libraryGrid: GridLayout
    private lateinit var libraryScroll: ScrollView
    private lateinit var mainScroll: ScrollView
    private lateinit var statusView: TextView
    private lateinit var libraryInfoView: TextView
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
        val diagnostic = runCatching {
            java.io.File(filesDir, "playback_diagnostic.txt").takeIf { it.exists() }?.readText()
        }.getOrNull()
        if (!diagnostic.isNullOrBlank()) statusView.text = "Последняя диагностика: $diagnostic"
    }

    override fun onResume() {
        super.onResume()
        if (::libraryGrid.isInitialized) renderLibrary()
        if (::currentView.isInitialized) {
            val title = getSharedPreferences(PlaybackService.PREFS, MODE_PRIVATE)
                .getString("current_book_title", null)
            if (!title.isNullOrBlank()) currentView.text = title
        }
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF101A2B.toInt(), 0xFF080D17.toInt(), 0xFF111827.toInt())
            )
        }
        val mainContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(20))
        }
        mainScroll = ScrollView(this).apply {
            isFillViewport = true
            addView(mainContent)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(12))
        }
        header.addView(playerButton("☰") { libraryScroll.visibility = android.view.View.VISIBLE; mainScroll.visibility = android.view.View.GONE },
            LinearLayout.LayoutParams(dp(48), dp(46)))
        header.addView(TextView(this).apply {
            text = "◈  BOOKVOICE"
            textSize = 23f
            letterSpacing = 0.04f
            typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.NORMAL)
            setTextColor(0xFFF2F5FA.toInt())
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(0, dp(50), 1f))
        header.addView(playerButton("⚙") { showVoiceSettings() }, LinearLayout.LayoutParams(dp(48), dp(46)))
        mainContent.addView(header)

        mainContent.addView(playerButton("＋   Добавить книгу", true) { chooseBooks() },
            LinearLayout.LayoutParams(-1, dp(54)).apply { bottomMargin = dp(12) })

        val player = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = rounded(0xFF151F2C.toInt(), dp(26), 0xFF2A3748.toInt())
            elevation = dp(2).toFloat()
        }
        player.addView(TextView(this).apply {
            text = "СЕЙЧАС ЧИТАЕМ"
            textSize = 10f; letterSpacing = 0.18f
            setTextColor(0xFF9AA9BA.toInt())
        })
        currentView = TextView(this).apply {
            text = "Выберите книгу из библиотеки"
            textSize = 23f; maxLines = 2
            typeface = android.graphics.Typeface.create("sans-serif-bold", android.graphics.Typeface.NORMAL)
            setTextColor(0xFFF2F5FA.toInt())
        }
        player.addView(currentView, margin(top = 7, bottom = 4))
        player.addView(TextView(this).apply {
            text = "ТЕКСТ И ВОСПРОИЗВЕДЕНИЕ  ·  BOOKVOICE"
            textSize = 10f; letterSpacing = 0.12f
            setTextColor(0xFF9AA9BA.toInt())
        }, margin(bottom = 10))

        val textPreview = runCatching {
            java.io.File(filesDir, "current_book.txt").takeIf { it.exists() }?.readText(Charsets.UTF_8)
                ?.trim()?.take(230)
        }.getOrNull().orEmpty()
        player.addView(TextView(this).apply {
            text = textPreview.ifBlank { "Текст выбранной книги появится здесь. Открой библиотеку и выбери книгу." }
            textSize = 16f
            setLineSpacing(dp(4).toFloat(), 1.04f)
            maxLines = 5
            setTextColor(0xFFC5CFDA.toInt())
        }, margin(bottom = 14))

        val seekPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        seekBar = SeekBar(this).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(0xFF087CFA.toInt())
            thumbTintList = android.content.res.ColorStateList.valueOf(0xFF087CFA.toInt())
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar?) { userSeeking = true }
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) { }
                override fun onStopTrackingTouch(bar: SeekBar?) {
                    userSeeking = false
                    val totalPages = getCurrentChunkCount()
                    if (totalPages > 0) {
                        val targetPage = ((bar?.progress ?: 0) * totalPages / 1000).coerceIn(0, totalPages - 1)
                        val fullText = java.io.File(filesDir, "current_book.txt").readText(Charsets.UTF_8)
                        val pages = splitTextForDisplay(fullText, 700)
                        val targetChar = pageStartChar(fullText, pages, targetPage)
                        val intent = Intent(this@MainActivity, PlaybackService::class.java)
                            .setAction(PlaybackService.ACTION_SEEK_CHAR)
                            .putExtra(PlaybackService.EXTRA_SEEK_CHAR, targetChar)
                        try { if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent) }
                        catch (_: Exception) { toast("Не удалось перейти к странице") }
                    }
                }
            })
        }
        seekPanel.addView(seekBar)
        val timeRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        elapsedView = TextView(this).apply { text = "00:00"; textSize = 12f; setTextColor(0xFFAAB6C5.toInt()) }
        remainingView = TextView(this).apply { text = "Осталось --:-- · Всего --:--"; textSize = 11f; setTextColor(0xFF9AA9BA.toInt()); gravity = Gravity.END }
        timeRow.addView(elapsedView)
        timeRow.addView(remainingView, LinearLayout.LayoutParams(0, -2, 1f))
        seekPanel.addView(timeRow)
        player.addView(seekPanel, margin(bottom = 12))

        val skipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        skipRow.addView(playerButton("↶  10 сек") { skipPlayback(-10) }, LinearLayout.LayoutParams(0, dp(48), 1f))
        skipRow.addView(playerButton("10 сек  ↷") { skipPlayback(10) }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { leftMargin = dp(8) })
        player.addView(skipRow, margin(bottom = 12))

        player.addView(playerButton("▶   ВОСПРОИЗВЕСТИ", true) { control(PlaybackService.ACTION_PLAY) },
            LinearLayout.LayoutParams(-1, dp(62)).apply { bottomMargin = dp(8) })
        val secondary = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        secondary.addView(playerButton("Ⅱ  Пауза") { control(PlaybackService.ACTION_PAUSE) }, LinearLayout.LayoutParams(0, dp(44), 1f))
        secondary.addView(playerButton("■  Стоп") { control(PlaybackService.ACTION_STOP) }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(8) })
        player.addView(secondary)
        mainContent.addView(player)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, dp(12))
        }
        actions.addView(playerButton("▤  Библиотека") {
            libraryScroll.visibility = android.view.View.VISIBLE
            mainScroll.visibility = android.view.View.GONE
        }, LinearLayout.LayoutParams(0, dp(54), 1f))
        actions.addView(playerButton("Aa  Читать") { showReadingPage() },
            LinearLayout.LayoutParams(0, dp(54), 1f).apply { leftMargin = dp(8) })
        mainContent.addView(actions)

        val voicePanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(13), dp(14), dp(13))
            background = rounded(0xFF151F2C.toInt(), dp(22), 0xFF2A3748.toInt())
        }
        voicePanel.addView(TextView(this).apply {
            text = "ГОЛОС И ДВИЖОК"
            textSize = 10f; letterSpacing = 0.14f; setTextColor(0xFF9AA9BA.toInt())
        })
        voicePanel.addView(playerButton("Настроить RuVoice / Silero и скорость  ›") { showVoiceSettings() },
            LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(7) })
        voicePanel.addView(TextView(this).apply {
            text = "Piper · резервный офлайн-движок"
            textSize = 12f; setTextColor(0xFF9AA9BA.toInt())
        }, margin(top = 5))
        mainContent.addView(voicePanel)
        statusView = TextView(this).apply {
            text = "Готово к чтению"
            textSize = 11f; setTextColor(0xFF8292A6.toInt())
            setPadding(dp(4), dp(10), dp(4), dp(4))
        }
        mainContent.addView(statusView)
        root.addView(mainScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(28))
            setBackgroundColor(0xFF0B111B.toInt())
        }
        libraryScroll = ScrollView(this).apply { isFillViewport = true; addView(page); visibility = android.view.View.GONE }
        val heading = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        heading.addView(TextView(this).apply {
            text = "Моя библиотека"; textSize = 24f
            typeface = android.graphics.Typeface.create("sans-serif-bold", android.graphics.Typeface.NORMAL)
            setTextColor(0xFFF2F5FA.toInt())
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        countView = TextView(this).apply { textSize = 12f; setTextColor(0xFF9AA9BA.toInt()) }
        heading.addView(countView)
        page.addView(heading)
        page.addView(playerButton("←  На главную") {
            libraryScroll.visibility = android.view.View.GONE
            mainScroll.visibility = android.view.View.VISIBLE
        }, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(5) })
        page.addView(playerButton("＋   Добавить книги") { chooseBooks() },
            LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(10) })
        page.addView(playerButton("↗  Создать резервную копию") { createLibraryBackup() },
            LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
        page.addView(playerButton("↙  Восстановить резервную копию") { restoreLibraryBackup() },
            LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(6) })
        libraryInfoView = TextView(this).apply {
            text = "FB2 · EPUB · TXT · PDF · DOCX · HTML · RTF"
            textSize = 11f; setTextColor(0xFF9AA9BA.toInt())
        }
        page.addView(libraryInfoView, margin(top = 10, bottom = 16))
        libraryGrid = GridLayout(this).apply { columnCount = 2; useDefaultMargins = false }
        page.addView(libraryGrid, LinearLayout.LayoutParams(-1, -2))
        page.addView(TextView(this).apply {
            text = "BOOKVOICE  ·  ОФЛАЙН-ЧТЕНИЕ"
            textSize = 9f; letterSpacing = 0.16f; gravity = Gravity.CENTER
            setTextColor(0xFF8292A6.toInt())
        }, margin(top = 22))
        root.addView(libraryScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        // Apply system-bar insets ourselves so content never sits beneath the status/navigation bars.
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = 0xFF0B111B.toInt()
        window.navigationBarColor = 0xFF0B111B.toInt()
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
            view.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }
        setContentView(root)
        ViewCompat.requestApplyInsets(root)
        progressHandler.removeCallbacks(progressTick)
        progressHandler.post(progressTick)
    }

    private fun splitTextForDisplay(source: String, limit: Int): List<String> {
        if (source.isBlank()) return emptyList()
        val result = mutableListOf<String>()
        var remaining = source.trim()
        while (remaining.isNotEmpty()) {
            if (remaining.length <= limit) {
                result.add(remaining)
                break
            }
            var cut = remaining.lastIndexOfAny(charArrayOf('.', '!', '?', '…', '\n', ';', ':'), limit)
            if (cut < limit / 2) cut = remaining.lastIndexOf(' ', limit)
            if (cut < limit / 2) cut = limit
            result.add(remaining.substring(0, cut).trim())
            remaining = remaining.substring(cut).trimStart()
        }
        return result.filter { it.isNotBlank() }
    }

    private fun showReadingPage() {
        val fullText = runCatching { java.io.File(filesDir, "current_book.txt").readText(Charsets.UTF_8) }.getOrNull()
        if (fullText.isNullOrBlank()) { toast("Сначала выбери книгу"); return }
        val displayChunks = splitTextForDisplay(fullText, 700)
        if (displayChunks.isEmpty()) { toast("В книге нет текста"); return }

        val prefs = getSharedPreferences(PlaybackService.PREFS, MODE_PRIVATE)
        val bookId = prefs.getString(PlaybackService.KEY_BOOK_ID, "").orEmpty()
        fun pageForChar(charPos: Int): Int {
            var searchFrom = 0
            displayChunks.forEachIndexed { page, chunk ->
                val found = fullText.indexOf(chunk, searchFrom)
                if (found < 0 || charPos < found + chunk.length) return page
                searchFrom = found + chunk.length
            }
            return displayChunks.lastIndex
        }
        fun charForPage(page: Int): Int = pageStartChar(fullText, displayChunks, page)

        val savedChars = if (bookId.isNotBlank()) prefs.getInt("position_chars_$bookId", 0) else 0
        var selected = pageForChar(savedChars)
        var userBrowsing = false
        var userDragging = false
        var lastPlaybackPage = selected

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(14))
            setBackgroundColor(0xFF101824.toInt())
        }
        lateinit var dialog: android.app.Dialog
        val topBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val pageLabel = TextView(this).apply {
            textSize = 14f
            setTextColor(0xFFE2C18A.toInt())
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        }
        topBar.addView(pageLabel, LinearLayout.LayoutParams(0, dp(48), 1f))
        topBar.addView(playerButton("Закрыть") { dialog.dismiss() }, LinearLayout.LayoutParams(dp(104), dp(42)))
        
        val pageText = TextView(this).apply {
            textSize = 20f
            setTextColor(0xFFE7EDF5.toInt())
            setLineSpacing(dp(7).toFloat(), 1.08f)
            setPadding(dp(2), dp(8), dp(2), dp(20))
            textIsSelectable = false
        }
        val scroller = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = android.view.View.OVER_SCROLL_NEVER
            addView(pageText, android.widget.FrameLayout.LayoutParams(-1, -2))
        }
        val positionBar = SeekBar(this).apply {
            max = displayChunks.lastIndex
            progress = selected
            progressTintList = android.content.res.ColorStateList.valueOf(0xFF61C9B8.toInt())
            thumbTintList = android.content.res.ColorStateList.valueOf(0xFF8CE0D2.toInt())
        }
        var highlightedRange: Pair<Int, Int>? = null
        fun highlightAt(absoluteChar: Int, scrollToText: Boolean = false) {
            if (selected !in displayChunks.indices) return
            val chunk = displayChunks[selected]
            val pageStart = charForPage(selected)
            val local = (absoluteChar - pageStart).coerceIn(0, chunk.length)
            var start = local
            while (start > 0 && chunk[start - 1] !in charArrayOf('.', '!', '?', '…', '\n')) start--
            while (start < chunk.length && chunk[start].isWhitespace()) start++
            var end = local
            while (end < chunk.length && chunk[end] !in charArrayOf('.', '!', '?', '…', '\n')) end++
            if (end < chunk.length) end++
            if (end <= start) return
            val range = start to end
            if (highlightedRange == range && pageText.text is android.text.Spannable) return
            val styled = android.text.SpannableString(chunk)
            styled.setSpan(
                android.text.style.BackgroundColorSpan(0xFF315B78.toInt()),
                start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            styled.setSpan(
                android.text.style.ForegroundColorSpan(0xFFFFFFFF.toInt()),
                start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            styled.setSpan(
                android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            pageText.text = styled
            highlightedRange = range
            if (scrollToText) {
                pageText.post {
                    val layout = pageText.layout ?: return@post
                    val line = layout.getLineForOffset(start)
                    val y = layout.getLineTop(line) - dp(80)
                    scroller.smoothScrollTo(0, y.coerceAtLeast(0))
                }
            }
        }
        fun renderPage(page: Int) {
            selected = page.coerceIn(0, displayChunks.lastIndex)
            pageLabel.text = "СТРАНИЦА  ${selected + 1} / ${displayChunks.size}"
            pageText.text = displayChunks[selected]
            highlightedRange = null
            if (positionBar.progress != selected) positionBar.progress = selected
            scroller.scrollTo(0, 0)
        }
        fun goToAudioPosition() {
            val intent = Intent(this, PlaybackService::class.java).setAction(PlaybackService.ACTION_SEEK_CHAR)
                .putExtra(PlaybackService.EXTRA_SEEK_CHAR, charForPage(selected))
            try {
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
                userBrowsing = false
                toast("Переход к выбранной странице")
            } catch (_: Exception) { toast("Не удалось перейти к выбранной странице") }
        }
        positionBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar?) { userDragging = true; userBrowsing = true }
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) renderPage(progress)
            }
            override fun onStopTrackingTouch(bar: SeekBar?) { userDragging = false }
        })

        val navigation = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        navigation.addView(playerButton("‹  Назад") { userBrowsing = true; renderPage(selected - 1) },
            LinearLayout.LayoutParams(0, dp(46), 1f))
        navigation.addView(playerButton("Вперёд  ›") { userBrowsing = true; renderPage(selected + 1) },
            LinearLayout.LayoutParams(0, dp(46), 1f).apply { leftMargin = dp(8) })

        val audioControls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        audioControls.addView(playerButton("↶  10 сек") { skipPlayback(-10) }, LinearLayout.LayoutParams(0, dp(42), 1f))
        audioControls.addView(playerButton("10 сек  ↷") { skipPlayback(10) }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(6) })

        panel.addView(topBar)
        panel.addView(audioControls, margin(top = 4, bottom = 8))
        panel.addView(scroller, LinearLayout.LayoutParams(-1, 0, 1f))
        panel.addView(navigation, margin(top = 8, bottom = 3))
        panel.addView(positionBar)
        panel.addView(playerButton("ПЕРЕЙТИ К ЭТОЙ СТРАНИЦЕ В АУДИО", true) { goToAudioPosition() },
            LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(5) })

        // Swipe left/right changes the reading page; vertical movement remains native ScrollView scrolling.
        var downX = 0f
        var downY = 0f
        val swipeListener = android.view.View.OnTouchListener { _, event ->
            when (event.action) {
                android.view.MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y; false }
                android.view.MotionEvent.ACTION_UP -> {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (kotlin.math.abs(dx) > dp(64) && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.25f) {
                        userBrowsing = true
                        renderPage(if (dx < 0) selected + 1 else selected - 1)
                        true
                    } else false
                }
                else -> false
            }
        }
        scroller.setOnTouchListener(swipeListener)
        pageText.setOnTouchListener(swipeListener)

        dialog = android.app.Dialog(this)
        dialog.setContentView(panel)
        dialog.window?.let { window ->
            window.setBackgroundDrawableResource(android.R.color.transparent)
            window.setLayout(-1, -1)
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            window.statusBarColor = 0xFF101827.toInt()
            window.navigationBarColor = 0xFF101827.toInt()
            androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
            ViewCompat.setOnApplyWindowInsetsListener(panel) { view, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
                view.setPadding(dp(20), dp(12) + bars.top, dp(20), dp(14) + bars.bottom)
                insets
            }
        }
        renderPage(selected)
        dialog.show()
        dialog.window?.setLayout(-1, -1)

        val sync = object : Runnable {
            override fun run() {
                if (!dialog.isShowing) return
                if (!userBrowsing && !userDragging &&
                    prefs.getString(PlaybackService.KEY_BOOK_ID, "").orEmpty() == bookId) {
                    val charPos = if (bookId.isNotBlank()) prefs.getInt("position_chars_$bookId", 0) else 0
                    val playbackPage = pageForChar(charPos)
                    val isPlaying = prefs.getBoolean(PlaybackService.KEY_PLAYING, false)
                    if (isPlaying && playbackPage != lastPlaybackPage) {
                        lastPlaybackPage = playbackPage
                        renderPage(playbackPage)
                        highlightAt(charPos, scrollToText = true)
                    } else if (isPlaying && playbackPage == selected) {
                        highlightAt(charPos, scrollToText = false)
                    }
                }
                pageLabel.postDelayed(this, 700)
            }
        }
        pageLabel.post(sync)
        dialog.setOnDismissListener { pageLabel.removeCallbacks(sync) }
    }

    private fun showVoiceSettings() {
        val prefs = getSharedPreferences(PlaybackService.PREFS, MODE_PRIVATE)
        val saved = prefs.getFloat(PlaybackService.KEY_SPEED, 0.92f)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val value = TextView(this).apply {
            text = "Скорость: " + String.format(Locale.getDefault(), "%.2f×", saved)
            textSize = 16f
            setTextColor(0xFFE7EDF5.toInt())
        }
        panel.addView(value)

        val ruVoicePackage = "ru.kost.ruvoice"
        val ruVoiceInstalled = runCatching {
            packageManager.queryIntentServices(
                Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE),
                android.content.pm.PackageManager.MATCH_DEFAULT_ONLY
            ).any { it.serviceInfo?.packageName == ruVoicePackage }
        }.getOrDefault(false)
        panel.addView(TextView(this).apply {
            text = if (ruVoiceInstalled)
                "RuVoice / Silero обнаружен. BOOKVOICE будет использовать его автоматически. Голоса и словарь ударений настраиваются в RuVoice."
            else
                "Для выразительного офлайн-чтения установи RuVoice TTS. Полная версия около 244 МБ, API-ключ и интернет для чтения не нужны."
            textSize = 12f
            setTextColor(0xFFAAB6C5.toInt())
        }, margin(top = 10, bottom = 6))
        panel.addView(playerButton(
            if (ruVoiceInstalled) "Настроить голоса RuVoice" else "Установить RuVoice · Silero"
        ) {
            if (ruVoiceInstalled) {
                try {
                    startActivity(Intent("android.speech.tts.engine.CONFIGURE_ENGINE").setPackage(ruVoicePackage))
                } catch (_: Exception) {
                    startActivity(Intent("com.android.settings.TTS_SETTINGS"))
                }
            } else {
                startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(
                    "https://github.com/kost-t-human/ruvoice-tts/releases/download/v1.1.7/ruvoice-tts-1.1.7.apk"
                )))
            }
        }, margin(top = 4, bottom = 8))

        val speed = SeekBar(this).apply {
            max = 70
            progress = ((saved - 0.65f) * 100f).toInt().coerceIn(0, 70)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val rate = 0.65f + progress / 100f
                    value.text = "Скорость: " + String.format(Locale.getDefault(), "%.2f×", rate)
                }
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        panel.addView(speed)
        panel.addView(TextView(this).apply {
            text = "Паузы между фразами увеличены. Скорость применяется к следующему фрагменту."
            textSize = 12f
            setTextColor(0xFFAAB6C5.toInt())
        })
        AlertDialog.Builder(this)
            .setTitle("Настройки воспроизведения")
            .setView(panel)
            .setPositiveButton("Сохранить") { _, _ ->
                val rate = 0.65f + speed.progress / 100f
                prefs.edit().putFloat(PlaybackService.KEY_SPEED, rate).apply()
                toast("Настройки сохранены. Для Silero установи RuVoice, если он ещё не установлен.")
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun getCurrentTextLength(): Int = runCatching {
        java.io.File(filesDir, "current_book.txt").takeIf { it.exists() }?.readText()?.length ?: 0
    }.getOrDefault(0)

    private fun getCurrentChunkCount(): Int {
        val text = runCatching {
            java.io.File(filesDir, "current_book.txt").takeIf { it.exists() }?.readText(Charsets.UTF_8).orEmpty()
        }.getOrDefault("")
        return splitTextForDisplay(text, 700).size
    }

    private fun pageStartChar(text: String, pages: List<String>, page: Int): Int {
        var searchFrom = 0
        var start = 0
        for (i in 0 until page.coerceIn(0, pages.size)) {
            val found = text.indexOf(pages[i], searchFrom)
            if (found < 0) return searchFrom.coerceIn(0, text.length)
            start = found + pages[i].length
            searchFrom = start
        }
        return if (page <= 0) 0 else start.coerceIn(0, text.length)
    }

    private fun pageIndexForChar(charPosition: Int, pageCount: Int): Int {
        val text = runCatching {
            java.io.File(filesDir, "current_book.txt").readText(Charsets.UTF_8)
        }.getOrDefault("")
        val pages = splitTextForDisplay(text, 700)
        if (pages.isEmpty()) return 0
        var searchFrom = 0
        pages.forEachIndexed { page, chunk ->
            val found = text.indexOf(chunk, searchFrom)
            if (found < 0 || charPosition < found + chunk.length) {
                return page.coerceAtMost(pageCount - 1)
            }
            searchFrom = found + chunk.length
        }
        return (pages.lastIndex).coerceAtMost(pageCount - 1)
    }

    private fun updatePlayerProgress() {
        if (!::seekBar.isInitialized || !::elapsedView.isInitialized) return
        val length = getCurrentTextLength()
        val chunks = getCurrentChunkCount()
        if (length <= 0 || chunks <= 0) {
            if (!userSeeking) seekBar.progress = 0
            elapsedView.text = "00:00"; remainingView.text = "Осталось --:--  ·  Всего --:--"; return
        }
        val diagnostic = runCatching {
            java.io.File(filesDir, "playback_diagnostic.txt").takeIf { it.exists() }?.readText(Charsets.UTF_8)
        }.getOrNull()?.substringAfter(" | ", "")?.replace(" | ", " · ")
        if (!diagnostic.isNullOrBlank()) statusView.text = "Состояние чтения: $diagnostic"
        val prefs = getSharedPreferences(PlaybackService.PREFS, MODE_PRIVATE)
        val bookId = prefs.getString(PlaybackService.KEY_BOOK_ID, "").orEmpty()
        val charPosition = if (bookId.isNotBlank())
            prefs.getInt("position_chars_" + bookId, 0).coerceIn(0, length)
            else 0
        val pageIndex = pageIndexForChar(charPosition, chunks).coerceIn(0, chunks - 1)
        if (!userSeeking) seekBar.progress = (pageIndex * 1000 / chunks).coerceIn(0, 1000)
        elapsedView.text = "Страница " + (pageIndex + 1)
        remainingView.text = "из $chunks"
    }

    private fun renderLibrary() {
        libraryGrid.removeAllViews()
        val books = BookLibrary.all(this)
        countView.text = books.size.toString() + " книг"
        if (books.isEmpty()) {
            libraryGrid.addView(TextView(this).apply {
                text = "Здесь пока пусто. Добавь сразу несколько книг, и они появятся на полках."
                textSize = 14f; setTextColor(0xFFAAB6C5.toInt()); gravity = Gravity.CENTER
                setPadding(dp(20), dp(30), dp(20), dp(30))
                background = rounded(0xFF151F2C.toInt(), dp(20), 0xFF2A3748.toInt())
            }, GridLayout.LayoutParams().apply { width = resources.displayMetrics.widthPixels - dp(40); height = -2 })
            return
        }
        val cardWidth = (resources.displayMetrics.widthPixels - dp(52)) / 2
        books.forEachIndexed { index, book ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(11), dp(11), dp(11), dp(13))
                background = rounded(0xFF151F2C.toInt(), dp(20), 0xFF2A3748.toInt())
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
            val coverPath = book.coverFile?.let { java.io.File(filesDir, it) }
            val coverBitmap = coverPath?.takeIf { it.exists() }?.let {
                runCatching { android.graphics.BitmapFactory.decodeFile(it.absolutePath) }.getOrNull()
            }
            if (coverBitmap != null) {
                card.addView(android.widget.ImageView(this).apply {
                    setImageBitmap(coverBitmap)
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    background = rounded(coverColor(index), dp(11))
                    clipToOutline = true
                }, LinearLayout.LayoutParams(-1, dp(142)))
            } else {
                card.addView(TextView(this).apply {
                    text = monogram(book.title); textSize = 34f; gravity = Gravity.CENTER
                    typeface = android.graphics.Typeface.create("serif", android.graphics.Typeface.BOLD)
                    setTextColor(0xFFF0D7AA.toInt())
                    background = android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                        intArrayOf(coverColor(index), 0xFF172B3A.toInt())
                    ).apply { cornerRadius = dp(11).toFloat() }
                }, LinearLayout.LayoutParams(-1, dp(142)))
            }
            card.addView(TextView(this).apply {
                text = book.title; textSize = 14f; maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                setTextColor(0xFFE7EDF5.toInt())
            }, margin(top = 10))
            card.addView(TextView(this).apply {
                text = book.author; textSize = 11f; maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(0xFFAAB6C5.toInt())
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
            val prefs = getSharedPreferences(PlaybackService.PREFS, MODE_PRIVATE)
            val previousBookId = prefs.getString(PlaybackService.KEY_BOOK_ID, "").orEmpty()
            if (previousBookId.isNotBlank()) {
                val previousPosition = prefs.getInt(PlaybackService.KEY_POSITION, 0)
                prefs.edit().putInt("position_" + previousBookId, previousPosition).apply()
            }
            stopService(Intent(this, PlaybackService::class.java))
            openFileOutput("current_book.txt", MODE_PRIVATE).use { it.write(text.toByteArray(Charsets.UTF_8)) }
            // PlaybackService stores its legacy position as 420-character TTS chunks,
            // while the reader displays 700-character pages. Never compare those
            // unrelated indexes: the per-book character offset is the source of truth.
            val savedPosition = prefs.getInt("position_" + book.id, 0).coerceAtLeast(0)
            val savedCharPosition = prefs.getInt("position_chars_" + book.id, 0).coerceIn(0, text.length)
            prefs.edit()
                .putString(PlaybackService.KEY_BOOK_ID, book.id)
                .putString("current_book_title", book.title)
                .putInt(PlaybackService.KEY_POSITION, if (savedCharPosition > 0) 0 else savedPosition)
                .putBoolean(PlaybackService.KEY_PLAYING, false)
                .putBoolean(PlaybackService.KEY_STOPPED, false)
                .apply()
            currentView.text = book.title
            // Selecting a book must return to the player; hiding the library alone
            // leaves both root screens hidden and produces a blank window.
            libraryScroll.visibility = android.view.View.GONE
            mainScroll.visibility = android.view.View.VISIBLE
            mainScroll.post { mainScroll.scrollTo(0, 0) }
            BookWidget.refresh(this)
            statusView.text = "Выбрана книга «" + book.title + "» • " + text.length + " символов"
            toast(if (savedPosition > 0) "Продолжение с сохранённого места" else "Книга готова к чтению")
        } catch (e: Exception) { toast("Не удалось открыть книгу: " + e.localizedMessage) }
    }

    private fun createLibraryBackup() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_TITLE, "BOOKVOICE-backup.zip")
        }
        try { startActivityForResult(intent, 43) }
        catch (e: Exception) { toast("Не удалось создать файл резервной копии: " + e.message) }
    }

    private fun restoreLibraryBackup() {
        AlertDialog.Builder(this)
            .setTitle("Восстановить библиотеку?")
            .setMessage("Текущая библиотека и настройки BOOKVOICE будут заменены данными из резервной копии.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Продолжить") { _, _ ->
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/zip"
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                try { startActivityForResult(intent, 44) }
                catch (e: Exception) { toast("Не удалось открыть резервную копию: " + e.message) }
            }.show()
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
        if (resultCode != RESULT_OK || data == null) return
        if (requestCode == 43) {
            val backupUri = data.data ?: return
            runCatching {
                contentResolver.openOutputStream(backupUri)?.use { LibraryBackup.export(this, it) }
                    ?: error("Не удалось открыть файл для записи")
            }.onSuccess { toast("Резервная копия BOOKVOICE создана") }
                .onFailure { toast("Ошибка резервного копирования: " + (it.localizedMessage ?: "неизвестная ошибка")) }
            return
        }
        if (requestCode == 44) {
            val backupUri = data.data ?: return
            stopService(Intent(this, PlaybackService::class.java))
            runCatching {
                contentResolver.openInputStream(backupUri)?.use { LibraryBackup.restore(this, it) }
                    ?: error("Не удалось открыть резервную копию")
            }.onSuccess {
                renderLibrary()
                val title = getSharedPreferences(PlaybackService.PREFS, MODE_PRIVATE)
                    .getString("current_book_title", null)
                if (!title.isNullOrBlank()) currentView.text = title
                libraryInfoView.text = "Библиотека восстановлена из резервной копии"
                toast("Библиотека и настройки восстановлены")
            }.onFailure {
                AlertDialog.Builder(this).setTitle("Не удалось восстановить копию")
                    .setMessage(it.localizedMessage ?: "Архив повреждён или имеет неподдерживаемый формат.")
                    .setPositiveButton("Понятно", null).show()
            }
            return
        }
        if (requestCode != 42) return
        val uris = linkedSetOf<android.net.Uri>()
        data.clipData?.let { clip -> for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris.add(it) } }
        data.data?.let { uris.add(it) }
        if (uris.isEmpty()) { toast("Файлы не выбраны"); return }
        var importedCount = 0
        val errors = mutableListOf<String>()
        uris.forEach { uri ->
            try {
                val name = queryDisplayName(uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Книга"
                if ((data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0) {
                    runCatching {
                        contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    }
                }
                val stream = contentResolver.openInputStream(uri) ?: error("Не удалось открыть файл")
                val imported = BookImporter.import(this, name, stream)
                BookLibrary.add(this, imported.title, imported.author, imported.format, imported.text, imported.coverBytes)
                importedCount++
            } catch (e: Exception) {
                errors.add((uri.lastPathSegment ?: "Файл") + ": " + (e.localizedMessage ?: "ошибка импорта"))
            }
        }
        renderLibrary()
        if (importedCount > 0) libraryScroll.visibility = android.view.View.VISIBLE
        libraryInfoView.text = "Добавлено: " + importedCount + " из " + uris.size +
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

    private fun playerButton(label: String, primary: Boolean = false, action: () -> Unit) = TextView(this).apply {
        text = label
        textSize = if (primary) 15f else 13f
        gravity = Gravity.CENTER
        includeFontPadding = false
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        setTextColor(if (primary) 0xFFFFFFFF.toInt() else 0xFFEAF0FA.toInt())
        val shape = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            if (primary) intArrayOf(0xDD78A9FF.toInt(), 0xB84B7FEF.toInt(), 0xCC2859C7.toInt())
            else intArrayOf(0x806C829F.toInt(), 0x66384B66.toInt(), 0x80304460.toInt())
        ).apply {
            cornerRadius = dp(if (primary) 23 else 19).toFloat()
            setStroke(dp(1), if (primary) 0xCCDAE8FF.toInt() else 0x776F8AAE.toInt())
        }
        val mask = android.graphics.drawable.GradientDrawable().apply {
            setColor(android.graphics.Color.WHITE)
            cornerRadius = dp(if (primary) 23 else 19).toFloat()
        }
        background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x44FFFFFF), shape, mask
        )
        elevation = dp(if (primary) 5 else 3).toFloat()
        minHeight = dp(42)
        setPadding(dp(10), dp(5), dp(10), dp(5))
        isClickable = true
        isFocusable = true
        setOnClickListener { animate().scaleX(0.985f).scaleY(0.985f).setDuration(70).withEndAction {
            animate().scaleX(1f).scaleY(1f).setDuration(110).start()
        }.start(); action() }
    }

    private fun skipPlayback(seconds: Int) {
        val intent = Intent(this, PlaybackService::class.java).setAction(PlaybackService.ACTION_SKIP)
            .putExtra(PlaybackService.EXTRA_SKIP_SECONDS, seconds)
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
        } catch (_: Exception) { toast("Не удалось перемотать") }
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
        android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                android.graphics.Color.argb(116, android.graphics.Color.red(color), android.graphics.Color.green(color), android.graphics.Color.blue(color)),
                android.graphics.Color.argb(82, android.graphics.Color.red(color), android.graphics.Color.green(color), android.graphics.Color.blue(color)),
                android.graphics.Color.argb(104, android.graphics.Color.red(color), android.graphics.Color.green(color), android.graphics.Color.blue(color))
            )
        ).apply {
            cornerRadius = radius.toFloat()
            setStroke(dp(1), stroke ?: 0x66D9E8FF)
        }
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
