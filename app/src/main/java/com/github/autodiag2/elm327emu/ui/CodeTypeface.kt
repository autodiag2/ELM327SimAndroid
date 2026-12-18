package com.github.autodiag2.elm327emu.ui

import android.content.Context
import android.graphics.Typeface

/** Anonymous Pro has a slashed zero and works on all supported Android versions. */
object CodeTypeface {
    private var regularTypeface: Typeface? = null
    private var boldTypeface: Typeface? = null

    @Synchronized
    fun regular(context: Context): Typeface =
        regularTypeface ?: Typeface.createFromAsset(context.assets, "fonts/anonymous_pro_regular.ttf")
            .also { regularTypeface = it }

    @Synchronized
    fun bold(context: Context): Typeface =
        boldTypeface ?: Typeface.createFromAsset(context.assets, "fonts/anonymous_pro_bold.ttf")
            .also { boldTypeface = it }
}
