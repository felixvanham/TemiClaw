package com.example.temiclaw

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.robotemi.sdk.Robot
import com.robotemi.sdk.SttLanguage
import com.robotemi.sdk.exception.OnSdkExceptionListener
import com.robotemi.sdk.exception.SdkException
import com.robotemi.sdk.listeners.OnConversationStatusChangedListener
import com.robotemi.sdk.listeners.OnRobotReadyListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

class MainActivity : AppCompatActivity(), OnRobotReadyListener, Robot.AsrListener,
    OnConversationStatusChangedListener, OnSdkExceptionListener {

    private val robot: Robot = Robot.getInstance()

    // Your PC's IP address (run ipconfig, look at IPv4-adres). Use it in BOTH lines.
    private val client = OllamaClient(baseUrl = "http://192.168.72.122:11434")
    // private val client = OllamaClient(baseUrl = "http://192.168.72.43:11434")
    private val whisper = WhisperClient(baseUrl = "http://192.168.72.122:8000")

    // Recording settings. If speech is missed, lower minSpeechLevel.
    // If background noise starts the recording, raise it.
    private val sampleRate = 16000
    private val maxSeconds = 12
    private val minSpeechLevel = 700.0
    private val endSilenceChunks = 7    // 0.7 seconds of silence ends the recording (raise it if sentences get cut off)
    private val waitChunks = 50         // give up after 5 seconds without speech

    @Volatile private var busy = false
    private lateinit var statusView: TextView

    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private val idleText = "Zeg 'Hey temi' of tik op het scherm"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        statusView = TextView(this).apply {
            textSize = 32f
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
            text = idleText
            // Tap the screen to talk without the wake word (useful for testing)
            setOnClickListener { startDutchListening(skipChunks = 1) }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        root.addView(
            statusView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        val callAppButton = Button(this).apply {
            text = "Bel de zorgverlener"
            textSize = 32f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#2E7D32"))
            setOnClickListener { openTemiCall() }
        }
        root.addView(
            callAppButton,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 300).apply {
                setMargins(48, 0, 48, 48)
            }
        )
        setContentView(root)

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }

        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val result = tts?.setLanguage(Locale("nl", "NL"))
                ttsReady = result != TextToSpeech.LANG_MISSING_DATA &&
                        result != TextToSpeech.LANG_NOT_SUPPORTED
            }
        }
    }

    override fun onStart() {
        super.onStart()
        robot.addOnRobotReadyListener(this)
        robot.addAsrListener(this)
        robot.addOnConversationStatusChangedListener(this)
        robot.addOnSdkExceptionListener(this)
    }

    override fun onStop() {
        robot.removeOnRobotReadyListener(this)
        robot.removeAsrListener(this)
        robot.removeOnConversationStatusChangedListener(this)
        robot.removeOnSdkExceptionListener(this)
        super.onStop()
    }

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }

    override fun onRobotReady(isReady: Boolean) {
        if (isReady && !robot.isSelectedKioskApp()) {
            robot.requestToBeKioskApp()
        }
    }

    private fun openTemiCall() {
        val intent = packageManager.getLaunchIntentForPackage("com.example.temicall")
        if (intent == null) {
            show("De belapp is niet geïnstalleerd")
            return
        }
        startActivity(intent)
    }

    private fun show(text: String) {
        runOnUiThread { statusView.text = text }
    }

    private fun speakDutch(text: String) {
        if (ttsReady) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "temi-answer")
        } else {
            show("Geen Nederlandse stem beschikbaar")
        }
    }

    // flush = true for the first sentence (stops older speech), false to add to the queue
    private fun speakDutchPart(text: String, flush: Boolean) {
        if (ttsReady) {
            val mode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            tts?.speak(text, mode, null, "temi-answer")
        } else {
            show("Geen Nederlandse stem beschikbaar")
        }
    }

    // Status of temi's conversation layer: 0 idle, 1 listening, 2 thinking, 3 speaking.
    // "Listening" starts after "Hey temi": we record the speech ourselves.
    override fun onConversationStatusChanged(status: Int, text: String) {
        if (status == 1) {
            startDutchListening(skipChunks = 4)  // skip the first 0.4 s (listening beep)
        } else if (status == 0 && !busy) {
            show(idleText)
        }
    }

    override fun onSdkError(sdkException: SdkException) {
        android.util.Log.e("TemiClaw", "SDK error: $sdkException")
    }

    // temi's own recognition only understands English, so we ignore its result.
    override fun onAsrResult(asrResult: String, sttLanguage: SttLanguage) {
        android.util.Log.d("TemiClaw", "temi ASR (ignored): $asrResult")
    }

    private fun startDutchListening(skipChunks: Int) {
        if (busy) return
        busy = true
        show("Luisteren...")

        lifecycleScope.launch {
            try {
                val rec = withContext(Dispatchers.IO) { recordUtterance(skipChunks) }
                val samples = rec.samples
                if (samples == null) {
                    show("Ik hoorde niets (ruis ${rec.noise}, piek ${rec.peak})")
                    return@launch
                }

                robot.finishConversation()
                show("Verwerken...")

                val bytes = ByteBuffer.allocate(samples.size * 2)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .also { it.asShortBuffer().put(samples) }
                    .array()

                val heard = withContext(Dispatchers.IO) { whisper.transcribe(bytes) }
                if (heard.isBlank()) {
                    show("Ik heb je niet verstaan")
                    return@launch
                }

                show("Jij: $heard\n\nNadenken...")

                // Speak each sentence as soon as it is ready, instead of waiting for the whole answer
                var first = true
                val shown = StringBuilder()
                withContext(Dispatchers.IO) {
                    client.askStreaming(heard) { sentence ->
                        runOnUiThread {
                            shown.append(sentence).append(' ')
                            statusView.text = "Jij: $heard\n\n$shown"
                            speakDutchPart(sentence, flush = first)
                            first = false
                        }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("TemiClaw", "Failed", e)
                show("Fout: ${e.message}")
                speakDutch("Sorry, er ging iets mis.")
            } finally {
                busy = false
            }
        }
    }

    private class Recording(val samples: ShortArray?, val noise: Int, val peak: Int)

    private fun rms(buf: ShortArray, len: Int): Double {
        var sum = 0.0
        for (i in 0 until len) sum += buf[i].toDouble() * buf[i]
        return Math.sqrt(sum / len)
    }

    // Records until you stop talking. Blocking call: runs on a background thread.
    private fun recordUtterance(skipChunks: Int): Recording {
        val chunk = sampleRate / 10   // 100 ms
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val rec = AudioRecord(
            MediaRecorder.AudioSource.MIC, sampleRate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuf, chunk * 8)
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return Recording(null, 0, 0)
        }

        val data = ShortArray(sampleRate * maxSeconds)
        val buf = ShortArray(chunk)
        var n = 0
        var noise = 0.0
        var peak = 0.0
        var chunks = 0
        var speechStarted = false
        var silent = 0

        rec.startRecording()
        try {
            while (n + chunk <= data.size) {
                val read = rec.read(buf, 0, chunk)
                if (read <= 0) break
                chunks++
                if (chunks <= skipChunks) continue

                System.arraycopy(buf, 0, data, n, read)
                n += read

                val level = rms(buf, read)
                if (level > peak) peak = level

                // The next 0.3 s measure the background noise
                if (chunks <= skipChunks + 3) {
                    if (level > noise) noise = level
                    continue
                }

                val threshold = maxOf(minSpeechLevel, noise * 3)
                if (level > threshold) {
                    speechStarted = true
                    silent = 0
                } else if (speechStarted) {
                    silent++
                    if (silent >= endSilenceChunks) break
                } else if (chunks > skipChunks + waitChunks) {
                    break
                }
            }
        } finally {
            rec.stop()
            rec.release()
        }
        return Recording(if (speechStarted) data.copyOf(n) else null, noise.toInt(), peak.toInt())
    }
}