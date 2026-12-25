package com.nova.assistant.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nova.assistant.core.OrbState
import com.nova.assistant.data.OrbEdition
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

fun orbColorFor(state: OrbState, baseAccent: Color? = null): Color = when (state) {
    OrbState.IDLE -> baseAccent ?: Color(0xFF3EE6FF)
    OrbState.LISTENING -> Color(0xFF3EE6FF)
    OrbState.THINKING -> Color(0xFFB388FF)
    OrbState.EXECUTING -> Color(0xFF3DFFA8)
}

private data class Particle3D(
    val x: Float,
    val y: Float,
    val z: Float,
    val jitter: Float,
)

private fun buildFibonacciSphere(count: Int): List<Particle3D> {
    val golden = PI * (3.0 - sqrt(5.0))
    return List(count) { i ->
        val y = 1.0 - (i.toDouble() / (count - 1).coerceAtLeast(1)) * 2.0
        val radius = sqrt((1.0 - y * y).coerceAtLeast(0.0))
        val theta = golden * i
        val jitter = ((i * 73) % 100) / 100f
        Particle3D(
            x = (cos(theta) * radius).toFloat(),
            y = y.toFloat(),
            z = (sin(theta) * radius).toFloat(),
            jitter = jitter,
        )
    }
}

/**
 * High-FPS volumetric 3D particle nebula orb inspired by Nova's desktop WebGL2
 * editions (Neural, Prism, Singularity, Heart, Aether, Sentinel).
 */
@Composable
fun NovaOrb(
    state: OrbState,
    size: Dp = 180.dp,
    edition: OrbEdition = OrbEdition.NEURAL,
    accentOverride: Color? = null,
    audioLevel: Float = 0f,
    dense: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val accent by animateColorAsState(
        targetValue = orbColorFor(state, accentOverride),
        animationSpec = tween(durationMillis = 380),
        label = "orbAccent",
    )

    val particleCount = if (dense) 560 else 90
    val sphere = remember(particleCount) { buildFibonacciSphere(particleCount) }

    val transition = rememberInfiniteTransition(label = "novaVolumetricOrb")
    val spin by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (state) {
                    OrbState.IDLE -> 11000
                    OrbState.LISTENING -> 5200
                    OrbState.THINKING -> 3400
                    OrbState.EXECUTING -> 2600
                },
                easing = LinearEasing,
            ),
            repeatMode = RepeatMode.Restart,
        ),
        label = "orbSpin",
    )
    val pulse by transition.animateFloat(
        initialValue = 0.93f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (state) {
                    OrbState.IDLE -> 2400
                    OrbState.LISTENING -> 850
                    OrbState.THINKING -> 1150
                    OrbState.EXECUTING -> 580
                },
                easing = FastOutSlowInEasing,
            ),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "orbPulse",
    )

    Canvas(modifier = modifier.size(size)) {
        val center = Offset(this.size.width / 2f, this.size.height / 2f)
        val liveBoost = audioLevel.coerceIn(0f, 1f)
        val r = this.size.minDimension * 0.36f * (pulse + liveBoost * 0.14f)
        val energy = (when (state) {
            OrbState.IDLE -> 0.14f
            OrbState.LISTENING -> 0.34f
            OrbState.THINKING -> 0.44f
            OrbState.EXECUTING -> 0.72f
        } + liveBoost * 0.65f).coerceIn(0f, 1f)

        // Layered volumetric nebula bloom
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    accent.copy(alpha = 0.34f + energy * 0.2f),
                    accent.copy(alpha = 0.10f),
                    Color.Transparent,
                ),
                center = center,
                radius = r * 1.55f,
            ),
            radius = r * 1.55f,
            center = center,
        )

        // Subtle dark core backdrop so floating overlay remains sharp over bright apps
        if (!dense) {
            drawCircle(color = Color(0xE804070F), radius = r * 0.98f, center = center)
        }

        when (edition) {
            OrbEdition.NEURAL -> drawNeuralCloud(center, r, spin, energy, accent, sphere, dense)
            OrbEdition.PRISM -> drawPrismLattice(center, r, spin, energy, accent, sphere)
            OrbEdition.SINGULARITY -> drawSingularity(center, r, spin, energy, accent, sphere)
            OrbEdition.HEART -> drawHeartField(center, r, spin, energy, accent, sphere)
            OrbEdition.AETHER -> drawAetherMatrix(center, r, spin, energy, accent)
            OrbEdition.SENTINEL -> drawSentinelCore(center, r, spin, energy, accent)
        }

        // Subtle inner luminous core
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.85f),
                    accent.copy(alpha = 0.62f),
                    Color.Transparent,
                ),
                center = center,
                radius = r * 0.34f,
            ),
            radius = r * 0.34f,
            center = center,
        )
    }
}

private fun DrawScope.drawNeuralCloud(
    c: Offset,
    r: Float,
    spin: Float,
    energy: Float,
    accent: Color,
    sphere: List<Particle3D>,
    dense: Boolean,
) {
    val cosY = cos(spin)
    val sinY = sin(spin)
    val tilt = 0.35f * sin(spin * 0.7f)
    val cosX = cos(tilt)
    val sinX = sin(tilt)

    val linkPts = if (dense) ArrayList<Offset>(28) else emptyList<Offset>()
    val step = if (dense) 1 else 2

    for (i in sphere.indices step step) {
        val p = sphere[i]
        val wave = 1f + sin(spin * 3f + p.jitter * 6.28f) * (0.04f + energy * 0.14f)
        val rx = (p.x * cosY + p.z * sinY) * wave
        val rz0 = (-p.x * sinY + p.z * cosY) * wave
        val ry = p.y * wave * cosX - rz0 * sinX
        val rz = p.y * wave * sinX + rz0 * cosX

        val depth = ((rz + 1.2f) / 2.4f).coerceIn(0.08f, 1f)
        val screen = Offset(c.x + rx * r, c.y + ry * r)
        val radius = (if (dense) 0.9f else 1.4f) + depth * (if (dense) 2.2f else 1.8f) + energy * 0.7f

        drawCircle(
            color = if (depth > 0.82f) Color.White.copy(alpha = 0.75f * depth) else accent.copy(alpha = 0.16f + depth * 0.76f),
            radius = radius,
            center = screen,
        )
        if (dense && linkPts is ArrayList<Offset> && i % 22 == 0 && depth > 0.45f) {
            linkPts.add(screen)
        }
    }

    if (dense) {
        for (i in linkPts.indices) {
            for (j in i + 1 until minOf(linkPts.size, i + 5)) {
                val d = (linkPts[i] - linkPts[j]).getDistance()
                if (d < r * 0.78f) {
                    val alpha = (1f - d / (r * 0.78f)) * (0.28f + energy * 0.35f)
                    drawLine(
                        color = accent.copy(alpha = alpha.coerceIn(0f, 0.7f)),
                        start = linkPts[i],
                        end = linkPts[j],
                        strokeWidth = 1.0f,
                    )
                }
            }
        }
    }

    // Gyroscopic harmonic ring
    rotate(degrees = (spin * 180f / PI.toFloat()) * 0.5f, pivot = c) {
        drawOval(
            color = accent.copy(alpha = 0.28f + energy * 0.25f),
            topLeft = Offset(c.x - r * 1.15f, c.y - r * 0.42f),
            size = Size(r * 2.3f, r * 0.84f),
            style = Stroke(width = 1.2f),
        )
    }
}

private fun DrawScope.drawPrismLattice(
    c: Offset,
    r: Float,
    spin: Float,
    energy: Float,
    accent: Color,
    sphere: List<Particle3D>,
) {
    drawNeuralCloud(c, r * 0.82f, spin * 1.2f, energy * 0.7f, accent, sphere, false)
    for (layer in 0..2) {
        val lr = r * (0.64f + layer * 0.24f)
        val rot = spin * (if (layer % 2 == 0) 1f else -1.3f)
        val path = Path()
        for (i in 0..6) {
            val ang = rot + (i * 2f * PI.toFloat() / 6f)
            val pt = Offset(c.x + cos(ang) * lr, c.y + sin(ang) * lr)
            if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
        }
        drawPath(path, accent.copy(alpha = 0.35f + layer * 0.2f), style = Stroke(width = 1.8f))
    }
}

private fun DrawScope.drawSingularity(
    c: Offset,
    r: Float,
    spin: Float,
    energy: Float,
    accent: Color,
    sphere: List<Particle3D>,
) {
    // Vertical relativistic jet
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(Color.Transparent, accent.copy(alpha = 0.55f + energy * 0.25f), Color.Transparent),
            startY = c.y - r * 1.35f,
            endY = c.y + r * 1.35f,
        ),
        topLeft = Offset(c.x - r * 0.08f, c.y - r * 1.35f),
        size = Size(r * 0.16f, r * 2.7f),
    )
    rotate(degrees = -14f + sin(spin) * 5f, pivot = c) {
        for (i in 0..5) {
            val w = r * (1.28f + i * 0.19f)
            val h = r * (0.28f + i * 0.045f)
            drawOval(
                color = accent.copy(alpha = (0.78f - i * 0.1f).coerceIn(0.12f, 0.9f)),
                topLeft = Offset(c.x - w / 2f, c.y - h / 2f),
                size = Size(w, h),
                style = Stroke(width = 2.2f),
            )
        }
    }
    drawCircle(color = Color(0xFF030408), radius = r * 0.42f, center = c)
    drawCircle(color = accent, radius = r * 0.44f, center = c, style = Stroke(width = 2.4f))
}

private fun DrawScope.drawHeartField(
    c: Offset,
    r: Float,
    spin: Float,
    energy: Float,
    accent: Color,
    sphere: List<Particle3D>,
) {
    drawNeuralCloud(c, r * 0.72f, spin * 0.6f, energy * 0.5f, accent, sphere, false)
    val beat = 1f + sin(spin * 4f).let { kotlin.math.abs(it).pow(5) } * (0.08f + energy * 0.16f)
    val s = (r * 0.048f) * beat
    val path = Path()
    for (i in 0..100) {
        val t = (i / 100f) * 2f * PI.toFloat()
        val x = 16f * sin(t).pow(3)
        val y = -(13f * cos(t) - 5f * cos(2f * t) - 2f * cos(3f * t) - cos(4f * t))
        val pt = Offset(c.x + x * s, c.y + y * s)
        if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
    }
    drawPath(path, accent.copy(alpha = 0.22f + energy * 0.16f))
    drawPath(path, accent, style = Stroke(width = 2.6f))
}

private fun DrawScope.drawAetherMatrix(
    c: Offset,
    r: Float,
    spin: Float,
    energy: Float,
    accent: Color,
) {
    val bars = 64
    for (i in 0 until bars) {
        val ang = (i.toFloat() / bars) * 2f * PI.toFloat() + spin * 0.6f
        val wave = (sin(ang * 5f + spin * 4f) * 0.5f + 0.5f) * (0.18f + energy * 0.38f)
        val r1 = r * 0.58f
        val r2 = r * (0.76f + wave)
        drawLine(
            color = accent.copy(alpha = 0.32f + wave),
            start = Offset(c.x + cos(ang) * r1, c.y + sin(ang) * r1),
            end = Offset(c.x + cos(ang) * r2, c.y + sin(ang) * r2),
            strokeWidth = 2.2f,
        )
    }
    drawCircle(color = accent.copy(alpha = 0.65f), radius = r * 0.52f, center = c, style = Stroke(width = 1.6f))
}

private fun DrawScope.drawSentinelCore(
    c: Offset,
    r: Float,
    spin: Float,
    energy: Float,
    accent: Color,
) {
    val head = Path().apply {
        moveTo(c.x, c.y - r * 0.90f)
        lineTo(c.x + r * 0.54f, c.y - r * 0.42f)
        lineTo(c.x + r * 0.46f, c.y + r * 0.28f)
        lineTo(c.x, c.y + r * 0.74f)
        lineTo(c.x - r * 0.46f, c.y + r * 0.28f)
        lineTo(c.x - r * 0.54f, c.y - r * 0.42f)
        close()
    }
    drawPath(head, accent.copy(alpha = 0.85f), style = Stroke(width = 2.2f))
    val visorH = 6f + energy * 14f + sin(spin * 6f) * 2f
    drawRoundRect(
        color = accent,
        topLeft = Offset(c.x - r * 0.38f, c.y - r * 0.18f - visorH / 2f),
        size = Size(r * 0.76f, visorH),
        cornerRadius = CornerRadius(6f, 6f),
    )
}
