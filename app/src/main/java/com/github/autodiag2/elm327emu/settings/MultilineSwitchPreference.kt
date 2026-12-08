package com.github.autodiag2.elm327emu.settings

import android.content.Context
import android.util.AttributeSet
import android.widget.TextView
import androidx.preference.PreferenceViewHolder
import androidx.preference.SwitchPreferenceCompat

class MultilineSwitchPreference(
    context: Context,
    attrs: AttributeSet?
) : SwitchPreferenceCompat(context, attrs) {

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)

        (holder.findViewById(android.R.id.title) as? TextView)?.apply {
            setSingleLine(false)
            maxLines = Int.MAX_VALUE
            ellipsize = null
        }
    }
}
