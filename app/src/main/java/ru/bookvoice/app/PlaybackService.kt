package ru.bookvoice.app

import android.app.*
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicLong

class PlaybackService : Service() {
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
        const val KEY_PIPER_VOICE = "piper_voice"
        const val KEY_TTS_ENGINE = "tts_engine"
        const val KEY_TTS_VOICE = "tts_voice"
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val requestToken = AtomicLong(0)
    private var speech: PiperSpeechEngine? = null
    private var chunks: List<String> = emptyList()
    private var index = 0
    @Volatile private var paused = false
    private var playbackTask: Future<*>? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        speech = PiperSpeechEngine(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, notification("Подготовка нейросетевого русского голоса"))
        when (intent?.action) {
            ACTION_PAUSE -> pause()
            ACTION_STOP -> stopPlayback()
            ACTION_SEEK -> seekTo(intent.getIntExtra(EXTRA_SEEK_INDEX, 0))
            ACTION_TOGGLE -> if (paused || playbackTask == null) startOrResume() else pause()
            ACTION_PLAY, null -> startOrResume()
        }
        return START_NOT_STICKY
    }

    private fun startOrResume() {
        val file = File(filesDir, "current_book.txt")
        if (chunks.isEmpty()) {
            if (!file.exists()) {
                showSpeechError("Сначала выбери книгу")
                return
            }
            chunks = splitText(file.readText(Charsets.UTF_8))
            index = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getInt(KEY_POSITION, 0).coerceIn(0, chunks.size)
        }
        if (chunks.isEmpty() || index >= chunks.size) {
            showSpeechError("В книге не найден текст для чтения")
            return
        }
        paused = false
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_PLAYING, true).apply()
        startForeground(NOTIFICATION_ID, notification("Загружаем голос и начинаем чтение"))
        speakCurrent()
        updateWidget()
    }

    private fun speakCurrent() {
        if (paused || index !in chunks.indices) return
        playbackTask?.cancel(true)
        val token = requestToken.incrementAndGet()
        val text = chunks[index]
        val voice = getSharedPreferences(PREFS, MODE_PRIVATE)
            .getString(KEY_PIPER_VOICE, PiperSpeechEngine.RUSLAN) ?: PiperSpeechEngine.RUSLAN
        updateNotification(if (File(filesDir, "piper/$voice/$voice.onnx").exists())
            "Читаем · голос $voice" else "Первая загрузка русского голоса…")
        playbackTask = worker.submit {
            try {
                speech?.speak(text, voice) { !paused && requestToken.get() == token }
                if (!paused && requestToken.get() == token) {
                    main.post {
                        if (paused || requestToken.get() != token) return@post
                        index++
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(KEY_POSITION, index).apply()
                        updateWidget()
                        if (index < chunks.size) speakCurrent() else stopPlayback()
                    }
                }
            } catch (e: Exception) {
                if (!paused && requestToken.get() == token) {
                    main.post {
                        if (!paused && requestToken.get() == token) {
                            showSpeechError("Ошибка Piper: ${e.localizedMessage ?: "не удалось синтезировать речь"}")
                        }
                    }
                }
            }
        }
    }

    private fun splitText(text: String): List<String> {
        val result = mutableListOf<String>()
        val paragraphLimit = 350
        text.split(Regex("\\s*\\n+\\s*")).filter { it.isNotBlank() }.forEach { paragraph ->
            var rest = paragraph.trim()
            while (rest.length > paragraphLimit) {
                var cut = rest.lastIndexOf(' ', paragraphLimit)
                if (cut < paragraphLimit / 2) cut = paragraphLimit
                result += rest.substring(0, cut).trim()
                rest = rest.substring(cut).trim()
            }
            if (rest.isNotBlank()) result += rest
        }
        return result
    }

    private fun seekTo(target: Int) {
        if (chunks.isEmpty()) {
            val file = File(filesDir, "current_book.txt")
            if (file.exists()) chunks = splitText(file.readText(Charsets.UTF_8))
        }
        if (chunks.isEmpty()) return
        index = target.coerceIn(0, chunks.lastIndex)
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(KEY_POSITION, index).apply()
        if (!paused && getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_PLAYING, false)) {
            requestToken.incrementAndGet()
            speech?.stop()
            speakCurrent()
        }
        updateWidget()
    }

    private fun pause() {
        paused = true
        requestToken.incrementAndGet()
        playbackTask?.cancel(true)
        speech?.stop()
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_PLAYING, false).apply()
        updateWidget()
        stopForeground(STOP_FOREGROUND_DETACH)
        updateNotification("Пауза")
    }

    private fun stopPlayback() {
        paused = true
        requestToken.incrementAndGet()
        playbackTask?.cancel(true)
        val engine = speech
        speech = null
        if (engine != null) worker.submit { engine.release() }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_PLAYING, false).apply()
        stopForeground(STOP_FOREGROUND_REMOVE)
        updateWidget()
        stopSelf()
    }

    private fun showSpeechError(message: String) {
        paused = true
        requestToken.incrementAndGet()
        speech?.stop()
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_PLAYING, false).apply()
        updateNotification(message)
        updateWidget()
        stopForeground(STOP_FOREGROUND_DETACH)
    }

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
        return PendingIntent.getService(this, action.hashCode(), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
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
        requestToken.incrementAndGet()
        playbackTask?.cancel(true)
        speech?.stop()
        // Release the native ONNX session on the same serial worker, after any
        // in-flight synthesis has returned. Releasing it from the main thread
        // while JNI is generating audio can crash the process.
        val engine = speech
        speech = null
        if (engine != null) worker.submit { engine.release() }
        worker.shutdown()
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
