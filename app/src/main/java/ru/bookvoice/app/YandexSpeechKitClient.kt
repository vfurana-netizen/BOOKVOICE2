package ru.bookvoice.app

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

object YandexSpeechKitClient {
    private const val ENDPOINT = "https://tts.api.cloud.yandex.net:443/tts/v3/utteranceSynthesis"

    fun synthesize(
        context: Context,
        text: String,
        apiKey: String,
        voice: String,
        role: String,
        speed: Float
    ): ByteArray {
        require(apiKey.isNotBlank()) { "Не задан API-ключ Yandex Cloud." }
        require(text.isNotBlank()) { "Нет текста для озвучивания." }

        val hints = JSONArray()
            .put(JSONObject().put("voice", voice))
            .put(JSONObject().put("role", role))
            .put(JSONObject().put("speed", speed.coerceIn(0.9f, 1.2f).toDouble()))
        val request = JSONObject()
            .put("model", "livetts")
            .put("text", text)
            .put("hints", hints)
            .put("unsafe_mode", true)

        val connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20000
            readTimeout = 90000
            doOutput = true
            setRequestProperty("Authorization", "Api-Key $apiKey")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
        }

        try {
            connection.outputStream.use { it.write(request.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val detail = responseText.take(500)
                throw IllegalStateException("Yandex Cloud HTTP $status: $detail")
            }

            val audio = ByteArrayOutputStream()
            responseText.lineSequence().filter { it.isNotBlank() }.forEach { line ->
                val json = runCatching { JSONObject(line) }.getOrNull() ?: return@forEach
                val result = json.optJSONObject("result") ?: json
                val audioChunk = result.optJSONObject("audioChunk")
                    ?: result.optJSONObject("audio_chunk")
                val encoded = audioChunk?.optString("data").orEmpty()
                if (encoded.isNotBlank() && encoded != "null") {
                    audio.write(Base64.decode(encoded, Base64.DEFAULT))
                }
                val error = result.optJSONObject("error")
                if (error != null) {
                    throw IllegalStateException(error.optString("message", "Ошибка синтеза SpeechKit"))
                }
            }
            val bytes = audio.toByteArray()
            check(bytes.isNotEmpty()) {
                "Yandex SpeechKit не вернул аудио. Ответ: " + responseText.take(350)
            }
            return bytes
        } finally {
            connection.disconnect()
        }
    }
}
