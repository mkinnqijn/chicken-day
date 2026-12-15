package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.launch

@Composable
internal fun AgendaSheet(
    groups: Boolean, dismiss: () -> Unit, canDismiss: Boolean = true,
    fullHeight: Boolean = groups,
    header: @Composable () -> Unit = {},
    content: @Composable (closeAfter: (() -> Unit) -> Unit) -> Unit
) {
    val progress = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    var closing by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var drag by remember { mutableFloatStateOf(0f) }
    val scrim by animateFloatAsState(if (ready && !closing) .4f else 0f, tween(200))
    val close: (() -> Unit) -> Unit = { after ->
        if (!closing && canDismiss) {
            closing = true
            keyboard?.hide()
            scope.launch {
                progress.animateTo(1f, if (groups) tween(150, easing = CubicBezierEasing(.4f, 0f, 1f, 1f)) else tween(200))
                after()
            }
        }
    }
    // A platform-inset popup already ends above the home indicator. The IME inset
    // is measured from the window bottom, so start from the full window instead.
    Popup(alignment = Alignment.Center, onDismissRequest = { close(dismiss) },
        properties = PopupProperties(focusable = true, usePlatformInsets = false)) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = scrim))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { close(dismiss) })
            val colors = MaterialTheme.colorScheme
            val density = LocalDensity.current
            val corners = if (fullHeight) 16.dp else 36.dp
            Column(Modifier.align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .then(if (fullHeight) Modifier.fillMaxHeight() else Modifier.wrapContentHeight())
                .fillMaxWidth().graphicsLayer { translationY = size.height * progress.value + drag * (1f - progress.value) }
                .imePadding()) {
                header()
                Box {
                    // IME padding above consumes the overlapping bottom inset. Keep any
                    // remaining safe area inside the painted sheet when the IME closes.
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = corners, topEnd = corners))
                        .background(colors.background).pointerInput(Unit) { detectTapGestures { } }
                        .navigationBarsPadding()) {
                        content(close)
                    }
                    Box(Modifier.fillMaxWidth().height(12.dp).draggable(
                        enabled = !closing && canDismiss, orientation = Orientation.Vertical,
                        state = rememberDraggableState { drag = (drag + it).coerceAtLeast(0f) },
                        onDragStopped = { speed ->
                            if (drag > with(density) { 48.dp.toPx() } || speed > with(density) { 500.dp.toPx() }) close(dismiss)
                            else androidx.compose.animation.core.animate(drag, 0f, speed, agendaSpring(300)) { value, _ -> drag = value }
                        }
                    ))
                }
            }
            LaunchedEffect(Unit) {
                ready = true
                progress.animateTo(0f, if (groups) agendaSpring(400, .15f)
                    else tween(200, delayMillis = 100, easing = CubicBezierEasing(.2f, .2f, 0f, 1f)))
            }
        }
    }
}
