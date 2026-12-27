package com.xingheyuzhuan.shiguangschedule.ui.components

import com.xingheyuzhuan.shiguangschedule.tool.currentViewController
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSURL
import platform.UIKit.*
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

actual val isShareDialogSupported: Boolean = true

@OptIn(ExperimentalForeignApi::class)
actual fun platformShareFile(filePath: String, mimeType: String) {
    dispatch_async(dispatch_get_main_queue()) {
        val presenter = currentViewController() ?: return@dispatch_async
        val activityViewController = UIActivityViewController(
            activityItems = listOf(NSURL.fileURLWithPath(filePath)),
            applicationActivities = null
        )
        activityViewController.popoverPresentationController()?.apply {
            sourceView = presenter.view
            presenter.view?.bounds?.let { sourceRect = it }
        }
        presenter.presentViewController(activityViewController, animated = true, completion = null)
    }
}
