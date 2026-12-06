package com.xingheyuzhuan.shiguangschedule

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class MobileTabLifecycleTest {
    private class Probe : ViewModel()

    @Test fun revisitAgenda() {
        initKoin()
        val owner = object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
        val instances = mutableSetOf<Probe>()
        val requested = mutableStateOf<Destination?>(Destination.TodaySchedule)
        var consumed = 0
        try {
            runComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                        App(requested.value, { requested.value = null; consumed++ },
                            agenda = {
                                val model = viewModel { Probe() }
                                SideEffect { instances.add(model) }
                            },
                            overview = { _, _, _ -> }, todoSettings = {}, settingsSwitch = { _, _ -> })
                    }
                }
                waitUntil(timeoutMillis = 10000) { consumed > 0 }
                waitForIdle()
                for (tab in listOf(Destination.CourseSchedule, Destination.TodaySchedule, Destination.CourseSchedule, Destination.TodaySchedule)) {
                    val before = consumed
                    val start = System.nanoTime()
                    runOnIdle { requested.value = tab }
                    waitUntil(timeoutMillis = 10000) { consumed > before }
                    waitForIdle()
                    println("TAB_MEASURE $tab idle_ms=${(System.nanoTime() - start) / 1_000_000} agenda_models=${instances.size}")
                }
            }
            assertEquals(1, instances.size)
        } finally {
            owner.viewModelStore.clear()
        }
    }
}
