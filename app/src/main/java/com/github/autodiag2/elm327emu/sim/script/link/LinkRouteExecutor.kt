package com.github.autodiag2.elm327emu.sim.script.link

import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

internal object LinkRouteExecutor {
    val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "ScriptLinkRouter").apply { isDaemon = true }
    }
    val mainHandler = Handler(Looper.getMainLooper())
}
