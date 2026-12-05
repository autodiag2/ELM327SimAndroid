package com.github.autodiag2.approuter.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.UUID

data class AppRouterTransport(
    val type: String,
    val host: String? = null,
    val port: Int? = null,
    val mac: String? = null,
    val serviceUuid: String? = null,
    val characteristicUuid: String? = null,
    val ssid: String? = null,
    val password: String? = null
)

data class AppRouterObdSettings(
    val protocol: String,
    val header: String? = null,
    val canRxId: String? = null,
    val canTxId: String? = null
)

data class AppRouterPayload(
    val version: Int,
    val category: String,
    val transport: AppRouterTransport,
    val obd: AppRouterObdSettings,
    val targetAppId: String? = null
)

abstract class AppRouterReceiver : BroadcastReceiver() {
    final override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_CONNECT || Build.VERSION.SDK_INT < 19) return
        val uid = getSendingUid()
        if (uid < 0 || APP_ROUTER_PACKAGE !in (context.packageManager.getPackagesForUid(uid) ?: return)) return
        val extras = intent.extras ?: return
        val payload = try {
            AppRouterPayload(
                version = extras.getInt(EXTRA_VERSION, -1),
                category = extras.getString(EXTRA_CATEGORY) ?: return,
                transport = AppRouterTransport(
                    type = extras.getString(EXTRA_TRANSPORT_TYPE) ?: return,
                    host = extras.getString(EXTRA_HOST),
                    port = if (extras.containsKey(EXTRA_PORT)) extras.getInt(EXTRA_PORT) else null,
                    mac = extras.getString(EXTRA_MAC),
                    serviceUuid = extras.getString(EXTRA_SERVICE_UUID),
                    characteristicUuid = extras.getString(EXTRA_CHARACTERISTIC_UUID),
                    ssid = extras.getString(EXTRA_SSID),
                    password = extras.getString(EXTRA_PASSWORD)
                ),
                obd = AppRouterObdSettings(
                    protocol = extras.getString(EXTRA_OBD_PROTOCOL) ?: return,
                    header = extras.getString(EXTRA_OBD_HEADER),
                    canRxId = extras.getString(EXTRA_OBD_CAN_RX_ID),
                    canTxId = extras.getString(EXTRA_OBD_CAN_TX_ID)
                ),
                targetAppId = extras.getString(EXTRA_TARGET_APP_ID)
            ).also(::validate)
        } catch (_: Exception) {
            return
        }
        onConnect(context, payload)
    }

    protected abstract fun onConnect(context: Context, payload: AppRouterPayload)

    private fun validate(payload: AppRouterPayload) {
        require(payload.version == 1)
        require(payload.category.matches(Regex("[a-z0-9][a-z0-9._-]{0,63}")))
        require(payload.obd.protocol.matches(Regex("[A-Za-z0-9._-]{1,80}")))
        when (payload.transport.type) {
            "wifi" -> {
                require(!payload.transport.host.isNullOrBlank())
                require(payload.transport.port in 1..65535)
                require(payload.transport.ssid == null || payload.transport.ssid.length in 1..32)
                require(payload.transport.password == null || payload.transport.password.length in 8..63)
            }
            "bluetooth", "ble" -> require(
                payload.transport.mac?.matches(Regex("(?i)^([0-9a-f]{2}:){5}[0-9a-f]{2}$")) == true
            )
            else -> throw IllegalArgumentException("Unsupported transport")
        }
        require((payload.transport.ssid == null) == (payload.transport.password == null))
        listOfNotNull(payload.transport.serviceUuid, payload.transport.characteristicUuid).forEach {
            UUID.fromString(it)
        }
    }

    companion object {
        const val ACTION_CONNECT = "com.github.autodiag2.approuter.action.CONNECT"
        const val APP_ROUTER_PACKAGE = "org.autodiag.approuter"
        const val EXTRA_VERSION = "version"
        const val EXTRA_CATEGORY = "category"
        const val EXTRA_TRANSPORT_TYPE = "transport.type"
        const val EXTRA_HOST = "transport.host"
        const val EXTRA_PORT = "transport.port"
        const val EXTRA_MAC = "transport.mac"
        const val EXTRA_SERVICE_UUID = "transport.serviceUuid"
        const val EXTRA_CHARACTERISTIC_UUID = "transport.characteristicUuid"
        const val EXTRA_SSID = "transport.ssid"
        const val EXTRA_PASSWORD = "transport.password"
        const val EXTRA_OBD_PROTOCOL = "obd.protocol"
        const val EXTRA_OBD_HEADER = "obd.header"
        const val EXTRA_OBD_CAN_RX_ID = "obd.canRxId"
        const val EXTRA_OBD_CAN_TX_ID = "obd.canTxId"
        const val EXTRA_TARGET_APP_ID = "targetAppId"
    }
}
