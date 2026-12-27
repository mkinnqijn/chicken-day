package com.nevoit.glasense.core.utility

import android.os.Build
import android.view.RoundedCorner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import com.kyant.shapes.UnevenRoundedRectangle

@Composable
fun deviceCornerShape(
    padding: Dp = 0.dp,
    topLeft: Boolean = true,
    topRight: Boolean = true,
    bottomRight: Boolean = true,
    bottomLeft: Boolean = true
): UnevenRoundedRectangle = deviceCornerShape(
    padding = padding,
    topLeft = topLeft,
    topRight = topRight,
    bottomRight = bottomRight,
    bottomLeft = bottomLeft,
    maxRadius = Dp.Infinity
)

@Composable
fun deviceCornerShape(
    padding: Dp = 0.dp,
    topLeft: Boolean = true,
    topRight: Boolean = true,
    bottomRight: Boolean = true,
    bottomLeft: Boolean = true,
    maxRadius: Dp = Dp.Infinity
): UnevenRoundedRectangle {
    val view = LocalView.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current

    return remember(view, configuration, padding, topLeft, topRight, bottomRight, bottomLeft, maxRadius) {
        fun getCornerRadius(position: Int, enabled: Boolean): Dp {
            if (!enabled) return 0.dp

            val radius = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val insets = view.rootWindowInsets
                with(density) { insets?.getRoundedCorner(position)?.radius?.toFloat()?.toDp() }
            } else {
                null
            }

            return if (radius == null || radius <= 16f.dp) (16f.dp - padding).coerceAtLeast(0.dp)
            else (radius - padding).coerceAtLeast(0.dp)
        }

        val topLeftRadius = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getCornerRadius(RoundedCorner.POSITION_TOP_LEFT, topLeft)
        } else if (topLeft) (16f.dp - padding).coerceAtLeast(0.dp) else 0.dp
        val topRightRadius = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getCornerRadius(RoundedCorner.POSITION_TOP_RIGHT, topRight)
        } else if (topRight) (16f.dp - padding).coerceAtLeast(0.dp) else 0.dp
        val bottomRightRadius = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getCornerRadius(RoundedCorner.POSITION_BOTTOM_RIGHT, bottomRight)
        } else if (bottomRight) (16f.dp - padding).coerceAtLeast(0.dp) else 0.dp
        val bottomLeftRadius = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getCornerRadius(RoundedCorner.POSITION_BOTTOM_LEFT, bottomLeft)
        } else if (bottomLeft) (16f.dp - padding).coerceAtLeast(0.dp) else 0.dp

        UnevenRoundedRectangle(
            topStart = minOf(topLeftRadius, maxRadius),
            topEnd = minOf(topRightRadius, maxRadius),
            bottomEnd = minOf(bottomRightRadius, maxRadius),
            bottomStart = minOf(bottomLeftRadius, maxRadius)
        )
    }
}
