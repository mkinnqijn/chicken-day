package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import shiguangschedule.shared.generated.resources.*

@Composable
internal fun AgendaDivider() {
    Spacer(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = .07f)))
}

@Composable
internal fun AgendaBack(label: String, back: () -> Unit) {
    AgendaIconButton(Res.drawable.agenda_back, label, back, Modifier.rotate(180f),
        background = agendaControlColor())
}

@Composable
internal fun AgendaBar(
    title: String,
    backLabel: String,
    back: () -> Unit,
    cross: Boolean = false,
    quickAdd: Boolean = false,
    action: @Composable () -> Unit = {}
) {
    Box(Modifier.fillMaxWidth().padding(top = if (quickAdd) 12.dp else 0.dp)
        .heightIn(min = if (quickAdd) 48.dp else 56.dp), contentAlignment = Alignment.Center) {
        Text(title, Modifier.padding(horizontal = 52.dp), fontSize = 16.sp,
            fontWeight = if (quickAdd) FontWeight.Medium else FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Box(Modifier.align(Alignment.CenterStart)) {
            if (cross) AgendaIconButton(Res.drawable.agenda_cross, backLabel, back,
                background = agendaControlColor(), iconSize = if (quickAdd) 28.dp else 32.dp)
            else AgendaBack(backLabel, back)
        }
        Box(Modifier.align(Alignment.CenterEnd)) { action() }
    }
}

@Composable
internal fun AgendaFolderRow(label: String, icon: DrawableResource, count: Int?, active: Boolean, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val ink = if (count == null) colors.primary else colors.onSurface
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
        .background(if (active) colors.surface else Color.Transparent)
        .clickable(role = Role.Button, onClick = click).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), null, Modifier.size(28.dp), tint = ink)
        Text(label, Modifier.weight(1f).padding(horizontal = 10.dp), color = ink, fontSize = 16.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (count != null) Text(count.toString(), color = colors.onSurfaceVariant)
    }
}

@Composable
internal fun RecognitionPill(text: () -> Unit, photo: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .5f
    val glow = remember(dark) {
        if (dark) listOf(Color(0xFF427BCB), Color(0xFFBC56D8), Color(0xFFDF8957), Color(0xFFBC56D8), Color(0xFF427BCB))
        else listOf(Color(0xFF91CFFF), Color(0xFFFF94FB), Color(0xFFFFBD86), Color(0xFFE88BFF), Color(0xFF91CFFF))
    }
    val angle by rememberInfiniteTransition(label = "extraction glow").animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(5000, easing = LinearEasing)), label = "hue position")
    val halo = Modifier.drawWithCache {
        val brush = Brush.sweepGradient(glow)
        val radius = size.maxDimension
        onDrawBehind { rotate(angle) { drawCircle(brush, radius) } }
    }
    val ink = colors.onSurface.copy(alpha = if (dark) .75f else .5f)
    Box(Modifier.fillMaxWidth().padding(bottom = 12.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 8.dp)
            .blur(16.dp, BlurredEdgeTreatment.Unbounded).clip(CircleShape).then(halo))
        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(56.dp).clip(CircleShape)
            .border(1.5.dp, Color.White.copy(alpha = if (dark) .35f else .8f), CircleShape)) {
            Box(Modifier.matchParentSize().blur(24.dp).then(halo))
            Row(Modifier.fillMaxSize().background(if (dark) Color.Black.copy(alpha = .52f) else Color.White.copy(alpha = .57f))
                .padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Button, onClick = text)
                    .padding(start = 16.dp), contentAlignment = Alignment.CenterStart) {
                    Text(stringResource(Res.string.ios_agenda_extract_text) + "…", fontSize = 16.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, color = ink)
                }
                AgendaIconButton(Res.drawable.agenda_photo, stringResource(Res.string.ios_agenda_extract_image), photo, tint = ink)
            }
        }
    }
}

@Composable
internal fun AgendaWheelDialog(
    title: String, cancel: () -> Unit, confirm: () -> Unit, clear: (() -> Unit)? = null,
    clock: Boolean = false, content: @Composable RowScope.() -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = cancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding(),
            contentAlignment = if (clock) Alignment.BottomCenter else Alignment.Center) {
            Box(Modifier.matchParentSize().pointerInput(cancel) { detectTapGestures { cancel() } })
            Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 16.dp)
                .shadow(24.dp, RoundedCornerShape(24.dp)).background(colors.surface)
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(start = 12.dp, top = 8.dp, end = 12.dp, bottom = 24.dp)) {
                AgendaBar(title, stringResource(Res.string.ios_agenda_cancel), cancel, cross = true) {
                    AgendaIconButton(Res.drawable.agenda_checkmark, stringResource(Res.string.ios_agenda_confirm),
                        confirm, background = colors.primary, tint = colors.onPrimary)
                }
                Box(Modifier.padding(top = 12.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.fillMaxWidth().height(40.dp).background(colors.surfaceVariant, RoundedCornerShape(12.dp)))
                    Row(verticalAlignment = Alignment.CenterVertically, content = content)
                }
                if (clear != null) androidx.compose.material3.TextButton(clear, Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(Res.string.ios_agenda_clear))
                }
            }
        }
    }
}

@Composable
internal fun WheelDivider() {
    Spacer(Modifier.size(1.dp, 24.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = .1f)))
}

@Composable
internal fun agendaControlColor(): Color {
    val colors = MaterialTheme.colorScheme
    return colors.onSurface.copy(alpha = if (colors.background.luminance() < .5f) .10f else .05f)
}

// Use each line's measured width so the strike stops at the last glyph of a wrapped title.
internal class AgendaStrike {
    var layout by mutableStateOf<TextLayoutResult?>(null)
}

@Composable
internal fun rememberAgendaStrike() = remember { AgendaStrike() }

@Composable
internal fun Modifier.agendaStrike(strike: AgendaStrike, checked: Boolean): Modifier {
    val color = MaterialTheme.colorScheme.primary
    val progress by animateFloatAsState(if (checked) 1f else 0f, tween(if (checked) 300 else 100))
    return drawWithContent {
        drawContent()
        val layout = strike.layout ?: return@drawWithContent
        if (progress <= 0f) return@drawWithContent
        for (line in 0 until layout.lineCount) {
            val left = layout.getLineLeft(line)
            val right = layout.getLineRight(line)
            val y = (layout.getLineTop(line) + layout.getLineBottom(line)) / 2f
            if (right > left) drawLine(color, Offset(left, y), Offset(left + (right - left) * progress, y),
                strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}
