package com.xingheyuzhuan.shiguangschedule.agenda

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import shiguangschedule.shared.generated.resources.*

/** No implicit insertion: users can remove a candidate, edit one, or confirm the remaining batch. */
@Composable
internal fun <D> AgendaReviewDialog(
    items: List<AgendaReviewItem<D>>, saving: Boolean, error: String?,
    label: (D) -> String, update: (List<AgendaReviewItem<D>>) -> Unit,
    open: (AgendaReviewItem<D>) -> Unit, confirm: () -> Unit
) {
    val close = { if (!saving) update(emptyList()) }
    AlertDialog(onDismissRequest = close,
        title = { Text(stringResource(Res.string.agenda_review_title)) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
                LazyColumn(Modifier.heightIn(max = 360.dp).testTag("agenda-review-list")) {
                    itemsIndexed(items) { index, item ->
                        val text = label(item.draft)
                        val completeLabel = stringResource(Res.string.agenda_review_completion, index + 1)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(item.completed, enabled = !saving, onCheckedChange = { checked ->
                                update(items.toMutableList().also { it[index] = item.copy(completed = checked) })
                            }, modifier = Modifier.semantics { contentDescription = completeLabel })
                            Column(Modifier.weight(1f).clickable(enabled = !saving) { open(item) }.padding(vertical = 10.dp)) {
                                Text(text, color = MaterialTheme.colorScheme.primary)
                                if (item.children.isNotEmpty()) Text(item.children.joinToString("\n") { "• $it" },
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton(enabled = !saving, onClick = {
                                update(items.toMutableList().also { it.removeAt(index) })
                            }) { Text(stringResource(Res.string.agenda_review_remove)) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !saving && items.isNotEmpty(), onClick = confirm) {
                Text(stringResource(Res.string.agenda_review_add_all, items.size))
            }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = close, modifier = Modifier.testTag("agenda-review-close")) {
                Text(stringResource(Res.string.agenda_review_close))
            }
        }
    )
}
