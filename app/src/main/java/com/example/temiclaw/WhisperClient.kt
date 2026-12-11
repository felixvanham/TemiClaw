package com.example.temiclaw

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class WhisperClient(private val baseUrl: String) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    /** Sends raw 16-bit 16 kHz mono audio and returns the Dutch text. Blocking call. */
    fun transcribe(pcm: ByteArray): String {
        val request = Request.Builder()
            .url("$baseUrl/transcribe")
            .post(pcm.toRequestBody("application/octet-stream".toMediaType()))
            .build()

        http.newCall(request).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("Whisper HTTP ${resp.code}: $raw")
            return JSONObject(raw).getString("text").trim()
        }
    }
}