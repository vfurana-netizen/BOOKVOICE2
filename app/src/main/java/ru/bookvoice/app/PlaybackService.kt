package ru.bookvoice.app

import android.app.*
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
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
        const val ACTION_SEEK_CHAR = "ru.bookvoice.app.SEEK_CHAR"
        const val ACTION_SKIP = "ru.bookvoice.app.SKIP"
        const val ACTION_MODE_CHANGED = "ru.bookvoice.app.MODE_CHANGED"
        const val EXTRA_SEEK_INDEX = "seek_index"
        const val EXTRA_SEEK_CHAR = "seek_char"
        const val EXTRA_SKIP_SECONDS = "skip_seconds"
        const val CHANNEL = "bookvoice_playback"
        const val NOTIFICATION_ID = 71
        const val PREFS = "bookvoice"
        const val KEY_POSITION = "position"
        const val KEY_BOOK_ID = "current_book_id"
        const val KEY_SPEED = "speech_speed"
        const val KEY_VOICE_MODE = "voice_mode"
        const val VOICE_MODE_OFFLINE = "offline"
        const val VOICE_MODE_ONLINE = "online"
        const val KEY_PLAYING = "playing"
        const val KEY_LAST_ERROR = "last_playback_error"
        const val KEY_STOPPED = "stopped"
        // Kept for compatibility with the legacy settings screen code.
        const val KEY_TTS_ENGINE = "tts_engine_package"
        const val KEY_TTS_VOICE = "tts_voice_name"
        const val RUVOICE_ENGINE_PACKAGE = "ru.kost.ruvoice"
        const val EDGE_TTS_ENGINE_PACKAGE = "top.initsnow.edge_tts_android"
        private const val MODEL_ASSET_DIR = "tts-model"
        private const val MODEL_DIR_NAME = "tts-model"
        private const val CHUNK_LIMIT = 420
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var playbackToken = 0
    @Volatile private var audioTrack: AudioTrack? = null
    @Volatile private var cloudPlayer: android.media.MediaPlayer? = null
    private var ruVoiceTts: TextToSpeech? = null
    @Volatile private var ruVoiceReady = false
    @Volatile private var ruVoiceInitializing = false
    @Volatile private var ttsInitGeneration = 0
    private var engine: OfflineTts? = null
    private var initializing = false
    @Volatile private var serviceDestroyed = false
    private var chunks: List<String> = emptyList()
    private var chunkRanges: List<TextChunker.Chunk> = emptyList()
    private var index = 0
    private var baseCharOffset = 0
    @Volatile private var chunkStartedAtMs = 0L
    @Volatile private var chunkDurationMs = 1L
    @Volatile private var chunkAudioFrameCount = 0
    @Volatile private var lastReportedCharPosition = -1
    private var paused = true
    private var pendingPlay = false

    private fun mark(stage: String, detail: String = "") {
        val line = "${System.currentTimeMillis()} | $stage | $detail"
        runCatching {
            File(filesDir, "playback_diagnostic.txt").writeText(line, Charsets.UTF_8)
        }
        // Keep a short event history. A single overwritten status file cannot
        // explain where audio startup failed on devices we cannot inspect directly.
        runCatching {
            val trace = File(filesDir, "playback_trace.txt")
            val previous = if (trace.isFile) trace.readLines(Charsets.UTF_8).takeLast(119) else emptyList()
            trace.writeText((previous + line).joinToString("\n") + "\n", Charsets.UTF_8)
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
            ACTION_SEEK_CHAR -> seekToChar(intent.getIntExtra(EXTRA_SEEK_CHAR, 0))
            ACTION_SKIP -> skipBySeconds(intent.getIntExtra(EXTRA_SKIP_SECONDS, 0))
            ACTION_MODE_CHANGED -> switchVoiceMode()
            ACTION_TOGGLE -> if (paused) startOrResume() else pause()
            ACTION_PLAY, null -> startOrResume()
        }
        return START_NOT_STICKY
    }

    private fun switchVoiceMode() {
        val hasSession = chunks.isNotEmpty()
        val wasPlaying = getSharedPreferences(PREFS, MODE_PRIVATE)
            .getBoolean(KEY_PLAYING, false)
        if (!hasSession) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        persistCurrentPlaybackPosition()
        playbackToken++
        ttsInitGeneration++
        paused = true
        pendingPlay = false
        runCatching { ruVoiceTts?.stop() }
        runCatching { ruVoiceTts?.shutdown() }
        ruVoiceTts = null
        ruVoiceReady = false
        ruVoiceInitializing = false
        mark("VOICE_MODE_SWITCH", "resume=$wasPlaying")
        if (wasPlaying) {
            paused = false
            pendingPlay = true
            startOrResume()
        } else {
            paused = true
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_PLAYING, false).apply()
            stopForeground(STOP_FOREGROUND_DETACH)
            updateNotification("Пауза · режим голоса изменён")
        }
    }

    private fun startOrResume() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_STOPPED, false)
            .remove(KEY_LAST_ERROR)
            .apply()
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

        val voiceMode = getSharedPreferences(PREFS, MODE_PRIVATE)
            .getString(KEY_VOICE_MODE, VOICE_MODE_OFFLINE) ?: VOICE_MODE_OFFLINE
        val selectedTtsEngine = getSharedPreferences(PREFS, MODE_PRIVATE)
            .getString(KEY_TTS_ENGINE, "").orEmpty()
        if (voiceMode == VOICE_MODE_ONLINE) {
            paused = false
            if (ruVoiceReady) speakOnlineCurrent() else initializeOnlineTts()
            return
        }
        if (selectedTtsEngine == RUVOICE_ENGINE_PACKAGE) {
            paused = false
            if (ruVoiceReady) speakOnlineCurrent() else initializeOfflineRuVoiceTts()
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

    /**
     * Online mode uses the phone's installed Android TTS provider and explicitly
     * selects a Russian voice that requires a network connection. No silent switch
     * to Piper is made: the selected mode remains predictable for the reader.
     */
    private fun initializeOnlineTts() = initializeAndroidTts(requireNetwork = true)

    private fun initializeOfflineRuVoiceTts() = initializeAndroidTts(requireNetwork = false)

    private fun isRuVoiceInstalled(): Boolean = isTtsEngineInstalled(RUVOICE_ENGINE_PACKAGE)

    private fun isEdgeTtsInstalled(): Boolean = isTtsEngineInstalled(EDGE_TTS_ENGINE_PACKAGE)

    private fun isTtsEngineInstalled(packageName: String): Boolean = runCatching {
        packageManager.queryIntentServices(
            Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE),
            PackageManager.MATCH_ALL
        ).any { it.serviceInfo?.packageName == packageName }
    }.getOrDefault(false)

    private fun initializeAndroidTts(requireNetwork: Boolean) {
        if (ruVoiceInitializing || ruVoiceReady) return
        ruVoiceInitializing = true
        val initGeneration = ++ttsInitGeneration
        mark(if (requireNetwork) "ONLINE_TTS_INIT" else "RUVOICE_OFFLINE_INIT")
        try {
            val savedEngine = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getString(KEY_TTS_ENGINE, "").orEmpty()
            // RuVoice is offline-only. For online playback prefer the dedicated
            // Edge Neural engine when installed; otherwise use the saved Android
            // engine (or the system default). This keeps the two modes independent.
            val edgeInstalled = requireNetwork && isEdgeTtsInstalled()
            val selectedEngine = when {
                requireNetwork && edgeInstalled ->
                    EDGE_TTS_ENGINE_PACKAGE
                requireNetwork && savedEngine == RUVOICE_ENGINE_PACKAGE -> ""
                savedEngine.isNotBlank() -> savedEngine
                !requireNetwork && isRuVoiceInstalled() -> RUVOICE_ENGINE_PACKAGE
                else -> ""
            }
            if (requireNetwork && selectedEngine == EDGE_TTS_ENGINE_PACKAGE) {
                mark("ONLINE_EDGE_ENGINE_SELECTED", "engine=$EDGE_TTS_ENGINE_PACKAGE")
            } else if (requireNetwork && savedEngine == RUVOICE_ENGINE_PACKAGE) {
                mark("ONLINE_ENGINE_FALLBACK", "Edge Neural TTS is not installed; using Android default TTS")
            }
            if (!requireNetwork && savedEngine.isBlank() && selectedEngine == RUVOICE_ENGINE_PACKAGE) {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString(KEY_TTS_ENGINE, RUVOICE_ENGINE_PACKAGE)
                    .apply()
                mark("RUVOICE_AUTO_SELECTED", "engine=$RUVOICE_ENGINE_PACKAGE")
            }
            lateinit var createdTts: TextToSpeech
            val listener = TextToSpeech.OnInitListener { status ->
                if (initGeneration == ttsInitGeneration && !serviceDestroyed &&
                    ruVoiceTts === createdTts) {
                    onOnlineTtsInitialized(status, selectedEngine, requireNetwork)
                } else {
                    runCatching { createdTts.stop(); createdTts.shutdown() }
                }
            }
            createdTts = if (selectedEngine.isBlank()) TextToSpeech(this, listener)
                else TextToSpeech(this, listener, selectedEngine)
            ruVoiceTts = createdTts
        } catch (e: Throwable) {
            ruVoiceInitializing = false
            showSpeechError("Не удалось запустить голосовой движок: ${e.localizedMessage ?: e.javaClass.simpleName}")
        }
    }

    private fun onOnlineTtsInitialized(status: Int, selectedEngine: String, requireNetwork: Boolean) {
                ruVoiceInitializing = false
                val tts = ruVoiceTts
                if (status != TextToSpeech.SUCCESS || tts == null) {
                    if (requireNetwork) fallbackToBundledOffline("ONLINE_ENGINE_INIT_FAILED")
                    else showSpeechError("Не удалось запустить RuVoice TTS. Проверь установку RuVoice.")
                    return
                }
                val languageStatus = runCatching { tts.setLanguage(java.util.Locale("ru", "RU")) }
                    .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
                if (languageStatus == TextToSpeech.LANG_MISSING_DATA ||
                    languageStatus == TextToSpeech.LANG_NOT_SUPPORTED) {
                    if (requireNetwork) fallbackToBundledOffline("ONLINE_RUSSIAN_LANGUAGE_MISSING")
                    else showSpeechError("В RuVoice не найден русский язык. Проверь установку RuVoice TTS.")
                    return
                }
                val availableRussianVoices = tts.voices.orEmpty()
                    .filter { it.locale.language.equals("ru", ignoreCase = true) }
                val savedVoiceName = getSharedPreferences(PREFS, MODE_PRIVATE)
                    .getString(KEY_TTS_VOICE, "").orEmpty()
                val selectedVoice = availableRussianVoices.firstOrNull {
                    it.name == savedVoiceName && it.isNetworkConnectionRequired == requireNetwork
                } ?: availableRussianVoices
                    .filter { it.isNetworkConnectionRequired == requireNetwork }
                    .maxByOrNull { it.quality }
                if (selectedVoice == null) {
                    mark("TTS_VOICE_NOT_FOUND", "engine=${selectedEngine} network=${requireNetwork} available=${availableRussianVoices.map { it.name }}")
                    if (requireNetwork) fallbackToBundledOffline("ONLINE_RUSSIAN_NETWORK_VOICE_MISSING")
                    else showSpeechError("В выбранном TTS-движке нет русского офлайн-голоса. Проверь установку RuVoice TTS.")
                    return
                }
                val voiceResult = runCatching { tts.voice = selectedVoice }.isSuccess
                if (!voiceResult) {
                    if (requireNetwork) fallbackToBundledOffline("ONLINE_VOICE_SELECTION_FAILED")
                    else showSpeechError("Не удалось выбрать голос: ${selectedVoice.name}")
                    return
                }
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        if (utteranceId?.startsWith("$playbackToken:") == true) {
                            chunkStartedAtMs = System.currentTimeMillis()
                        }
                    }
                    override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                        val callbackToken = utteranceId?.substringBefore(":")?.toIntOrNull() ?: return
                        val callbackChunk = utteranceId.substringAfter(":", "").toIntOrNull() ?: return
                        mainHandler.post {
                            if (callbackToken == playbackToken && callbackChunk == index &&
                                !paused && !serviceDestroyed) {
                                val range = chunkRanges.getOrNull(callbackChunk) ?: return@post
                                val absoluteStart = (range.start + start).coerceIn(range.start, range.end)
                                val absoluteEnd = (range.start + end).coerceIn(absoluteStart, range.end)
                                lastReportedCharPosition = absoluteStart
                                val bookId = getSharedPreferences(PREFS, MODE_PRIVATE)
                                    .getString(KEY_BOOK_ID, "").orEmpty()
                                if (bookId.isNotBlank()) {
                                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                                        .putInt("position_chars_$bookId", absoluteStart)
                                        .apply()
                                }
                                chunkStartedAtMs = System.currentTimeMillis() -
                                    ((start.toLong() * 1000L) / (15L * getSharedPreferences(PREFS, MODE_PRIVATE)
                                        .getFloat(KEY_SPEED, 0.92f).coerceIn(0.65f, 1.35f)).toLong().coerceAtLeast(1L))
                            }
                        }
                    }
                    override fun onDone(utteranceId: String?) {
                        val completedToken = utteranceId?.substringBefore(":")?.toIntOrNull() ?: return
                        mainHandler.post {
                            if (completedToken == playbackToken && !paused && !serviceDestroyed) {
                                val completedText = chunks.getOrNull(index).orEmpty()
                                index++
                                savePlaybackPosition()
                                updateWidget()
                                if (index < chunks.size) {
                                    val delay = pauseAfterChunkMs(completedText)
                                    mainHandler.postDelayed({
                                        if (completedToken == playbackToken && !paused && !serviceDestroyed) speakOnlineCurrent()
                                    }, delay)
                                } else stopPlayback()
                            }
                        }
                    }
                    override fun onError(utteranceId: String?) {
                        handleRuVoiceError(utteranceId, "Ошибка онлайн-озвучки")
                    }
                    override fun onError(utteranceId: String?, errorCode: Int) {
                        handleRuVoiceError(utteranceId, "Ошибка онлайн-озвучки: $errorCode")
                    }
                })
                ruVoiceReady = true
                mark(if (requireNetwork) "ONLINE_TTS_READY" else "RUVOICE_OFFLINE_READY", "engine=${selectedEngine} voice=${selectedVoice.name}")
                if (pendingPlay && !paused) speakOnlineCurrent()
    }

    private fun fallbackToBundledOffline(reason: String) {
        mark("ONLINE_FALLBACK_TO_PIPER", reason)
        runCatching { ruVoiceTts?.stop() }
        runCatching { ruVoiceTts?.shutdown() }
        ruVoiceTts = null
        ruVoiceReady = false
        ruVoiceInitializing = false
        ttsInitGeneration++
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(KEY_VOICE_MODE, VOICE_MODE_OFFLINE)
            .putString(KEY_TTS_ENGINE, "")
            .apply()
        paused = false
        pendingPlay = true
        startOrResume()
    }

    private fun speakOnlineCurrent() {
        if (index !in chunks.indices) {
            stopPlayback()
            return
        }
        val tts = ruVoiceTts
        if (!ruVoiceReady || tts == null) {
            pendingPlay = true
            paused = false
            val offlineMode = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getString(KEY_VOICE_MODE, VOICE_MODE_OFFLINE) != VOICE_MODE_ONLINE
            if (offlineMode) initializeOfflineRuVoiceTts() else initializeOnlineTts()
            return
        }
        val text = chunks[index]
        lastReportedCharPosition = -1
        val token = ++playbackToken
        paused = false
        pendingPlay = false
        chunkStartedAtMs = 0L
        val rate = getSharedPreferences(PREFS, MODE_PRIVATE)
            .getFloat(KEY_SPEED, 0.92f).coerceIn(0.65f, 1.35f)
        chunkDurationMs = (text.length / (15.0 * rate) * 1000.0).toLong().coerceAtLeast(1000)
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_PLAYING, true).apply()
        updateWidget()
        val isOnlineMode = getSharedPreferences(PREFS, MODE_PRIVATE)
            .getString(KEY_VOICE_MODE, VOICE_MODE_OFFLINE) == VOICE_MODE_ONLINE
        val modeLabel = if (isOnlineMode) "Онлайн" else "RuVoice офлайн"
        startForeground(NOTIFICATION_ID, notification("$modeLabel · ${tts.voice?.name ?: "TTS"}"))
        mark(if (isOnlineMode) "ONLINE_TTS_SPEAK" else "RUVOICE_OFFLINE_SPEAK", "chunk=$index rate=$rate")
        tts.setSpeechRate(rate)
        val result = tts.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), "$token:$index")
        if (result == TextToSpeech.ERROR) handleRuVoiceError("$token:$index", "TTS speak() failed")
    }

    private fun handleRuVoiceError(utteranceId: String?, reason: String) {
        val failedToken = utteranceId?.substringBefore(":")?.toIntOrNull() ?: return
        mainHandler.post {
            if (failedToken == playbackToken && !serviceDestroyed) {
                mark("ONLINE_TTS_ERROR", reason)
                showSpeechError("$reason. Проверь интернет и настройки голосового движка.")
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
        chunkRanges = TextChunker.split(text, limit, baseCharOffset)
        return chunkRanges.map { it.text }
    }

    private fun pauseAfterChunkMs(text: String): Long {
        return when (text.trimEnd().lastOrNull { it in charArrayOf('!', '?', '…', '.', ';', ':', ',', '،') }) {
            '!', '?' -> 850L
            '…' -> 1050L
            '.' -> 620L
            ';', ':' -> 430L
            ',', '،' -> 280L
            else -> 180L
        }
    }

    private fun speakCurrent() {
        if (index !in chunks.indices) {
            stopPlayback()
            return
        }
        val text = chunks[index]
        lastReportedCharPosition = -1
        chunkAudioFrameCount = 0
        chunkDurationMs = (text.length / 15.0 * 1000.0).toLong().coerceAtLeast(1000)
        val token = ++playbackToken
        paused = false
        pendingPlay = false
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_PLAYING, true).apply()
        updateWidget()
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
                        silenceScale = 1.15f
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
                createdTrack.setVolume(1.0f)
                createdTrack.play()
                check(createdTrack.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    "Android не запустил аудиовыход."
                }
                mark("AUDIOTRACK_STARTED", "sampleRate=" + audio.sampleRate + " state=" + createdTrack.state + " buffer=" + minBuffer)
                chunkStartedAtMs = System.currentTimeMillis()
                chunkDurationMs = (audio.samples.size.toDouble() / audio.sampleRate * 1000.0).toLong().coerceAtLeast(1000)
                chunkAudioFrameCount = audio.samples.size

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
                            val completedText = chunks.getOrNull(index).orEmpty()
                            index++
                            savePlaybackPosition()
                            updateWidget()
                            if (index < chunks.size) {
                                val delay = pauseAfterChunkMs(completedText)
                                if (delay > 0L) mainHandler.postDelayed({
                                    if (token == playbackToken && !paused && !serviceDestroyed) speakCurrent()
                                }, delay) else speakCurrent()
                            } else stopPlayback()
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


    private fun absoluteCharPosition(): Int {
        val safeIndex = index.coerceIn(0, chunkRanges.size)
        return when {
            safeIndex < chunkRanges.size -> chunkRanges[safeIndex].start
            chunkRanges.isNotEmpty() -> chunkRanges.last().end
            else -> baseCharOffset
        }.coerceAtLeast(0)
    }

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


    /**
     * Capture the most reliable character position before stopping the active
     * speech engine. Android TTS provides character ranges; Piper provides the
     * AudioTrack playback head, mapped proportionally within the current chunk.
     */
    private fun currentPlaybackCharPosition(): Int {
        val range = chunkRanges.getOrNull(index) ?: return absoluteCharPosition()
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val mode = prefs.getString(KEY_VOICE_MODE, VOICE_MODE_OFFLINE)
        val usesAndroidTts = mode == VOICE_MODE_ONLINE ||
            prefs.getString(KEY_TTS_ENGINE, "").orEmpty() == RUVOICE_ENGINE_PACKAGE
        if (usesAndroidTts) {
            val reported = lastReportedCharPosition
            if (reported in range.start..range.end) return reported
        }
        val track = audioTrack
        val totalFrames = chunkAudioFrameCount
        if (!usesAndroidTts && track != null && totalFrames > 0) {
            val playedFrames = track.playbackHeadPosition.toLong().coerceAtLeast(0L)
                .coerceAtMost(totalFrames.toLong())
            val fraction = playedFrames.toDouble() / totalFrames.toDouble()
            return (range.start + (range.text.length * fraction).toInt()).coerceIn(range.start, range.end)
        }
        val elapsed = if (chunkStartedAtMs > 0L)
            (System.currentTimeMillis() - chunkStartedAtMs).coerceAtLeast(0L) else 0L
        val fraction = (elapsed.toDouble() / chunkDurationMs.coerceAtLeast(1L)).coerceIn(0.0, 1.0)
        return (range.start + (range.text.length * fraction).toInt()).coerceIn(range.start, range.end)
    }

    private fun persistCurrentPlaybackPosition() {
        val book = File(filesDir, "current_book.txt")
        val fullText = runCatching { if (book.isFile) book.readText(Charsets.UTF_8) else null }.getOrNull()
        if (fullText == null || chunks.isEmpty()) {
            savePlaybackPosition()
            return
        }
        val position = currentPlaybackCharPosition().coerceIn(0, fullText.length)
        baseCharOffset = position
        chunks = splitForTts(fullText.substring(position), CHUNK_LIMIT)
        index = 0
        chunkStartedAtMs = 0L
        chunkAudioFrameCount = 0
        lastReportedCharPosition = position
        savePlaybackPosition()
        mark("POSITION_SAVED", "char=$position")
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
        val currentAbsolute = currentPlaybackCharPosition().coerceIn(0, fullText.length)
        val rate = getSharedPreferences(PREFS, MODE_PRIVATE)
            .getFloat(KEY_SPEED, 0.92f).coerceIn(0.65f, 1.35f)
        val charsPerSecond = 15.0 * rate
        val target = (currentAbsolute + (seconds * charsPerSecond).toInt()).coerceIn(0, fullText.length)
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
        persistCurrentPlaybackPosition()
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
        runCatching { ruVoiceTts?.stop() }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_PLAYING, false).putBoolean(KEY_STOPPED, false).apply()
        updateWidget()
        stopForeground(STOP_FOREGROUND_DETACH)
        updateNotification("Пауза")
    }

    private fun seekToChar(targetChar: Int) {
        val file = File(filesDir, "current_book.txt")
        if (!file.exists()) return
        val fullText = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return
        val shouldResume = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_PLAYING, false)
        playbackToken++
        audioTrack?.let { runCatching { it.pause(); it.flush(); it.release() } }
        audioTrack = null
        releaseCloudPlayer()
        runCatching { ruVoiceTts?.stop() }
        baseCharOffset = targetChar.coerceIn(0, fullText.length)
        chunks = splitForTts(fullText.substring(baseCharOffset), CHUNK_LIMIT)
        index = 0
        chunkStartedAtMs = 0L
        chunkAudioFrameCount = 0
        lastReportedCharPosition = -1
        savePlaybackPosition()
        if (shouldResume && chunks.isNotEmpty()) {
            paused = false
            startOrResume()
        } else {
            paused = true
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_PLAYING, false).apply()
        }
        updateWidget()
        mark("SEEK_CHAR", "targetChar=$baseCharOffset")
    }

    private fun seekTo(target: Int) {
        if (chunks.isEmpty()) {
            val file = File(filesDir, "current_book.txt")
            if (!file.exists()) return
            baseCharOffset = 0
            chunks = splitForTts(file.readText(Charsets.UTF_8), CHUNK_LIMIT)
        }
        if (chunks.isEmpty()) return
        val shouldResume = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_PLAYING, false)
        playbackToken++
        audioTrack?.let { runCatching { it.pause(); it.flush(); it.release() } }
        audioTrack = null
        releaseCloudPlayer()
        runCatching { ruVoiceTts?.stop() }
        index = target.coerceIn(0, chunks.lastIndex)
        savePlaybackPosition()
        if (shouldResume) startOrResume() else paused = true
        updateWidget()
    }

    private fun stopPlayback() {
        mark("STOP")
        persistCurrentPlaybackPosition()
        paused = true
        pendingPlay = false
        playbackToken++
        audioTrack?.let { runCatching { it.pause(); it.flush(); it.release() } }
        audioTrack = null
        releaseCloudPlayer()
        runCatching { ruVoiceTts?.stop() }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_PLAYING, false).putBoolean(KEY_STOPPED, true).apply()
        stopForeground(STOP_FOREGROUND_REMOVE)
        updateWidget()
        stopSelf()
    }

    private fun showSpeechError(message: String) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(KEY_LAST_ERROR, message)
            .putBoolean(KEY_PLAYING, false)
            .apply()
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

    private fun isSpeaking() = audioTrack?.playState == AudioTrack.PLAYSTATE_PLAYING ||
        runCatching { cloudPlayer?.isPlaying == true }.getOrDefault(false) ||
        runCatching { ruVoiceTts?.isSpeaking == true }.getOrDefault(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        // Persist the active book checkpoint before the service is torn down,
        // for example when the user selects another book from the library.
        runCatching { if (chunks.isNotEmpty()) persistCurrentPlaybackPosition() }
        serviceDestroyed = true
        pendingPlay = false
        mark("SERVICE_DESTROYED")
        playbackToken++
        audioTrack?.let { runCatching { it.stop(); it.release() } }
        audioTrack = null
        releaseCloudPlayer()
        runCatching { ruVoiceTts?.stop(); ruVoiceTts?.shutdown() }
        ruVoiceTts = null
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
