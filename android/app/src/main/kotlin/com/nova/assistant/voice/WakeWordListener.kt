package com.nova.assistant.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat

/**
 * Lightweight on-device "Hey Nova" wake-word listener backed by Android's
 * built-in SpeechRecognizer (zero extra API keys, zero extra Gradle deps).
 *
 * Automatically pauses whenever GeminiLiveEngine owns the microphone and
 * resumes cleanly afterward.
 */
class WakeWordListener(
    context: Context,
    private val onWakeDetected: () -> Unit,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var enabled = false
    @Volatile
    private var pausedForSession = false
    @Volatile
    private var lastTriggerMs = 0L

    private var recognizer: SpeechRecognizer? = null
    private var restartScheduled = false

    private val wakeRegex = Regex(
        """(?:\b(?:hey|hi|hello|ok|okay|yo|a|oh)\s+nov[aeiou]?a?\b|\bhey\s+noha\b|\bnova\b|हे\s*नोवा|हाय\s*नोवा|ओके\s*नोवा|ಹೇ\s*ನೋವಾ|ಓಕೆ\s*ನೋವಾ)""",
        RegexOption.IGNORE_CASE,
    )

    fun isListening(): Boolean = enabled && !pausedForSession

    fun start() {
        mainHandler.post {
            enabled = true
            pausedForSession = false
            startInternal()
        }
    }

    fun pauseForVoiceSession() {
        mainHandler.post {
            pausedForSession = true
            destroyRecognizer()
        }
    }

    fun resumeAfterVoiceSession(delayMs: Long = 800L) {
        mainHandler.post {
            pausedForSession = false
            if (enabled) scheduleRestart(delayMs)
        }
    }

    fun stop() {
        mainHandler.post {
            enabled = false
            pausedForSession = false
            restartScheduled = false
            destroyRecognizer()
        }
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

    private fun startInternal() {
        restartScheduled = false
        if (!enabled || pausedForSession || !hasMicPermission()) return
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) return

        destroyRecognizer()
        val rec = try {
            SpeechRecognizer.createSpeechRecognizer(appContext)
        } catch (_: Exception) {
            return
        }
        recognizer = rec

        rec.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onPartialResults(partialResults: Bundle?) {
                checkMatches(partialResults)
            }

            override fun onResults(results: Bundle?) {
                val triggered = checkMatches(results)
                if (!triggered && enabled && !pausedForSession) {
                    scheduleRestart(250L)
                }
            }

            override fun onError(error: Int) {
                if (!enabled || pausedForSession) return
                val delay = when (error) {
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 1400L
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        enabled = false
                        return
                    }
                    SpeechRecognizer.ERROR_AUDIO -> 1500L
                    else -> 450L
                }
                scheduleRestart(delay)
            }
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 4)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1000L)
        }

        try {
            rec.startListening(intent)
        } catch (_: Exception) {
            scheduleRestart(1500L)
        }
    }

    private fun checkMatches(bundle: Bundle?): Boolean {
        val list = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return false
        val hit = list.any { text -> wakeRegex.containsMatchIn(text) }
        if (!hit) return false
        val now = System.currentTimeMillis()
        if (now - lastTriggerMs < 2500L) return true
        lastTriggerMs = now
        pausedForSession = true
        destroyRecognizer()
        playWakeChime()
        onWakeDetected()
        return true
    }

    private fun playWakeChime() {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 45)
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 140)
            mainHandler.postDelayed({
                try {
                    tg.release()
                } catch (_: Exception) {
                }
            }, 220L)
        } catch (_: Exception) {
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        if (restartScheduled || !enabled || pausedForSession) return
        restartScheduled = true
        mainHandler.postDelayed({
            restartScheduled = false
            startInternal()
        }, delayMs)
    }

    private fun destroyRecognizer() {
        try {
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
    }
}
