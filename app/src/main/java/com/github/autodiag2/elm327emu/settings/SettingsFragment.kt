package com.github.autodiag2.elm327emu.settings

import android.os.Bundle
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroupAdapter
import androidx.preference.PreferenceScreen
import androidx.preference.PreferenceViewHolder
import androidx.preference.SwitchPreferenceCompat
import androidx.recyclerview.widget.RecyclerView
import androidx.core.content.ContextCompat
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.ImageView
import android.widget.Toast
import com.github.autodiag2.elm327emu.com.LocalHotspotManager
import com.github.autodiag2.elm327emu.com.Bridge
import com.github.autodiag2.elm327emu.com.BluetoothPermissions
import com.github.autodiag2.elm327emu.com.ble.BLE_SCAN_RESPONSE_MAX_BYTES
import com.github.autodiag2.elm327emu.com.ble.DEFAULT_BLE_SERVICE_UUID
import com.github.autodiag2.elm327emu.com.ble.DEFAULT_BLE_RX_UUID
import com.github.autodiag2.elm327emu.com.ble.DEFAULT_BLE_TX_UUID
import com.github.autodiag2.elm327emu.com.ble.DEFAULT_TPMS_ENABLED
import com.github.autodiag2.elm327emu.com.ble.DEFAULT_TPMS_MANUFACTURER
import com.github.autodiag2.elm327emu.com.tpms.TpmsManufacturerEncoders
import com.github.autodiag2.elm327emu.com.tpms.TpmsSensorConfiguration
import com.github.autodiag2.elm327emu.settings.generateQrBitmap
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.log.LogLevel_DEFAULT
import com.github.autodiag2.elm327emu.log.LogRepository
import com.github.autodiag2.elm327emu.MainActivity
import com.github.autodiag2.elm327emu.BuildConfig
import com.github.autodiag2.elm327emu.libautodiag
import com.github.autodiag2.elm327emu.StatsController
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

    override fun onCreateAdapter(preferenceScreen: PreferenceScreen): RecyclerView.Adapter<*> =
        object : PreferenceGroupAdapter(preferenceScreen) {
            override fun onBindViewHolder(holder: PreferenceViewHolder, position: Int) {
                super.onBindViewHolder(holder, position)
                val titleColor = if (getItem(position) is PreferenceCategory) {
                    R.color.sol_blue
                } else {
                    R.color.solarized_title
                }
                (holder.findViewById(android.R.id.title) as? TextView)?.setTextColor(
                    ContextCompat.getColor(holder.itemView.context, titleColor)
                )
            }
        }

    private lateinit var activityMain: MainActivity
    private lateinit var prefs: android.content.SharedPreferences
    private val customSerialOverlayPreferenceListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { preferences, key ->
            if (key == PREF_CUSTOM_SERIAL_OVERLAY) {
                val value = preferences.getBoolean(
                    PREF_CUSTOM_SERIAL_OVERLAY,
                    requireContext().resources.getBoolean(R.bool.elm_custom_serial_overlay_default)
                )
                findPreference<SwitchPreferenceCompat>(PREF_CUSTOM_SERIAL_OVERLAY)?.let { preference ->
                    if (preference.isChecked != value) preference.isChecked = value
                }
            }
        }

    private var hotspotManager: LocalHotspotManager? = null
    private var pendingBluetoothPreference: String? = null

    private val bluetoothBridgePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            val key = pendingBluetoothPreference ?: return@registerForActivityResult
            pendingBluetoothPreference = null
            if (!isAdded) return@registerForActivityResult

            if (BluetoothPermissions.missing(requireContext(), advertising = key != "com_bt_enabled").isEmpty()) {
                findPreference<SwitchPreferenceCompat>(key)?.let { preference ->
                    preference.isChecked = true
                    updateBridgePreference(key, true)
                }
            } else {
                Toast.makeText(requireContext(), R.string.settings_missing_permission, Toast.LENGTH_SHORT).show()
            }
        }

    private val bluetoothConnectPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted && isAdded) {
                showPairedBluetoothDevices()
            }
        }

    override fun onResume() {
        super.onResume()

        findPreference<SwitchPreferenceCompat>(PREF_CUSTOM_SERIAL_OVERLAY)?.isChecked =
            prefs.getBoolean(
                PREF_CUSTOM_SERIAL_OVERLAY,
                requireContext().resources.getBoolean(R.bool.elm_custom_serial_overlay_default)
            )

        refreshBluetoothPreference()
    }

    override fun onStart() {
        super.onStart()
        prefs.registerOnSharedPreferenceChangeListener(customSerialOverlayPreferenceListener)
    }

    override fun onStop() {
        prefs.unregisterOnSharedPreferenceChangeListener(customSerialOverlayPreferenceListener)
        super.onStop()
    }

    private fun getBluetoothDeviceName(): String? {
        return activityMain.service?.takeIf { it.hasBluetoothAdapter() }?.btAdapter?.name
            ?.takeIf { it.isNotBlank() }
            ?: prefs.getString(PREF_BT_NAME, null)?.takeIf { it.isNotBlank() }
    }

    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?
    ) {
        pendingBluetoothPreference = savedInstanceState?.getString("pending_bluetooth_preference")
        setPreferencesFromResource(R.xml.settings, rootKey)

        activityMain = requireActivity() as MainActivity
        prefs = activityMain.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        setupLog()
        setupStats()
        setupNetwork()
        setupElm()
        setupBluetooth()
        setupBle()
        setupTpms()
        setupWifi()
        setupBtClassic()
        setupAbout()

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            listOf(
                "com_ble_elm_enabled", "ble_profile", "ble_custom",
                "com_ble_tpms_enabled", "com_ble_tpms_type",
                "com_ble_tpms_tesla_position", "settings_tpms_sensor_configure"
            ).forEach { key -> findPreference<Preference>(key)?.isEnabled = false }
            findPreference<Preference>("com_ble_elm_enabled")?.summary =
                getString(R.string.settings_ble_requires_lollipop)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("pending_bluetooth_preference", pendingBluetoothPreference)
    }

    private fun showPairedBluetoothDevices() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ActivityCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.BLUETOOTH_CONNECT
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            bluetoothConnectPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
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

        val adapter = activityMain.service?.takeIf { it.hasBluetoothAdapter() }?.btAdapter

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

    private fun setupAbout() {
        val unavailable = getString(R.string.settings_about_not_available)

        findPreference<Preference>("settings_about_version")?.summary =
            BuildConfig.VERSION_NAME.ifBlank { unavailable }

        val buildType = when (BuildConfig.BUILD_TYPE) {
            "debug" -> getString(R.string.settings_about_build_type_debug)
            "release" -> getString(R.string.settings_about_build_type_release)
            else -> unavailable
        }
        findPreference<Preference>("settings_about_build_type")?.summary =
            if (BuildConfig.FLAVOR.isNotBlank()) "$buildType (${BuildConfig.FLAVOR})" else buildType

        findPreference<Preference>("settings_about_git_branch")?.summary =
            BuildConfig.GIT_BRANCH.takeIf { it.isNotBlank() && it != "unknown" } ?: unavailable

        findPreference<Preference>("settings_about_git_commit")?.summary =
            BuildConfig.GIT_COMMIT.takeIf { it.isNotBlank() && it != "unknown" } ?: unavailable

        findPreference<Preference>("settings_about_git_status")?.summary =
            when (BuildConfig.GIT_STATUS) {
                "clean" -> getString(R.string.settings_about_git_status_clean)
                "dirty" -> getString(R.string.settings_about_git_status_dirty)
                else -> unavailable
            }

        findPreference<Preference>("settings_about_build_date")?.summary =
            BuildConfig.BUILD_DATE.ifBlank { unavailable }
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

    private fun setupStats() {
        val history = findPreference<Preference>(StatsController.PREF_ENTROPY_HISTORY_MINUTES) ?: return

        fun updateSummary() {
            val minutes = prefs.getInt(
                StatsController.PREF_ENTROPY_HISTORY_MINUTES,
                StatsController.DEFAULT_ENTROPY_HISTORY_MINUTES
            ).coerceIn(1, 60)
            history.summary = getString(R.string.settings_stats_entropy_history_summary, minutes)
        }

        updateSummary()
        history.setOnPreferenceClickListener {
            val editText = EditText(requireContext()).apply {
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setText(
                    prefs.getInt(
                        StatsController.PREF_ENTROPY_HISTORY_MINUTES,
                        StatsController.DEFAULT_ENTROPY_HISTORY_MINUTES
                    ).toString()
                )
                setSelection(text.length)
            }
            androidx.appcompat.app.AlertDialog.Builder(requireContext())
                .setTitle(R.string.settings_stats_entropy_history_title)
                .setMessage(R.string.settings_stats_entropy_history_hint)
                .setView(editText)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    val minutes = editText.text.toString()
                        .toIntOrNull()
                        ?.coerceIn(1, 60)
                        ?: StatsController.DEFAULT_ENTROPY_HISTORY_MINUTES
                    prefs.edit()
                        .putInt(StatsController.PREF_ENTROPY_HISTORY_MINUTES, minutes)
                        .apply()
                    updateSummary()
                }
                .show()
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
                preference.isChecked = prefs.getBoolean(key, Bridge.DEFAULT_ENABLED)
            } else {
                preference.isChecked = prefs.getBoolean(key, Bridge.DEFAULT_ENABLED)
            }

            preference.setOnPreferenceChangeListener { _, newValue ->
                val enabled = newValue as Boolean
                if (enabled && key != "com_nt_enabled" && !ensureBluetoothPermission(key)) {
                    return@setOnPreferenceChangeListener false
                }
                updateBridgePreference(key, enabled)
                true
            }
        }
    }

    private fun ensureBluetoothPermission(key: String): Boolean {
        val missing = BluetoothPermissions.missing(requireContext(), advertising = key != "com_bt_enabled")
        if (missing.isEmpty()) return true
        if (pendingBluetoothPreference == null) {
            pendingBluetoothPreference = key
            bluetoothBridgePermissionLauncher.launch(missing)
        }
        return false
    }

    private fun updateBridgePreference(key: String, enabled: Boolean) {
        prefs.edit().putBoolean(key, enabled).apply()
        val bridges = activityMain.service?.bridgeOrchestrator ?: return
        if (!bridges.isStarted()) return
        when (key) {
            "com_nt_enabled" -> bridges.setupNetworkBridge()
            "com_ble_elm_enabled", TpmsManufacturerEncoders.PREF_ENABLED ->
                bridges.setupBleBridge(requestBluetoothEnable = enabled)
            "com_bt_enabled" -> bridges.setupBluetoothBridge(requestBluetoothEnable = enabled)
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
        customSerialOverlay.isPersistent = false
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

    private fun refreshBluetoothPreference() {
        val name = findPreference<Preference>(PREF_BT_NAME) ?: return
        val hasPermission = activityMain.isPermissionsGranted()
        name.isEnabled = hasPermission
        name.summary = if (hasPermission) {
            getBluetoothDeviceName().orEmpty()
        } else {
            getString(R.string.settings_missing_permission)
        }
    }

    private fun setupBluetooth() {
        val name = findPreference<Preference>(PREF_BT_NAME) ?: return
        refreshBluetoothPreference()

        name.setOnPreferenceClickListener {
            if (!activityMain.isPermissionsGranted()) {
                activityMain.requestPermissions()
            } else {
                showBluetoothDeviceNameDialog(name)
            }
            true
        }

        name.setOnPreferenceChangeListener { _, newValue ->
            val newName = (newValue as String).trim()

            if (newName.isEmpty()) {
                false
            } else {
                prefs.edit()
                    .putString(PREF_BT_NAME, newName)
                    .apply()
                activityMain.service?.takeIf { it.hasBluetoothAdapter() }?.btAdapter?.setName(newName)
                activityMain.service?.bridgeOrchestrator?.setupBleBridge()
                activityMain.service?.bridgeOrchestrator?.setupBluetoothBridge()

                true
            }
        }
    }

    private fun showBluetoothDeviceNameDialog(name: Preference) {
        val context = requireContext()
        val density = context.resources.displayMetrics.density
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * density).toInt(), 0, (8 * density).toInt(), 0)
        }

        val inputRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val editText = EditText(context).apply {
            setSingleLine(true)
            minWidth = 0
            minimumWidth = 0
            hint = getString(R.string.settings_btHint)
            setText(activityMain.service?.takeIf { it.hasBluetoothAdapter() }?.btAdapter?.name ?: "")
            setSelection(text.length)
        }

        val reset = ImageView(context).apply {
            setImageResource(R.drawable.ic_bt_name_reset)
            contentDescription = getString(R.string.settings_bt_factory_reset)
            scaleType = ImageView.ScaleType.CENTER
            isClickable = true
            isFocusable = true
            setBackgroundResource(android.R.drawable.list_selector_background)
        }

        inputRow.addView(
            editText,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        inputRow.addView(
            reset,
            LinearLayout.LayoutParams(
                (48 * density).toInt(),
                (48 * density).toInt()
            )
        )
        container.addView(
            inputRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val presetLabel = TextView(context).apply {
            text = getString(R.string.settings_bt_name_presets)
            setPadding(0, (8 * density).toInt(), 0, 0)
        }
        container.addView(presetLabel)

        val presetNames = listOf(
            getString(R.string.settings_bt_name_preset_hint),
            "OBDII",
            "OBD2",
            "ELM327",
            "V-LINK",
            "Vgate",
            "VIECAR",
            "KONNWEI",
            "OBDLink"
        )
        val presetSpinner = Spinner(context).apply {
            adapter = ArrayAdapter(
                context,
                android.R.layout.simple_spinner_item,
                presetNames
            ).also {
                it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long
                ) {
                    if (position > 0) {
                        editText.setText(presetNames[position])
                        editText.setSelection(editText.text.length)
                    }
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }
        container.addView(
            presetSpinner,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        fun updateNameWarning() {
            val nameSize = editText.text.toString()
                .toByteArray(Charsets.UTF_8)
                .size

            editText.error =
                if (nameSize > BLE_SCAN_RESPONSE_MAX_BYTES) {
                    getString(
                        R.string.settings_bluetooth_le_name_too_large_warning,
                        BLE_SCAN_RESPONSE_MAX_BYTES
                    )
                } else {
                    null
                }
        }

        editText.doAfterTextChanged {
            updateNameWarning()
        }
        updateNameWarning()

        val dialog = AlertDialog.Builder(context)
            .setTitle(R.string.settings_btLabel)
            .setView(container)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null)
            .create()

        reset.setOnClickListener {
            val adapter = activityMain.service?.takeIf { it.hasBluetoothAdapter() }?.btAdapter
            val factoryName = (
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
                    Settings.Global.getString(
                        context.contentResolver,
                        Settings.Global.DEVICE_NAME
                    )
                } else {
                    null
                }
            )?.takeIf { it.isNotBlank() }
                ?: Build.MODEL.takeIf { it.isNotBlank() }
                ?: "Android"

            val resetSucceeded = try {
                adapter?.setName(factoryName) == true
            } catch (_: Exception) {
                false
            }

            if (resetSucceeded) {
                prefs.edit()
                    .remove(PREF_BT_NAME)
                    .apply()
                name.summary = factoryName
                editText.setText(factoryName)
                editText.setSelection(editText.text.length)
                activityMain.service?.bridgeOrchestrator?.setupBleBridge()
                activityMain.service?.bridgeOrchestrator?.setupBluetoothBridge()
            } else {
                editText.error = getString(R.string.settings_bt_factory_reset_failed)
            }
        }

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val newName = editText.text.toString().trim()
                if (newName.isNotEmpty() && name.callChangeListener(newName)) {
                    name.summary = newName
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
    }

    private fun setupTpms() {
        val configure = findPreference<Preference>("settings_tpms_sensor_configure")!!
        val profile = findPreference<ListPreference>("com_ble_tpms_type")!!
        val teslaPosition = findPreference<ListPreference>("com_ble_tpms_tesla_position")!!
        val tpmsEnabled = findPreference<SwitchPreferenceCompat>("com_ble_tpms_enabled")!!
        if (!prefs.contains(TpmsManufacturerEncoders.PREF_ENABLED)) {
            tpmsEnabled.isChecked = DEFAULT_TPMS_ENABLED
        }
        if (!prefs.contains(TpmsManufacturerEncoders.PREF_TYPE)) {
            profile.value = DEFAULT_TPMS_MANUFACTURER
        }
        configure.setOnPreferenceClickListener {
            TpmsSensorConfigurationDialog(context!!, prefs, {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    activityMain.service?.bridgeOrchestrator?.bleBridge?.updateTpmsSensorConfiguration()
                }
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
                if (newState && !ensureBluetoothPermission(TpmsManufacturerEncoders.PREF_ENABLED)) {
                    return@setOnPreferenceChangeListener false
                }
                updateBridgePreference(TpmsManufacturerEncoders.PREF_ENABLED, newState)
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

        val service = prefs.getString(PREF_BLE_SERVICE, DEFAULT_BLE_SERVICE_UUID) ?: DEFAULT_BLE_SERVICE_UUID
        val tx = prefs.getString(PREF_BLE_TX, DEFAULT_BLE_TX_UUID) ?: DEFAULT_BLE_TX_UUID
        val rx = prefs.getString(PREF_BLE_RX, DEFAULT_BLE_RX_UUID) ?: DEFAULT_BLE_RX_UUID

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
            prefs.getString(PREF_BLE_SERVICE, DEFAULT_BLE_SERVICE_UUID)
        )

        tx.setText(
            prefs.getString(PREF_BLE_TX, DEFAULT_BLE_TX_UUID)
        )

        rx.setText(
            prefs.getString(PREF_BLE_RX, DEFAULT_BLE_RX_UUID)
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

    private fun setupWifi() {
        val hotspot = findPreference<Preference>("wifi_hotspot")!!
        val qr = findPreference<WifiQrCodePreference>("wifi_qrcode")!!
        val ip_addr = findPreference<Preference>("wifi_ip_addr")!!

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            hotspot.isEnabled = false
            hotspot.summary = getString(R.string.log_wifi_error_not_supported)
        }

        hotspot.setOnPreferenceClickListener {
            if (hotspotManager == null) {
                hotspotManager = LocalHotspotManager(activityMain)
            }

            hotspotManager?.start(
                onStarted = { info ->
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

        ip_addr.setOnPreferenceClickListener {
            val context = requireContext().applicationContext
            activityMain.lifecycleScope.launch(Dispatchers.IO) {
                val result = hotspotManager?.findHotspotIp(true, context)
                    ?: LocalHotspotManager.findHotspotIp(true, context)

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
