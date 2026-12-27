package com.xingheyuzhuan.shiguangschedule

import android.app.Application
import androidx.work.Configuration
import com.nevoit.cresto.data.todo.LibraryProblem
import com.nevoit.cresto.data.todo.ProtectedLibrary
import com.nevoit.cresto.data.todo.TodoModule
import com.nevoit.cresto.data.todo.TodoRepository
import com.nevoit.cresto.data.todo.prepareLibrary
import com.xingheyuzhuan.shiguangschedule.data.repository.recoverCourseImports
import com.nevoit.cresto.initializeTodoSettings
import com.nevoit.cresto.startTodoServices
import com.xingheyuzhuan.shiguangschedule.cloud.AndroidCloudSync
import org.koin.core.context.GlobalContext
import com.xingheyuzhuan.shiguangschedule.data.di.SharedModule
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.androidx.workmanager.koin.workManagerFactory
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.plugin.module.dsl.startKoin

@Module(includes = [
    SharedModule::class, TodoModule::class
])
@ComponentScan("com.xingheyuzhuan.shiguangschedule")
class AppModule

@KoinApplication(modules = [AppModule::class])
class ScheduleAppConfig

class MyApplication : Application(), Configuration.Provider, ProtectedLibrary {

    // WorkManager can start persisted jobs while Koin is initializing. Fail closed until both checks finish.
    @Volatile
    override var libraryProblem: LibraryProblem? = LibraryProblem.CannotOpen
        private set

    internal var cloudSync: AndroidCloudSync? = null
        private set

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()

    override fun onCreate() {
        super.onCreate()

        initializeTodoSettings(this)
        startKoin<ScheduleAppConfig> {
            androidLogger()
            androidContext(this@MyApplication)
            workManagerFactory()
        }
        val koin = GlobalContext.get()
        libraryProblem = prepareLibrary(this, database = { koin.get() }, recoverCourses = { koin.recoverCourseImports() })
        if (libraryProblem != null) return
        startTodoServices(this, koin.get())
        cloudSync = AndroidCloudSync.create(this)?.also(AndroidCloudSync::start)
        TodoRepository.onBeforeClearAllData = { cloudSync?.clearLocalStateForDataWipe() }
        GlobalContext.get().get<com.xingheyuzhuan.shiguangschedule.data.sync.SyncManager>()
    }
}
