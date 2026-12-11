package com.example.temiclaw

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale

class DutchTestActivity : AppCompatActivity() {

    private lateinit var logView: TextView
    private var tts: TextToSpeech? = null
    private var recognizer: SpeechRecognizer? = null
    private val dutch = Locale("nl", "NL")
    private val lines = mutableListOf<String>()

    private fun log(msg: String) {
        android.util.Log.d("DutchTest", msg)
        runOnUiThread {
            lines.add(msg)
            logView.text = lines.joinToString("\n\n")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }
        val speakButton = Button(this).apply { text = "Speak Dutch" }
        val listenButton = Button(this).apply { text = "Listen Dutch" }
        logView = TextView(this).apply { textSize = 20f }
        root.addView(speakButton)
        root.addView(listenButton)
        root.addView(ScrollView(this).apply { addView(logView) })
        setContentView(root)

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }

        log("Speech recognizer available: ${SpeechRecognizer.isRecognitionAvailable(this)}")

        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val code = tts?.isLanguageAvailable(dutch)
                log("TTS engine: ${tts?.defaultEngine}")
                log("Dutch voice code: $code (0, 1 or 2 = available, -1 = missing data, -2 = not supported)")
                tts?.language = dutch
            } else {
                log("TTS failed to start, status $status")
            }
        }

        speakButton.setOnClickListener {
            tts?.language = dutch
            tts?.speak("Hallo, ik ben temi. Leuk je te ontmoeten.", TextToSpeech.QUEUE_FLUSH, null, "test")
        }
        listenButton.setOnClickListener { startListening() }
    }

    private fun startListening() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            log("No speech recognizer on this device")
            return
        }
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { log("Listening... speak Dutch now") }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { log("Processing...") }
                override fun onError(error: Int) { log("Recognition error code: $error") }
                override fun onResults(results: Bundle?) {
                    val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    log("Heard: ${list?.firstOrNull()}")
                }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "nl-NL")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "nl-NL")
        }
        recognizer?.startListening(intent)
    }

    override fun onDestroy() {
        recognizer?.destroy()
        tts?.shutdown()
        super.onDestroy()
    }
}