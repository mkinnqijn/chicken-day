package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.vinceglb.confettikit.compose.ConfettiKit
import io.github.vinceglb.confettikit.core.Party
import io.github.vinceglb.confettikit.core.Position
import io.github.vinceglb.confettikit.core.emitter.Emitter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.time.Duration.Companion.seconds

// Glasense converts perceptual duration and bounce to Compose spring parameters.
internal fun <T> agendaSpring(duration: Int, bounce: Float = 0f) =
    spring<T>(dampingRatio = 1f - bounce, stiffness = (2.0 * PI * 1000 / duration).let { (it * it).toFloat() })

internal class AgendaBurst(val centerInRoot: Offset)

@Composable
internal fun AgendaConfetti(burst: AgendaBurst, onEnd: () -> Unit) = key(burst) {
    var origin by remember { mutableStateOf<Position.Relative?>(null) }
    Box(Modifier.fillMaxSize().onGloballyPositioned { layout ->
        if (layout.size.width > 0 && layout.size.height > 0) {
            val center = burst.centerInRoot - layout.positionInRoot()
            origin = Position.Relative((center.x / layout.size.width).toDouble(), (center.y / layout.size.height).toDouble())
        }
    }) {
        origin?.let { point ->
            val parties = remember(point) {
                listOf(Party(speed = 0f, maxSpeed = 60f, damping = .9f, spread = 270,
                    colors = listOf(Color(0xFFFFB900), Color(0xFFC27AFF), Color(0xFFFF637E), Color(0xFFFB64B6)).map { it.toArgb() },
                    timeToLive = 400L, emitter = Emitter(duration = .2.seconds).perSecond(400), position = point))
            }
            ConfettiKit(modifier = Modifier.fillMaxSize(), parties = parties)
        }
    }
    LaunchedEffect(Unit) { delay(2000); onEnd() }
}

@Composable
internal fun AgendaCheckbox(
    checked: Boolean,
    enabled: Boolean = true,
    onTapCenter: (Offset) -> Unit = {},
    onChecked: (Boolean) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val fill = colors.primary
    val outline = colors.onSurface.copy(alpha = .2f)
    val ink = colors.onPrimary
    val haptic = LocalHapticFeedback.current
    var layout by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val radius = remember { Animatable(if (checked) 12f else 6f) }
    val opacity = remember { Animatable(if (checked) 1f else 0f) }
    val lineAlpha = remember { Animatable(if (checked) 1f else 0f) }
    val trimStart = remember { Animatable(if (checked) 0f else 1f) }
    val trimEnd = remember { Animatable(1f) }
    var last by remember { mutableStateOf(checked) }
    LaunchedEffect(checked) {
        if (last == checked) return@LaunchedEffect
        last = checked
        if (checked) {
            trimEnd.snapTo(1f)
            trimStart.snapTo(1f)
            launch { radius.animateTo(12f, tween(200, easing = CubicBezierEasing(.2f, .81f, .34f, 1f))) }
            launch { opacity.animateTo(1f, tween(100)) }
            launch { lineAlpha.animateTo(1f, tween(100, delayMillis = 50)) }
            trimStart.animateTo(0f, tween(200, delayMillis = 50, easing = Easing { 1f - (1f - it) * (1f - it) }))
        } else {
            trimStart.snapTo(0f)
            launch { trimEnd.animateTo(0f, tween(300)) }
            launch { lineAlpha.animateTo(0f, tween(100, delayMillis = 50)) }
            launch { opacity.animateTo(0f, tween(150)) }
            radius.snapTo(12f)
            delay(150)
            radius.snapTo(6f)
        }
    }
    Box(Modifier.size(24.dp).onGloballyPositioned { layout = it }.drawWithCache {
        // The check and uncheck vector animators trim opposite ends of this Android path.
        val unit = size.minDimension / 24f
        fun coordinate(v: Float) = (12f + (v - 12f) * 1.1f) * unit
        val path = Path().apply {
            moveTo(coordinate(16.465f), coordinate(8.065f))
            lineTo(coordinate(10.96f), coordinate(16.674f))
            cubicTo(coordinate(10.894f), coordinate(16.778f), coordinate(10.745f), coordinate(16.786f),
                coordinate(10.668f), coordinate(16.69f))
            lineTo(coordinate(7.535f), coordinate(12.8f))
        }
        val measure = PathMeasure().apply { setPath(path, false) }
        val segment = Path()
        val stroke = Stroke(1.76f * unit, cap = StrokeCap.Round)
        onDrawBehind {
            drawCircle(fill, radius.value * unit, alpha = opacity.value)
            drawCircle(outline, 11f * unit, alpha = 1f - opacity.value, style = Stroke(2f * unit))
            segment.reset()
            if (lineAlpha.value > 0f && measure.getSegment(trimStart.value * measure.length,
                    trimEnd.value * measure.length, segment, true)) {
                drawPath(segment, ink, alpha = lineAlpha.value, style = stroke)
            }
        }
    }.toggleable(value = checked, enabled = enabled, role = Role.Checkbox, interactionSource = null,
        indication = null, onValueChange = {
            haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
            layout?.takeIf { it.isAttached }?.let { node ->
                onTapCenter(node.positionInRoot() + Offset(node.size.width / 2f, node.size.height / 2f))
            }
            onChecked(it)
        }))
}
