# Keep LiveKit & WebRTC classes intact
-keep class io.livekit.** { *; }
-keep class livekit.org.webrtc.** { *; }

# Keep OkHttp / Okio / Retrofit / JSON reflection paths safe
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*

# Keep Nova data classes and Accessibility service entrypoints
-keep class com.nova.assistant.service.** { *; }
-keep class com.nova.assistant.data.** { *; }
