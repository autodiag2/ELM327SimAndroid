package com.github.autodiag2.elm327emu.sim

import android.content.pm.ActivityInfo
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.fragment.app.FragmentContainerView
import com.github.autodiag2.elm327emu.MainActivity
import com.github.autodiag2.elm327emu.sim.ecu.EcuGui
import com.github.autodiag2.elm327emu.sim.ecu.EcuGuiView
import com.github.autodiag2.elm327emu.R
import org.godotengine.godot.GodotFragment
import android.util.Log

class GuiGodot(
    private val activity: MainActivity
) {
    private var isShowing = false
    private var godotFragment: GodotFragment? = null
    private val REFRESH_HZ = 10

    private val handler = Handler(Looper.getMainLooper())

    private var refreshRunnable: Runnable? = null
    private var fragmentContainer: FragmentContainerView? = null

    fun show() {
        isShowing = true

        activity.requestedOrientation =
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE

        if ( fragmentContainer != null ) {
            val container = fragmentContainer ?: return
            activity.showNestedScreen(container)
            refreshPeriodically(REFRESH_HZ)
            return
        }

        val godotContainer = FragmentContainerView(activity).apply {
            id = View.generateViewId()

            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        fragmentContainer = godotContainer

        activity.showNestedScreen(godotContainer)

        godotFragment = GodotFragment()

        activity.supportFragmentManager.beginTransaction()
            .replace(
                godotContainer.id,
                godotFragment!!
            )
            .commitNow()

        refreshPeriodically(REFRESH_HZ)
    }

    fun refreshPeriodically(hz: Int = 10) {
        refreshRunnable?.let {
            handler.removeCallbacks(it)
        }

        val intervalMs = (1000L / hz)

        refreshRunnable = object : Runnable {
            override fun run() {
                if (!isShowing) {
                    return
                }

                val paths = CarBridge.getSignalsPath()

                while (paths.hasMoreElements()) {
                    val path = paths.nextElement()

                    updateSignal(
                        path,
                        CarBridge.getSignal(path)
                    )
                }

                val tpmsPaths = CarBridge.getTpmsSignalsPath()
                while (tpmsPaths.hasMoreElements()) {
                    val path = tpmsPaths.nextElement()
                    updateTmpsSensor(path, CarBridge.getTpmsSignal(path))
                }


                handler.postDelayed(
                    this,
                    intervalMs
                )
            }
        }

        handler.post(refreshRunnable!!)
    }

    fun updateSignal(
        signalPath: String,
        value: Double
    ) {
        activity.screenStack.lastOrNull()?.let { screen ->
            (screen as? EcuGuiView)?.let { ecuGui ->
                ecuGui.onSignalValueChanged(
                    signalPath,
                    value
                )
            }
        }
    }

    fun updateTmpsSensor(
        signalPath: String,
        value: Double
    ) {
        activity.service?.bridgeOrchestrator?.bleBridge?.updateTmpsSensor(signalPath, value) ?: return
    } 

    fun onDestroy() {
        isShowing = false

        refreshRunnable?.let {
            handler.removeCallbacks(it)
        }

        refreshRunnable = null

        activity.requestedOrientation =
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }

    fun isVisible(): Boolean {
        return isShowing
    }

    fun isScreen(view: View): Boolean = view === fragmentContainer
}
