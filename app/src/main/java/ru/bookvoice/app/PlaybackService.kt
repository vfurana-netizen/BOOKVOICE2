package ru.bookvoice.app

import android.app.*
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import java.io.File
import java.util.Locale

class PlaybackService : Service(), TextToSpeech.OnInitListener {
    companion object {
        const val ACTION_PLAY = "ru.bookvoice.app.PLAY"
        const val ACTION_PAUSE = "ru.bookvoice.app.PAUSE"
        const val ACTION_TOGGLE = "ru.bookvoice.app.TOGGLE"
        const val ACTION_STOP = "ru.bookvoice.app.STOP"
        const val ACTION_SEEK = "ru.bookvoice.app.SEEK"
        const val EXTRA_SEEK_INDEX = "seek_index"
        const val CHANNEL = "bookvoice_playback"
        const val NOTIFICATION_ID = 71
        const val PREFS = "bookvoice"
        const val KEY_POSITION = "position"
        const val KEY_PLAYING = "playing"
        const val KEY_TTS_ENGINE = "tts_engine_package"
        const val KEY_TTS_VOICE = "tts_voice_name"
    }

    private var tts: TextToSpeech? = null
    private var chunks: List<String> = emptyList()
    private var index = 0
    private var ready = false
    private var russianReady = false
    private var paused = false
    private var pendingPlay = false
    private var currentUtteranceId: String? = null
    private var engineStartError: String? = null

    private fun mark(stage: String, detail: String = "") {
        runCatching {
            File(filesDir, "playback_diagnostic.txt").writeText(
                "${System.currentTimeMillis()} | $stage | $detail", Charsets.UTF_8
            )
        }
    }

    private fun safeStopTts() { runCatching { tts?.stop() } }

    override fun onCreate() {
        super.onCreate()
        mark("SERVICE_CREATED")
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            mark("UNCAUGHT_EXCEPTION", "${thread.name}: ${error.javaClass.name}: ${error.message}")
            android.os.Process.killProcess(android.os.Process.myPid())
        }
        createChannel()
        val selectedEngine = getSharedPreferences(PREFS, MODE_PRIVATE)
            .getString(KEY_TTS_ENGINE, "").orEmpty()
        mark("TTS_INITIALIZING", selectedEngine.ifBlank { "default" })
        tts = try {
            if (selectedEngine.isBlank()) TextToSpeech(this, this)
            else TextToSpeech(this, this, selectedEngine)
        } catch (e: Exception) {
            engineStartError = "Не удалось запустить выбранный движок озвучки: ${e.localizedMessage ?: e.javaClass.simpleName}"
            mark("TTS_INIT_EXCEPTION", engineStartError.orEmpty())
            null
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, notification("Подготовка русского голоса"))
        engineStartError?.let {
            showSpeechError(it)
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_PAUSE -> pause()
            ACTION_STOP -> stopPlayback()
            ACTION_SEEK -> seekTo(intent.getIntExtra(EXTRA_SEEK_INDEX, 0))
            ACTION_TOGGLE -> if (paused || !isSpeaking()) startOrResume() else pause()
            ACTION_PLAY, null -> startOrResume()
        }
        return START_STICKY
    }

    override fun onInit(status: Int) {
        mark("TTS_INIT_CALLBACK", "status=$status")
        ready = status == TextToSpeech.SUCCESS
        val engine = tts
        if (!ready || engine == null) {
            showSpeechError("Не удалось запустить синтез речи")
            return
        }

        mark("TTS_INIT_OK")
        val russian = Locale("ru", "RU")
        val savedVoice = getSharedPreferences(PREFS, MODE_PRIVATE)
            .getString(KEY_TTS_VOICE, "").orEmpty()
        val russianVoices = try {
            engine.voices
                ?.filter { it.locale.language.equals("ru", ignoreCase = true) }
                ?.sortedBy { it.isNetworkConnectionRequired }
                .orEmpty()
        } catch (_: Exception) { emptyList() }
        val russianVoice = russianVoices.firstOrNull { it.name == savedVoice }
            ?: russianVoices.firstOrNull()

        val languageResult = try {
            if (russianVoice != null) {
                // setLanguage may replace the active voice in some Android TTS engines.
                // Set the locale first, then explicitly restore the selected Russian voice.
                val result = engine.setLanguage(russianVoice.locale)
                if (result >= TextToSpeech.LANG_AVAILABLE) engine.voice = russianVoice
                result
            } else {
                engine.setLanguage(russian)
            }
        } catch (_: Exception) {
            TextToSpeech.LANG_NOT_SUPPORTED
        }
        // LANG_AVAILABLE is not enough on some vendor TTS engines: verify the
        // locale that the engine actually activated before reading any book text.
        val activeLocale = runCatching { engine.voice?.locale ?: engine.language }.getOrNull()
            ?: russianVoice?.locale
        russianReady = languageResult >= TextToSpeech.LANG_AVAILABLE &&
            activeLocale?.language.equals("ru", ignoreCase = true)
        mark("LANGUAGE_CHECK", "result=$languageResult locale=${activeLocale?.toLanguageTag()} russian=$russianReady")
        if (russianReady) {
            engine.setSpeechRate(1.0f)
            engine.setPitch(1.0f)
        }

        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) { }

            override fun onError(id: String?) {
                if (id != currentUtteranceId || paused) return
                showSpeechError("Ошибка синтеза речи. Проверь установленный русский голос в настройках Android.")
            }

            override fun onError(id: String?, errorCode: Int) {
                if (id != currentUtteranceId || paused) return
                showSpeechError("Русский голос вернул ошибку $errorCode. Проверь данные и настройки синтеза речи Android.")
            }

            override fun onDone(id: String?) {
                if (id != currentUtteranceId || paused) return
                index++
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(KEY_POSITION, index).apply()
                if (index < chunks.size) speakCurrent() else stopPlayback()
                updateWidget()
            }
        })

        if (!russianReady) {
            showSpeechError("Русский голос не установлен. Установи русский голос в настройках преобразования текста в речь Android.")
        } else if (pendingPlay || getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_PLAYING, false)) {
            startOrResume()
        }
    }

    private fun startOrResume() {
        pendingPlay = true
        val file = File(filesDir, "current_book.txt")
        if (chunks.isEmpty()) {
            if (!file.exists()) {
                showSpeechError("Сначала выбери книгу FB2")
                return
            }
            mark("READ_BOOK_BEGIN", "bytes=${file.length()}")
            val text = file.readText(Charsets.UTF_8)
            val chunkLimit = (TextToSpeech.getMaxSpeechInputLength() - 100).coerceAtLeast(500)
            chunks = splitForTts(text, chunkLimit)
            mark("BOOK_CHUNKED", "chars=${text.length} chunks=${chunks.size} limit=$chunkLimit")
            index = getSharedPreferences(PREFS, MODE_PRIVATE).getInt(KEY_POSITION, 0).coerceIn(0, chunks.size)
        }
        if (!ready) {
            mark("WAITING_FOR_TTS_INIT")
            return
        }
        if (!russianReady) {
            showSpeechError("Русский голос не установлен. Настройки Android → Спец. возможности или Система → Синтез речи.")
            return
        }
        pendingPlay = false
        paused = false
        mark("PLAYBACK_START", "chunk=$index/${chunks.size}")
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_PLAYING, true).apply()
        startForeground(NOTIFICATION_ID, notification("Чтение на русском языке"))
        speakCurrent()
        updateWidget()
    }

    private fun splitForTts(text: String, limit: Int): List<String> {
        if (text.isBlank()) return emptyList()
        val result = mutableListOf<String>()
        var remaining = text.trim()
        while (remaining.isNotEmpty()) {
            if (remaining.length <= limit) {
                result.add(remaining)
                break
            }
            var cut = remaining.lastIndexOfAny(charArrayOf('.', '!', '?', '\n', ';', ':'), limit)
            if (cut < limit / 2) cut = remaining.lastIndexOf(' ', limit)
            if (cut < limit / 2) cut = limit
            result.add(remaining.substring(0, cut).trim())
            remaining = remaining.substring(cut).trimStart()
        }
        return result.filter { it.isNotBlank() }
    }

    private fun seekTo(target: Int) {
        val file = File(filesDir, "current_book.txt")
        if (chunks.isEmpty() && file.exists()) {
            val text = file.readText()
            chunks = text.chunked(TextToSpeech.getMaxSpeechInputLength() - 100)
        }
        if (chunks.isEmpty()) return
        index = target.coerceIn(0, chunks.lastIndex)
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(KEY_POSITION, index).apply()
        val shouldResume = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_PLAYING, false)
        if (shouldResume && ready && russianReady) {
            paused = false
            speakCurrent()
        } else {
            paused = true
        }
        updateWidget()
    }

    private fun speakCurrent() {
        if (index !in chunks.indices) {
            stopPlayback()
            return
        }
        val id = "bookvoice_${System.currentTimeMillis()}_$index"
        currentUtteranceId = id
        mark("SPEAK_REQUEST", "chunk=$index length=${chunks[index].length}")
        val result = try {
            tts?.speak(chunks[index], TextToSpeech.QUEUE_FLUSH, null, id)
        } catch (e: Exception) {
            mark("SPEAK_EXCEPTION", "${e.javaClass.simpleName}: ${e.localizedMessage}")
            TextToSpeech.ERROR
        }
        if (result == TextToSpeech.ERROR || result == null) {
            showSpeechError("Android не смог начать озвучивание. Проверь движок и русский голос в настройках синтеза речи.")
        }
    }

    private fun pause() {
        mark("PAUSE")
        paused = true
        pendingPlay = false
        currentUtteranceId = null
        tts?.stop()
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_PLAYING, false).apply()
        updateWidget()
        stopForeground(STOP_FOREGROUND_DETACH)
        updateNotification("Пауза")
    }

    private fun stopPlayback() {
        mark("STOP")
        paused = true
        pendingPlay = false
        currentUtteranceId = null
        tts?.stop()
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_PLAYING, false).apply()
        stopForeground(STOP_FOREGROUND_REMOVE)
        updateWidget()
        stopSelf()
    }

    private fun showSpeechError(message: String) {
        mark("PLAYBACK_ERROR", message)
        pendingPlay = false
        paused = true
        currentUtteranceId = null
        tts?.stop()
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_PLAYING, false).apply()
        updateNotification(message)
        updateWidget()
        stopForeground(STOP_FOREGROUND_DETACH)
    }

    private fun isSpeaking() = tts?.isSpeaking == true

    private fun notification(text: String): android.app.Notification =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("BOOKVOICE")
            .setContentText(text)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Пауза", servicePending(ACTION_PAUSE))
            .addAction(android.R.drawable.ic_media_play, "Продолжить", servicePending(ACTION_PLAY))
            .build()

    private fun servicePending(action: String): PendingIntent {
        val i = Intent(this, PlaybackService::class.java).setAction(action)
        return PendingIntent.getService(this, action.hashCode(), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, notification(text))
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "BOOKVOICE воспроизведение", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    private fun updateWidget() {
        AppWidgetManagerCompat(this).refresh()
    }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onDestroy() {
        mark("SERVICE_DESTROYED")
        currentUtteranceId = null
        safeStopTts()
        runCatching { tts?.shutdown() }
        super.onDestroy()
    }
}

private class AppWidgetManagerCompat(private val context: android.content.Context) {
    fun refresh() {
        val manager = android.appwidget.AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(android.content.ComponentName(context, BookWidget::class.java))
        BookWidget().onUpdate(context, manager, ids)
    }
}
