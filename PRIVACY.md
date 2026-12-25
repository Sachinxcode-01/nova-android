# Privacy Policy — Nova AI for Android

*Last updated: December 2026*

Nova AI is a personal Android voice, vision, and automation assistant created by Sachin (`@Sachinxcode-01`). We do **not** sell your data, show ads, or include third-party tracking SDKs.

## 1. Local Storage & Encryption
Your Google Gemini, OpenRouter, and Groq API keys, optional backend PIN, profile preferences, and appearance settings stay locally on your device. API keys are encrypted via **Android KeyStore (AES-256-GCM)**.

## 2. Data Leaving Your Device
Voice audio, text prompts, camera photos, and screen captures leave your device only when you actively invoke Voice, Nova AI chat, Vision analysis, or a voice tool. Requests go directly to your chosen provider (Google Gemini, OpenRouter, Groq) or your optional self-hosted `nova_backend/`.

## 3. Permissions & Accessibility Disclosure
- **Microphone:** Used strictly during active two-way voice sessions.
- **Camera:** Used for flashlight control and photos/frames you choose to capture.
- **Contacts & Phone:** Used only when you ask Nova to call or message a contact by name.
- **Notification Listener:** Reads active notifications and sends inline `RemoteInput` replies only when requested.
- **AccessibilityService:** Used strictly on-demand to inspect screen text/UI nodes, tap, type, swipe, or run global navigation actions. It does **not** record keystrokes, passwords, or background activity.

## 4. Safety Guardrails
`SafetyGuardrail` pauses actions inside detected banking/UPI/wallet apps or matching sensitive keywords (`pay`, `send money`, `transfer`, `delete`, `uninstall`, `factory reset`) until explicitly approved. Hold **Volume Down for 1.5s** to abort immediately.

## 5. Data Deletion
Use **Settings → System → Clear All Local Data** or uninstall the app to remove all saved keys, preferences, and data.
