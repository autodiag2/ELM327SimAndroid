package com.github.autodiag2.elm327emu.sim.script

import android.app.AlertDialog
import android.content.Context

import android.graphics.Color
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.log.LogLevel

class ScriptStatusWidget(private val root: View) {
    private data class Status(
        val title: String,
        val message: String,
        val details: String?,
        val level: LogLevel
    )

    private var statusView: TextView? = null
    private var current: Status? = null

    fun setup() {
        statusView = root.findViewById(R.id.custom_serial_script_status)
        statusView?.apply {
            setOnClickListener {
                current?.let(::showDialog)
            }

            var downX = 0f
            var downY = 0f
            var swipeStarted = false
            val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop

            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX
                        downY = event.rawY
                        swipeStarted = false
                        view.animate().cancel()
                        true
                    }

                    android.view.MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - downX
                        val dy = event.rawY - downY
                        if (dx > touchSlop && dx > kotlin.math.abs(dy)) {
                            swipeStarted = true
                        }
                        if (swipeStarted) {
                            view.translationX = dx.coerceAtLeast(0f)
                            view.alpha = 1f - (dx / view.width.coerceAtLeast(1)).coerceIn(0f, 0.7f)
                        }
                        true
                    }

                    android.view.MotionEvent.ACTION_UP -> {
                        val dx = event.rawX - downX
                        val dy = event.rawY - downY
                        val dismissDistance = maxOf(
                            dp(context, 64).toFloat(),
                            view.width * 0.25f
                        )

                        if (swipeStarted && dx >= dismissDistance && dx > kotlin.math.abs(dy)) {
                            current = null
                            view.animate()
                                .translationX(view.width.toFloat())
                                .alpha(0f)
                                .setDuration(180L)
                                .withEndAction {
                                    if (current == null) {
                                        view.visibility = View.GONE
                                    }
                                    view.translationX = 0f
                                    view.alpha = 1f
                                }
                                .start()
                        } else {
                            view.animate()
                                .translationX(0f)
                                .alpha(1f)
                                .setDuration(120L)
                                .start()
                            if (!swipeStarted &&
                                kotlin.math.abs(dx) <= touchSlop &&
                                kotlin.math.abs(dy) <= touchSlop
                            ) {
                                view.performClick()
                            }
                        }
                        true
                    }

                    android.view.MotionEvent.ACTION_CANCEL -> {
                        view.animate()
                            .translationX(0f)
                            .alpha(1f)
                            .setDuration(120L)
                            .start()
                        true
                    }

                    else -> true
                }
            }
        }
    }

    fun show(title: String, message: String, details: String?, level: LogLevel) {
        val statusTitle = title.lineSequence().firstOrNull()?.takeIf { it.isNotBlank() }
            ?: message.lineSequence().firstOrNull().orEmpty()
        val status = Status(statusTitle, message, details, level)
        current = status
        root.post {
            val target = statusView ?: return@post
            if (current !== status) return@post
            target.animate().cancel()
            target.translationX = 0f
            target.alpha = 1f
            val background = statusColor(target.context, level)
            target.text = status.title
            target.setBackgroundColor(background)
            target.setTextColor(
                if (ColorUtils.calculateLuminance(background) > 0.5) Color.BLACK else Color.WHITE
            )
            target.visibility = View.VISIBLE
        }
    }

    fun clear() {
        current = null
        root.post {
            statusView?.let { target ->
                target.animate().cancel()
                target.translationX = 0f
                target.alpha = 1f
                target.visibility = View.GONE
            }
        }
    }

    private fun statusColor(context: Context, level: LogLevel): Int {
        return when (level) {
            LogLevel.INFO -> ContextCompat.getColor(context, R.color.sol_blue)
            LogLevel.ERROR -> ContextCompat.getColor(context, R.color.sol_red)
            LogLevel.WARNING -> ContextCompat.getColor(context, R.color.sol_orange)
            LogLevel.NONE -> ContextCompat.getColor(context, R.color.sol_magenta)
            LogLevel.DEBUG -> {
                val value = TypedValue()
                context.theme.resolveAttribute(android.R.attr.textColorPrimary, value, true)
                val primaryColor = if (value.resourceId != 0) {
                    ContextCompat.getColor(context, value.resourceId)
                } else {
                    value.data
                }
                ColorUtils.setAlphaComponent(primaryColor, 128)
            }
        }
    }

    private fun showDialog(status: Status) {
        val context = statusView?.context ?: return
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = dp(context, 20)
            setPadding(padding, dp(context, 12), padding, dp(context, 12))
        }
        content.addView(TextView(context).apply {
            text = status.message
            textSize = 16f
            setTextIsSelectable(true)
        })
        status.details?.takeIf { it.isNotBlank() }?.let { details ->
            content.addView(View(context).apply {
                setBackgroundColor(0x33000000)
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(context, 1)
            ).apply {
                topMargin = dp(context, 12)
                bottomMargin = dp(context, 12)
            })
            content.addView(TextView(context).apply {
                text = details
                textSize = 13f
                setTextColor(resolveSecondaryTextColor(context))
                setTextIsSelectable(true)
            })
        }
        val scroll = ScrollView(context).apply {
            addView(content)
        }
        AlertDialog.Builder(context)
            .setTitle(status.title)
            .setView(scroll)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun resolveSecondaryTextColor(context: Context): Int {
        val value = TypedValue()
        context.theme.resolveAttribute(android.R.attr.textColorSecondary, value, true)
        return if (value.resourceId != 0) {
            ContextCompat.getColor(context, value.resourceId)
        } else {
            value.data
        }
    }

    private fun dp(context: Context, amount: Int): Int =
        (amount * context.resources.displayMetrics.density + 0.5f).toInt()
}
