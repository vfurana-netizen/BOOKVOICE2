package ru.bookvoice.app

import android.app.*
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.util.concurrent.Executors

class PlaybackService : Service() {
    companion object {
        const val ACTION_PLAY = "ru.bookvoice.app.PLAY"
        const val ACTION_PAUSE = "ru.bookvoice.app.PAUSE"
        const val ACTION_TOGGLE = "ru.bookvoice.app.TOGGLE"
        const val ACTION_STOP = "ru.bookvoice.app.STOP"
        const val ACTION_SEEK = "ru.bookvoice.app.SEEK"
        const val ACTION_SKIP = "ru.bookvoice.app.SKIP"
        const val EXTRA_SEEK_INDEX = "seek_index"
        const val EXTRA_SKIP_SECONDS = "skip_seconds"
        const val CHANNEL = "bookvoice_playback"
        const val NOTIFICATION_ID = 71
        const val PREFS = "bookvoice"
        const val KEY_POSITION = "position"
        const val KEY_BOOK_ID = "current_book_id"
        const val KEY_SPEED = "speech_speed"
        const val KEY_PLAYING = "playing"
        // Kept for compatibility with the legacy settings screen code.
        const val KEY_TTS_ENGINE = "tts_engine_package"
        const val KEY_TTS_VOICE = "tts_voice_name"
        private const val MODEL_ASSET_DIR = "tts-model"
        private const val MODEL_DIR_NAME = "tts-model"
        private const val CHUNK_LIMIT = 700
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var playbackToken = 0
    @Volatile private var audioTrack: AudioTrack? = null
    @Volatile private var cloudPlayer: android.media.MediaPlayer? = null
    @Volatile private var forceOfflineForSession = false
    private var engine: OfflineTts? = null
    private var initializing = false
    @Volatile private var serviceDestroyed = false
    private var chunks: List<String> = emptyList()
    private var index = 0
    private var baseCharOffset = 0
    @Volatile private var chunkStartedAtMs = 0L
    @Volatile private var chunkDurationMs = 1L
    private var paused = true
    private var pendingPlay = false

    private fun mark(stage: String, detail: String = "") {
        runCatching {
            File(filesDir, "playback_diagnostic.txt").writeText(
                "${System.currentTimeMillis()} | $stage | $detail", Charsets.UTF_8
            )
        }
    }

    override fun onCreate() {
        super.onCreate()
        mark("SERVICE_CREATED", "sherpa-onnx Piper ru_RU-ruslan-medium")
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, notification("Подготовка русского голоса"))
        when (intent?.action) {
            ACTION_PAUSE -> pause()
            ACTION_STOP -> stopPlayback()
            ACTION_SEEK -> seekTo(intent.getIntExtra(EXTRA_SEEK_INDEX, 0))
            ACTION_SKIP -> skipBySeconds(intent.getIntExtra(EXTRA_SKIP_SECONDS, 0))
            ACTION_TOGGLE -> if (paused) startOrResume() else pause()
            ACTION_PLAY, null -> startOrResume()
        }
        return START_NOT_STICKY
    }

    private fun startOrResume() {
        pendingPlay = true
        val book = File(filesDir, "current_book.txt")
        if (chunks.isEmpty()) {
            if (!book.exists()) {
                showSpeechError("Сначала выбери книгу в библиотеке.")
                return
            }
            mark("READ_BOOK_BEGIN", "bytes=${book.length()}")
            val text = runCatching { book.readText(Charsets.UTF_8) }.getOrElse {
                showSpeechError("Не удалось прочитать файл книги: ${it.localizedMessage}")
                return
            }
            val positionPrefs = getSharedPreferences(PREFS, MODE_PRIVATE)
            val bookId = positionPrefs.getString(KEY_BOOK_ID, "").orEmpty()
            baseCharOffset = if (bookId.isNotBlank()) positionPrefs.getInt("position_chars_$bookId", 0) else 0
            baseCharOffset = baseCharOffset.coerceIn(0, text.length)
            chunks = splitForTts(text.substring(baseCharOffset), CHUNK_LIMIT)
            if (chunks.isEmpty()) {
                baseCharOffset = 0
                chunks = splitForTts(text, CHUNK_LIMIT)
            }
            if (chunks.isEmpty()) {
                showSpeechError("В книге не найден текст для чтения.")
                return
            }
            val savedPosition = if (bookId.isNotBlank()) positionPrefs.getInt("position_$bookId", positionPrefs.getInt(KEY_POSITION, 0)) else positionPrefs.getInt(KEY_POSITION, 0)
            index = if (baseCharOffset > 0) 0 else if (savedPosition >= chunks.size) 0 else savedPosition.coerceIn(0, chunks.lastIndex)
            mark("BOOK_CHUNKED", "chars=${text.length} chunks=${chunks.size} offset=$baseCharOffset")
        }

        val cloudKey = SpeechKitKeyStore.readApiKey(this)
        if (cloudKey.isNotBlank() && !forceOfflineForSession) {
            pendingPlay = false
            speakCloudCurrent()
            return
        }

        if (engine != null) {
            pendingPlay = false
            speakCurrent()
            return
        }
        if (initializing) return

        initializing = true
        mark("MODEL_LOADING")
        updateNotification("Загрузка встроенного русского голоса…")
        worker.execute {
            try {
                val modelDir = File(filesDir, MODEL_DIR_NAME)
                val marker = File(modelDir, ".ready")
                val model = File(modelDir, "ru_RU-ruslan-medium.onnx")
                val tokens = File(modelDir, "tokens.txt")
                val espeakData = File(modelDir, "espeak-ng-data")
                val expectedMarker = "sherpa-onnx-v1.13.8"
                val installedMarker = runCatching { marker.readText(Charsets.UTF_8) }.getOrNull()
                val modelFilesReady = model.isFile && tokens.isFile && espeakData.isDirectory
                if (installedMarker != expectedMarker || !modelFilesReady) {
                    modelDir.deleteRecursively()
                    copyAssetFolder(MODEL_ASSET_DIR, modelDir)
                    check(model.isFile && tokens.isFile && espeakData.isDirectory) {
                        "Не удалось скопировать файлы русской голосовой модели."
                    }
                    marker.writeText(expectedMarker, Charsets.UTF_8)
                }
                check(model.isFile && tokens.isFile && espeakData.isDirectory) {
                    "Не найдены файлы русской голосовой модели."
                }
                val config = OfflineTtsConfig(
                    model = OfflineTtsModelConfig(
                        vits = OfflineTtsVitsModelConfig(
                            model = model.absolutePath,
                            tokens = tokens.absolutePath,
                            dataDir = espeakData.absolutePath
                        ),
                        numThreads = 4,
                        debug = false,
                        provider = "cpu"
                    ),
                    maxNumSentences = 1
                )
                val created = OfflineTts(config = config)
                mainHandler.post {
                    initializing = false
                    if (serviceDestroyed) {
                        runCatching { created.release() }
                        return@post
                    }
                    engine = created
                    mark("MODEL_READY", "sampleRate=${created.sampleRate()}")
                    if (pendingPlay) {
                        pendingPlay = false
                        speakCurrent()
                    }
                }
            } catch (e: Throwable) {
                mainHandler.post {
                    initializing = false
                    mark("MODEL_LOAD_ERROR", "${e.javaClass.simpleName}: ${e.localizedMessage}")
                    showSpeechError("Не удалось загрузить встроенный русский голос: ${e.localizedMessage ?: e.javaClass.simpleName}")
                }
            }
        }
    }

    private fun copyAssetFolder(assetPath: String, destination: File) {
        destination.mkdirs()
        val children = assets.list(assetPath).orEmpty()
        if (children.isEmpty()) {
            File(destination.parentFile, destination.name).outputStream().use { output ->
                assets.open(assetPath).use { input -> input.copyTo(output) }
            }
            return
        }
        children.forEach { child ->
            val childAsset = "$assetPath/$child"
            val childDestination = File(destination, child)
            val nested = assets.list(childAsset).orEmpty()
            if (nested.isEmpty()) {
                childDestination.parentFile?.mkdirs()
                assets.open(childAsset).use { input ->
                    childDestination.outputStream().use { output -> input.copyTo(output) }
                }
            } else {
                copyAssetFolder(childAsset, childDestination)
            }
        }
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
            var cut = remaining.lastIndexOfAny(charArrayOf('.', '!', '?', '…', '\n', ';', ':'), limit)
            if (cut < limit / 2) cut = remaining.lastIndexOf(' ', limit)
            if (cut < limit / 2) cut = limit
            result.add(remaining.substring(0, cut).trim())
            remaining = remaining.substring(cut).trimStart()
        }
        return result.filter { it.isNotBlank() }
    }

    private fun speakCurrent() {
        if (index !in chunks.indices) {
            stopPlayback()
            return
        }
        val text = chunks[index]
        chunkDurationMs = (text.length / 15.0 * 1000.0).toLong().coerceAtLeast(1000)
        val token = ++playbackToken
        paused = false
        pendingPlay = false
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_PLAYING, true).apply()
        startForeground(NOTIFICATION_ID, notification("Читает встроенный русский голос"))
        mark("SPEAK_REQUEST", "chunk=$index length=${text.length}")

        worker.execute {
            var track: AudioTrack? = null
            try {
                val activeEngine = engine ?: error("Русская модель ещё не загружена")
                val audio = activeEngine.generateWithConfig(
                    text = text,
                    config = GenerationConfig(
                        sid = 0,
                        speed = getSharedPreferences(PREFS, MODE_PRIVATE)
                            .getFloat(KEY_SPEED, 0.92f).coerceIn(0.65f, 1.35f),
                        silenceScale = 0.75f
                    )
                )
                if (token != playbackToken) return@execute
                check(audio.samples.isNotEmpty()) { "Модель вернула пустой аудиофрагмент." }

                val minBuffer = AudioTrack.getMinBufferSize(
                    audio.sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
                )
                check(minBuffer > 0) { "Android не смог подготовить аудиовыход: $minBuffer" }

                val createdTrack = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(audio.sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build()
                    )
                    .setBufferSizeInBytes(maxOf(minBuffer, 16384))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                track = createdTrack
                audioTrack = createdTrack
                check(createdTrack.state == AudioTrack.STATE_INITIALIZED) {
                    "Android не смог инициализировать аудиовыход."
                }
                createdTrack.play()
                chunkStartedAtMs = System.currentTimeMillis()
                chunkDurationMs = (audio.samples.size.toDouble() / audio.sampleRate * 1000.0).toLong().coerceAtLeast(1000)

                val pcm = ShortArray(audio.samples.size)
                for (i in audio.samples.indices) {
                    val sample = (audio.samples[i].coerceIn(-1.0f, 1.0f) * 32767.0f).toInt()
                    pcm[i] = sample.toShort()
                }

                var offset = 0
                while (offset < pcm.size && token == playbackToken) {
                    val count = minOf(4096, pcm.size - offset)
                    val written = createdTrack.write(pcm, offset, count, AudioTrack.WRITE_BLOCKING)
                    if (written < 0) error("Ошибка аудиовыхода: $written")
                    if (written == 0) error("Аудиовыход перестал принимать данные.")
                    offset += written
                }
                check(offset == pcm.size || token != playbackToken) {
                    "Аудиовыход не принял весь фрагмент."
                }

                while (token == playbackToken &&
                    createdTrack.playbackHeadPosition.toLong() < pcm.size.toLong()
                ) {
                    Thread.sleep(20)
                }

                if (token == playbackToken) {
                    mainHandler.post {
                        if (token == playbackToken && !paused) {
                            index++
                            savePlaybackPosition()
                            updateWidget()
                            if (index < chunks.size) speakCurrent() else stopPlayback()
                        }
                    }
                }
            } catch (e: Throwable) {
                if (token == playbackToken) {
                    mainHandler.post {
                        mark("PLAYBACK_ERROR", "${e.javaClass.simpleName}: ${e.localizedMessage}")
                        showSpeechError("Ошибка русской озвучки: ${e.localizedMessage ?: e.javaClass.simpleName}")
                    }
                }
            } finally {
                track?.let { finished ->
                    runCatching {
                        if (finished.playState == AudioTrack.PLAYSTATE_PLAYING) finished.stop()
                    }
                    runCatching { finished.release() }
                    if (audioTrack === finished) audioTrack = null
                }
            }
        }
    }


    private fun speakCloudCurrent() {
        if (index !in chunks.indices) {
            stopPlayback()
            return
        }
        val token = ++playbackToken
        val text = chunks[index]
        paused = false
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_PLAYING, true).apply()
        updateNotification("Читает Yandex SpeechKit · LiveTTS")
        mark("YANDEX_TTS_REQUEST", "chunk=$index chars=${text.length}")

        worker.execute {
            try {
                val audioBytes = YandexSpeechKitClient.synthesize(
                    context = this,
                    text = text,
                    apiKey = SpeechKitKeyStore.readApiKey(this),
                    voice = getSharedPreferences(PREFS, MODE_PRIVATE).getString("yandex_voice", "irina") ?: "irina",
                    role = getSharedPreferences(PREFS, MODE_PRIVATE).getString("yandex_role", "narrator") ?: "narrator",
                    speed = getSharedPreferences(PREFS, MODE_PRIVATE).getFloat(KEY_SPEED, 0.92f).coerceIn(0.9f, 1.2f)
                )
                if (token != playbackToken) return@execute
                val audioFile = File(cacheDir, "speechkit_${token}.wav")
                audioFile.writeBytes(audioBytes)
                mainHandler.post {
                    if (token != playbackToken || paused || serviceDestroyed) {
                        audioFile.delete()
                        return@post
                    }
                    try {
                        val player = android.media.MediaPlayer()
                        cloudPlayer = player
                        player.setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        player.setOnPreparedListener { prepared ->
                            if (token == playbackToken && !paused) {
                                chunkStartedAtMs = System.currentTimeMillis()
                                chunkDurationMs = prepared.duration.toLong().coerceAtLeast(1000)
                                prepared.start()
                                mark("YANDEX_TTS_PLAYING", "chunk=$index")
                            } else {
                                runCatching { prepared.release() }
                                audioFile.delete()
                            }
                        }
                        player.setOnCompletionListener { finished ->
                            runCatching { finished.release() }
                            if (cloudPlayer === finished) cloudPlayer = null
                            audioFile.delete()
                            if (token == playbackToken && !paused) {
                                index++
                                savePlaybackPosition()
                                updateWidget()
                                if (index < chunks.size) speakCloudCurrent() else stopPlayback()
                            }
                        }
                        player.setOnErrorListener { failed, what, extra ->
                            runCatching { failed.release() }
                            if (cloudPlayer === failed) cloudPlayer = null
                            audioFile.delete()
                            if (token == playbackToken) {
                                mark("YANDEX_TTS_PLAYER_ERROR", "what=$what extra=$extra")
                                showSpeechError("Не удалось воспроизвести аудио Яндекса. Код: $what/$extra")
                            }
                            true
                        }
                        player.setDataSource(audioFile.absolutePath)
                        player.prepareAsync()
                    } catch (e: Throwable) {
                        audioFile.delete()
                        mark("YANDEX_TTS_PLAYER_SETUP_ERROR", e.localizedMessage ?: e.javaClass.simpleName)
                        showSpeechError("Не удалось открыть аудио Яндекса: ${e.localizedMessage ?: e.javaClass.simpleName}")
                    }
                }
            } catch (e: Throwable) {
                if (token == playbackToken) {
                    val networkFailure = generateSequence(e as Throwable?) { it.cause }.any {
                        it is java.net.UnknownHostException ||
                            it is java.net.SocketTimeoutException ||
                            it is java.net.ConnectException
                    } || (e.localizedMessage ?: "").contains("HTTP 5")
                    mainHandler.post {
                        mark("YANDEX_TTS_ERROR", "${e.javaClass.simpleName}: ${e.localizedMessage}")
                        if (networkFailure) {
                            // Keep the cloud key, but fall back to the bundled Piper voice
                            // for this service session when the network/service is unavailable.
                            forceOfflineForSession = true
                            updateNotification("Нет связи с Яндексом · переключаемся на офлайн")
                            startOrResume()
                        } else {
                            showSpeechError("Ошибка Yandex SpeechKit: ${e.localizedMessage ?: e.javaClass.simpleName}. Проверь API-ключ и права доступа.")
                        }
                    }
                }
            }
        }
    }

    private fun absoluteCharPosition(): Int =
        (baseCharOffset + chunks.take(index.coerceIn(0, chunks.size)).sumOf { it.length + 1 }).coerceAtLeast(0)

    private fun savePlaybackPosition() {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val activeBookId = prefs.getString(KEY_BOOK_ID, "").orEmpty()
        prefs.edit().apply {
            putInt(KEY_POSITION, index)
            if (activeBookId.isNotBlank()) {
                putInt("position_$activeBookId", index)
                putInt("position_chars_$activeBookId", absoluteCharPosition())
            }
        }.apply()
    }

    private fun skipBySeconds(seconds: Int) {
        if (seconds == 0) return
        val book = File(filesDir, "current_book.txt")
        if (!book.exists()) return
        val fullText = runCatching { book.readText(Charsets.UTF_8) }.getOrNull() ?: return
        if (chunks.isEmpty()) {
            val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
            val id = prefs.getString(KEY_BOOK_ID, "").orEmpty()
            baseCharOffset = if (id.isNotBlank()) prefs.getInt("position_chars_$id", 0) else 0
            baseCharOffset = baseCharOffset.coerceIn(0, fullText.length)
            chunks = splitForTts(fullText.substring(baseCharOffset), CHUNK_LIMIT)
            index = 0
        }
        if (chunks.isEmpty()) return
        val wasPlaying = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_PLAYING, false)
        val currentChunk = chunks.getOrNull(index).orEmpty()
        val elapsedMs = if (chunkStartedAtMs > 0L) (System.currentTimeMillis() - chunkStartedAtMs).coerceAtLeast(0) else 0L
        val fraction = (elapsedMs.toDouble() / chunkDurationMs.coerceAtLeast(1)).coerceIn(0.0, 1.0)
        val withinChunk = (currentChunk.length * fraction).toInt()
        val currentAbsolute = (baseCharOffset + chunks.take(index).sumOf { it.length + 1 } + withinChunk).coerceIn(0, fullText.length)
        val target = (currentAbsolute + seconds * 15).coerceIn(0, fullText.length)
        playbackToken++
        audioTrack?.let { runCatching { it.pause(); it.flush(); it.release() } }
        audioTrack = null
        releaseCloudPlayer()
        runCatching { ruVoiceTts?.stop() }
        baseCharOffset = target
        chunks = splitForTts(fullText.substring(target), CHUNK_LIMIT)
        index = 0
        chunkStartedAtMs = 0L
        savePlaybackPosition()
        if (wasPlaying && chunks.isNotEmpty()) {
            paused = false
            startOrResume()
        } else {
            paused = true
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_PLAYING, false).apply()
            updateWidget()
        }
        mark("SKIP", "seconds=$seconds targetChar=$target")
    }

    private fun releaseCloudPlayer() {
        cloudPlayer?.let { player ->
            runCatching { if (player.isPlaying) player.stop() }
            runCatching { player.reset() }
            runCatching { player.release() }
        }
        cloudPlayer = null
        cacheDir.listFiles()?.filter { it.name.startsWith("speechkit_") && it.name.endsWith(".wav") }
            ?.forEach { runCatching { it.delete() } }
    }

    private fun pause() {
        mark("PAUSE")
        paused = true
        pendingPlay = false
        playbackToken++
        audioTrack?.let { track ->
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.release() }
        }
        audioTrack = null
        releaseCloudPlayer()
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_PLAYING, false).apply()
        updateWidget()
        stopForeground(STOP_FOREGROUND_DETACH)
        updateNotification("Пауза")
    }

    private fun seekTo(target: Int) {
        if (chunks.isEmpty()) {
            val file = File(filesDir, "current_book.txt")
            if (!file.exists()) return
            chunks = splitForTts(file.readText(Charsets.UTF_8), CHUNK_LIMIT)
        }
        if (chunks.isEmpty()) return
        val shouldResume = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_PLAYING, false)
        playbackToken++
        audioTrack?.let { runCatching { it.pause(); it.flush(); it.release() } }
        audioTrack = null
        releaseCloudPlayer()
        index = target.coerceIn(0, chunks.lastIndex)
        savePlaybackPosition()
        if (shouldResume) startOrResume() else paused = true
        updateWidget()
    }

    private fun stopPlayback() {
        mark("STOP")
        paused = true
        pendingPlay = false
        playbackToken++
        audioTrack?.let { runCatching { it.pause(); it.flush(); it.release() } }
        audioTrack = null
        releaseCloudPlayer()
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_PLAYING, false).apply()
        stopForeground(STOP_FOREGROUND_REMOVE)
        updateWidget()
        stopSelf()
    }

    private fun showSpeechError(message: String) {
        mark("PLAYBACK_ERROR", message)
        paused = true
        pendingPlay = false
        playbackToken++
        audioTrack?.let { runCatching { it.pause(); it.flush(); it.release() } }
        audioTrack = null
        releaseCloudPlayer()
        runCatching { ruVoiceTts?.stop() }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_PLAYING, false).apply()
        updateWidget()
        // The diagnostic file is read by MainActivity; do not leave a detached,
        // permanently-ongoing foreground notification after playback has failed.
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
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
        return PendingIntent.getService(
            this, action.hashCode(), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, notification(text))
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL, "BOOKVOICE воспроизведение", NotificationManager.IMPORTANCE_LOW
            )
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
    }

    private fun updateWidget() {
        AppWidgetManagerCompat(this).refresh()
    }

    private fun isSpeaking() = audioTrack?.playState == AudioTrack.PLAYSTATE_PLAYING || runCatching { cloudPlayer?.isPlaying == true }.getOrDefault(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceDestroyed = true
        pendingPlay = false
        mark("SERVICE_DESTROYED")
        playbackToken++
        audioTrack?.let { runCatching { it.stop(); it.release() } }
        audioTrack = null
        releaseCloudPlayer()
        worker.execute { runCatching { engine?.release() }; engine = null }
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
