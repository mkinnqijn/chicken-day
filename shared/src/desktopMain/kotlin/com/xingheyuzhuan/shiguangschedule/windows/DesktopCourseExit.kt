package com.xingheyuzhuan.shiguangschedule.windows

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import org.jetbrains.compose.resources.stringResource
import shiguangschedule.shared.generated.resources.*

/** Keep the entire desktop command pending, including deferred add/search/deep-link side effects. */
internal class DesktopCourseExit {
    var dirty: () -> Boolean = { false }
    private var pending by mutableStateOf<(() -> Unit)?>(null)
    val awaitingConfirmation get() = pending != null

    fun leave(action: () -> Unit) {
        if (pending != null) return
        if (dirty()) pending = action else action()
    }

    fun stay() { pending = null }

    fun discard() {
        val action = pending ?: return
        pending = null
        action()
    }
}

internal val LocalDesktopCourseExit = staticCompositionLocalOf<DesktopCourseExit?> { null }

@Composable
internal fun DesktopCourseExitDialog(exit: DesktopCourseExit) {
    if (exit.awaitingConfirmation) AlertDialog(
        onDismissRequest = exit::stay,
        title = { Text(stringResource(Res.string.common_dialog_title_abandon_changes)) },
        text = { Text(stringResource(Res.string.common_dialog_msg_unsaved_changes)) },
        confirmButton = {
            TextButton(exit::discard) { Text(stringResource(Res.string.common_action_exit_without_save)) }
        },
        dismissButton = {
            TextButton(exit::stay) { Text(stringResource(Res.string.common_action_continue_editing)) }
        }
    )
}
