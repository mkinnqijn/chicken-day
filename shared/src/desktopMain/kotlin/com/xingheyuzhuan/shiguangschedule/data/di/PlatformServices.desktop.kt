package com.xingheyuzhuan.shiguangschedule.data.di

import com.xingheyuzhuan.shiguangschedule.windows.dataRoot
import okio.Path.Companion.toOkioPath
import org.koin.core.annotation.Single
import java.nio.file.Files

@Single
class DesktopStorage : AppStorage {
    override val filesDir = Files.createDirectories(dataRoot.resolve("files")).toOkioPath()
    override val cacheDir = Files.createDirectories(dataRoot.resolve("cache")).toOkioPath()
    override fun getDatabasePath(dbName: String) = Files.createDirectories(dataRoot.resolve("databases")).resolve(dbName).toString()
}
