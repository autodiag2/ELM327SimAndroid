package com.github.autodiag2.approuter

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

object AppRouterQrCode {
    fun buildWifiTcpUri(
        ssid: String,
        password: String?,
        host: String,
        port: Int = 35000,
        obdProtocol: String = "auto",
        category: String = "scantool"
    ): String {
        require(ssid.isNotBlank() && ssid.toByteArray(Charsets.UTF_8).size <= 32)
        require(password == null || password.length in 8..63)
        require(host.isNotBlank() && host.length <= 253 && !host.contains(' '))
        require(port in 1..65535)
        require(obdProtocol.matches(Regex("[A-Za-z0-9._-]{1,80}")))
        require(category.matches(Regex("[a-z0-9][a-z0-9._-]{0,63}")))
        val builder = Uri.Builder()
            .scheme("approuter")
            .authority("connect")
            .appendPath("scantool")
            .appendQueryParameter("v", "1")
            .appendQueryParameter("category", category)
            .appendQueryParameter("transport", "wifi")
            .appendQueryParameter("host", host)
            .appendQueryParameter("port", port.toString())
            .appendQueryParameter("ssid", ssid)
            .appendQueryParameter("obdProtocol", obdProtocol)
        password?.let { builder.appendQueryParameter("password", it) }
        return builder.build().toString()
    }

    fun createBitmap(content: String, size: Int = 800): Bitmap {
        require(content.isNotBlank())
        require(size in 128..2048)
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
        return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until size) {
                for (x in 0 until size) {
                    setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
                }
            }
        }
    }
}
