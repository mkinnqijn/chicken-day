package com.xingheyuzhuan.shiguangschedule

import com.xingheyuzhuan.shiguangschedule.data.di.DatabaseModule
import com.xingheyuzhuan.shiguangschedule.data.di.DataStoreModule
import com.xingheyuzhuan.shiguangschedule.data.di.SharedModule
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Named
import org.koin.core.annotation.Single
import org.koin.plugin.module.dsl.startKoin
import platform.Foundation.NSBundle
import com.xingheyuzhuan.shiguangschedule.data.repository.recoverCourseImports
import org.koin.mp.KoinPlatform
import com.xingheyuzhuan.shiguangschedule.service.IosSyncReceiver

@Module(includes = [
    DatabaseModule::class,
    DataStoreModule::class,
    SharedModule::class
])
@ComponentScan("com.xingheyuzhuan.shiguangschedule")
class IosAppModule {
    @Single
    @Named("AppVersionCode")
    fun provideAppVersionCode(): Int {
        return NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleVersion")
            ?.toString()
            ?.toIntOrNull()
            ?: 1
    }

    @Single
    @Named("AppVersionName")
    fun provideAppVersionName(): String {
        return NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString")
            ?.toString()
            ?.takeIf { it.isNotBlank() }
            ?: "1.0.0"
    }
}

@KoinApplication(modules = [IosAppModule::class])
class IosScheduleAppConfig

// UIKit creates view controllers on the main thread. The lazy initializer also
// covers SwiftUI replacing the controller after a scene is recreated.
private val iosKoin by lazy { startKoin<IosScheduleAppConfig> {} }

// Widget intents and background refresh can arrive before MainViewController.
// Keep a failed startup read-only for this process; the next cold start retries.
private val importsReady by lazy {
    try {
        iosKoin
        val koin = KoinPlatform.getKoin()
        koin.recoverCourseImports()
        koin.get<IosSyncReceiver>()
        true
    } catch (_: Exception) {
        false
    }
}

internal fun initKoin(): Boolean = importsReady
