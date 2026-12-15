package com.xingheyuzhuan.shiguangschedule.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal fun iosChickenDayColors(dark: Boolean, accent: Long) = chickenDayMaterialColors(
    darkTheme = dark,
    primary = Color(accent),
    pageBackground = if (dark) Color.Black else Color(0xFFF3F4F6),
    cardBackground = if (dark) Color(0xFF1B1C1D) else Color.White,
    elevatedCardBackground = if (dark) Color(0xFF2C2C2E) else Color.White,
    scrimNormal = if (dark) Color.White.copy(alpha = .10f) else Color.Black.copy(alpha = .05f),
    scrimMedium = if (dark) Color.White.copy(alpha = .20f) else Color.Black.copy(alpha = .10f),
    content = if (dark) Color.White else Color.Black,
    contentVariant = (if (dark) Color.White else Color.Black).copy(alpha = .50f),
    onPrimary = Color.White,
    error = Color(0xFFFB2C36),
    onError = Color.White,
    shadow = if (dark) Color.Black else Color.Black.copy(alpha = .50f)
)

@Composable
internal fun ChickenDaySettingsToggle(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    activeColor: Color = MaterialTheme.colorScheme.primary
) {
    val haptic = LocalHapticFeedback.current
    val track by animateColorAsState(
        if (checked) activeColor else Color(0xFF787880).copy(alpha = .25f),
        tween(200)
    )
    val thumbOffset by animateDpAsState(if (checked) 21.dp else 3.dp, spring(.7f, 500f))
    Box(
        Modifier.size(46.dp, 28.dp).clip(CircleShape).background(track)
            .then(if (onCheckedChange == null) Modifier else Modifier.toggleable(value = checked, role = Role.Switch, interactionSource = null, indication = null, onValueChange = {
                haptic.performHapticFeedback(HapticFeedbackType.ToggleOn)
                onCheckedChange(it)
            })),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(Modifier.offset(x = thumbOffset).size(22.dp).shadow(4.dp, CircleShape)
            .background(Color.White, CircleShape))
    }
}
