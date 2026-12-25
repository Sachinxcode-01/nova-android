package com.nova.assistant.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Base64
import com.nova.assistant.core.NovaStateHolder
import com.nova.assistant.core.NovaSystemPrompt
import com.nova.assistant.core.OrbState
import com.nova.assistant.core.ToolCallLog
import com.nova.assistant.data.NovaAppSettings
import com.nova.assistant.tools.NovaToolExecutor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.sqrt

/**
 * Direct standalone Gemini Live API WebSocket voice engine for Android.
 *
 * Works end-to-end with zero PC server required:
 * - 16 kHz PCM16 mono AudioRecord with AcousticEchoCanceler + NoiseSuppressor
 * - 24 kHz PCM16 mono AudioTrack streaming playback with instant barge-in flush
 * - Real-time RMS audio level feed driving the volumetric particle orb
 * - Full Gemini Live function calling wired directly into NovaToolExecutor
 */
class GeminiLiveEngine(context: Context) {
    private val appContext = context.applicationContext
    private val toolExecutor = NovaToolExecutor(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val client = OkHttpClient.Builder()
        // Disable aggressive OkHttp ping/pong kills on mobile networks during Live audio bursts.
        .pingInterval(0, TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    @Volatile
    private var webSocket: WebSocket? = null
    @Volatile
    private var running = false
    @Volatile
    private var userStopped = false
    @Volatile
    private var setupComplete = false
    @Volatile
    private var speaking = false
    @Volatile
    private var lastAudioPlayedAtMs = 0L
    private var lastSettings: NovaAppSettings? = null
    private var lastLiveModel: String = "gemini-3.8-live"
    private var reconnectAttempts = 0

    private var audioRecord: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var audioTrack: AudioTrack? = null

    private val userCaptionBuf = StringBuilder()
    private val assistantCaptionBuf = StringBuilder()

    fun isRunning(): Boolean = running

    fun start(
        settings: NovaAppSettings,
        liveModel: String = "gemini-3.8-live",
    ) {
        stop(resetUserFlag = false)
        userStopped = false
        lastSettings = settings
        lastLiveModel = liveModel
        reconnectAttempts = 0
        connectInternal(settings, liveModel)
    }

    private fun connectInternal(
        settings: NovaAppSettings,
        liveModel: String,
    ) {
        val apiKey = settings.googleApiKey.trim()
        if (apiKey.isEmpty()) {
            NovaStateHolder.setConnection(false, "Add your Google API key in Settings")
            return
        }

        NovaStateHolder.clearCaptions()
        NovaStateHolder.setOrbState(OrbState.THINKING)
        NovaStateHolder.setConnection(false, "Connecting...")
        running = true
        setupComplete = false

        val url =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1alpha.GenerativeService.BidiGenerateContent?key=$apiKey"
        val request = Request.Builder().url(url).build()

        webSocket = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    reconnectAttempts = 0
                    // Strictly lock voice to Leda matching desktop Nova.
                    val setupPayload = buildSetupPayload(settings, liveModel)
                    webSocket.send(setupPayload.toString())
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handleServerMessage(text)
                }

                // Gemini Live API sends JSON server frames as BINARY WebSocket frames.
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    handleServerMessage(bytes.utf8())
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (!running || userStopped) return
                    val saved = lastSettings
                    if (saved != null && reconnectAttempts < 2) {
                        reconnectAttempts++
                        stopMic()
                        stopAudioTrack()
                        NovaStateHolder.setConnection(false, "Reconnecting...")
                        thread(name = "nova-reconnect", isDaemon = true) {
                            Thread.sleep(1500)
                            if (!userStopped) {
                                connectInternal(saved, lastLiveModel)
                            }
                        }
                    } else {
                        stop()
                        NovaStateHolder.setConnection(false, "Tap orb to resume")
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (!running) return
                    stop()
                    NovaStateHolder.setConnection(false, "Tap orb to talk")
                }
            },
        )
    }

    fun stop(resetUserFlag: Boolean = true) {
        if (resetUserFlag) userStopped = true
        running = false
        setupComplete = false
        speaking = false
        stopMic()
        stopAudioTrack()
        try {
            webSocket?.close(1000, "User stopped")
        } catch (_: Exception) {
        }
        webSocket = null
        NovaStateHolder.setMicEnabled(false)
        NovaStateHolder.setConnection(false, "Tap orb to talk")
        NovaStateHolder.setOrbState(OrbState.IDLE)
    }

    fun sendText(text: String) {
        val clean = text.trim()
        if (clean.isEmpty() || !setupComplete) return
        val msg = JSONObject().put(
            "realtimeInput",
            JSONObject().put("text", clean),
        )
        webSocket?.send(msg.toString())
    }

    private fun buildSetupPayload(
        settings: NovaAppSettings,
        model: String,
    ): JSONObject {
        val fullPrompt = NovaSystemPrompt.buildForSession(settings)
        val modelPath = if (model.startsWith("models/")) model else "models/$model"

        return JSONObject().put(
            "setup",
            JSONObject()
                .put("model", modelPath)
                .put(
                    "generationConfig",
                    JSONObject()
                        .put("responseModalities", JSONArray().put("AUDIO"))
                        .put(
                            "speechConfig",
                            JSONObject().put(
                                "voiceConfig",
                                JSONObject().put(
                                    "prebuiltVoiceConfig",
                                    JSONObject().put("voiceName", NovaSystemPrompt.LOCKED_VOICE),
                                ),
                            ),
                        ),
                )
                .put("inputAudioTranscription", JSONObject())
                .put("outputAudioTranscription", JSONObject())
                .put(
                    "systemInstruction",
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", fullPrompt)),
                    ),
                )
                .put(
                    "tools",
                    JSONArray().put(
                        JSONObject().put("functionDeclarations", buildToolDeclarations()),
                    ),
                ),
        )
    }

    private fun handleServerMessage(raw: String) {
        val json = try {
            JSONObject(raw)
        } catch (_: Exception) {
            return
        }

        if (json.has("setupComplete")) {
            setupComplete = true
            NovaStateHolder.setConnection(true, "Listening...")
            NovaStateHolder.setMicEnabled(true)
            NovaStateHolder.setOrbState(OrbState.LISTENING)
            startMicCapture()
            return
        }

        json.optJSONObject("toolCall")?.let { toolCall ->
            handleToolCalls(toolCall)
            return
        }

        val sc = json.optJSONObject("serverContent") ?: return

        if (sc.optBoolean("interrupted", false)) {
            speaking = false
            flushAudioTrack()
            NovaStateHolder.setOrbState(OrbState.LISTENING)
        }

        sc.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }?.let { chunk ->
            userCaptionBuf.append(chunk)
            NovaStateHolder.setUserTranscript(userCaptionBuf.toString().trim())
        }

        sc.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }?.let { chunk ->
            assistantCaptionBuf.append(chunk)
            NovaStateHolder.setTranscript(NovaSystemPrompt.sanitizeSpokenText(assistantCaptionBuf.toString()))
        }

        val parts = sc.optJSONObject("modelTurn")?.optJSONArray("parts")
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val inline = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
                val mime = inline.optString("mimeType")
                val b64 = inline.optString("data")
                if (mime.contains("audio/pcm") && b64.isNotEmpty()) {
                    val pcm = Base64.decode(b64, Base64.DEFAULT)
                    speaking = true
                    lastAudioPlayedAtMs = System.currentTimeMillis()
                    NovaStateHolder.setOrbState(OrbState.LISTENING)
                    NovaStateHolder.setAudioLevel(computeRms(pcm) * 3.4f)
                    playPcm24k(pcm)
                }
            }
        }

        if (sc.optBoolean("turnComplete", false)) {
            speaking = false
            userCaptionBuf.clear()
            assistantCaptionBuf.clear()
            NovaStateHolder.setAudioLevel(0.06f)
            if (running) {
                NovaStateHolder.setOrbState(OrbState.LISTENING)
            }
        }
    }

    private fun handleToolCalls(toolCall: JSONObject) {
        val calls = toolCall.optJSONArray("functionCalls") ?: return
        scope.launch {
            NovaStateHolder.setOrbState(OrbState.EXECUTING)
            val responses = JSONArray()
            for (i in 0 until calls.length()) {
                val call = calls.optJSONObject(i) ?: continue
                val id = call.optString("id")
                val name = call.optString("name")
                val args = call.optJSONObject("args") ?: JSONObject()

                val res = toolExecutor.execute(id, name, args)
                NovaStateHolder.pushToolLog(
                    ToolCallLog(
                        id = id,
                        name = name,
                        argsSummary = args.toString(),
                        resultSummary = res.optJSONObject("result")?.toString() ?: res.toString(),
                        ok = res.optBoolean("ok", false),
                    ),
                )

                // Strip base64 screenshot payload before sending back as text if huge; send image frame too.
                val resultObj = res.optJSONObject("result") ?: JSONObject()
                val imgB64 = resultObj.optString("image_base64")
                if (imgB64.isNotEmpty()) {
                    sendImageFrame(imgB64)
                    resultObj.remove("image_base64")
                    resultObj.put("screenshot_sent", true)
                }

                responses.put(
                    JSONObject()
                        .put("id", id)
                        .put("name", name)
                        .put("response", JSONObject().put("output", resultObj)),
                )
            }

            webSocket?.send(
                JSONObject()
                    .put("toolResponse", JSONObject().put("functionResponses", responses))
                    .toString(),
            )
            if (running) NovaStateHolder.setOrbState(OrbState.LISTENING)
        }
    }

    private fun sendImageFrame(b64Jpeg: String) {
        val payload = JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "video",
                JSONObject()
                    .put("data", b64Jpeg)
                    .put("mimeType", "image/jpeg"),
            ),
        )
        webSocket?.send(payload.toString())
    }

    @SuppressLint("MissingPermission")
    private fun startMicCapture() {
        stopMic()
        val sr = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sr,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) {
            NovaStateHolder.setConnection(false, "Mic unavailable")
            return
        }
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                sr,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf * 2, 6400),
            )
        } catch (e: Exception) {
            NovaStateHolder.setConnection(false, "Mic permission needed")
            return
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            NovaStateHolder.setConnection(false, "Mic init failed")
            return
        }

        if (AcousticEchoCanceler.isAvailable()) {
            aec = AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true }
        }
        if (NoiseSuppressor.isAvailable()) {
            ns = NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true }
        }

        rec.startRecording()
        audioRecord = rec

        thread(name = "nova-gemini-mic", isDaemon = true) {
            val buf = ByteArray(3200) // 100ms chunks
            while (running && setupComplete) {
                val read = rec.read(buf, 0, buf.size)
                if (read > 0) {
                    val chunk = buf.copyOf(read)
                    val rms = computeRms(chunk)
                    // Echo guard: while Nova speaks (+ 380ms tail), only forward strong real barge-in speech.
                    val inEchoWindow = speaking || (System.currentTimeMillis() - lastAudioPlayedAtMs) < 380L
                    if (inEchoWindow && rms < 0.065f) {
                        continue
                    }
                    if (!speaking) {
                        NovaStateHolder.setAudioLevel(rms * 4.2f)
                    }
                    val payload = JSONObject().put(
                        "realtimeInput",
                        JSONObject().put(
                            "audio",
                            JSONObject()
                                .put("data", Base64.encodeToString(chunk, Base64.NO_WRAP))
                                .put("mimeType", "audio/pcm;rate=16000"),
                        ),
                    )
                    webSocket?.send(payload.toString())
                }
            }
        }
    }

    private fun stopMic() {
        try {
            aec?.release()
            ns?.release()
        } catch (_: Exception) {
        }
        aec = null
        ns = null
        try {
            audioRecord?.stop()
            audioRecord?.release()
        } catch (_: Exception) {
        }
        audioRecord = null
    }

    private fun ensureAudioTrack(): AudioTrack {
        audioTrack?.takeIf { it.state == AudioTrack.STATE_INITIALIZED }?.let {
            if (it.playState != AudioTrack.PLAYSTATE_PLAYING) it.play()
            return it
        }
        val sr = 24000
        val minBuf = AudioTrack.getMinBufferSize(
            sr,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sr)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(maxOf(minBuf * 3, 24000))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track.play()
        audioTrack = track
        return track
    }

    private fun playPcm24k(pcm: ByteArray) {
        try {
            ensureAudioTrack().write(pcm, 0, pcm.size)
        } catch (_: Exception) {
        }
    }

    private fun flushAudioTrack() {
        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.play()
        } catch (_: Exception) {
        }
    }

    private fun stopAudioTrack() {
        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.stop()
            audioTrack?.release()
        } catch (_: Exception) {
        }
        audioTrack = null
    }

    private fun computeRms(pcm: ByteArray): Float {
        if (pcm.size < 2) return 0f
        var sum = 0.0
        val samples = pcm.size / 2
        var i = 0
        while (i + 1 < pcm.size) {
            val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort().toDouble()
            sum += s * s
            i += 2
        }
        return (sqrt(sum / samples) / 32768.0).toFloat().coerceIn(0f, 1f)
    }

    private fun buildToolDeclarations(): JSONArray = JSONArray().apply {
        put(decl("open_app", "Open an installed Android app (supports fuzzy aliases like insta, gpay, wa).", obj("name" to str("App name")), listOf("name")))
        put(decl("deep_link", "Open a URL, tel:, mailto:, or app deep link.", obj("uri" to str("URI to open")), listOf("uri")))
        put(decl("make_call", "Call a contact by name or phone number.", obj("target" to str("Contact name or number"), "direct" to boolParam("true to dial directly if permitted")), listOf("target")))
        put(decl("send_whatsapp_message", "Send a WhatsApp message to a contact name or phone number.", obj("target" to str("Contact name or phone number"), "message" to str("Message text")), listOf("message")))
        put(decl("send_whatsapp_media", "Attach the latest photo or video and open WhatsApp to send.", obj("kind" to str("image or video"), "caption" to str("Optional caption"))))
        put(decl("youtube_search", "Search and open videos or songs on YouTube.", obj("query" to str("Video or song query")), listOf("query")))
        put(decl("instagram_open", "Open Instagram home, reels, dm, explore, or a username profile.", obj("target" to str("home, reels, dm, explore, or username"))))
        put(decl("media_control", "Control audio/video players (Spotify, YouTube Music, VLC, etc.).", obj("action" to str("play, pause, playpause, next, prev, stop, mute, volup, voldown")), listOf("action")))
        put(decl("play_media_url", "Play an audio or video stream/URL in a media player.", obj("url" to str("Media URL"), "kind" to str("audio or video")), listOf("url")))
        put(decl("send_sms", "Compose an SMS to a contact or number.", obj("target" to str("Contact name or number"), "body" to str("SMS body")), listOf("target", "body")))
        put(decl("send_email", "Compose an email.", obj("to" to str("Recipient email"), "subject" to str("Subject"), "body" to str("Body")), listOf("to")))
        put(decl("open_maps", "Open Google Maps directions to a place.", obj("destination" to str("Place or address")), listOf("destination")))
        put(decl("set_brightness", "Set screen brightness percentage (1-100).", obj("percent" to intParam("1-100")), listOf("percent")))
        put(decl("get_clipboard", "Read current Android clipboard text."))
        put(decl("set_clipboard", "Copy text to Android clipboard.", obj("text" to str("Text to copy")), listOf("text")))
        put(decl("share_text", "Open Android share sheet for text.", obj("text" to str("Text to share")), listOf("text")))
        put(decl("get_battery", "Get phone battery percentage and charging status."))
        put(decl("set_volume", "Set media volume (0-100).", obj("percent" to intParam("Volume 0-100")), listOf("percent")))
        put(decl("toggle_flashlight", "Turn flashlight ON or OFF.", obj("on" to boolParam("true for ON, false for OFF"))))
        put(decl("open_camera", "Open the rear or front camera app.", obj("front" to boolParam("true for selfie camera"))))
        put(decl("set_alarm", "Set an alarm.", obj("hour" to intParam("0-23"), "minute" to intParam("0-59"), "message" to str("Label")), listOf("hour", "minute")))
        put(decl("set_timer", "Start a countdown timer.", obj("seconds" to intParam("Duration in seconds"), "message" to str("Label")), listOf("seconds")))
        put(decl("get_notifications", "Read active phone notifications.", obj("limit" to intParam("Max items"))))
        put(decl("reply_notification", "Reply to a notification key using RemoteInput.", obj("key" to str("Notification key"), "reply_text" to str("Message text")), listOf("key", "reply_text")))
        put(decl("get_ui_tree", "Inspect the current screen's interactive UI nodes."))
        put(decl("capture_screen", "Capture a 720p screenshot of the current screen for visual understanding."))
        put(decl("analyze_screen", "Capture and analyze the current screen using Vision AI.", obj("prompt" to str("Question about the screen"))))
        put(decl("tap_element", "Tap an interactive UI node by its integer ID from get_ui_tree.", obj("id" to intParam("Node ID")), listOf("id")))
        put(decl("type_text", "Input text into an editable node by ID.", obj("id" to intParam("Node ID"), "text" to str("Text to type"), "submit" to boolParam("Press Enter after typing")), listOf("id", "text")))
        put(decl("swipe_screen", "Swipe the screen up, down, left, or right.", obj("direction" to str("up, down, left, or right")), listOf("direction")))
        put(decl("global_action", "Run BACK, HOME, RECENTS, NOTIFICATIONS, LOCK_SCREEN, or SCREENSHOT.", obj("action" to str("Action name")), listOf("action")))
        put(decl("confirm_action", "Confirm a pending SafetyGuardrail action after explicit user approval."))
        put(decl("deny_action", "Deny a pending SafetyGuardrail action."))
    }

    private fun decl(
        name: String,
        desc: String,
        properties: JSONObject? = null,
        required: List<String>? = null,
    ): JSONObject = JSONObject()
        .put("name", name)
        .put("description", desc)
        .apply {
            if (properties != null) {
                val params = JSONObject()
                    .put("type", "OBJECT")
                    .put("properties", properties)
                if (!required.isNullOrEmpty()) {
                    params.put("required", JSONArray(required))
                }
                put("parameters", params)
            }
        }

    private fun obj(vararg pairs: Pair<String, JSONObject>): JSONObject =
        JSONObject().apply { pairs.forEach { (k, v) -> put(k, v) } }

    private fun str(desc: String) = JSONObject().put("type", "STRING").put("description", desc)
    private fun intParam(desc: String) = JSONObject().put("type", "INTEGER").put("description", desc)
    private fun boolParam(desc: String) = JSONObject().put("type", "BOOLEAN").put("description", desc)
}
