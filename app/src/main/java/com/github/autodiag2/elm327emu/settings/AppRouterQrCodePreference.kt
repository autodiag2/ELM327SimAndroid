package com.github.autodiag2.elm327emu.settings

import android.content.Context
import android.graphics.Bitmap
import android.util.AttributeSet
import android.widget.ImageView
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.github.autodiag2.approuter.AppRouterQrCode
import com.github.autodiag2.elm327emu.R

class AppRouterQrCodePreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : Preference(context, attrs) {

    private var qrBitmap: Bitmap? = null
    private val blurredPlaceholder: Bitmap by lazy {
        val source = AppRouterQrCode.createBitmap("approuter://connect/scantool?preview=blurred", 256)
        val reduced = Bitmap.createScaledBitmap(source, 18, 18, false)
        Bitmap.createScaledBitmap(reduced, 512, 512, true)
    }

    init {
        layoutResource = R.layout.preference_approuter_qrcode
        isSelectable = false
    }

    fun setQrCode(bitmap: Bitmap?) {
        qrBitmap = bitmap
        notifyChanged()
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val image = holder.findViewById(R.id.approuter_qrcode_image) as ImageView
        image.setImageBitmap(qrBitmap ?: blurredPlaceholder)
    }
}
