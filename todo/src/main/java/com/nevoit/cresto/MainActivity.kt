package com.nevoit.cresto

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.nevoit.cresto.feature.recognition.RecognitionEvents
import com.nevoit.cresto.feature.widget.EXTRA_WIDGET_ADD_TODO

const val EXTRA_OPEN_TODO = "com.nevoit.cresto.extra.OPEN_TODO"

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            launch.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            launch.putExtra(EXTRA_OPEN_TODO, true)
            launch.putExtra(EXTRA_WIDGET_ADD_TODO, intent.getBooleanExtra(EXTRA_WIDGET_ADD_TODO, false))
            launch.putExtra(
                RecognitionEvents.EXTRA_ERROR_MESSAGE,
                intent.getStringExtra(RecognitionEvents.EXTRA_ERROR_MESSAGE)
            )
            startActivity(launch)
        }
        finish()
    }
}
