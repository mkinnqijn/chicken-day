package com.xingheyuzhuan.shiguangschedule.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColor
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xingheyuzhuan.shiguangschedule.Destination
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import shiguangschedule.shared.generated.resources.Res
import shiguangschedule.shared.generated.resources.account_circle_24px
import shiguangschedule.shared.generated.resources.account_circle_filled_24px
import shiguangschedule.shared.generated.resources.nav_course_schedule
import shiguangschedule.shared.generated.resources.nav_settings
import shiguangschedule.shared.generated.resources.nav_day_plan
import shiguangschedule.shared.generated.resources.list_alt_24px
import shiguangschedule.shared.generated.resources.nav_today_schedule
import shiguangschedule.shared.generated.resources.cresto_agenda
import shiguangschedule.shared.generated.resources.view_week_24px
import shiguangschedule.shared.generated.resources.view_week_filled_24px

@Immutable
private data class NavItemData(
    val label: String,
    val destination: Destination,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

/**
 * 自适应导航栏组件
 */
@Composable
fun AdaptiveNavigationScaffold(
    currentDestination: Destination,
    onTabSelected: (Destination) -> Unit,
    modifier: Modifier = Modifier,
    showNavigation: Boolean = true,
    navHideFractionProvider: () -> Float = { 0f },
    isTransparent: Boolean = false,
    navigationModifier: Modifier = Modifier,
    content: @Composable (PaddingValues) -> Unit
) {
    val todayLabel = stringResource(Res.string.nav_today_schedule)
    val courseLabel = stringResource(Res.string.nav_course_schedule)
    val planLabel = stringResource(Res.string.nav_day_plan)
    val settingsLabel = stringResource(Res.string.nav_settings)

    val todayIcon = vectorResource(Res.drawable.cresto_agenda)
    val courseSelectedIcon = vectorResource(Res.drawable.view_week_filled_24px)
    val courseUnselectedIcon = vectorResource(Res.drawable.view_week_24px)
    val planIcon = vectorResource(Res.drawable.list_alt_24px)
    val settingsSelectedIcon = vectorResource(Res.drawable.account_circle_filled_24px)
    val settingsUnselectedIcon = vectorResource(Res.drawable.account_circle_24px)

    val navItems = remember(
        todayLabel, courseLabel, planLabel, settingsLabel,
        todayIcon,
        courseSelectedIcon, courseUnselectedIcon,
        planIcon, settingsSelectedIcon, settingsUnselectedIcon
    ) {
        listOf(
            NavItemData(
                label = todayLabel,
                destination = Destination.TodaySchedule,
                selectedIcon = todayIcon,
                unselectedIcon = todayIcon
            ),
            NavItemData(
                label = courseLabel,
                destination = Destination.CourseSchedule,
                selectedIcon = courseSelectedIcon,
                unselectedIcon = courseUnselectedIcon
            ),
            NavItemData(
                label = planLabel,
                destination = Destination.DayPlan,
                selectedIcon = planIcon,
                unselectedIcon = planIcon
            ),
            NavItemData(
                label = settingsLabel,
                destination = Destination.Settings,
                selectedIcon = settingsSelectedIcon,
                unselectedIcon = settingsUnselectedIcon
            )
        )
    }

    val density = LocalDensity.current
    val navBarBottomInsetPx = with(density) {
        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().toPx()
    }
    val navBarTotalHeightPx = with(density) { 88.dp.toPx() } + navBarBottomInsetPx
    val selection = updateTransition(currentDestination, label = "Navigation selection")

    Box(modifier = modifier.fillMaxSize()) {
        content(PaddingValues(0.dp))

        AnimatedVisibility(
            visible = showNavigation,
            enter = slideInHorizontally(initialOffsetX = { -it / 3 }, animationSpec = tween(300)) + fadeIn(tween(300)),
            exit = slideOutHorizontally(targetOffsetX = { -it / 3 }, animationSpec = tween(300)) + fadeOut(tween(300)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Box(
                modifier = Modifier
                    .wrapContentSize()
                    .then(navigationModifier)
                    .graphicsLayer {
                        val fraction = navHideFractionProvider()
                        translationY = navBarTotalHeightPx * fraction
                        alpha = (1f - fraction).coerceIn(0f, 1f)
                    }
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (isTransparent) Color.Transparent else MaterialTheme.colorScheme.surface,
                    shadowElevation = 0.dp,
                    tonalElevation = 0.dp
                ) {
                    Row(
                        modifier = Modifier.selectableGroup().padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        navItems.forEach { item ->
                            key(item.destination) {
                                NavigationTabItem(
                                    item = item,
                                    selection = selection,
                                    onSelect = { onTabSelected(item.destination) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavigationTabItem(
    item: NavItemData,
    selection: Transition<Destination>,
    onSelect: () -> Unit
) {
    val isSelected = selection.targetState == item.destination
    val colors = MaterialTheme.colorScheme
    val progress by selection.animateFloat(
        transitionSpec = { tween(220) },
        label = "Tab reveal"
    ) { destination -> if (destination == item.destination) 1f else 0f }
    val background by selection.animateColor(
        transitionSpec = { tween(220) },
        label = "Tab background"
    ) { destination -> if (destination == item.destination) colors.secondaryContainer else Color.Transparent }
    val contentColor by selection.animateColor(
        transitionSpec = { tween(220) },
        label = "Tab content"
    ) { destination ->
        if (destination == item.destination) colors.onSecondaryContainer else colors.onSurfaceVariant
    }

    Row(
        modifier = Modifier
            .clip(CircleShape)
            .drawBehind { drawRect(background) }
            .selectable(
                selected = isSelected,
                role = Role.Tab,
                interactionSource = null,
                indication = null
            ) {
                if (!isSelected) onSelect()
            }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = if (isSelected) item.selectedIcon else item.unselectedIcon,
            contentDescription = item.label,
            tint = Color.Unspecified,
            modifier = Modifier
                .size(24.dp)
                .graphicsLayer {
                    val scale = 1f + progress * 0.1f
                    scaleX = scale
                    scaleY = scale
                    colorFilter = ColorFilter.tint(contentColor)
                }
        )

        Text(
            text = item.label,
            color = Color.Unspecified,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier
                .clearAndSetSemantics {}
                .clipToBounds()
                .layout { measurable, constraints ->
                    // Measure the label at its natural width throughout the reveal.
                    val label = measurable.measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity))
                    val width = (label.width * progress).roundToInt().coerceIn(constraints.minWidth, constraints.maxWidth)
                    layout(width, label.height) { label.placeRelative(0, 0) }
                }
                .graphicsLayer {
                    alpha = progress
                    colorFilter = ColorFilter.tint(contentColor)
                }
                .padding(start = 6.dp)
        )
    }
}
