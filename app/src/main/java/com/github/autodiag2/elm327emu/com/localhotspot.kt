package com.github.autodiag2.elm327emu.com

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import com.github.autodiag2.elm327emu.MainActivity
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.R
import android.net.wifi.SoftApConfiguration
import android.net.wifi.WifiManager
import android.net.wifi.WifiSsid
import java.io.IOException
import android.location.LocationManager
import android.provider.Settings
import android.content.Intent

public class LocalHotspotManager(
    private val activity: MainActivity
) {
    private val wifiManager =
        activity.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null

    data class HotspotInfo(
        val ssid: String,
        val password: String?,
        val wifiQr: String
    )

    sealed class RootStatus {
        object Granted : RootStatus()
        object NoRootInstalled : RootStatus()
        object PermissionDenied : RootStatus()
    }

    sealed class HotspotIpResult {
        data class Success(
            val interfaceName: String,
            val ip: String
        ) : HotspotIpResult()

        object NoApInterface : HotspotIpResult()

        object NoRootInstalled : HotspotIpResult()

        object RootPermissionDenied : HotspotIpResult()

        data class MultipleApInterfaces(
            val interfaces: List<String>
        ) : HotspotIpResult()

        data class Exception(
            val cause: Throwable
        ) : HotspotIpResult()
    }

    fun findHotspotIp(
        preferCommonIp: Boolean = false,
        context: Context? = null
    ): HotspotIpResult {
        reservation?.let {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                findLocalOnlyHotspotIp(it, preferCommonIp)?.let { result -> return result }
            }
        }
        return Companion.findHotspotIp(preferCommonIp, context)
    }

    companion object {
        fun getRootStatus(): RootStatus {
            val process = try {
                ProcessBuilder(
                    "su",
                    "-c",
                    "id"
                ).redirectErrorStream(true).start()
            } catch (_: IOException) {
                return RootStatus.NoRootInstalled
            }

            return try {
                val output = process.inputStream.bufferedReader().use { it.readText() }

                process.waitFor()

                if (process.exitValue() == 0 && output.contains("uid=0"))
                    RootStatus.Granted
                else
                    RootStatus.PermissionDenied
            } catch (_: Throwable) {
                RootStatus.PermissionDenied
            }
        }

        private fun runRoot(cmd: String): Boolean =
            try {
                val process = ProcessBuilder(
                    "su",
                    "-c",
                    cmd
                ).redirectErrorStream(true).start()

                process.waitFor()

                process.exitValue() == 0
            } catch (_: Throwable) {
                false
            }

        fun addIpAlias(
            iface: String,
            cidr: String
        ): Boolean =
            runRoot(
                "ip addr show dev $iface | grep -qw '${cidr.substringBefore("/")}' || " +
                        "ip addr add $cidr dev $iface"
            )

        fun removeIpAlias(
            iface: String,
            cidr: String
        ): Boolean =
            runRoot(
                "ip addr del $cidr dev $iface >/dev/null 2>&1 || true"
            )

        fun addCommonElmAliases(): List<Pair<String, Boolean>> {
            if (getRootStatus() != RootStatus.Granted) {
                return emptyList()
            }

            val hotspot = findHotspotIp()

            if (hotspot !is HotspotIpResult.Success) {
                return emptyList()
            }

            val aliases = listOf(
                "192.168.0.10/24",
                "192.168.0.123/24",
                "192.168.1.10/24",
                "192.168.1.123/24"
            )

            return aliases.map {
                it.substringBefore("/") to addIpAlias(
                    hotspot.interfaceName,
                    it
                )
            }
        }

        fun removeCommonElmAliases(): Boolean {
            if (getRootStatus() != RootStatus.Granted) {
                return false
            }

            val hotspot = findHotspotIp()

            if (hotspot !is HotspotIpResult.Success) {
                return false
            }

            listOf(
                "192.168.0.10/24",
                "192.168.0.123/24",
                "192.168.1.10/24",
                "192.168.1.123/24"
            ).forEach {
                removeIpAlias(
                    hotspot.interfaceName,
                    it
                )
            }
            return true
        }
        @RequiresApi(Build.VERSION_CODES.O)
        private fun findLocalOnlyHotspotIp(
            reservation: WifiManager.LocalOnlyHotspotReservation,
            preferCommonIp: Boolean
        ): HotspotIpResult? {
            try {
                val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
                    .filter { it.isUp && !it.isLoopback }
                    .mapNotNull { networkInterface ->
                        val addresses = Collections.list(networkInterface.inetAddresses)
                            .filterIsInstance<Inet4Address>()
                            .filter {
                                it.isSiteLocalAddress && !it.isLoopbackAddress && !it.isLinkLocalAddress
                            }
                            .mapNotNull { it.hostAddress }
                            .distinct()
                        if (addresses.isEmpty()) null else networkInterface.name to addresses
                    }
                val apInterfaces = interfaces.filter { (name, _) ->
                    val normalized = name.lowercase()
                    normalized.startsWith("ap") || normalized.contains("softap") || normalized.startsWith("swlan")
                }.ifEmpty {
                    interfaces.filter { (name, _) -> name.lowercase().startsWith("wlan") }
                }
                if (apInterfaces.size == 1) {
                    val (interfaceName, addresses) = apInterfaces.first()
                    val commonIps = listOf(
                        "192.168.0.10",
                        "192.168.0.123",
                        "192.168.1.10",
                        "192.168.1.123"
                    )
                    val ip = if (preferCommonIp) {
                        commonIps.firstOrNull { it in addresses } ?: addresses.first()
                    } else {
                        addresses.first()
                    }
                    return HotspotIpResult.Success(interfaceName, ip)
                }
                if (apInterfaces.size > 1) {
                    return HotspotIpResult.MultipleApInterfaces(apInterfaces.map { it.first })
                }
                return HotspotIpResult.NoApInterface
            } catch (e: Throwable) {
                return HotspotIpResult.Exception(e)
            }
        }

        @RequiresApi(35)
        private fun findPublicHotspotIp(context: Context, preferCommonIp: Boolean): HotspotIpResult? {
            val connectivityManager =
                context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val callbackThread = HandlerThread("HotspotNetworkDiscovery").apply { start() }
            val candidates = linkedMapOf<Network, Pair<String, List<String>>>()
            val lock = Any()
            val firstCandidate = CountDownLatch(1)
            val callback = object : ConnectivityManager.NetworkCallback() {
                private fun update(network: Network) {
                    val capabilities = connectivityManager.getNetworkCapabilities(network)
                        ?: return
                    if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_LOCAL_NETWORK)
                    ) {
                        synchronized(lock) {
                            candidates.remove(network)
                        }
                        return
                    }

                    val properties = connectivityManager.getLinkProperties(network)
                        ?: return
                    val interfaceName = properties.interfaceName ?: return
                    val addresses = properties.linkAddresses.mapNotNull { linkAddress ->
                        (linkAddress.address as? Inet4Address)?.takeIf {
                            !it.isLoopbackAddress && !it.isLinkLocalAddress
                        }?.hostAddress
                    }.distinct()

                    synchronized(lock) {
                        if (addresses.isEmpty()) {
                            candidates.remove(network)
                        } else {
                            candidates[network] = interfaceName to addresses
                        }
                    }
                    if (addresses.isNotEmpty()) {
                        firstCandidate.countDown()
                    }
                }

                override fun onAvailable(network: Network) {
                    update(network)
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    networkCapabilities: NetworkCapabilities
                ) {
                    update(network)
                }

                override fun onLinkPropertiesChanged(
                    network: Network,
                    linkProperties: android.net.LinkProperties
                ) {
                    update(network)
                }

                override fun onLost(network: Network) {
                    synchronized(lock) {
                        candidates.remove(network)
                    }
                }
            }

            try {
                val request = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_LOCAL_NETWORK)
                    .setIncludeOtherUidNetworks(true)
                    .build()
                connectivityManager.registerNetworkCallback(
                    request,
                    callback,
                    Handler(callbackThread.looper)
                )
                firstCandidate.await(500, TimeUnit.MILLISECONDS)
                Thread.sleep(100)

                val matches = synchronized(lock) { candidates.values.toList() }
                if (matches.size == 1) {
                    val (interfaceName, addresses) = matches.first()
                    val commonIps = listOf(
                        "192.168.0.10",
                        "192.168.0.123",
                        "192.168.1.10",
                        "192.168.1.123"
                    )
                    val ip = if (preferCommonIp) {
                        commonIps.firstOrNull { it in addresses } ?: addresses.first()
                    } else {
                        addresses.first()
                    }
                    return HotspotIpResult.Success(interfaceName, ip)
                }

                if (matches.size > 1) {
                    return HotspotIpResult.MultipleApInterfaces(matches.map { it.first })
                }
            } catch (_: Throwable) {
            } finally {
                runCatching { connectivityManager.unregisterNetworkCallback(callback) }
                callbackThread.quitSafely()
            }

            return null
        }

        fun findHotspotIp(
            preferCommonIp: Boolean = false,
            context: Context? = null
        ): HotspotIpResult {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                    context?.let { appContext ->
                        findPublicHotspotIp(appContext.applicationContext, preferCommonIp)?.let { return it }
                    }
                }

                when (getRootStatus()) {
                    RootStatus.NoRootInstalled -> return HotspotIpResult.NoRootInstalled
                    RootStatus.PermissionDenied -> return HotspotIpResult.RootPermissionDenied
                    RootStatus.Granted -> {}
                }

                val ifaceProcess = ProcessBuilder(
                    "su",
                    "-c",
                    "iw dev | awk '/Interface/{i=$2}/type AP/{print i}'"
                ).redirectErrorStream(true).start()

                val interfaces = ifaceProcess.inputStream.bufferedReader().useLines { lines ->
                    lines.map(String::trim).filter(String::isNotEmpty).distinct().toList()
                }
                ifaceProcess.waitFor()

                when {
                    interfaces.isEmpty() -> return HotspotIpResult.NoApInterface
                    interfaces.size > 1 -> return HotspotIpResult.MultipleApInterfaces(interfaces)
                }

                val iface = interfaces.first()
                val ipProcess = ProcessBuilder(
                    "su",
                    "-c",
                    "ip -4 -o addr show dev $iface"
                ).redirectErrorStream(true).start()
                val output = ipProcess.inputStream.bufferedReader().use { it.readText() }
                ipProcess.waitFor()
                val addresses = Regex("""inet\s+(\d+\.\d+\.\d+\.\d+)""")
                    .findAll(output)
                    .map { it.groupValues[1] }
                    .toSet()
                val commonIps = listOf(
                    "192.168.0.10",
                    "192.168.0.123",
                    "192.168.1.10",
                    "192.168.1.123"
                )
                val ip = if (preferCommonIp) {
                    commonIps.firstOrNull { it in addresses } ?: addresses.firstOrNull()
                } else {
                    addresses.firstOrNull()
                } ?: return HotspotIpResult.NoApInterface

                return HotspotIpResult.Success(iface, ip)
            } catch (e: Throwable) {
                return HotspotIpResult.Exception(e)
            }
        }
    }
    private var _hotspotInfo: HotspotInfo? = null

    fun getString(resId: Int, vararg formatArgs: Any?): String {
        return activity.getString(resId, *formatArgs.map { it ?: "" }.toTypedArray())
    }

    fun ensureHotspotPermission(onGranted: (Boolean) -> Unit) {
        val permission =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                Manifest.permission.NEARBY_WIFI_DEVICES
            else
                Manifest.permission.ACCESS_FINE_LOCATION

        if (ContextCompat.checkSelfPermission(activity, permission)
            == PackageManager.PERMISSION_GRANTED
        ) {
            onGranted(true)
        } else {
            activity.requestNearbyWifiPermission(onGranted)
        }
    }

    fun isLocationEnabled(context: Context): Boolean {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lm.isLocationEnabled
        } else {
            @Suppress("DEPRECATION")
            Settings.Secure.getInt(
                context.contentResolver,
                Settings.Secure.LOCATION_MODE,
                Settings.Secure.LOCATION_MODE_OFF
            ) != Settings.Secure.LOCATION_MODE_OFF
        }
    }

    fun start(
        onStarted: (HotspotInfo) -> Unit,
        onFailed: (Int, String) -> Unit
    ) {
        _hotspotInfo?.let {
            onStarted(it)
            return
        }
        ensureHotspotPermission { granted ->
            if (!granted) {
                onFailed(-1, getString(R.string.log_wifi_error_missing_permission))
                return@ensureHotspotPermission
            }
            if (!isLocationEnabled(activity)) {
                onFailed(-1, getString(R.string.log_wifi_error_location_not_enabled))
                val intent = Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                activity.startActivity(intent)
                return@ensureHotspotPermission
            }

            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                startInternalApi26Lower(onStarted, onFailed)
            } else {
                startInternalApi26(onStarted, onFailed)
            }
        }
    }

    fun startInternalApi26Lower(
        onStarted: (HotspotInfo) -> Unit,
        onFailed: (Int, String) -> Unit
    ) {
        onFailed(-1, getString(R.string.log_wifi_error_not_supported))
    }

    @RequiresApi(Build.VERSION_CODES.O)
    fun startInternalApi26(
        onStarted: (HotspotInfo) -> Unit,
        onFailed: (Int, String) -> Unit
    ) {
        try {
            wifiManager.startLocalOnlyHotspot(
                object : WifiManager.LocalOnlyHotspotCallback() {

                    override fun onStarted(res: WifiManager.LocalOnlyHotspotReservation) {
                        reservation = res

                        val ssid: String
                        val password: String

                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            val cfg = res.softApConfiguration

                            ssid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                cfg.wifiSsid?.toString() ?: ""
                            } else {
                                @Suppress("DEPRECATION")
                                cfg.ssid ?: ""
                            }.replace("\"", "")

                            password = cfg.passphrase ?: ""
                        } else {
                            @Suppress("DEPRECATION")
                            val cfg = res.wifiConfiguration

                            @Suppress("DEPRECATION")
                            ssid = (cfg?.SSID ?: "").replace("\"", "")

                            @Suppress("DEPRECATION")
                            password = cfg?.preSharedKey ?: ""
                        }

                        val qr = buildWifiQr(ssid, password)

                        _hotspotInfo = HotspotInfo(
                            ssid = ssid,
                            password = password,
                            wifiQr = qr
                        )

                        addCommonElmAliases()

                        onStarted(_hotspotInfo!!)
                    }

                    override fun onStopped() {
                        reservation = null
                        removeCommonElmAliases()
                    }

                    override fun onFailed(reason: Int) {
                        val reasonStr = when (reason) {
                            WifiManager.LocalOnlyHotspotCallback.ERROR_NO_CHANNEL ->
                                getString(R.string.log_wifi_error_no_channel)

                            WifiManager.LocalOnlyHotspotCallback.ERROR_GENERIC ->
                                getString(R.string.log_wifi_error_generic)

                            WifiManager.LocalOnlyHotspotCallback.ERROR_INCOMPATIBLE_MODE ->
                                getString(R.string.log_wifi_error_incompatible_mode)

                            else ->
                                getString(R.string.log_wifi_error_unknown, reason)
                        }

                        onFailed(reason, reasonStr)
                    }
                },
                null
            )
        } catch (e: IllegalStateException) {
            if (e.message?.contains("active LocalOnlyHotspot request", ignoreCase = true) == true) {
                onFailed(
                    WifiManager.LocalOnlyHotspotCallback.ERROR_GENERIC,
                    getString(R.string.log_wifi_reservation_lost)
                )
            } else {
                throw e
            }
        }
    }

    fun stop() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) reservation?.close()
        reservation = null
    }

    private fun buildWifiQr(
        ssid: String,
        password: String?
    ): String {
        return if (password.isNullOrEmpty()) {
            "WIFI:T:nopass;S:${escape(ssid)};;"
        } else {
            "WIFI:T:WPA;S:${escape(ssid)};P:${escape(password)};;"
        }
    }

    private fun escape(s: String): String {
        return s
            .replace("\\", "\\\\")
            .replace(";", "\\;")
            .replace(",", "\\,")
            .replace(":", "\\:")
            .replace("\"", "\\\"")
    }

}
