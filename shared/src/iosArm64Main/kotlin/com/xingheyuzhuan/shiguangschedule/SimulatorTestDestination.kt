package com.xingheyuzhuan.shiguangschedule

import com.xingheyuzhuan.shiguangschedule.cloud.IosTodoStore

internal actual suspend fun simulatorTestDestination(todos: IosTodoStore): Destination? = null
