package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import shiguangschedule.shared.generated.resources.*
import kotlin.math.abs
import kotlin.math.sign

@Composable
internal fun AgendaSwipeRow(
    id: Long, open: Long?, enabled: Boolean, pinned: Boolean, deleted: Boolean, allowPin: Boolean, onOpen: (Long?) -> Unit,
    pin: () -> Unit, delete: () -> Unit,
    promote: (() -> Unit)? = null, canPromote: Boolean = true, content: @Composable () -> Unit
) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val width = LocalWindowInfo.current.containerSize.width.toFloat()
    // Pin at the start, promote and remove together at the end.
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val reveal = with(density) { (if (promote == null) 72.dp else 132.dp).toPx() }
    val fast = with(density) { 500.dp.toPx() }
    val iconThreshold = with(density) { 36.dp.toPx() }
    val deepThreshold = reveal + with(density) { 60.dp.toPx() }
    var offset by remember(id) { mutableFloatStateOf(0f) }
    var revealedSide by remember(id) { mutableFloatStateOf(0f) }
    var deep by remember(id) { mutableStateOf(false) }
    var flying by remember(id) { mutableStateOf(false) }
    var settling by remember(id) { mutableStateOf<Job?>(null) }
    val currentDelete by rememberUpdatedState(delete)

    fun settle(target: Float, velocity: Float = 0f) {
        settling?.cancel()
        settling = scope.launch {
            animate(offset, target, velocity, agendaSpring(400, .3f)) { value, _ -> offset = value }
        }
    }
    fun performAction(side: Float) {
        if (flying) return
        if (side > 0f) {
            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
            pin()
            revealedSide = 0f
            onOpen(null)
            settle(0f)
        } else {
            settling?.cancel()
            flying = true
            settling = scope.launch {
                try {
                    animate(offset, -width - reveal - with(density) { 8.dp.toPx() },
                        animationSpec = tween(100, easing = CubicBezierEasing(.2f, 0f, .56f, .48f))) { value, _ -> offset = value }
                    onOpen(null)
                    currentDelete()
                } finally {
                    offset = 0f
                    revealedSide = 0f
                    flying = false
                }
            }
        }
    }
    LaunchedEffect(open, enabled) {
        if ((open != id || !enabled) && !flying && offset != 0f) {
            revealedSide = 0f
            settle(0f)
        }
    }
    Box(Modifier.fillMaxWidth()) {
        val side = offset.sign
        if (side != 0f) {
            val shown = abs(offset) >= iconThreshold && !flying
            val scale by animateFloatAsState(if (shown) 1f else .6f, tween(if (shown) 300 else 200, easing = LinearOutSlowInEasing))
            val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(if (shown) 300 else 100, easing = LinearOutSlowInEasing))
            val actionColor = if (side > 0f) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            val label = stringResource(when {
                deleted && side < 0f -> Res.string.ios_agenda_permanent_delete_action
                deleted -> Res.string.ios_agenda_restore
                side < 0f -> Res.string.ios_agenda_remove
                pinned -> Res.string.ios_agenda_unpin
                else -> Res.string.ios_agenda_pin
            })
            val icon = if (side < 0f) Res.drawable.agenda_trash else if (deleted) Res.drawable.agenda_arrow_counterclockwise else if (pinned) Res.drawable.agenda_pin_slash else Res.drawable.agenda_pin
            Row(
                Modifier.align(if (side > 0f) Alignment.CenterStart else Alignment.CenterEnd)
                    .padding(horizontal = 12.dp).graphicsLayer { this.alpha = alpha },
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (side < 0f && promote != null) {
                    Box(Modifier.size(48.dp).graphicsLayer { scaleX = scale; scaleY = scale }
                        .clip(CircleShape).background(if (canPromote) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceVariant)
                        .clickable(enabled = shown && enabled && canPromote, role = Role.Button) {
                            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                            onOpen(null)
                            promote()
                        }, contentAlignment = Alignment.Center) {
                        Icon(painterResource(Res.drawable.agenda_promote_child),
                            stringResource(Res.string.ios_agenda_promote_child), Modifier.size(28.dp),
                            tint = if (canPromote) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Box(Modifier.size(48.dp).graphicsLayer { scaleX = scale; scaleY = scale }
                    .clip(CircleShape).background(actionColor).clickable(enabled = shown && enabled, role = Role.Button) {
                        performAction(side)
                    }, contentAlignment = Alignment.Center) {
                    Icon(painterResource(icon), label, Modifier.size(28.dp), tint = Color.White)
                }
            }
        }
        Box(Modifier.fillMaxWidth().graphicsLayer { translationX = if (rtl) -offset else offset }.draggable(
            enabled = enabled && !flying, orientation = Orientation.Horizontal, reverseDirection = rtl,
            state = rememberDraggableState { delta ->
                val next = if (allowPin) offset + delta else (offset + delta).coerceAtMost(0f)
                val beyond = (abs(offset) - reveal).coerceAtLeast(0f)
                val resistance = width.coerceAtLeast(reveal) / (width.coerceAtLeast(reveal) + .55f * beyond)
                offset = if (abs(next) <= reveal) next else next.sign * (reveal + beyond + (abs(next) - reveal - beyond) * resistance)
                val past = abs(offset) > deepThreshold && offset.sign == revealedSide
                if (past && !deep) haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                deep = past
            },
            onDragStarted = { settling?.cancel(); deep = false; onOpen(id) },
            onDragStopped = { velocity ->
                val direction = offset.sign
                val directed = velocity * direction
                val repeatSwipe = direction != 0f && revealedSide == direction
                if (repeatSwipe && directed >= 0f && (abs(offset) > deepThreshold || directed > fast)) {
                    performAction(direction)
                } else {
                    val revealAction = direction != 0f && ((directed >= 0f && (abs(offset) > reveal / 2 || directed > fast)) ||
                        (repeatSwipe && abs(offset) > deepThreshold))
                    revealedSide = if (revealAction) direction else 0f
                    if (!revealAction) onOpen(null)
                    settle(revealedSide * reveal, velocity)
                }
            }
        )) { content() }
    }
}
