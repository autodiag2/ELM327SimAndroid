package com.github.autodiag2.elm327emu.settings

import android.os.Bundle
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.ImageView
import android.widget.Toast
import com.github.autodiag2.elm327emu.com.LocalHotspotManager
import com.github.autodiag2.elm327emu.com.BLEBridge
import com.github.autodiag2.elm327emu.com.Bridge
import com.github.autodiag2.elm327emu.com.ble.Elm327Service
import com.github.autodiag2.elm327emu.com.ble.TpmsService
import com.github.autodiag2.elm327emu.com.tpms.TpmsManufacturerEncoders
import com.github.autodiag2.elm327emu.com.tpms.TpmsSensorConfiguration
import com.github.autodiag2.elm327emu.settings.generateQrBitmap
import com.github.autodiag2.approuter.AppRouterQrCode
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.log.LogLevel_DEFAULT
import com.github.autodiag2.elm327emu.log.LogRepository
import com.github.autodiag2.elm327emu.MainActivity
import com.github.autodiag2.elm327emu.libautodiag
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.appcompat.widget.SwitchCompat
import androidx.core.widget.doAfterTextChanged
import android.Manifest
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import androidx.core.app.ActivityCompat
import android.os.Handler
import android.os.Looper
import com.github.autodiag2.elm327emu.com.tpms.TeslaTpmsEncoder
import com.github.autodiag2.elm327emu.sim.serial.PREF_CUSTOM_SERIAL_OVERLAY

private const val PREFS = "app_prefs"

private const val PREF_LOG_LEVEL = "log_level"
private const val PREF_LOG_GROUP = "log_exchange_dup_search"
private const val PREF_LOG_GROUP_SEARCH_N = "log_exchange_dup_search_depth"
private const val PREF_LOG_SIGNAL_VALUE = "log_signal_value"

private const val PREF_BT_NAME = "com_bt_name"

private const val NETWORK_BT = 0
private const val NETWORK_BLE = 1
private const val NETWORK_IP = 2
public const val SETTING_DEFAULT_APP_EMU_AUTOSTART = false

data class BleProfile(
    val name: String,
    val service: String,
    val tx: String,
    val rx: String,
    val isCustom: Boolean = false
)
val PREF_BLE_PROFILE = "com_ble_profile"

val PREF_BLE_SERVICE = "com_ble_service"
val PREF_BLE_TX = "com_ble_tx"
val PREF_BLE_RX = "com_ble_rx"

val bleProfiles = listOf(
    BleProfile(
        "Nordic UART Service",
        "6E400001-B5A3-F393-E0A9-E50E24DCCA9E",
        "6E400003-B5A3-F393-E0A9-E50E24DCCA9E",
        "6E400002-B5A3-F393-E0A9-E50E24DCCA9E"
    ),
    BleProfile(
        "Microchip Transparent UART Service",
        "49535343-FE7D-4AE5-8FA9-9FAFD205E455",
        "49535343-1E4D-4BD9-BA61-23C647249616",
        "49535343-8841-43F4-A8D4-ECBE34729BB3"
    ),
    BleProfile(
        "Nexas",
        "0000fff0-0000-1000-8000-00805f9b34fb",
        "0000fff1-0000-1000-8000-00805f9b34fb",
        "0000fff2-0000-1000-8000-00805f9b34fb"
    ),
    BleProfile(
        "Nexas (less common)",
        "000018f0-0000-1000-8000-00805f9b34fb",
        "00002af0-0000-1000-8000-00805f9b34fb",
        "00002af1-0000-1000-8000-00805f9b34fb"
    ),
    BleProfile(
        "Custom",
        "",
        "",
        "",
        isCustom = true
    )
)

class SettingsFragment : PreferenceFragmentCompat() {

    private lateinit var activityMain: MainActivity
    private lateinit var prefs: android.content.SharedPreferences

    private var hotspotManager: LocalHotspotManager? = null

    private companion object {
        const val REQUEST_BLUETOOTH_CONNECT = 1001
    }

    override fun onResume() {
        super.onResume()

        val name = findPreference<androidx.preference.EditTextPreference>("com_bt_name")
            ?: return

        val enabled = activityMain.isPermissionsGranted()

        name.isEnabled = enabled

        if (enabled) {
            name.text = activityMain.service?.btAdapter?.getName() ?: ""
        }
    }

    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?
    ) {
        setPreferencesFromResource(R.xml.settings, rootKey)

        activityMain = requireActivity() as MainActivity
        prefs = activityMain.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        setupLog()
        setupNetwork()
        setupElm()
        setupBluetooth()
        setupBle()
        setupTpms()
        setupWifi()
        setupBtClassic()
    }

    private fun showPairedBluetoothDevices() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ActivityCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.BLUETOOTH_CONNECT
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.BLUETOOTH_CONNECT),
                REQUEST_BLUETOOTH_CONNECT
            )
            return
        }

        val view = layoutInflater.inflate(
            R.layout.settings_bt_classic_paired_devices,
            null
        )

        val list = view.findViewById<LinearLayout>(
            R.id.settings_bt_classic_paired_devices_list
        )

        val duplicateWarning = view.findViewById<TextView>(
            R.id.settings_bt_classic_duplicate_warning
        )

        val pairNew = view.findViewById<Button>(
            R.id.settings_bt_classic_pair_new
        )

        val dialog = AlertDialog.Builder(requireContext())
            .setTitle(R.string.settings_bt_classic_paired_devices)
            .setView(view)
            .setNegativeButton(R.string.settings_bt_classic_close, null)
            .create()

        pairNew.setOnClickListener {
            try {
                activityMain.service?.bridgeOrchestrator?.stopBridges()
                startActivity(
                    Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                )
            } catch (_: Exception) {
            }
        }

        dialog.setOnDismissListener {
            activityMain.scope.launch {
                activityMain.service?.bridgeOrchestrator?.setupBridges()
            }
        }

        dialog.show()
        refreshPairedBluetoothDevices(list, duplicateWarning)

    }

    private fun refreshPairedBluetoothDevices(
        list: LinearLayout,
        duplicateWarning: TextView
    ) {

        list.removeAllViews()

        val adapter = activityMain.service?.btAdapter

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ActivityCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.BLUETOOTH_CONNECT
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val devices = adapter?.bondedDevices?.sortedBy { it.name ?: it.address } ?: emptyList()

        if (devices.isEmpty()) {

            val text = TextView(requireContext())

            text.text = getString(
                R.string.settings_bt_classic_no_paired_devices
            )

            list.addView(text)

            return
        }

        val names = devices.map { device ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                device.alias ?: device.name ?: device.address
            } else {
                device.name ?: device.address
            }
        }

        duplicateWarning.visibility =
            if (names.size != names.distinct().size)
                View.VISIBLE
            else
                View.GONE
                
        for (device in devices) {
            addBluetoothDeviceRow(list, device)
        }
    }

    private fun addBluetoothDeviceRow(
        list: LinearLayout,
        device: BluetoothDevice
    ) {
        val row = layoutInflater.inflate(
            R.layout.settings_bt_devices_item,
            list,
            false
        )

        val ble = row.findViewById<TextView>(
            R.id.settings_bt_device_ble
        )

        val classic = row.findViewById<TextView>(
            R.id.settings_bt_device_classic
        )
        val name = row.findViewById<TextView>(
            R.id.settings_bt_device_name
        )

        val address = row.findViewById<TextView>(
            R.id.settings_bt_device_address
        )

        val status = row.findViewById<TextView>(
            R.id.settings_bt_device_status
        )

        val pairButton = row.findViewById<Button>(
            R.id.settings_bt_device_pair
        )

        val alias =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                device.alias
            } else {
                null
            }
        
        name.text = alias ?: device.name ?: device.address
        address.text = device.address
        status.text = bluetoothDeviceStatus(device)

        val bleSupported: Boolean
        val classicSupported: Boolean

        if (device.bondState != BluetoothDevice.BOND_BONDED) {
            bleSupported = true
            classicSupported = false
        } else {
            when (device.type) {
                BluetoothDevice.DEVICE_TYPE_LE -> {
                    bleSupported = true
                    classicSupported = false
                }

                BluetoothDevice.DEVICE_TYPE_DUAL -> {
                    bleSupported = true
                    classicSupported = true
                }

                BluetoothDevice.DEVICE_TYPE_CLASSIC -> {
                    bleSupported = false
                    classicSupported = true
                }

                else -> {
                    bleSupported = false
                    classicSupported = false
                }
            }
        }

        val attributes = requireContext().theme.obtainStyledAttributes(
            intArrayOf(
                R.attr.colorAccentSuccess,
                R.attr.colorAccentFailed
            )
        )

        val colorSuccess = attributes.getColor(
            0,
            0xff00ff00.toInt()
        )

        val colorFailed = attributes.getColor(
            1,
            0xffff0000.toInt()
        )

        attributes.recycle()

        ble.setTextColor(
            if (bleSupported) colorSuccess else colorFailed
        )

        classic.setTextColor(
            if (classicSupported) colorSuccess else colorFailed
        )

        pairButton.setOnClickListener {
            pairBluetoothDevice(
                device,
                status,
                pairButton
            )
        }

        pairButton.visibility =
            if (device.bondState == BluetoothDevice.BOND_BONDED)
                View.GONE
            else
                View.VISIBLE

        list.addView(row)
    }

    private fun bluetoothDeviceStatus(
        device: BluetoothDevice
    ): String {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ActivityCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.BLUETOOTH_CONNECT
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return getString(R.string.settings_bt_classic_unknown)
        }

        return when (device.bondState) {

            BluetoothDevice.BOND_BONDED ->
                getString(R.string.settings_bt_classic_paired)

            BluetoothDevice.BOND_BONDING ->
                getString(R.string.settings_bt_classic_pairing)

            BluetoothDevice.BOND_NONE ->
                getString(R.string.settings_bt_classic_offline)

            else ->
                getString(R.string.settings_bt_classic_unknown)
        }
    }

    private fun pairBluetoothDevice(
        device: BluetoothDevice,
        status: TextView,
        button: Button
    ) {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ActivityCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.BLUETOOTH_CONNECT
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        button.isEnabled = false

        status.text = getString(
            R.string.settings_bt_classic_pairing
        )

        try {

            if (!device.createBond()) {
                button.isEnabled = true

                status.text = getString(
                    R.string.settings_bt_classic_unknown
                )
            }

        } catch (e: Exception) {

            button.isEnabled = true

            status.text = e.message ?: getString(
                R.string.settings_bt_classic_unknown
            )
        }
    }

    private fun setupLog() {
        val logLevel = findPreference<ListPreference>(PREF_LOG_LEVEL)!!

        val values = LogLevel.values()

        logLevel.entries = values.map { it.name }.toTypedArray()
        logLevel.entryValues = values.map { it.ordinal.toString() }.toTypedArray()
        logLevel.value = prefs.getInt(
            PREF_LOG_LEVEL,
            LogLevel_DEFAULT.ordinal
        ).toString()

        logLevel.setOnPreferenceChangeListener { _, newValue ->
            val value = (newValue as String).toIntOrNull() ?: return@setOnPreferenceChangeListener false

            prefs.edit()
                .putInt(PREF_LOG_LEVEL, value)
                .apply()

            true
        }
        val timestamp = findPreference<SwitchPreferenceCompat>("log_timestamp")!!
        timestamp.isChecked = prefs.getBoolean("log_timestamp", false)
        timestamp.setOnPreferenceChangeListener { _, newValue ->
            prefs.edit()
                .putBoolean("log_timestamp", newValue as Boolean)
                .apply()

            true
        }
        val autostart = findPreference<SwitchPreferenceCompat>("app_emu_autostart")!!
        autostart.isChecked = prefs.getBoolean("app_emu_autostart", SETTING_DEFAULT_APP_EMU_AUTOSTART)
        autostart.setOnPreferenceChangeListener { _, newValue ->
            prefs.edit()
                .putBoolean("app_emu_autostart", newValue as Boolean)
                .apply()

            true
        }
        val group = findPreference<SwitchPreferenceCompat>(PREF_LOG_GROUP)!!

        group.isChecked = prefs.getBoolean(PREF_LOG_GROUP, LogRepository.PREF_LOG_GROUP_DEFAULT)

        group.setOnPreferenceChangeListener { _, newValue ->
            prefs.edit()
                .putBoolean(PREF_LOG_GROUP, newValue as Boolean)
                .apply()

            true
        }

        val depth = findPreference<Preference>(PREF_LOG_GROUP_SEARCH_N)!!

        fun updateDepth() {
            depth.summary = prefs.getInt(
                PREF_LOG_GROUP_SEARCH_N,
                10
            ).toString()
        }

        updateDepth()

        depth.setOnPreferenceClickListener {
            val editText = EditText(requireContext())

            editText.inputType = android.text.InputType.TYPE_CLASS_NUMBER
            editText.setText(
                prefs.getInt(
                    PREF_LOG_GROUP_SEARCH_N,
                    10
                ).toString()
            )

            androidx.appcompat.app.AlertDialog.Builder(requireContext())
                .setTitle(R.string.settings_log_exchange_dup_search_depth)
                .setView(editText)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    val value = editText.text
                        .toString()
                        .toIntOrNull()
                        ?.coerceAtLeast(1)
                        ?: 1

                    prefs.edit()
                        .putInt(PREF_LOG_GROUP_SEARCH_N, value)
                        .apply()

                    updateDepth()
                }
                .show()

            true
        }

        val signal = findPreference<SwitchPreferenceCompat>(PREF_LOG_SIGNAL_VALUE)!!

        signal.isChecked = prefs.getBoolean(
            PREF_LOG_SIGNAL_VALUE,
            true
        )

        signal.setOnPreferenceChangeListener { _, newValue ->
            prefs.edit()
                .putBoolean(
                    PREF_LOG_SIGNAL_VALUE,
                    newValue as Boolean
                )
                .apply()

            true
        }
    }

    private fun setupNetwork() {
        val bridgePreferences = listOf(
            "com_nt_enabled",
            "com_ble_elm_enabled",
            "com_bt_enabled"
        )

        for (key in bridgePreferences) {
            val preference = findPreference<SwitchPreferenceCompat>(key) ?: continue
            if ( key == "com_ble_elm_enabled" ) {
                preference.isChecked = prefs.getBoolean(key, BLEBridge.DEFAULT_ENABLED)
            } else {
                preference.isChecked = prefs.getBoolean(key, Bridge.DEFAULT_ENABLED)
            }

            preference.setOnPreferenceChangeListener { _, newValue ->
                prefs.edit()
                    .putBoolean(key, newValue as Boolean)
                    .apply()

                when(key) {
                    "com_nt_enabled" -> activityMain.service?.bridgeOrchestrator?.setupNetworkBridge()
                    "com_ble_elm_enabled" -> activityMain.service?.bridgeOrchestrator?.setupBleBridge()
                    "com_bt_enabled" -> activityMain.service?.bridgeOrchestrator?.setupBluetoothBridge()
                }

                true
            }
        }
    }

    private fun setupElm() {
        val protocol = findPreference<ListPreference>("protocol")!!

        val protocols = libautodiag.getProtocols()
        val currentProto = libautodiag.getProtocol()

        val offset = 1

        protocol.entries = protocols
        protocol.entryValues = (0 until protocols.size)
            .map { (it + offset).toString() }
            .toTypedArray()

        protocol.setValueIndex(currentProto - offset)

        val index = currentProto - offset

        if (index in protocols.indices) {
            protocol.value = (index + offset).toString()
        }

        protocol.setOnPreferenceChangeListener { _, newValue ->
            libautodiag.setProtocol(
                (newValue as String).toInt()
            )

            true
        }

        val customSerialOverlay =
            findPreference<SwitchPreferenceCompat>(PREF_CUSTOM_SERIAL_OVERLAY)!!
        customSerialOverlay.isChecked =
            prefs.getBoolean(
                PREF_CUSTOM_SERIAL_OVERLAY,
                requireContext().resources.getBoolean(R.bool.elm_custom_serial_overlay_default)
            )
        customSerialOverlay.setOnPreferenceChangeListener { _, newValue ->
            if (newValue is Boolean) {
                prefs.edit()
                    .putBoolean(PREF_CUSTOM_SERIAL_OVERLAY, newValue)
                    .apply()
                activityMain.service?.sim?.customSerialScreen?.updateEmuMode()
            }
            true
        }
    }

    fun setupBluetooth() {
        val name = findPreference<EditTextPreference>(PREF_BT_NAME)!!

        val adapterName =
            if (activityMain.isPermissionsGranted()) {
                activityMain.service?.btAdapter?.getName() ?: ""
            } else {
                getString(R.string.settings_missing_permission)
            }

        name.text = adapterName
        name.isEnabled = activityMain.isPermissionsGranted()

        name.setOnPreferenceClickListener {
            if (!activityMain.isPermissionsGranted()) {
                activityMain.requestPermissions()
                true
            } else {
                false
            }
        }

        name.setOnBindEditTextListener { editText ->
            fun updateNameWarning() {
                val nameSize =
                    editText.text.toString()
                        .toByteArray(Charsets.UTF_8)
                        .size

                if (nameSize > BLEBridge.getScanResponseAvailableSpace) {
                    editText.error = getString(R.string.settings_bluetooth_le_name_too_large_warning, BLEBridge.getScanResponseAvailableSpace)
                } else {
                    editText.error = null
                }
            }

            editText.doAfterTextChanged {
                updateNameWarning()
            }

            updateNameWarning()
        }

        name.setOnPreferenceChangeListener { _, newValue ->
            val newName = (newValue as String).trim()

            if (newName.isEmpty()) {
                false
            } else {
                prefs.edit()
                    .putString(PREF_BT_NAME, newName)
                    .apply()
                activityMain.service?.btAdapter?.setName(newName)
                activityMain.service?.bridgeOrchestrator?.setupBleBridge()
                activityMain.service?.bridgeOrchestrator?.setupBluetoothBridge()

                true
            }
        }
    }

    private fun setupTpms() {
        val configure = findPreference<Preference>("settings_tpms_sensor_configure")!!
        val profile = findPreference<ListPreference>("com_ble_tpms_type")!!
        val teslaPosition = findPreference<ListPreference>("com_ble_tpms_tesla_position")!!
        val tpmsEnabled = findPreference<SwitchPreferenceCompat>("com_ble_tpms_enabled")!!
        if (!prefs.contains(TpmsManufacturerEncoders.PREF_ENABLED)) {
            tpmsEnabled.isChecked = TpmsService.DEFAULT_ENABLED
        }
        if (!prefs.contains(TpmsManufacturerEncoders.PREF_TYPE)) {
            profile.value = TpmsService.DEFAULT_MANUFACTURER
        }
        configure.setOnPreferenceClickListener {
            TpmsSensorConfigurationDialog(context!!, prefs, {
                activityMain.service?.bridgeOrchestrator?.bleBridge?.updateTpmsSensorConfiguration()
            }).show()
            true
        }
        val restartBleBridge = {
            Handler(Looper.getMainLooper()).post {
                activityMain.service?.bridgeOrchestrator?.setupBleBridge()
            }
        }

        teslaPosition.value = prefs.getString(TeslaTpmsEncoder.PREF_POSITION, "FL")
        teslaPosition.isVisible = profile.value == "tesla_ble"

        profile.setOnPreferenceChangeListener { _, newValue ->
            prefs.edit()
                .putString(TpmsManufacturerEncoders.PREF_TYPE, newValue as String)
                .apply()
            teslaPosition.isVisible = newValue == "tesla_ble"
            restartBleBridge()
            true
        }

        teslaPosition.setOnPreferenceChangeListener { _, newValue ->
            prefs.edit()
                .putString(TeslaTpmsEncoder.PREF_POSITION, newValue as String)
                .apply()
            restartBleBridge()
            true
        }

        tpmsEnabled.setOnPreferenceChangeListener { _, newState ->
            if (newState is Boolean) {
                prefs.edit().putBoolean(TpmsManufacturerEncoders.PREF_ENABLED, newState).apply()
                restartBleBridge()
            }
            true
        }
    }

    private fun setupBle() {
        val profile = findPreference<ListPreference>("ble_profile")!!
        val custom = findPreference<Preference>("ble_custom")!!

        profile.entries = bleProfiles
            .map { it.name }
            .toTypedArray()

        profile.entryValues = bleProfiles
            .indices
            .map { it.toString() }
            .toTypedArray()

        val savedProfile = prefs.getInt(
            PREF_BLE_PROFILE,
            0
        )

        profile.value = savedProfile.toString()

        updateBleCustomSummary()

        profile.setOnPreferenceChangeListener { _, newValue ->
            val pos = (newValue as String).toInt()

            prefs.edit()
                .putInt(PREF_BLE_PROFILE, pos)
                .apply()

            val selected = bleProfiles[pos]


            prefs.edit()
                .putString(PREF_BLE_SERVICE, selected.service)
                .putString(PREF_BLE_TX, selected.tx)
                .putString(PREF_BLE_RX, selected.rx)
                .apply()

            activityMain.service?.bridgeOrchestrator?.setupBleBridge()
            updateBleCustomSummary()

            true
        }

        custom.setOnPreferenceClickListener {
            showBleCustomDialog()
            true
        }
    }

    private fun updateBleCustomSummary() {
        val custom = findPreference<Preference>("ble_custom")!!

        val service = prefs.getString(PREF_BLE_SERVICE, Elm327Service.DEFAULT_UUID_SERVICE) ?: Elm327Service.DEFAULT_UUID_SERVICE
        val tx = prefs.getString(PREF_BLE_TX, Elm327Service.DEFAULT_UUID_TX) ?: Elm327Service.DEFAULT_UUID_TX
        val rx = prefs.getString(PREF_BLE_RX, Elm327Service.DEFAULT_UUID_RX) ?: Elm327Service.DEFAULT_UUID_RX

        custom.summary = listOf(
            service,
            tx,
            rx
        ).filter {
            it.isNotEmpty()
        }.joinToString("\n")
    }

    private fun showBleCustomDialog() {
        val container = layoutInflater.inflate(
            R.layout.dialog_ble_custom,
            null
        )

        val service = container.findViewById<EditText>(R.id.ble_service)
        val tx = container.findViewById<EditText>(R.id.ble_tx)
        val rx = container.findViewById<EditText>(R.id.ble_rx)

        service.setText(
            prefs.getString(PREF_BLE_SERVICE, Elm327Service.DEFAULT_UUID_SERVICE)
        )

        tx.setText(
            prefs.getString(PREF_BLE_TX, Elm327Service.DEFAULT_UUID_TX)
        )

        rx.setText(
            prefs.getString(PREF_BLE_RX, Elm327Service.DEFAULT_UUID_RX)
        )

        androidx.appcompat.app.AlertDialog.Builder(requireContext())
            .setTitle(R.string.settings_ble_profiles_title)
            .setView(container)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                prefs.edit()
                    .putInt(
                        PREF_BLE_PROFILE,
                        bleProfiles.lastIndex
                    )
                    .putString(
                        PREF_BLE_SERVICE,
                        service.text.toString().trim()
                    )
                    .putString(
                        PREF_BLE_TX,
                        tx.text.toString().trim()
                    )
                    .putString(
                        PREF_BLE_RX,
                        rx.text.toString().trim()
                    )
                    .apply()

                findPreference<ListPreference>("ble_profile")!!
                    .value = bleProfiles.lastIndex.toString()

                updateBleCustomSummary()
                activityMain.service?.bridgeOrchestrator?.setupBleBridge()
            }
            .show()
    }

    private fun setupBtClassic() {
        findPreference<Preference>("bt_classic_ensure_device_paired")?.setOnPreferenceClickListener {
            showPairedBluetoothDevices()
            true
        }
    }

    private fun generateAppRouterQrCode(
        ssid: String,
        password: String?,
        appRouterQr: AppRouterQrCodePreference
    ) {
        val context = requireContext().applicationContext
        activityMain.lifecycleScope.launch {
            val ipResult = withContext(Dispatchers.IO) {
                LocalHotspotManager.findHotspotIp(true, context)
            }
            if (!isAdded) return@launch

            val detectedIp = (ipResult as? LocalHotspotManager.HotspotIpResult.Success)?.ip
            val detectedPort = activityMain.service?.bridgeOrchestrator?.ntBridge?.boundPort
            val host = detectedIp ?: "192.168.43.1"
            val port = detectedPort ?: 35000

            try {
                val protocolName = when (libautodiag.getProtocol()) {
                    1 -> "auto"
                    2 -> "sae-j1850-pwm"
                    3 -> "sae-j1850-vpw"
                    4 -> "iso9141-2"
                    5 -> "iso14230-4-5baud"
                    6 -> "iso14230-4-fast"
                    7 -> "iso15765-4-can-11bit-500k"
                    8 -> "iso15765-4-can-29bit-500k"
                    9 -> "iso15765-4-can-11bit-250k"
                    10 -> "iso15765-4-can-29bit-250k"
                    else -> "user-defined"
                }
                val uri = AppRouterQrCode.buildWifiTcpUri(
                    ssid = ssid,
                    password = password?.takeIf { it.isNotBlank() },
                    host = host,
                    port = port,
                    obdProtocol = protocolName
                )
                appRouterQr.setQrCode(AppRouterQrCode.createBitmap(uri))
                if (detectedIp == null || detectedPort == null) {
                    Toast.makeText(
                        requireContext(),
                        "QR generated with placeholder address $host:$port. Verify the IP and port for your hotspot and TCP bridge.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (error: Exception) {
                appRouterQr.setQrCode(null)
                Toast.makeText(
                    requireContext(),
                    error.message ?: "Could not generate AppRouter QR code.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun showSystemManagedHotspotCredentialsDialog(
        appRouterQr: AppRouterQrCodePreference
    ) {
        val density = resources.displayMetrics.density
        val container = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                (24 * density).toInt(),
                (8 * density).toInt(),
                (24 * density).toInt(),
                0
            )
        }
        val ssid = EditText(requireContext()).apply {
            hint = "Hotspot SSID"
            inputType = android.text.InputType.TYPE_CLASS_TEXT
        }
        val password = EditText(requireContext()).apply {
            hint = "Hotspot password (leave empty for an open network)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        container.addView(
            ssid,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        container.addView(
            password,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        AlertDialog.Builder(requireContext())
            .setTitle("Use system-managed hotspot")
            .setMessage("Make sure the Android hotspot is already enabled. Enter the credentials shown in Android hotspot settings.")
            .setView(container)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("Generate") { _, _ ->
                val ssidValue = ssid.text.toString().trim()
                val passwordValue = password.text.toString().takeIf { it.isNotBlank() }
                if (ssidValue.isBlank()) {
                    Toast.makeText(requireContext(), "Hotspot SSID is required.", Toast.LENGTH_LONG).show()
                } else {
                    generateAppRouterQrCode(ssidValue, passwordValue, appRouterQr)
                }
            }
            .show()
    }

    private fun setupWifi() {
        val hotspot = findPreference<Preference>("wifi_hotspot")!!
        val qr = findPreference<WifiQrCodePreference>("wifi_qrcode")!!
        val ip_addr = findPreference<Preference>("wifi_ip_addr")!!
        val generateAppRouterQr = findPreference<Preference>("generate")!!
        val appRouterQr = findPreference<AppRouterQrCodePreference>("approuter_qrcode")!!

        hotspot.setOnPreferenceClickListener {
            if (hotspotManager == null) {
                hotspotManager = LocalHotspotManager(activityMain).apply {
                    onHotspotStopped = {
                        if (isAdded) {
                            appRouterQr.setQrCode(null)
                            qr.setQrCode(null)
                            hotspot.summary = getString(R.string.settings_wifi_hotspot_not_started)
                        }
                    }
                }
            }

            hotspotManager?.start(
                onStarted = { info ->
                    appRouterQr.setQrCode(null)
                    activityMain.appendLog(
                        getString(
                            R.string.log_wifi_hotspot_started,
                            info.ssid,
                            info.password
                        ),
                        LogLevel.INFO
                    )

                    hotspot.summary = getString(
                        R.string.log_wifi_hotspot_started,
                        info.ssid,
                        info.password
                    )

                    qr.setQrCode(info.wifiQr.length.let { len ->
                        if (len > 0) {
                            generateQrBitmap(info.wifiQr)
                        } else {
                            null
                        }
                    })

                },
                onFailed = { _, reasonStr ->
                    appRouterQr.setQrCode(null)
                    activityMain.appendLog(
                        reasonStr,
                        LogLevel.ERROR
                    )

                    hotspot.summary = getString(
                        R.string.settings_wifi_hotspot_summary_error,
                        reasonStr
                    )
                    qr.setQrCode(null)
                }
            )

            true
        }

        generateAppRouterQr.setOnPreferenceClickListener {
            appRouterQr.setQrCode(null)
            val manager = hotspotManager ?: LocalHotspotManager(activityMain)
            val info = manager.currentInfo ?: manager.getSystemManagedHotspotInfo()
            if (info != null) {
                generateAppRouterQrCode(info.ssid, info.password, appRouterQr)
            } else {
                showSystemManagedHotspotCredentialsDialog(appRouterQr)
            }
            true
        }

        ip_addr.setOnPreferenceClickListener {
            val context = requireContext().applicationContext
            activityMain.lifecycleScope.launch(Dispatchers.IO) {
                val result = LocalHotspotManager.findHotspotIp(true, context)

                withContext(Dispatchers.Main) {
                    ip_addr.summary = when (result) {
                        is LocalHotspotManager.HotspotIpResult.Success ->
                            getString(
                                R.string.settings_wifi_hotspot_gatewayIp,
                                result.ip
                            )

                        is LocalHotspotManager.HotspotIpResult.NoApInterface ->
                            getString(
                                R.string.settings_wifi_hotspot_gatewayIp_error,
                                getString(
                                    R.string.settings_wifi_hotspot_gatewayIp_error_no_ap_interface
                                )
                            )

                        is LocalHotspotManager.HotspotIpResult.MultipleApInterfaces ->
                            getString(
                                R.string.settings_wifi_hotspot_gatewayIp_error,
                                getString(
                                    R.string.settings_wifi_hotspot_gatewayIp_error_multiple_ap_interfaces,
                                    result.interfaces.joinToString(", ")
                                )
                            )

                        is LocalHotspotManager.HotspotIpResult.Exception ->
                            getString(
                                R.string.settings_wifi_hotspot_gatewayIp_error,
                                result.cause.message ?: "Unknown error"
                            )

                        is LocalHotspotManager.HotspotIpResult.NoRootInstalled ->
                            getString(
                                R.string.settings_wifi_hotspot_gatewayIp_error_no_root
                            )

                        is LocalHotspotManager.HotspotIpResult.RootPermissionDenied ->
                            getString(
                                R.string.settings_wifi_hotspot_gatewayIp_error_root_denied
                            )
                    }
                }
            }

            true
        }

    }
}