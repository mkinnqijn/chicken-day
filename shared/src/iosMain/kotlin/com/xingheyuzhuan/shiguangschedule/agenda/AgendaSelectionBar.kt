@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.foundation.Image as ComposeImage
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextDecoration
import org.jetbrains.compose.resources.painterResource
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.dp
import com.xingheyuzhuan.shiguangschedule.cloud.IosTodo
import com.xingheyuzhuan.shiguangschedule.tool.currentViewController
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.skia.Image
import platform.Foundation.NSData
import platform.Foundation.create
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIImage
import shiguangschedule.shared.generated.resources.*
import kotlin.time.Clock

@Composable
internal fun AgendaSelectionBar(
    trash: Boolean, rows: List<IosTodo>, background: Color, markToday: Boolean, markOverdue: Boolean,
    duplicate: () -> Unit, merge: () -> Unit, flag: (Long) -> Unit, calendar: () -> Unit,
    complete: () -> Unit, restore: () -> Unit, delete: () -> Unit
) {
    var more by remember { mutableStateOf(false) }
    var flags by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(emptyList<IosTodo>()) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        if (trash) {
            AgendaIconButton(Res.drawable.agenda_arrow_counterclockwise, "恢复", { if (rows.isNotEmpty()) restore() }, background = background)
        } else {
            Box {
                AgendaIconButton(Res.drawable.agenda_ellipsis, "更多", { more = rows.isNotEmpty() }, background = background)
                DropdownMenu(more, { more = false }) {
                    AgendaMenuRow("复制", Res.drawable.agenda_duplicate) { more = false; duplicate() }
                    if (rows.size >= 2) AgendaMenuRow("合并", Res.drawable.agenda_combine_as_one) { more = false; merge() }
                    AgendaMenuRow("分享", Res.drawable.agenda_share) { more = false; sharing = rows.toList() }
                }
            }
            Row(Modifier.background(background, CircleShape)) {
                Box {
                    AgendaIconButton(Res.drawable.agenda_flag, "标记", { flags = rows.isNotEmpty() })
                    DropdownMenu(flags, { flags = false }) {
                        listOf("红", "橙", "黄", "绿", "蓝", "紫", "灰", "无").forEachIndexed { index, label ->
                            val value = (index + 1) % 8
                            DropdownMenuItem(text = { Text(label) }, leadingIcon = {
                                Icon(org.jetbrains.compose.resources.painterResource(if (value == 0) Res.drawable.agenda_flag else Res.drawable.agenda_flag_fill),
                                    null, Modifier.size(24.dp), tint = agendaFlagColors.getOrNull(value - 1) ?: MaterialTheme.colorScheme.onSurface)
                            }, onClick = { flags = false; flag(value.toLong()) })
                        }
                    }
                }
                AgendaIconButton(Res.drawable.agenda_calendar_add, "添加到系统日历", { if (rows.isNotEmpty()) calendar() })
                AgendaIconButton(Res.drawable.agenda_checkmark_circle, if (rows.isNotEmpty() && rows.all { it.completed }) "取消完成" else "完成",
                    { if (rows.isNotEmpty()) complete() })
            }
        }
        AgendaIconButton(Res.drawable.agenda_trash, if (trash) "彻底删除" else "删除", { if (rows.isNotEmpty()) delete() },
            background = background, tint = MaterialTheme.colorScheme.error)
    }
    if (sharing.isNotEmpty()) AgendaShareSheet(sharing, markToday, markOverdue) { sharing = emptyList() }
}

private fun presentShare(item: Any) {
    val presenter = requireNotNull(currentViewController())
    val sheet = UIActivityViewController(listOf(item), null)
    sheet.popoverPresentationController()?.apply {
        sourceView = presenter.view
        presenter.view?.bounds?.let { sourceRect = it }
    }
    presenter.presentViewController(sheet, animated = true, completion = null)
}

@Composable
private fun AgendaShareSheet(rows: List<IosTodo>, markToday: Boolean, markOverdue: Boolean, dismiss: () -> Unit) {
    val layer = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf(false) }
    val now = remember { Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()) }
    val labels = remember(rows, markToday, markOverdue) { rows.map { agendaDateLabel(it, now.date, now.time, markToday, markOverdue)?.label } }
    val text = remember(rows, labels) {
        "鸡的一日\n\n" + rows.mapIndexed { index, row ->
            buildString {
                append(if (row.completed) "[x] " else "[ ] ").append(row.title)
                labels[index]?.let { append('\n').append(it) }
                row.children.forEach { append(if (it.completed) "\n    [x] " else "\n    [ ] ").append(it.description) }
            }
        }.joinToString("\n\n")
    }
    AgendaSheet(groups = false, dismiss = dismiss) { close ->
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("分享待办", style = MaterialTheme.typography.titleLarge)
                AgendaIconButton(Res.drawable.agenda_cross, "关闭", { close(dismiss) })
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Column(Modifier.fillMaxWidth().drawWithContent {
                    layer.record { this@drawWithContent.drawContent() }
                    drawLayer(layer)
                }.background(MaterialTheme.colorScheme.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("鸡的一日", style = MaterialTheme.typography.titleLarge)
                            Text(now.date.toString().replace('-', '/'), style = MaterialTheme.typography.bodySmall)
                        }
                        ComposeImage(painterResource(Res.drawable.chicken_day_logo), null,
                            Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)))
                    }
                    rows.forEachIndexed { index, row ->
                        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp)).padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text((if (row.completed) "✓  " else "○  ") + row.title, Modifier.weight(1f),
                                    textDecoration = if (row.completed) TextDecoration.LineThrough else TextDecoration.None)
                                agendaFlagColors.getOrNull(row.draft.flag.toInt() - 1)?.let { tint ->
                                    Icon(painterResource(Res.drawable.agenda_flag_fill), "标记", Modifier.size(24.dp), tint = tint)
                                }
                            }
                            labels[index]?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                            row.children.forEach { Text((if (it.completed) "✓  " else "○  ") + it.description) }
                        }
                    }
                    Text("由 鸡的一日 生成", Modifier.align(Alignment.End), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (failure) Text("分享失败，请重试。")
            Row {
                TextButton(onClick = { failure = runCatching { presentShare(text) }.isFailure }) { Text("分享文本") }
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        try {
                            val bitmap = layer.toImageBitmap()
                            val data = withContext(Dispatchers.Default) {
                                val bytes = Image.makeFromBitmap(bitmap.asSkiaBitmap()).use { image ->
                                    requireNotNull(image.encodeToData()).use { it.bytes }
                                }
                                bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
                            }
                            presentShare(requireNotNull(UIImage.imageWithData(data)))
                            failure = false
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            failure = true
                        } finally { busy = false }
                    }
                }) { Text("分享图片") }
            }
        }
    }
}
