package com.github.autodiag2.elm327emu.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.sim.WrappingFlowLayout

/** Shows the simulator state and the transports enabled in settings. */
class EmulatorStatusBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
    private fun color(resource: Int): Int = ContextCompat.getColor(context, resource)

    private val flow = WrappingFlowLayout(context)
    private val dot = View(context).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
    private val badgeText = TextView(context).apply {
        textSize = 14f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(Color.WHITE)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val badge = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(30)
        setPadding(dp(9), dp(3), dp(11), dp(3))
        addView(dot, LinearLayout.LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(7) })
        addView(badgeText)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    private data class Indicator(
        val view: LinearLayout,
        val divider: View,
        val icon: AppCompatImageView,
        val label: TextView?,
        val description: Int
    )

    private fun indicator(icon: Int, shortLabel: Int?, description: Int, tint: Int): Indicator {
        val divider = View(context).apply {
            setBackgroundColor(color(R.color.emulator_status_divider))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val iconView = AppCompatImageView(context).apply {
            setImageResource(icon)
            ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(color(tint)))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val labelView = shortLabel?.let { label -> TextView(context).apply {
            setText(label)
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color(tint))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        } }
        val view = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(30)
            addView(divider, LinearLayout.LayoutParams(dp(1), dp(17)).apply { rightMargin = dp(6) })
            addView(iconView, LinearLayout.LayoutParams(dp(21), dp(21)))
            if (labelView != null) {
                addView(labelView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    leftMargin = dp(2)
                })
            }
            contentDescription = context.getString(R.string.emulator_status_enabled, context.getString(description))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            visibility = View.GONE
        }
        return Indicator(view, divider, iconView, labelView, description)
    }

    private val ble = indicator(R.drawable.ic_bluetooth, R.string.emulator_status_ble, R.string.com_bridge_ble, R.color.sol_blue)
    private val bluetooth = indicator(R.drawable.ic_bluetooth, R.string.emulator_status_bt, R.string.com_bridge_bt_classic, R.color.sol_blue)
    private val network = indicator(R.drawable.ic_status_network, null, R.string.com_bridge_nt, R.color.sol_blue)

    init {
        addView(flow, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        for (child in listOf(badge, ble.view, bluetooth.view, network.view)) {
            flow.addView(child, ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(5)
            })
        }
    }

    fun render(
        running: Boolean,
        elmBle: Boolean,
        bluetoothClassic: Boolean,
        networkEnabled: Boolean,
        tpmsEnabled: Boolean,
        bleFailed: Boolean,
        bluetoothFailed: Boolean,
        networkFailed: Boolean
    ) {
        val elmEnabled = elmBle || bluetoothClassic || networkEnabled
        val label = context.getString(when {
            elmEnabled && tpmsEnabled -> R.string.app_title_service_elm327_tpms
            elmEnabled -> R.string.app_title_service_elm327
            tpmsEnabled -> R.string.app_title_service_tpms
            else -> R.string.app_title_services_none
        })
        badgeText.text = label
        val transports = listOf(
            Triple(ble, elmBle || tpmsEnabled, bleFailed),
            Triple(bluetooth, bluetoothClassic, bluetoothFailed),
            Triple(network, networkEnabled, networkFailed)
        )
        val selected = transports.count { it.second }
        val failed = if (running) transports.count { it.second && it.third } else 0
        val badgeColor = when {
            !running -> R.color.emulator_status_stopped
            failed == 0 -> R.color.emulator_status_running
            failed == selected -> R.color.sol_red
            else -> R.color.sol_yellow
        }
        badge.contentDescription = context.getString(when {
            !running -> R.string.emulator_status_stopped
            failed == 0 -> R.string.emulator_status_running
            failed == selected -> R.string.emulator_status_all_failed
            else -> R.string.emulator_status_partial_failure
        }, label)
        badge.background = rounded(color(badgeColor))
        badgeText.setTextColor(if (running && failed > 0 && failed < selected) Color.BLACK else Color.WHITE)
        dot.background = rounded(color(when {
            !running -> R.color.emulator_status_stopped_dot
            failed > 0 -> R.color.sol_base3
            else -> R.color.emulator_status_running_dot
        }))

        var first = true
        for ((indicator, enabled, transportFailed) in transports) {
            val isFailed = running && transportFailed
            val tint = color(if (isFailed) R.color.sol_red else R.color.sol_blue)
            ImageViewCompat.setImageTintList(indicator.icon, ColorStateList.valueOf(tint))
            indicator.label?.setTextColor(tint)
            indicator.view.contentDescription = context.getString(
                if (isFailed) R.string.emulator_status_failed else R.string.emulator_status_enabled,
                context.getString(indicator.description)
            )
            indicator.view.visibility = if (enabled) View.VISIBLE else View.GONE
            indicator.divider.visibility = if (first) View.VISIBLE else View.GONE
            if (enabled) first = false
        }
    }

    private fun rounded(fill: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(20).toFloat()
    }
}
