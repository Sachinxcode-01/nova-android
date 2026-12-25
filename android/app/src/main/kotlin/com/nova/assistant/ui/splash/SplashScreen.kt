package com.nova.assistant.ui.splash

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nova.assistant.R
import com.nova.assistant.core.OrbState
import com.nova.assistant.data.OrbEdition
import com.nova.assistant.ui.components.NovaOrb
import com.nova.assistant.ui.theme.ShadcnTokens
import kotlinx.coroutines.delay

/**
 * Clean, flat shadcn/ui-inspired splash screen with subtle full-bleed artwork,
 * animated live orb, crisp typography, and hairline progress indicator.
 */
@Composable
fun SplashScreen(
    assistantName: String,
    accent: Color,
    edition: OrbEdition,
    onFinished: () -> Unit,
) {
    val reveal = remember { Animatable(0f) }
    val progress = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        reveal.animateTo(1f, animationSpec = tween(600, easing = FastOutSlowInEasing))
        progress.animateTo(1f, animationSpec = tween(1050, easing = FastOutSlowInEasing))
        delay(120)
        onFinished()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ShadcnTokens.Background),
    ) {
        Image(
            painter = painterResource(id = R.drawable.nova_splash_bg),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alpha = 0.52f,
            modifier = Modifier.fillMaxSize(),
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xB309090B),
                            Color(0x4409090B),
                            Color(0xEE09090B),
                        ),
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .padding(horizontal = 32.dp, vertical = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Spacer(modifier = Modifier.weight(1f))

            Box(
                modifier = Modifier.graphicsLayer {
                    alpha = reveal.value
                    scaleX = 0.90f + reveal.value * 0.10f
                    scaleY = 0.90f + reveal.value * 0.10f
                },
            ) {
                NovaOrb(
                    state = OrbState.IDLE,
                    size = 170.dp,
                    edition = edition,
                    accentOverride = accent,
                    audioLevel = 0.18f * reveal.value,
                    dense = true,
                )
            }

            Spacer(modifier = Modifier.height(22.dp))

            Text(
                text = assistantName,
                style = MaterialTheme.typography.displaySmall.copy(
                    fontSize = 32.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.8).sp,
                ),
                color = ShadcnTokens.Foreground,
                modifier = Modifier
                    .alpha(reveal.value)
                    .graphicsLayer { translationY = (1f - reveal.value) * 14f },
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "Voice, vision & Android control",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp),
                color = ShadcnTokens.MutedForeground,
                modifier = Modifier.alpha(reveal.value),
            )

            Spacer(modifier = Modifier.weight(1f))

            // Hairline flat progress bar
            Box(
                modifier = Modifier
                    .width(120.dp)
                    .height(2.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(ShadcnTokens.Border),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction = progress.value)
                        .height(2.dp)
                        .background(ShadcnTokens.Foreground),
                )
            }
        }
    }
}
