package com.github.autodiag2.elm327emu.sim.serial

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
        statusView?.setOnClickListener {
            current?.let(::showDialog)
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
            statusView?.visibility = View.GONE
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
