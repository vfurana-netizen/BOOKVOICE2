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
        const val CHANNEL = "bookvoice_playback"
        const val NOTIFICATION_ID = 71
        const val PREFS = "bookvoice"
        const val KEY_POSITION = "position"
        const val KEY_PLAYING = "playing"
    }

    private var tts: TextToSpeech? = null
    private var chunks: List<String> = emptyList()
    private var index = 0
    private var ready = false
    private var paused = false
    private var pendingPlay = false

    override fun onCreate() {
        super.onCreate()
        createChannel()
        tts = TextToSpeech(this, this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, notification("Подготовка воспроизведения"))
        when (intent?.action) {
            ACTION_PAUSE -> pause()
            ACTION_STOP -> stopPlayback()
            ACTION_TOGGLE -> if (paused || !isSpeaking()) startOrResume() else pause()
            ACTION_PLAY, null -> startOrResume()
        }
        return START_STICKY
    }

    override fun onInit(status: Int) {
        ready = status == TextToSpeech.SUCCESS
        if (ready) {
            tts?.language = Locale("ru", "RU")
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) { }
                override fun onError(id: String?) { }
                override fun onDone(id: String?) {
                    index++
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(KEY_POSITION, index).apply()
                    if (index < chunks.size && !paused) speakCurrent()
                    else if (index >= chunks.size) stopPlayback()
                    updateWidget()
                }
            })
            if (pendingPlay || getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_PLAYING, false)) startOrResume()
        }
    }

    private fun startOrResume() {
        pendingPlay = true
        val file = File(filesDir, "current_book.txt")
        if (chunks.isEmpty()) {
            if (!file.exists()) { stopSelf(); return }
            val text = file.readText()
            chunks = text.chunked(TextToSpeech.getMaxSpeechInputLength() - 100)
            index = getSharedPreferences(PREFS, MODE_PRIVATE).getInt(KEY_POSITION, 0).coerceIn(0, chunks.size)
        }
        if (!ready) return
        pendingPlay = false
        paused = false
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_PLAYING, true).apply()
        startForeground(NOTIFICATION_ID, notification("Чтение книги"))
        speakCurrent()
        updateWidget()
    }

    private fun speakCurrent() {
        if (index !in chunks.indices) { stopPlayback(); return }
        tts?.speak(chunks[index], TextToSpeech.QUEUE_FLUSH, null, "bookvoice_$index")
    }

    private fun pause() {
        paused = true
        pendingPlay = false
        tts?.stop()
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_PLAYING, false).apply()
        updateWidget()
        stopForeground(STOP_FOREGROUND_DETACH)
        updateNotification("Пауза")
    }

    private fun stopPlayback() {
        paused = true
        tts?.stop()
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_PLAYING, false).apply()
        stopForeground(STOP_FOREGROUND_REMOVE)
        updateWidget()
        stopSelf()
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
        val manager = AppWidgetManagerCompat(this)
        manager.refresh()
    }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onDestroy() { tts?.stop(); tts?.shutdown(); super.onDestroy() }
}

private class AppWidgetManagerCompat(private val context: android.content.Context) {
    fun refresh() {
        val manager = android.appwidget.AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(android.content.ComponentName(context, BookWidget::class.java))
        BookWidget().onUpdate(context, manager, ids)
    }
}