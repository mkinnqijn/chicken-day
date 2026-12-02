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

@Module(includes = [
    DatabaseModule::class,
    DataStoreModule::class,
    SharedModule::class
])
@ComponentScan("com.xingheyuzhuan.shiguangschedule")
class DesktopAppModule {
    @Single
    @Named("WidgetCacheDays")
    fun provideWidgetCacheDays(): Int = 35

    @Single
    @Named("AppVersionCode")
    fun provideAppVersionCode(): Int = 100

    @Single
    @Named("AppVersionName")
    fun provideAppVersionName(): String = "1.0.0"
}

@KoinApplication(modules = [DesktopAppModule::class])
class DesktopScheduleAppConfig

private val desktopKoin by lazy { startKoin<DesktopScheduleAppConfig> {} }

internal fun initKoin() {
    desktopKoin
}
