package com.nova.assistant.tools

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.BatteryManager
import android.provider.AlarmClock
import com.nova.assistant.actions.AndroidActionsController
import com.nova.assistant.ai.NovaAiClient
import com.nova.assistant.camera.CameraControlHelper
import com.nova.assistant.data.NovaConfigStore
import com.nova.assistant.launcher.AppLauncher
import com.nova.assistant.safety.SafetyGuardrail
import com.nova.assistant.service.NovaAccessibilityService
import com.nova.assistant.service.NovaNotificationService
import org.json.JSONArray
import org.json.JSONObject

/**
 * Executes JSON tool-call payloads received over the LiveKit Data Channel,
 * enforcing SafetyGuardrail checks before clicks or text input, and returns
 * a structured JSON tool-result payload.
 */
class NovaToolExecutor(private val context: Context) {
    private val appLauncher = AppLauncher(context.applicationContext)
    private val actions = AndroidActionsController(context.applicationContext)
    private val aiClient = NovaAiClient()
    private val configStore = NovaConfigStore(context.applicationContext)

    suspend fun execute(callId: String, name: String, args: JSONObject): JSONObject {
        val result = try {
            when (name) {
                "open_app" -> {
                    val (ok, msg) = appLauncher.launchApp(args.optString("name"))
                    JSONObject().put("ok", ok).put("message", msg)
                }
                "deep_link" -> {
                    val (ok, msg) = appLauncher.deepLink(args.optString("uri"))
                    JSONObject().put("ok", ok).put("message", msg)
                }
                "set_volume" -> setVolume(args.optInt("percent", 50))
                "get_battery" -> getBattery()
                "set_alarm" -> setAlarm(
                    hour = args.optInt("hour", 7),
                    minute = args.optInt("minute", 0),
                    label = args.optString("message", "Nova Alarm"),
                )
                "set_timer" -> setTimer(
                    seconds = args.optInt("seconds", 60),
                    label = args.optString("message", "Nova Timer"),
                )
                "open_url" -> {
                    val (ok, msg) = appLauncher.deepLink(args.optString("url"))
                    JSONObject().put("ok", ok).put("message", msg)
                }
                "make_call" -> makeCallGuarded(
                    target = args.optString("target").ifBlank { args.optString("number") },
                    direct = args.optBoolean("direct", false),
                )
                "send_whatsapp_message" -> whatsappMessageGuarded(
                    target = args.optString("target").ifBlank { args.optString("phone") },
                    message = args.optString("message"),
                )
                "send_whatsapp_media" -> whatsappMediaGuarded(
                    caption = args.optString("caption"),
                    kind = args.optString("kind", "image"),
                )
                "youtube_search" -> {
                    val (ok, msg) = actions.youtubeSearch(args.optString("query"))
                    JSONObject().put("ok", ok).put("message", msg)
                }
                "instagram_open" -> {
                    val (ok, msg) = actions.instagramOpen(args.optString("target", "home"))
                    JSONObject().put("ok", ok).put("message", msg)
                }
                "media_control" -> {
                    val (ok, msg) = actions.mediaControl(args.optString("action", "playpause"))
                    JSONObject().put("ok", ok).put("message", msg)
                }
                "play_media_url" -> {
                    val (ok, msg) = actions.playMediaUrl(args.optString("url"), args.optString("kind", "video"))
                    JSONObject().put("ok", ok).put("message", msg)
                }
                "send_sms" -> smsGuarded(
                    target = args.optString("target").ifBlank { args.optString("number") },
                    body = args.optString("body"),
                )
                "send_email" -> {
                    val (ok, msg) = actions.sendEmail(args.optString("to"), args.optString("subject"), args.optString("body"))
                    JSONObject().put("ok", ok).put("message", msg)
                }
                "open_maps" -> {
                    val (ok, msg) = actions.openMaps(args.optString("destination"))
                    JSONObject().put("ok", ok).put("message", msg)
                }
                "set_brightness" -> {
                    val (ok, msg) = actions.setBrightness(args.optInt("percent", 50))
                    JSONObject().put("ok", ok).put("message", msg)
                }
                "get_clipboard" -> JSONObject().put("ok", true).put("text", actions.getClipboard())
                "set_clipboard" -> JSONObject().put("ok", actions.setClipboard(args.optString("text")))
                "share_text" -> {
                    val (ok, msg) = actions.shareText(args.optString("text"))
                    JSONObject().put("ok", ok).put("message", msg)
                }
                "get_notifications" -> getNotifications(args.optInt("limit", 12))
                "reply_notification" -> replyNotification(
                    key = args.optString("key"),
                    replyText = args.optString("reply_text").ifBlank { args.optString("text") },
                )
                "capture_screenshot", "capture_screen" -> captureScreenshot()
                "analyze_screen" -> analyzeScreen(args.optString("prompt"))
                "toggle_flashlight" -> toggleFlashlight(
                    on = if (args.has("on")) args.optBoolean("on") else null,
                )
                "open_camera" -> {
                    val (ok, msg) = CameraControlHelper.openCamera(context, args.optBoolean("front", false))
                    JSONObject().put("ok", ok).put("message", msg)
                }
                "get_ui_tree" -> getUiTree()
                "read_screen" -> readScreen()
                "tap_node", "tap_element" -> tapNodeGuarded(args.optInt("id", -1))
                "tap_coordinates" -> tapCoordinatesGuarded(
                    x = args.optDouble("x", 0.0).toFloat(),
                    y = args.optDouble("y", 0.0).toFloat(),
                )
                "swipe", "swipe_screen" -> swipe(args.optString("direction"))
                "input_text", "type_text" -> inputTextGuarded(
                    id = args.optInt("id", -1),
                    text = args.optString("text"),
                    submit = args.optBoolean("submit", false),
                )
                "click_screen_text" -> clickScreenTextGuarded(args.optString("text"))
                "global_action" -> globalAction(args.optString("action"))
                "confirm_action" -> {
                    SafetyGuardrail.confirm()
                    JSONObject().put("ok", true).put("decision", "confirmed")
                }
                "deny_action" -> {
                    SafetyGuardrail.deny()
                    JSONObject().put("ok", true).put("decision", "denied")
                }
                else -> JSONObject()
                    .put("ok", false)
                    .put("error", "Unknown Android tool: $name")
            }
        } catch (e: Exception) {
            JSONObject()
                .put("ok", false)
                .put("error", e.message ?: "Tool execution failed")
        }

        return JSONObject()
            .put("type", "tool_result")
            .put("id", callId)
            .put("name", name)
            .put("ok", result.optBoolean("ok", false))
            .put("result", result)
    }

    private suspend fun makeCallGuarded(target: String, direct: Boolean): JSONObject {
        val allowed = SafetyGuardrail.requireApprovalIfSensitive(
            action = if (direct) "Place direct call" else "Open dialer",
            packageName = "com.android.dialer",
            targetText = "call $target",
        )
        if (!allowed) return JSONObject().put("ok", false).put("blocked", true).put("error", "User denied call")
        val (ok, msg) = actions.makeCall(target, direct)
        return JSONObject().put("ok", ok).put("message", msg)
    }

    private suspend fun whatsappMessageGuarded(target: String, message: String): JSONObject {
        val allowed = SafetyGuardrail.requireApprovalIfSensitive(
            action = "WhatsApp message",
            packageName = "com.whatsapp",
            targetText = "send to $target: $message",
        )
        if (!allowed) return JSONObject().put("ok", false).put("blocked", true).put("error", "User denied WhatsApp send")
        val (ok, msg) = actions.sendWhatsAppMessage(target, message)
        return JSONObject().put("ok", ok).put("message", msg)
    }

    private suspend fun whatsappMediaGuarded(caption: String, kind: String): JSONObject {
        val allowed = SafetyGuardrail.requireApprovalIfSensitive(
            action = "Share WhatsApp $kind",
            packageName = "com.whatsapp",
            targetText = "send $kind $caption",
        )
        if (!allowed) return JSONObject().put("ok", false).put("blocked", true).put("error", "User denied media share")
        val (ok, msg) = actions.sendWhatsAppLatestMedia(caption, kind)
        return JSONObject().put("ok", ok).put("message", msg)
    }

    private suspend fun smsGuarded(target: String, body: String): JSONObject {
        val allowed = SafetyGuardrail.requireApprovalIfSensitive(
            action = "Compose SMS",
            packageName = "com.android.mms",
            targetText = "sms $target: $body",
        )
        if (!allowed) return JSONObject().put("ok", false).put("blocked", true).put("error", "User denied SMS")
        val (ok, msg) = actions.sendSms(target, body)
        return JSONObject().put("ok", ok).put("message", msg)
    }

    private fun setVolume(percent: Int): JSONObject {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val clamped = percent.coerceIn(0, 100)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, (clamped / 100.0 * max).toInt(), 0)
        val current = am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
        return JSONObject().put("ok", true).put("volume_percent", current)
    }

    private fun getBattery(): JSONObject {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return JSONObject()
            .put("ok", true)
            .put("percent", pct)
            .put("charging", bm.isCharging)
    }

    private fun setAlarm(hour: Int, minute: Int, label: String): JSONObject {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour.coerceIn(0, 23))
            putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return JSONObject().put("ok", true).put("hour", hour).put("minute", minute)
    }

    private fun setTimer(seconds: Int, label: String): JSONObject {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds.coerceAtLeast(1))
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return JSONObject().put("ok", true).put("seconds", seconds)
    }

    private fun getNotifications(limit: Int): JSONObject {
        val items = JSONArray()
        for (n in NovaNotificationService.getActiveNotificationsList(limit)) {
            items.put(
                JSONObject()
                    .put("key", n.key)
                    .put("packageName", n.packageName)
                    .put("title", n.title)
                    .put("text", n.text)
                    .put("canReply", n.canReply),
            )
        }
        return JSONObject()
            .put("ok", true)
            .put("listener_connected", NovaNotificationService.instance != null)
            .put("notifications", items)
    }

    private fun replyNotification(key: String, replyText: String): JSONObject {
        val ok = NovaNotificationService.replyToNotification(key, replyText)
        return JSONObject()
            .put("ok", ok)
            .put("key", key)
            .apply { if (!ok) put("error", "Could not send RemoteInput reply (check Notification Listener & reply action)") }
    }

    private suspend fun analyzeScreen(prompt: String): JSONObject {
        val svc = NovaAccessibilityService.instance
            ?: return JSONObject().put("ok", false).put("error", "Accessibility Service not enabled")
        val shot = svc.captureScreenshotBase64().getOrElse { err ->
            return JSONObject().put("ok", false).put("error", err.message ?: "Screenshot failed")
        }
        val ask = prompt.ifBlank { "Describe what is visible on screen concisely, noting any errors or buttons." }
        return aiClient.send(ask, configStore.settings.value, imageBase64 = shot).fold(
            onSuccess = { reply ->
                JSONObject()
                    .put("ok", true)
                    .put("provider", reply.providerUsed)
                    .put("analysis", reply.text)
            },
            onFailure = { err ->
                JSONObject().put("ok", false).put("error", err.message ?: "Vision analysis failed")
            },
        )
    }

    private fun toggleFlashlight(on: Boolean?): JSONObject {
        val (ok, torchNow) = CameraControlHelper.setTorch(context, on)
        return JSONObject().put("ok", ok).put("torch_on", torchNow)
    }

    private suspend fun captureScreenshot(): JSONObject {
        val svc = NovaAccessibilityService.instance
            ?: return JSONObject().put("ok", false).put("error", "Accessibility Service not enabled")
        return svc.captureScreenshotBase64().fold(
            onSuccess = { b64 ->
                JSONObject()
                    .put("ok", true)
                    .put("mime", "image/jpeg")
                    .put("image_base64", b64)
            },
            onFailure = { err ->
                JSONObject().put("ok", false).put("error", err.message ?: "Screenshot failed")
            },
        )
    }

    private fun getUiTree(): JSONObject {
        val svc = NovaAccessibilityService.instance
            ?: return JSONObject().put("ok", false).put("error", "Accessibility Service not enabled")
        val snap = svc.extractUiTree()
        return JSONObject()
            .put("ok", true)
            .put("packageName", svc.activePackageName())
            .put("count", snap.nodeCount)
            .put("nodes", snap.json)
    }

    private fun readScreen(): JSONObject {
        val svc = NovaAccessibilityService.instance
            ?: return JSONObject().put("ok", false).put("error", "Accessibility Service not enabled")
        return JSONObject()
            .put("ok", true)
            .put("packageName", svc.activePackageName())
            .put("text", svc.readScreenText())
    }

    private suspend fun tapNodeGuarded(id: Int): JSONObject {
        val svc = NovaAccessibilityService.instance
            ?: return JSONObject().put("ok", false).put("error", "Accessibility Service not enabled")
        val pkg = svc.activePackageName()
        val label = svc.nodeDisplayText(id)
        val allowed = SafetyGuardrail.requireApprovalIfSensitive(
            action = "Tap node #$id",
            packageName = pkg,
            targetText = label,
        )
        if (!allowed) {
            return JSONObject().put("ok", false).put("blocked", true).put("error", "Denied by SafetyGuardrail")
        }
        return JSONObject().put("ok", svc.tapNode(id)).put("id", id)
    }

    private suspend fun tapCoordinatesGuarded(x: Float, y: Float): JSONObject {
        val svc = NovaAccessibilityService.instance
            ?: return JSONObject().put("ok", false).put("error", "Accessibility Service not enabled")
        val pkg = svc.activePackageName()
        val allowed = SafetyGuardrail.requireApprovalIfSensitive(
            action = "Tap (${x.toInt()}, ${y.toInt()})",
            packageName = pkg,
            targetText = "",
        )
        if (!allowed) {
            return JSONObject().put("ok", false).put("blocked", true).put("error", "Denied by SafetyGuardrail")
        }
        return JSONObject().put("ok", svc.tapCoordinates(x, y)).put("x", x).put("y", y)
    }

    private fun swipe(direction: String): JSONObject {
        val svc = NovaAccessibilityService.instance
            ?: return JSONObject().put("ok", false).put("error", "Accessibility Service not enabled")
        return JSONObject().put("ok", svc.swipe(direction)).put("direction", direction)
    }

    private suspend fun inputTextGuarded(id: Int, text: String, submit: Boolean): JSONObject {
        val svc = NovaAccessibilityService.instance
            ?: return JSONObject().put("ok", false).put("error", "Accessibility Service not enabled")
        val pkg = svc.activePackageName()
        val target = listOf(svc.nodeDisplayText(id), text).filter { it.isNotBlank() }.joinToString(" | ")
        val allowed = SafetyGuardrail.requireApprovalIfSensitive(
            action = "Input text into node #$id",
            packageName = pkg,
            targetText = target,
        )
        if (!allowed) {
            return JSONObject().put("ok", false).put("blocked", true).put("error", "Denied by SafetyGuardrail")
        }
        return JSONObject()
            .put("ok", svc.inputText(id, text, submit))
            .put("id", id)
            .put("submit", submit)
    }

    private suspend fun clickScreenTextGuarded(text: String): JSONObject {
        val svc = NovaAccessibilityService.instance
            ?: return JSONObject().put("ok", false).put("error", "Accessibility Service not enabled")
        val pkg = svc.activePackageName()
        val allowed = SafetyGuardrail.requireApprovalIfSensitive(
            action = "Tap \"$text\"",
            packageName = pkg,
            targetText = text,
        )
        if (!allowed) {
            return JSONObject().put("ok", false).put("blocked", true).put("error", "Denied by SafetyGuardrail")
        }
        return JSONObject().put("ok", svc.clickByText(text)).put("text", text)
    }

    private fun globalAction(action: String): JSONObject {
        val svc = NovaAccessibilityService.instance
            ?: return JSONObject().put("ok", false).put("error", "Accessibility Service not enabled")
        return JSONObject().put("ok", svc.runGlobalAction(action)).put("action", action)
    }
}
