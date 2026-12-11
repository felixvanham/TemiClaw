package com.example.temiclaw

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class OllamaClient(
    private val baseUrl: String,
    private val model: String = "llama3.2:3b",
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val system = "Je bent temi, een vriendelijke robot. Antwoord altijd in het Nederlands, " +
            "in één of twee korte zinnen. Geen lijsten, geen markdown, geen emoji's. " +
            "De tekst van de gebruiker komt van spraakherkenning en kan fouten bevatten met woorden " +
            "die op elkaar lijken. Kies de betekenis die het meest logisch is."

    private val history = mutableListOf<JSONObject>()

    private val sentenceEnd = Regex("[.!?]\\s")

    private fun buildRequest(text: String, stream: Boolean): Request {
        history.add(JSONObject().put("role", "user").put("content", text))
        while (history.size > 6) history.removeAt(0)

        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", system))
        history.forEach { messages.put(it) }

        val body = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("stream", stream)
            .put("options", JSONObject().put("num_predict", 120).put("num_ctx", 2048))
            .toString()

        return Request.Builder()
            .url("$baseUrl/api/chat")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
    }

    /** Waits for the whole answer. */
    @Synchronized
    fun ask(text: String): String {
        http.newCall(buildRequest(text, false)).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("Ollama HTTP ${resp.code}: $raw")
            val reply = JSONObject(raw).getJSONObject("message").getString("content").trim()
            history.add(JSONObject().put("role", "assistant").put("content", reply))
            return reply
        }
    }

    /**
     * Gets the answer piece by piece and calls onSentence as soon as a sentence is complete,
     * so temi can start speaking before the whole answer is ready. Blocking call.
     */
    @Synchronized
    fun askStreaming(text: String, onSentence: (String) -> Unit): String {
        http.newCall(buildRequest(text, true)).execute().use { resp ->
            if (!resp.isSuccessful) error("Ollama HTTP ${resp.code}: ${resp.body?.string().orEmpty()}")
            val source = resp.body?.source() ?: error("Empty answer from Ollama")

            val full = StringBuilder()
            val pending = StringBuilder()

            while (!source.exhausted()) {
                val line = source.readUtf8Line() ?: break
                if (line.isBlank()) continue
                val json = JSONObject(line)
                val piece = json.optJSONObject("message")?.optString("content").orEmpty()
                if (piece.isNotEmpty()) {
                    full.append(piece)
                    pending.append(piece)
                    while (true) {
                        val match = sentenceEnd.find(pending) ?: break
                        val end = match.range.first + 1
                        val sentence = pending.substring(0, end).trim()
                        pending.delete(0, end)
                        if (sentence.isNotEmpty()) onSentence(sentence)
                    }
                }
                if (json.optBoolean("done")) break
            }

            val rest = pending.toString().trim()
            if (rest.isNotEmpty()) onSentence(rest)

            val reply = full.toString().trim()
            history.add(JSONObject().put("role", "assistant").put("content", reply))
            return reply
        }
    }
}