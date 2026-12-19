package com.github.autodiag2.elm327emu.sim.script.log

import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.log.LogLevel

class LogPanel(private val container: View) {

    private var expanded = false
    private val panel = container.findViewById<View>(R.id.custom_serial_log_panel)
    private val logText = panel.findViewById<TextView>(R.id.custom_serial_log_text)
    private val scroll = panel.findViewById<ScrollView>(R.id.custom_serial_log_scroll)

    init {
        // Keep the log above the replay toolbar on Android versions without elevation.
        panel.bringToFront()
        val toggle = panel.findViewById<TextView>(R.id.custom_serial_log_toggle)
        updateToggleDescription(toggle)
        toggle.setOnClickListener {
            visibilityToggle()
        }
    }

    fun clear() {
        container.post {
            logText.text = ""
            scroll.scrollTo(0, 0)
            panel.requestLayout()
            container.requestLayout()
            container.invalidate()
        }
    }

    fun appendLog(text: String, level: LogLevel = LogLevel.DEBUG) {
        container.post {
            val context = logText.context

            val primaryColor = TypedValue().let { value ->
                context.theme.resolveAttribute(
                    android.R.attr.textColorPrimary,
                    value,
                    true
                )
                if (value.resourceId != 0) {
                    ContextCompat.getColor(context, value.resourceId)
                } else {
                    value.data
                }
            }

            val color = when (level) {
                LogLevel.INFO -> ContextCompat.getColor(context, R.color.sol_blue)
                LogLevel.ERROR -> ContextCompat.getColor(context, R.color.sol_red)
                LogLevel.WARNING -> ContextCompat.getColor(context, R.color.sol_orange)
                LogLevel.NONE -> ContextCompat.getColor(context, R.color.sol_magenta)
                LogLevel.DEBUG -> ColorUtils.setAlphaComponent(primaryColor, 128)
            }

            val line = SpannableString("$text\n")
            line.setSpan(
                ForegroundColorSpan(color),
                0,
                line.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )

            logText.append(line)

            scroll.post {
                scroll.fullScroll(View.FOCUS_DOWN)
            }

            panel.requestLayout()
            container.requestLayout()
            container.invalidate()
        }
    }

    public fun visibilityToggle() {
        val content = panel.findViewById<View>(R.id.custom_serial_log_content)
        val toggle = panel.findViewById<TextView>(R.id.custom_serial_log_toggle)
        val expandedWidth = (280 * panel.resources.displayMetrics.density).toInt()
        val collapsedWidth = toggle.width
    
        expanded = !expanded
        // The expanded panel must also receive touches in its empty areas.
        panel.isClickable = expanded
    
        if (expanded) {
            content.visibility = View.VISIBLE
            panel.layoutParams = panel.layoutParams.apply {
                width = expandedWidth
            }
        } else {
            content.visibility = View.GONE
            panel.layoutParams = panel.layoutParams.apply {
                width = collapsedWidth
            }
        }
        updateToggleDescription(toggle)
        panel.requestLayout()
    }

    private fun updateToggleDescription(toggle: TextView) {
        if (expanded) {
            toggle.setText(R.string.sim_custom_serial_log_collapse_symbol)
            toggle.contentDescription = panel.context.getString(
                R.string.sim_custom_serial_log_collapse_description
            )
        } else {
            toggle.setText(R.string.sim_custom_serial_log_expand_symbol)
            toggle.contentDescription = panel.context.getString(
                R.string.sim_custom_serial_log_expand_description
            )
        }
    }

}
