package com.github.autodiag2.elm327emu.sim.ecu

import android.content.Context
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.sim.WrappingFlowLayout
import com.github.autodiag2.elm327emu.ui.CodeTypeface

/** Compact, wrapping list of editable DTCs shared by ECU configuration views. */
class DtcChipGroup @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
    private val chipSpacing = dp(2)

    private val chips = WrappingFlowLayout(context)
    private val emptyLabel = TextView(context).apply {
        setText(R.string.sim_ecu_gui_no_dtcs)
        setPadding(dp(4), dp(8), dp(4), dp(8))
    }

    init {
        orientation = VERTICAL
        addView(chips, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = chipSpacing
        })
        addView(emptyLabel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        updateEmptyState()
    }

    fun addCode(code: String, onRemove: (String) -> Unit = {}) {
        val label = TextView(context).apply {
            text = code
            textSize = 16f
            typeface = CodeTypeface.bold(context)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, 0, 0)
        }
        val remove = TextView(context).apply {
            text = "×"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(label.textColors)
            gravity = Gravity.CENTER
            minWidth = dp(32)
            minHeight = dp(36)
            setPadding(dp(4), 0, dp(4), 0)
            contentDescription = context.getString(R.string.sim_ecu_gui_remove_dtc_action, code)
            isFocusable = true
            val attributes = context.obtainStyledAttributes(
                intArrayOf(androidx.appcompat.R.attr.selectableItemBackgroundBorderless)
            )
            try {
                setBackgroundResource(attributes.getResourceId(0, 0))
            } finally {
                attributes.recycle()
            }
        }
        val chip = LinearLayout(context).apply {
            tag = code
            gravity = Gravity.CENTER_VERTICAL
            background = ContextCompat.getDrawable(context, R.drawable.sim_signal_value_badge)
            addView(label, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            addView(remove, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
        remove.setOnClickListener {
            chips.removeView(chip)
            updateEmptyState()
            onRemove(code)
        }
        val params = ViewGroup.MarginLayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            rightMargin = chipSpacing
            bottomMargin = chipSpacing
        }
        chips.addView(chip, params)
        updateEmptyState()
    }

    fun clearCodes() {
        chips.removeAllViews()
        updateEmptyState()
    }

    fun codes(): List<String> = (0 until chips.childCount).map { chips.getChildAt(it).tag as String }

    private fun updateEmptyState() {
        val empty = chips.childCount == 0
        chips.visibility = if (empty) View.GONE else View.VISIBLE
        emptyLabel.visibility = if (empty) View.VISIBLE else View.GONE
    }
}
