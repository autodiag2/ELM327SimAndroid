package com.github.autodiag2.elm327emu.com

import android.net.LocalSocket
import android.net.LocalSocketAddress
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.MainActivity
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.libautodiag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.isActive
import com.github.autodiag2.elm327emu.sim.EmuInterface
import com.github.autodiag2.elm327emu.EmulatorForegroundService

open class Bridge(
    protected val emuProvider: EmuInterface.Provider,
    protected val scope: CoroutineScope,
    protected var service: EmulatorForegroundService,
    private val LOG_TAG: String,
    protected val listener: Listener? = null
) {

    companion object {
        const val DEFAULT_ENABLED = true
    }
    interface Listener {
        fun onClientConnect(clientIdentifier: String, bridge: Bridge, clientName: String? = null)
        fun onClientDisconnect(clientIdentifier: String, bridge: Bridge)
        fun onBridgeFailure(bridge: Bridge, reason: String) {}
    }

    protected fun appendLog(text: String, level: LogLevel = LogLevel.DEBUG) {
        service.log.append(LOG_TAG + ": " + text, level)
    }

    protected fun getString(resId: Int, vararg formatArgs: Any?): String {
        return service.getString(resId, *formatArgs.map { it ?: "" }.toTypedArray())
    }

    open suspend fun start() {
        
    }

    open fun stop() {
        
    }

    open suspend fun accept() {
    
    }

}
