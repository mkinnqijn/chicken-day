package com.nevoit.cresto.feature.widget

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The Android host publishes restored account state; standalone widgets default to signed out. */
object WidgetCloudSession {
    private val signedIn = MutableStateFlow(false)
    val visible = signedIn.asStateFlow()
    fun update(value: Boolean) { signedIn.value = value }
}
