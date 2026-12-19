package com.github.autodiag2.elm327emu.sim.script.replay

import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.text.InputType
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.setPadding
import com.github.autodiag2.elm327emu.BuildConfig
import com.github.autodiag2.elm327emu.EmulatorForegroundService
import com.github.autodiag2.elm327emu.MainActivity
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.log.LogEntry
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.sim.EmuInterface
import com.github.autodiag2.elm327emu.sim.script.PREF_SCRIPT_OVERLAY
import com.github.autodiag2.elm327emu.sim.script.ScriptController
import com.github.autodiag2.elm327emu.ui.JsonConfigurable
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class ReplayToolbar(
    private val service: EmulatorForegroundService,
    private val scriptController: ScriptController,
    private val scope: CoroutineScope
) {
    private lateinit var content: View
    private lateinit var arrow: TextView
    private lateinit var arrowContainer: View
    private lateinit var speed: SeekBar
    private lateinit var speedValue: TextView
    private lateinit var startButton: ImageButton
    private lateinit var stopButton: ImageButton
    private lateinit var root: View

    private var toolbarExpanded = false
    private var toolbarAnimationGeneration = 0
    private var toolbarHeightAnimator: ValueAnimator? = null

    private fun animateToolbar(expanded: Boolean) {
        toolbarExpanded = expanded
        val generation = ++toolbarAnimationGeneration

        toolbarHeightAnimator?.cancel()
        toolbarHeightAnimator = null

        content.animate().cancel()
        arrow.animate().cancel()

        if (expanded) {
            content.layoutParams = content.layoutParams.apply {
                height = 0
            }
            content.alpha = 0f
            root.visibility = View.VISIBLE
            content.visibility = View.VISIBLE

            content.post {
                if (generation != toolbarAnimationGeneration || !toolbarExpanded) {
                    return@post
                }

                val width = content.width.takeIf { it > 0 } ?: root.width
                if (width <= 0) return@post

                content.measure(
                    View.MeasureSpec.makeMeasureSpec(
                        width,
                        View.MeasureSpec.EXACTLY
                    ),
                    View.MeasureSpec.makeMeasureSpec(
                        0,
                        View.MeasureSpec.UNSPECIFIED
                    )
                )

                val targetHeight = content.measuredHeight
                toolbarHeightAnimator = ValueAnimator.ofInt(0, targetHeight).apply {
                    duration = 250L
                    addUpdateListener { animator ->
                        content.layoutParams = content.layoutParams.apply {
                            height = animator.animatedValue as Int
                        }
                    }
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            if (generation != toolbarAnimationGeneration) return

                            content.layoutParams = content.layoutParams.apply {
                                height = ViewGroup.LayoutParams.WRAP_CONTENT
                            }
                            toolbarHeightAnimator = null
                        }
                    })
                    start()
                }

                content.animate()
                    .alpha(1f)
                    .setDuration(250L)
                    .start()
            }
        } else {
            val currentHeight = if (content.layoutParams.height >= 0) {
                content.layoutParams.height
            } else {
                content.height
            }

            // Collapse the container upward while fading it out.
            toolbarHeightAnimator = ValueAnimator.ofInt(currentHeight, 0).apply {
                duration = 250L

                addUpdateListener { animator ->
                    if (generation == toolbarAnimationGeneration) {
                        val height = animator.animatedValue as Int

                        content.layoutParams = content.layoutParams.apply {
                            this.height = height
                        }
                        content.requestLayout()
                    }
                }

                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        if (generation == toolbarAnimationGeneration) {
                            content.visibility = View.GONE
                            root.visibility = View.GONE
                            content.alpha = 1f

                            content.layoutParams = content.layoutParams.apply {
                                height = ViewGroup.LayoutParams.WRAP_CONTENT
                            }
                            content.requestLayout()

                            arrowContainer.translationY = 0f
                            toolbarHeightAnimator = null
                        }
                    }
                })

                start()
            }

            content.animate()
                .alpha(0f)
                .setDuration(250L)
                .start()
        }

        arrow.animate()
            .rotation(if (expanded) 180f else 0f)
            .setDuration(250L)
            .start()
    }

    fun setupReplayToolbar() {
        root = scriptController.view!!.parentView.findViewById(
            R.id.custom_serial_replay_toolbar
        )

        content = scriptController.view!!.parentView.findViewById(
            R.id.custom_serial_replay_toolbar_content
        )

        val replayTimeline: ReplayTimelineView =
            content.findViewById(R.id.custom_serial_replay_timeline)

        scriptController.logReplay.setReplayTimelineView(replayTimeline)

        arrow = scriptController.view!!.parentView.findViewById(
            R.id.custom_serial_replay_toolbar_arrow
        )

        arrowContainer = scriptController.view!!.parentView.findViewById(
            R.id.custom_serial_replay_toolbar_arrow_container
        )

        // Android 4.4 uses sibling order for drawing and touch dispatch.
        root.bringToFront()
        arrowContainer.bringToFront()

        speed = scriptController.view!!.parentView.findViewById(
            R.id.custom_serial_replay_speed
        )

        speedValue = scriptController.view!!.parentView.findViewById(
            R.id.custom_serial_replay_speed_value
        )

        startButton = scriptController.view!!.parentView.findViewById(
            R.id.custom_serial_replay_start
        )
        stopButton = content.findViewById(R.id.custom_serial_replay_stop)
        stopButton.setOnClickListener { scriptController.logReplay.stop() }
        updatePlaybackButtons()

        // Keep the arrow at the bottom as the container height changes.
        root.addOnLayoutChangeListener {
                _, _, _, _, _, _, _, _, _ ->
            if (content.visibility == View.VISIBLE) {
                arrowContainer.translationY = root.height.toFloat()
            }
        }

        arrowContainer.setOnClickListener {
            animateToolbar(!toolbarExpanded)
        }

        speed.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(
                    seekBar: SeekBar?,
                    progress: Int,
                    fromUser: Boolean
                ) {
                    val value = speedToValue(progress)
                    scriptController.logReplay.setSpeed(value)
                    speedValue.text = formatspeed(value)
                }

                override fun onStartTrackingTouch(
                    seekBar: SeekBar?
                ) {
                }

                override fun onStopTrackingTouch(
                    seekBar: SeekBar?
                ) {
                }
            }
        )

        val initialSpeed = speedToValue(speed.progress)
        scriptController.logReplay.setSpeed(initialSpeed)
        speedValue.text = formatspeed(initialSpeed)

        content.findViewById<CheckBox>(R.id.custom_serial_replay_skip_gaps).apply {
            isChecked = scriptController.logReplay.skipGaps
            setOnCheckedChangeListener { _, checked -> scriptController.logReplay.skipGaps = checked }
        }

        startButton.setOnClickListener {
            val replay = scriptController.logReplay
            if (replay.isRunning()) {
                if (replay.isPaused()) replay.resume() else replay.pause()
                updatePlaybackButtons()
                return@setOnClickListener
            }

            val overlay = service.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
                .getBoolean(PREF_SCRIPT_OVERLAY, service.resources.getBoolean(R.bool.elm_custom_serial_overlay_default))
            replay.start(
                overlay = overlay,
                onFinished = ::updatePlaybackButtons,
                onError = { error ->
                    Toast.makeText(
                        service,
                        getString(R.string.custom_serial_replay_error, error.message ?: ""),
                        Toast.LENGTH_LONG
                    ).show()
                }
            )
            updatePlaybackButtons()
        }
    }

    private fun updatePlaybackButtons() {
        val replay = scriptController.logReplay
        val playing = replay.isPlaying()
        stopButton.visibility = if (playing) View.VISIBLE else View.GONE
        startButton.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        startButton.contentDescription = when {
            playing -> getString(R.string.custom_serial_replay_pause)
            replay.isPaused() -> getString(R.string.custom_serial_replay_resume)
            else -> getString(R.string.custom_serial_replay_start)
        }
    }

    private fun speedToValue(
        progress: Int
    ): Double {
        /*
         * 0   -> 0.25x
         * 50  -> 1.00x
         * 100 -> 4.00x
         */
        return 0.25 * Math.pow(
            16.0,
            progress.coerceIn(0, 100) / 100.0
        )
    }

    private fun formatspeed(
        speed: Double
    ): String {
        return when {
            speed < 1.0 ->
                getString(R.string.custom_serial_replay_speed_format_low, speed)

            else ->
                getString(R.string.custom_serial_replay_speed_format, speed)
        }
    }

    fun logDebug(
        message: String
    ) {
        if (BuildConfig.DEBUG) {
            Log.d(
                "serial.ReplayToolbar",
                message
            )
        }
    }

    fun getString(
        resId: Int,
        vararg formatArgs: Any?
    ): String {
        return service.getString(
            resId,
            *formatArgs.map {
                it ?: ""
            }.toTypedArray()
        )
    }
}
