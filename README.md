# Nova AI for Android

Standalone real-time voice, vision, and Android automation assistant built with **Kotlin**, **Jetpack Compose**, **Google Gemini Live**, and a lightweight **FastAPI** backend (`nova_backend/`) deployable anywhere.

> **No PC required.** Runs independently on Android (`minSdk 30`, `targetSdk 35`) with optional LiveKit backend token minting for sharing with friends.

---

## Features

- **Real-Time Bidirectional Voice (`GeminiLiveEngine`):**
  Direct WebSocket connection to Gemini Live (`gemini-3.8-live` / `gemini-3.1-flash-live-preview`) with 16 kHz PCM mic capture (`AcousticEchoCanceler` + `NoiseSuppressor`), 24 kHz streaming playback, barge-in interruption, live captions, and binary `ByteString` frame handling.
- **33 Native Android Voice Tools (`NovaToolExecutor` & `AndroidActionsController`):**
  - **Calling & Contacts:** Call by contact name or number (`make_call`).
  - **WhatsApp:** Send messages by name/number (`send_whatsapp_message`), attach latest image/video (`send_whatsapp_media`), and inline notification replies (`reply_notification`).
  - **Media & Social:** YouTube search (`youtube_search`), Instagram (`home`, `reels`, `dm`, `explore`, `@profile`), audio/video player controls (`play`, `pause`, `next`, `prev`, `mute`, `volup`, `voldown`), and `play_media_url`.
  - **Screen & Camera Vision:** 720p `AccessibilityService.takeScreenshot()` capture, camera/gallery multimodal analysis via Gemini/OpenRouter Vision, torch toggle, UI tree extraction (`UiTreeExtractor`), taps, typing, swipes, and global navigation (`BACK`, `HOME`, `RECENTS`, `NOTIFICATIONS`, `LOCK_SCREEN`).
  - **System Utilities:** Fuzzy app launcher (`insta` → Instagram, `gpay` → Google Pay), deep links, SMS, email, Maps, alarms, timers, brightness, volume, clipboard, share, and battery status.
- **Safety & Emergency Stop:**
  - `SafetyGuardrail` pauses banking/UPI/wallet/delete/transfer actions with an inline **Allow / Deny** banner on the floating orb overlay.
  - Hold **Volume Down for 1.5s** anytime to abort active automation and broadcast `com.nova.assistant.NOVA_EMERGENCY_STOP`.
- **Modern UI (shadcn/ui Zinc Dark in Jetpack Compose):**
  - Minimal Splash screen + interactive 5-page Onboarding (with Android 13+ Restricted Settings guide).
  - Clean Home screen with audio-reactive volumetric 3D particle orb (6 editions + 10 accent themes) & draggable floating overlay orb (`NovaForegroundService`).
  - ChatGPT-style **Nova AI** chat with **Gemini → OpenRouter → Groq** failover and interactive OpenUI card rendering.
  - **Control & Vision** dashboard with live telemetry tiles, app launcher, camera/screen actions, and active notifications.
  - Tabbed **Settings** with **Android KeyStore (AES-256-GCM)** encrypted API key storage.

---

## Project Structure

```text
nova-android/
├── android/          # Native Kotlin + Jetpack Compose Android app (minSdk 30, targetSdk 35)
├── nova_backend/     # Standalone FastAPI backend (LiveKit JWT tokens + AI proxy failover)
├── render.yaml       # One-click Render Blueprint deployment config
└── LICENSE           # MIT License
```

---

## Quick Start

### 1. Build the Android App
Open `android/` in Android Studio or run from CLI:
```bash
cd android
./gradlew assembleDebug
```
Install on your phone:
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
*(On Android 13+ sideloads: open **App Info → ⋮ → Allow restricted settings** before enabling Accessibility and Notification Listener.)*

### 2. Deploy the Standalone Backend (Optional — for friends & LiveKit tokens)
1. Click **New → Blueprint** on [Render](https://render.com) and select this repository.
2. Add environment variables: `LIVEKIT_URL`, `LIVEKIT_API_KEY`, `LIVEKIT_API_SECRET`, `GOOGLE_API_KEY`, optional `OPENROUTER_API_KEY`, `GROQ_API_KEY`, and `NOVA_ACCESS_PIN`.
3. Verify `https://<your-service>.onrender.com/health`.
4. Enter the URL and PIN in **Nova AI → Settings → System → Standalone Friends Backend**.

See [`nova_backend/README.md`](nova_backend/README.md) for Railway, Fly.io, and Docker instructions.

---

## Security

- Never commit `.env`, `livekit.env`, `local.properties`, or signing keystores.
- API keys entered inside the Android app are encrypted at rest via **Android KeyStore (AES-256-GCM)**.
- For distributing APKs to friends, keep `LIVEKIT_API_SECRET` and paid provider keys exclusively in `nova_backend/` protected by `NOVA_ACCESS_PIN`.

## License

MIT — see [`LICENSE`](LICENSE).
