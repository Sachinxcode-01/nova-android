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
 * Stable on-device "Hey Nova" wake-word listener backed by a SINGLE reused
 * Android SpeechRecognizer instance (zero extra API keys or dependencies).
 *
 * Anti-flapping safeguards:
 * - Reuses one SpeechRecognizer instance instead of destroy/recreate churn.
 * - Pauses automatically when the app moves to background (ON_PAUSE) or while
 *   GeminiLiveEngine owns the microphone.
 * - Uses progressive backoff on quiet-room timeouts/errors so Android never
 *   rapidly cycles the mic indicator or plays start/stop chimes continuously.
 * - Tightened phrase matcher requires an explicit wake greeting ("Hey Nova",
 *   "Hi Nova", "Ok Nova", "Hello Nova", Hindi/Kannada equivalents).
 * - Cooldown prevents instant re-trigger loops after a voice session ends.
 */
class WakeWordListener(
    context: Context,
    private val canStartNow: () -> Boolean = { true },
    private val onWakeDetected: () -> Unit,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var enabled = false
    @Volatile
    private var appInForeground = true
    @Volatile
    private var pausedForSession = false
    @Volatile
    private var listeningNow = false
    @Volatile
    private var lastTriggerMs = 0L
    @Volatile
    private var lastResumeAllowedAtMs = 0L

    private var recognizer: SpeechRecognizer? = null
    private var restartRunnable: Runnable? = null
    private var emptyCycles = 0

    // Deliberate wake phrases only — prevents accidental ambient triggering.
    private val wakeRegex = Regex(
        """(?:\b(?:hey|hi|hello|ok|okay)\s+nov[ae]?\b|\bhey\s+noha\b|हे\s*नोवा|हाय\s*नोवा|ओके\s*नोवा|ಹೇ\s*ನೋವಾ|ಓಕೆ\s*ನೋವಾ)""",
        RegexOption.IGNORE_CASE,
    )

    private val listenIntent: Intent by lazy {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 4)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 10_000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 6_000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 4_000L)
        }
    }

    fun isListening(): Boolean = enabled && appInForeground && !pausedForSession && listeningNow

    fun start() {
        mainHandler.post {
            enabled = true
            if (pausedForSession || !appInForeground || !canStartNow()) return@post
            if (listeningNow || restartRunnable != null) return@post
            startInternal()
        }
    }

    fun setForeground(inForeground: Boolean) {
        mainHandler.post {
            appInForeground = inForeground
            if (!inForeground) {
                cancelPendingRestart()
                listeningNow = false
                destroyRecognizer()
            } else if (enabled && !pausedForSession && canStartNow()) {
                scheduleRestart(1_200L)
            }
        }
    }

    fun pauseForVoiceSession() {
        mainHandler.post {
            pausedForSession = true
            cancelPendingRestart()
            listeningNow = false
            destroyRecognizer()
        }
    }

    fun resumeAfterVoiceSession(delayMs: Long = 3_000L) {
        mainHandler.post {
            pausedForSession = false
            emptyCycles = 0
            lastResumeAllowedAtMs = System.currentTimeMillis() + delayMs
            if (enabled && appInForeground && canStartNow()) {
                scheduleRestart(delayMs)
            }
        }
    }

    fun stop() {
        mainHandler.post {
            enabled = false
            pausedForSession = false
            listeningNow = false
            emptyCycles = 0
            cancelPendingRestart()
            destroyRecognizer()
        }
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

    private fun ensureRecognizer(): SpeechRecognizer? {
        recognizer?.let { return it }
        val rec = try {
            SpeechRecognizer.createSpeechRecognizer(appContext)
        } catch (_: Exception) {
            return null
        }
        rec.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                listeningNow = true
            }

            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                listeningNow = false
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onPartialResults(partialResults: Bundle?) {
                checkMatches(partialResults)
            }

            override fun onResults(results: Bundle?) {
                listeningNow = false
                emptyCycles = 0
                val triggered = checkMatches(results)
                if (!triggered && enabled && appInForeground && !pausedForSession && canStartNow()) {
                    scheduleRestart(1_500L)
                }
            }

            override fun onError(error: Int) {
                listeningNow = false
                if (!enabled || !appInForeground || pausedForSession || !canStartNow()) return

                // Hard errors: stop cleanly instead of looping forever.
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    enabled = false
                    destroyRecognizer()
                    return
                }

                // Recreate recognizer only on broken-service errors, never on quiet-room no-match.
                val needsRecreate = error == SpeechRecognizer.ERROR_CLIENT ||
                    error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                    error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED
                if (needsRecreate) {
                    destroyRecognizer()
                }

                emptyCycles = (emptyCycles + 1).coerceAtMost(5)
                val baseDelay = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                    -> 2_500L
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                    SpeechRecognizer.ERROR_AUDIO,
                    -> 3_500L
                    SpeechRecognizer.ERROR_CLIENT,
                    SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
                    -> 4_000L
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                    -> 5_000L
                    else -> 3_000L
                }
                val backoff = (baseDelay + (emptyCycles - 1) * 1_000L).coerceAtMost(8_000L)
                scheduleRestart(backoff)
            }
        })
        recognizer = rec
        return rec
    }

    private fun startInternal() {
        if (!enabled || !appInForeground || pausedForSession || !canStartNow() || !hasMicPermission()) return
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) return
        val now = System.currentTimeMillis()
        if (now < lastResumeAllowedAtMs) {
            scheduleRestart(lastResumeAllowedAtMs - now)
            return
        }
        val rec = ensureRecognizer() ?: return
        try {
            listeningNow = true
            rec.startListening(listenIntent)
        } catch (_: Exception) {
            listeningNow = false
            destroyRecognizer()
            scheduleRestart(4_000L)
        }
    }

    private fun checkMatches(bundle: Bundle?): Boolean {
        val list = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return false
        val hit = list.any { text -> wakeRegex.containsMatchIn(text) }
        if (!hit) return false
        val now = System.currentTimeMillis()
        if (now - lastTriggerMs < 4_500L) return true
        lastTriggerMs = now
        pausedForSession = true
        listeningNow = false
        cancelPendingRestart()
        destroyRecognizer()
        playWakeChime()
        onWakeDetected()
        return true
    }

    private fun playWakeChime() {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 40)
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 120)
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
        cancelPendingRestart()
        if (!enabled || !appInForeground || pausedForSession || !canStartNow()) return
        val r = Runnable {
            restartRunnable = null
            startInternal()
        }
        restartRunnable = r
        mainHandler.postDelayed(r, delayMs.coerceAtLeast(1_000L))
    }

    private fun cancelPendingRestart() {
        restartRunnable?.let { mainHandler.removeCallbacks(it) }
        restartRunnable = null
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
