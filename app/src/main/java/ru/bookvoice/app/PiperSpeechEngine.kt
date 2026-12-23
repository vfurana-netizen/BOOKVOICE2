package ru.bookvoice.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Offline Russian Piper engine. Model files are downloaded once and kept locally.
 * The system TextToSpeech service is deliberately not used here.
 */
class PiperSpeechEngine(private val context: Context) {
    companion object {
        const val RUSLAN = "ru_RU-g6000-medium"
        const val IRINA = "ru_RU-mari-medium_epoch6399"
        private const val ESPEAK_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/espeak-ng-data.tar.bz2"
        private const val CUSTOM_ESPEAK_BASE =
            "https://raw.githubusercontent.com/mitrokun/espeak-ng-data/main/espeak-ng-data"
        private const val MODEL_BASE = "https://raw.githubusercontent.com/mitrokun/espeak-ng-data/main/voice"
        private const val STRESS_DICT_URL = "https://github.com/davnozdu/supertonic-dictionaries/releases/download/russian-v1.1/russian_accents_max8.sacc"
    }

    @Volatile private var track: AudioTrack? = null
    private var tts: OfflineTts? = null
    private var loadedVoice: String? = null
    private var stressDictionary: RussianStressDictionary? = null

    fun speak(text: String, voiceId: String, shouldContinue: () -> Boolean = { true }) {
        if (text.isBlank() || !shouldContinue()) return
        ensureModel(voiceId)
        if (!shouldContinue()) return
        val markedText = stressDictionary?.apply(text) ?: text
        val audio = tts?.generate(text = markedText, sid = 0, speed = 1.0f)
            ?: error("Не удалось создать русскую речь")
        if (shouldContinue()) play(audio.samples, audio.sampleRate)
    }

    @Synchronized private fun ensureModel(voiceId: String) {
        require(voiceId == RUSLAN || voiceId == IRINA) { "Неизвестный русский голос" }
        if (tts != null && loadedVoice == voiceId) return

        tts?.release()
        tts = null
        val root = File(context.filesDir, "piper").apply { mkdirs() }
        val modelDir = File(root, voiceId).apply { mkdirs() }
        val onnx = File(modelDir, "$voiceId.onnx")
        val tokens = File(modelDir, "tokens.txt")
        val modelConfig = File(modelDir, "$voiceId.onnx.json")
        val espeak = File(root, "espeak-ng-data")

        // A directory left by an interrupted extraction is not proof that
        // the native eSpeak data set is complete.
        val espeakRequired = listOf("phontab", "phonindex", "phondata", "phondata-manifest")
        if (!espeak.isDirectory || espeakRequired.any { !File(espeak, it).isFile || File(espeak, it).length() == 0L }) {
            espeak.deleteRecursively()
            val archive = File(root, "espeak-ng-data.tar.bz2")
            archive.delete()
            download(ESPEAK_URL, archive)
            extractEspeak(archive, root)
            archive.delete()
            check(espeakRequired.all { File(espeak, it).isFile && File(espeak, it).length() > 0L }) {
                "Данные eSpeak распаковались не полностью"
            }
        }
        // Custom Russian rules add explicit stress support. These files must
        // be paired with models trained against this phoneme inventory.
        listOf("phondata", "phondata-manifest", "phonindex", "phontab", "ru_dict").forEach { name ->
            val target = File(espeak, name)
            if (!target.isFile || target.length() == 0L) {
                target.delete()
                download("$CUSTOM_ESPEAK_BASE/$name", target)
                check(target.isFile && target.length() > 0L) { "Не загружен файл eSpeak: $name" }
            }
        }
        val dictFile = File(root, "russian_accents_max8.sacc")
        if (!dictFile.isFile || dictFile.length() == 0L) {
            dictFile.delete()
            download(STRESS_DICT_URL, dictFile)
        }
        check(dictFile.isFile && dictFile.length() > 0L) { "Словарь ударений не загружен" }
        stressDictionary?.close()
        stressDictionary = RussianStressDictionary.open(dictFile)
            ?: error("Не удалось открыть словарь русских ударений")
        if (!onnx.isFile || onnx.length() == 0L) {
            onnx.delete()
            download("$MODEL_BASE/$voiceId.onnx", onnx)
        }
        if (!modelConfig.isFile || modelConfig.length() == 0L) {
            modelConfig.delete()
            download("$MODEL_BASE/$voiceId.onnx.json", modelConfig)
        }
        check(onnx.isFile && onnx.length() > 1_000_000L) {
            "Файл голосовой модели повреждён или загружен не полностью"
        }
        check(modelConfig.isFile && modelConfig.length() > 0L) { "Конфигурация голоса не загружена" }
        // Rebuild tokens if the previous process left an empty/partial file.
        if (!tokens.isFile || tokens.length() == 0L) {
            val phonemeMap = JSONObject(modelConfig.readText(Charsets.UTF_8)).getJSONObject("phoneme_id_map")
            val byId = sortedMapOf<Int, String>()
            val keys = phonemeMap.keys()
            while (keys.hasNext()) {
                val symbol = keys.next()
                byId[phonemeMap.getJSONArray(symbol).getInt(0)] = symbol
            }
            check(byId.isNotEmpty()) { "В конфигурации голоса отсутствует phoneme_id_map" }
            tokens.writeText(byId.entries.joinToString("\n", postfix = "\n") { (id, symbol) -> "$symbol $id" }, Charsets.UTF_8)
        }
        check(tokens.isFile && tokens.length() > 0L) { "Не удалось подготовить tokens.txt" }

        val vits = OfflineTtsVitsModelConfig(
            model = onnx.absolutePath,
            lexicon = "",
            tokens = tokens.absolutePath,
            dataDir = espeak.absolutePath,
            noiseScale = 0.667f,
            noiseScaleW = 0.8f,
            lengthScale = 1.0f
        )
        val model = OfflineTtsModelConfig(vits = vits, numThreads = 4, debug = false, provider = "cpu")
        tts = OfflineTts(config = OfflineTtsConfig(model = model, maxNumSentences = 1))
        loadedVoice = voiceId
    }

    private fun download(address: String, destination: File) {
        destination.parentFile?.mkdirs()
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 300_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "BOOKVOICE/0.7")
        }
        try {
            connection.connect()
            if (connection.responseCode !in 200..299) {
                error("Загрузка голосовой модели: HTTP ${connection.responseCode}")
            }
            val temp = File(destination.parentFile, destination.name + ".part")
            temp.delete()
            connection.inputStream.use { input -> temp.outputStream().use { output -> input.copyTo(output) } }
            check(temp.isFile && temp.length() > 0L) { "Загружен пустой файл: ${destination.name}" }
            if (!temp.renameTo(destination)) {
                temp.copyTo(destination, overwrite = true)
                temp.delete()
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun extractEspeak(archive: File, root: File) {
        TarArchiveInputStream(
            BZip2CompressorInputStream(BufferedInputStream(FileInputStream(archive)))
        ).use { tar ->
            var entry = tar.nextEntry
            while (entry != null) {
                val out = File(root, entry.name)
                val rootPath = root.canonicalPath + File.separator
                require(out.canonicalPath == root.canonicalPath || out.canonicalPath.startsWith(rootPath)) {
                    "Некорректный путь в архиве голосовых данных"
                }
                if (entry.isDirectory) out.mkdirs()
                else {
                    out.parentFile?.mkdirs()
                    FileOutputStream(out).use { tar.copyTo(it) }
                }
                entry = tar.nextEntry
            }
        }
        check(File(root, "espeak-ng-data").isDirectory) { "Архив eSpeak не содержит папку данных" }
    }

    private fun play(samples: FloatArray, sampleRate: Int) {
        if (samples.isEmpty()) return
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT
        ).coerceAtLeast(4096)
        val audio = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            )
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(sampleRate)
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
            )
            .setBufferSizeInBytes(minBuffer * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track = audio
        try {
            audio.play()
            var offset = 0
            val block = (minBuffer / 4).coerceAtLeast(1024)
            while (offset < samples.size && audio.playState == AudioTrack.PLAYSTATE_PLAYING) {
                val count = minOf(block, samples.size - offset)
                val written = audio.write(samples, offset, count, AudioTrack.WRITE_BLOCKING)
                if (written < 0) error("Ошибка вывода аудио: $written")
                offset += written
            }
            if (audio.playState == AudioTrack.PLAYSTATE_PLAYING) audio.stop()
        } finally {
            audio.release()
            if (track === audio) track = null
        }
    }

    fun stop() {
        track?.let { runCatching { it.pause(); it.flush() } }
    }

    fun release() {
        stop()
        track = null
        tts?.release()
        tts = null
        loadedVoice = null
        stressDictionary?.close()
        stressDictionary = null
    }
}
