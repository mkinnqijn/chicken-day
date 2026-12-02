package com.xingheyuzhuan.shiguangschedule.windows

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.platform.win32.WinNT.HANDLE
import com.sun.jna.platform.win32.WinNT.HANDLEByReference
import com.sun.jna.win32.StdCallLibrary

internal interface PowerSyncApi : StdCallLibrary {
    fun PowerRegisterSuspendResumeNotification(flags: Int, recipient: SuspendResumeSubscription, handle: HANDLEByReference): Int
    fun PowerUnregisterSuspendResumeNotification(handle: HANDLE): Int
}

internal fun interface SuspendResumeCallback : StdCallLibrary.StdCallCallback {
    fun onEvent(context: Pointer?, event: Int, setting: Pointer?): Int
}

@Structure.FieldOrder("callback", "context")
internal class SuspendResumeSubscription : Structure() {
    @JvmField var callback: SuspendResumeCallback? = null
    @JvmField var context: Pointer? = null
}

internal interface NetworkSyncApi : StdCallLibrary {
    fun NotifyIpInterfaceChange(family: Short, callback: NetworkSyncCallback, context: Pointer?,
                                initial: Byte, handle: HANDLEByReference): Int
    fun CancelMibChangeNotify2(handle: HANDLE): Int
}

internal fun interface NetworkSyncCallback : StdCallLibrary.StdCallCallback {
    fun onChange(context: Pointer?, row: Pointer?, notificationType: Int)
}

internal class WindowsSyncEvents(onAwake: (Boolean) -> Unit, onNetworkChange: () -> Unit) : AutoCloseable {
    private val power = Native.load("PowrProf", PowerSyncApi::class.java)
    private val network = Native.load("Iphlpapi", NetworkSyncApi::class.java)
    private val subscription = SuspendResumeSubscription().apply {
        callback = SuspendResumeCallback { _, event, _ ->
            when (event) {
                0x0004 -> onAwake(false) // PBT_APMSUSPEND
                0x0012 -> onAwake(true)  // PBT_APMRESUMEAUTOMATIC
            }
            0
        }
    }
    private val interfaceChange = NetworkSyncCallback { _, _, _ -> onNetworkChange() }
    private val powerHandle = HANDLEByReference()
        .takeIf { power.PowerRegisterSuspendResumeNotification(2, subscription, it) == 0 }?.value
    private val networkHandle = HANDLEByReference()
        .takeIf { network.NotifyIpInterfaceChange(0, interfaceChange, null, 0, it) == 0 }?.value

    internal val registered: Boolean get() = powerHandle != null && networkHandle != null

    override fun close() {
        networkHandle?.let(network::CancelMibChangeNotify2)
        powerHandle?.let(power::PowerUnregisterSuspendResumeNotification)
    }
}
