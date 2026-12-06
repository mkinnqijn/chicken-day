package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun AgendaIconButton(
    icon: DrawableResource,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    background: Color = Color.Transparent,
    tint: Color = MaterialTheme.colorScheme.primary
) {
    Box(
        modifier.size(48.dp).clip(CircleShape).background(background)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(painterResource(icon), label, Modifier.size(32.dp), tint = tint)
    }
}

@Composable
internal fun AgendaGroupChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme
    val background by animateColorAsState(if (selected) color.primary else color.surface, tween(100))
    val foreground by animateColorAsState(if (selected) color.onPrimary else color.onSurface, tween(100))
    Box(
        Modifier.heightIn(min = 38.dp).clip(CircleShape).background(background)
            .clickable(role = Role.Tab, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 16.sp, lineHeight = 22.sp, color = foreground, maxLines = 1)
    }
}

@Composable
internal fun AgendaMetadata(icon: DrawableResource, label: String, tint: Color, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), null, Modifier.size(18.dp), tint = tint)
        Text(label, Modifier.padding(start = 2.dp), fontSize = 14.sp, lineHeight = 18.sp, color = tint,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

internal val agendaFlagColors = listOf(
    Color(0xFFFB2C36), Color(0xFFFF6900), Color(0xFFF0B100), Color(0xFF00C950),
    Color(0xFF2B7FFF), Color(0xFFAD46FF), Color(0xFF6A7282)
)

@Composable
internal fun AgendaField(label: String, value: String, singleLine: Boolean = true, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, modifier = Modifier.fillMaxWidth(), label = { Text(label) },
        singleLine = singleLine, maxLines = if (singleLine) 1 else 4)
}

@Composable
internal fun AgendaChoices(label: String, content: @Composable () -> Unit) {
    Text(label, style = MaterialTheme.typography.labelLarge)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}
