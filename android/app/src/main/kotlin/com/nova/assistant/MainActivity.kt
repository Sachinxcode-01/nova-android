package com.nova.assistant

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nova.assistant.ai.NovaAiClient
import com.nova.assistant.data.NovaConfigStore
import com.nova.assistant.data.kNovaThemes
import com.nova.assistant.livekit.NovaLiveKitManager
import com.nova.assistant.notifications.NovaSmartReader
import com.nova.assistant.permissions.PermissionChecker
import com.nova.assistant.ui.main.MainScreen
import com.nova.assistant.ui.onboarding.OnboardingScreen
import com.nova.assistant.ui.splash.SplashScreen
import com.nova.assistant.ui.theme.NovaBackground
import com.nova.assistant.ui.theme.NovaTheme
import com.nova.assistant.voice.GeminiLiveEngine
import com.nova.assistant.voice.WakeWordListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private enum class AppRoute { SPLASH, ONBOARDING, MAIN }

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_AUTO_START_VOICE = "com.nova.assistant.AUTO_START_VOICE"
    }

    private lateinit var geminiLiveEngine: GeminiLiveEngine
    private lateinit var wakeWordListener: WakeWordListener
    private lateinit var liveKitManager: NovaLiveKitManager
    private lateinit var configStore: NovaConfigStore
    private val aiClient = NovaAiClient()
    private var pendingAutoStartVoice by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingAutoStartVoice = intent?.getBooleanExtra(EXTRA_AUTO_START_VOICE, false) == true
        configStore = NovaConfigStore(applicationContext)
        liveKitManager = NovaLiveKitManager(applicationContext)

        geminiLiveEngine = GeminiLiveEngine(
            context = applicationContext,
            onSessionStateChanged = { active ->
                if (active) {
                    wakeWordListener.pauseForVoiceSession()
                } else if (
                    configStore.settings.value.wakeWordEnabled &&
                    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                ) {
                    wakeWordListener.resumeAfterVoiceSession(delayMs = 3_200L)
                }
            },
        )

        wakeWordListener = WakeWordListener(
            context = applicationContext,
            canStartNow = {
                !geminiLiveEngine.isRunning() &&
                    configStore.settings.value.wakeWordEnabled &&
                    configStore.settings.value.googleApiKey.isNotBlank() &&
                    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            },
            onWakeDetected = {
                val s = configStore.settings.value
                if (s.googleApiKey.isNotBlank() && !geminiLiveEngine.isRunning()) {
                    geminiLiveEngine.start(settings = s, liveModel = s.liveModel)
                }
            },
        )

        setContent {
            val settings by configStore.settings.collectAsState()
            val accent = Color(kNovaThemes.firstOrNull { it.id == settings.themeId }?.hex ?: 0xFF3EE6FF)

            NovaTheme(accent = accent) {
                var permissions by remember { mutableStateOf(PermissionChecker.snapshot(this)) }
                var route by remember { mutableStateOf(AppRoute.SPLASH) }
                val lifecycleOwner = LocalLifecycleOwner.current

                LaunchedEffect(route, pendingAutoStartVoice, permissions.microphone, settings.googleApiKey) {
                    if (route == AppRoute.MAIN && pendingAutoStartVoice) {
                        pendingAutoStartVoice = false
                        if (permissions.microphone && settings.googleApiKey.isNotBlank() && !geminiLiveEngine.isRunning()) {
                            geminiLiveEngine.start(settings = settings, liveModel = settings.liveModel)
                        }
                    }
                }

                // Keep "Hey Nova" wake-word listener synced with Settings toggle & permission state.
                LaunchedEffect(route, settings.wakeWordEnabled, permissions.microphone, settings.googleApiKey) {
                    val shouldWake = route == AppRoute.MAIN &&
                        settings.wakeWordEnabled &&
                        permissions.microphone &&
                        settings.googleApiKey.isNotBlank()
                    if (shouldWake) {
                        if (!geminiLiveEngine.isRunning()) wakeWordListener.start()
                    } else {
                        wakeWordListener.stop()
                    }
                }

                // Pause wake listener in background so Android never throws continuous mic-error loops.
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        when (event) {
                            Lifecycle.Event.ON_RESUME -> {
                                permissions = PermissionChecker.snapshot(this@MainActivity)
                                wakeWordListener.setForeground(true)
                            }
                            Lifecycle.Event.ON_PAUSE -> {
                                wakeWordListener.setForeground(false)
                            }
                            else -> Unit
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                Surface(modifier = Modifier.fillMaxSize(), color = NovaBackground) {
                    AnimatedContent(
                        targetState = route,
                        transitionSpec = {
                            (fadeIn(tween(420)) + scaleIn(initialScale = 0.97f, animationSpec = tween(420))) togetherWith
                                fadeOut(tween(260))
                        },
                        label = "appRouteTransition",
                    ) { current ->
                        when (current) {
                            AppRoute.SPLASH -> SplashScreen(
                                assistantName = settings.assistantName,
                                accent = accent,
                                edition = settings.orbEdition,
                                onFinished = {
                                    permissions = PermissionChecker.snapshot(this@MainActivity)
                                    route = if (permissions.allCoreGranted) AppRoute.MAIN else AppRoute.ONBOARDING
                                },
                            )
                            AppRoute.ONBOARDING -> OnboardingScreen(
                                configStore = configStore,
                                settings = settings,
                                permissions = permissions,
                                accent = accent,
                                onRefreshPermissions = {
                                    permissions = PermissionChecker.snapshot(this@MainActivity)
                                },
                                onContinue = { route = AppRoute.MAIN },
                            )
                            AppRoute.MAIN -> MainScreen(
                                configStore = configStore,
                                geminiLiveEngine = geminiLiveEngine,
                                liveKitManager = liveKitManager,
                                aiClient = aiClient,
                                onOpenPermissions = { route = AppRoute.ONBOARDING },
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_AUTO_START_VOICE, false)) {
            pendingAutoStartVoice = true
        }
    }

    override fun onDestroy() {
        wakeWordListener.stop()
        geminiLiveEngine.stop()
        NovaSmartReader.shutdown()
        CoroutineScope(Dispatchers.IO).launch { liveKitManager.disconnect() }
        super.onDestroy()
    }
}
