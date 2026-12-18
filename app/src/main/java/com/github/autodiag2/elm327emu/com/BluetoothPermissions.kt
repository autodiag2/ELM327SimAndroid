package com.github.autodiag2.elm327emu.com

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

object BluetoothPermissions {
    fun missing(context: Context, advertising: Boolean): Array<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return emptyArray()

        return buildList {
            add(Manifest.permission.BLUETOOTH_CONNECT)
            if (advertising) add(Manifest.permission.BLUETOOTH_ADVERTISE)
        }.filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            .toTypedArray()
    }
}
