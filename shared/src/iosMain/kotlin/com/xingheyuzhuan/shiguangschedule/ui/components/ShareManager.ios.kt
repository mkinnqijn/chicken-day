package com.xingheyuzhuan.shiguangschedule.ui.components

import com.xingheyuzhuan.shiguangschedule.tool.currentViewController
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSURL
import platform.UIKit.UIActivityViewController

actual val isShareDialogSupported: Boolean = true

@OptIn(ExperimentalForeignApi::class)
actual fun platformShareFile(filePath: String, mimeType: String) {
    val presenter = currentViewController() ?: return
    val activityViewController = UIActivityViewController(
        activityItems = listOf(NSURL.fileURLWithPath(filePath)),
        applicationActivities = null
    )
    activityViewController.popoverPresentationController?.apply {
        sourceView = presenter.view
        presenter.view?.bounds?.let { sourceRect = it }
    }
    presenter.presentViewController(activityViewController, animated = true, completion = null)
}
