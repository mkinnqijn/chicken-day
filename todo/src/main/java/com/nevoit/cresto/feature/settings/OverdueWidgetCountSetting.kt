package com.nevoit.cresto.feature.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.nevoit.cresto.R
import com.nevoit.cresto.feature.settings.util.SettingsManager
import com.nevoit.cresto.feature.widget.TodayTodoWidgetRefresh
import com.nevoit.cresto.theme.AppColors
import com.nevoit.cresto.ui.components.glasense.GlasenseMenu
import com.nevoit.cresto.ui.components.glasense.MenuState
import com.nevoit.cresto.ui.components.glasense.SelectiveMenuItemData
import com.nevoit.glasense.core.component.Text
import com.nevoit.glasense.R as GlasenseRes

@Composable
fun OverdueWidgetCountSetting(onOpenMenu: (Rect) -> Unit) {
    val enabled = SettingsManager.isWidgetShowOverdueState.value
    val count = SettingsManager.widgetOverdueLimitState.intValue
    var anchor by remember { mutableStateOf<Rect?>(null) }
    val contentColor = AppColors.content
    val secondaryColor = AppColors.contentVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clickable(enabled = enabled) { anchor?.let(onOpenMenu) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.widget_overdue_todo_count),
            color = if (enabled) contentColor else secondaryColor,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = pluralStringResource(R.plurals.widget_overdue_count, count, count),
            color = secondaryColor,
            modifier = Modifier.onGloballyPositioned { anchor = it.boundsInWindow() }
        )
        Image(
            painter = painterResource(GlasenseRes.drawable.ic_select_indicator),
            contentDescription = null,
            colorFilter = ColorFilter.tint(secondaryColor.copy(alpha = 0.2f)),
            modifier = Modifier.size(width = 16.dp, height = 20.dp)
        )
    }
}

@Composable
fun OverdueWidgetCountMenuHost(content: @Composable ((Rect) -> Unit) -> Unit) {
    var menuState by remember { mutableStateOf(MenuState()) }
    val context = LocalContext.current
    val selectedCount = SettingsManager.widgetOverdueLimitState.intValue
    val backdrop = rememberLayerBackdrop { drawContent() }

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().then(
            if (menuState.isVisible || menuState.items.isNotEmpty()) Modifier.layerBackdrop(backdrop) else Modifier
        )) {
            content { anchor ->
                val items = (SettingsManager.WIDGET_OVERDUE_MIN_ITEMS..SettingsManager.WIDGET_OVERDUE_MAX_ITEMS).map { count ->
                    SelectiveMenuItemData(
                        text = context.resources.getQuantityString(R.plurals.widget_overdue_count, count, count),
                        isSelected = { selectedCount == count },
                        onClick = {
                            SettingsManager.widgetOverdueLimit = count
                            TodayTodoWidgetRefresh.request(context.applicationContext, "overdue_limit_changed")
                        }
                    )
                }
                menuState = MenuState(isVisible = true, anchorBounds = anchor, items = items)
            }
        }
        GlasenseMenu(
            menuState = menuState,
            backdrop = backdrop,
            onDismiss = { menuState = menuState.copy(isVisible = false) },
            onHidden = { menuState = MenuState() }
        )
    }
}
