package com.github.autodiag2.elm327emu

import com.github.autodiag2.elm327emu.sim.serial.block.ShadowBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.GateBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.misc.ContainerBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.misc.ControlsContainerBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.misc.EcuContainerBlockController
import android.Manifest
import androidx.appcompat.app.AppCompatActivity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ImageSpan
import kotlinx.coroutines.*
import android.bluetooth.BluetoothAdapter
import android.widget.FrameLayout
import com.google.android.material.bottomnavigation.BottomNavigationView
import android.content.Intent
import androidx.appcompat.widget.Toolbar
import android.view.View
import android.bluetooth.BluetoothManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.content.res.AppCompatResources
import com.github.autodiag2.elm327emu.com.BluetoothBridge
import com.github.autodiag2.elm327emu.com.BluetoothPermissions
import com.github.autodiag2.elm327emu.com.Bridge
import com.github.autodiag2.elm327emu.com.NetworkBridge
import com.github.autodiag2.elm327emu.com.BridgeOrchestrator
import com.github.autodiag2.elm327emu.com.ble.DEFAULT_TPMS_ENABLED
import com.github.autodiag2.elm327emu.sim.SimSummary
import com.github.autodiag2.elm327emu.sim.Sim
import com.github.autodiag2.elm327emu.sim.SimList
import com.github.autodiag2.elm327emu.sim.SimView
import com.github.autodiag2.elm327emu.ui.NestedScreen
import com.github.autodiag2.elm327emu.ui.EmulatorStatusBar
import com.github.autodiag2.elm327emu.settings.SettingsFragment
import com.github.autodiag2.elm327emu.settings.SETTING_DEFAULT_APP_EMU_AUTOSTART
import com.github.autodiag2.elm327emu.sim.serial.CustomController
import com.github.autodiag2.elm327emu.sim.serial.CustomView
import com.github.autodiag2.elm327emu.sim.serial.CustomViewContainer
import com.github.autodiag2.elm327emu.sim.serial.BlockIconResources
import com.github.autodiag2.elm327emu.log.LogController
import com.github.autodiag2.elm327emu.log.LogEntryType
import com.github.autodiag2.elm327emu.log.LogView
import com.github.autodiag2.elm327emu.log.LogLevel
import java.io.File
import com.github.autodiag2.elm327emu.sim.ecu.EcuGuiView
import com.github.autodiag2.elm327emu.sim.ecu.EcuView
import com.github.autodiag2.elm327emu.sim.GuiGodot
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import android.util.Log
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import android.view.ViewGroup

private const val REQUEST_CODE = 1
private const val STATE_CUSTOM_SERIAL_SCRIPT_OPEN = "custom_serial_script_open"
private const val STATE_SIM_NAVIGATION_PATH = "sim_overview_navigation_path"
private const val STATE_BOTTOM_NAVIGATION_TAB = "main_bottom_navigation_tab"
private const val PREF_SIM_NAVIGATION_PATH = "sim_overview_navigation_path"
private const val PREF_BOTTOM_NAVIGATION_TAB = "main_bottom_navigation_tab"

class MainActivity : AppCompatActivity() {

    private data class TabNavigationState(val active: View?, val stack: List<View?>)

    public var emulatorService: EmulatorForegroundService? = null
    var service: EmulatorForegroundService?
        get() = emulatorService
        set(value) {
            emulatorService = value
        }
    private var serviceBound = false
    private val isEmulatorRunning: Boolean
        get() = emulatorService?.sim?.isRunning() == true

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as EmulatorForegroundService.LocalBinder
            val connectedService = binder.getService()
            emulatorService = connectedService
            logController = connectedService.log
            assert(::logView.isInitialized)
            logController.attachView(logView)
            statsView.attachLogController(connectedService.log)
            assert(::simView.isInitialized)
            connectedService.sim.attachView(simView)
            connectedService.stats.attachView(statsView)
            connectedService.refreshClientsConnected()
            updateToolbarStatus()
            simView.post {
                if (emulatorService !== connectedService) return@post
                val resolvedNavigation = resolveSimulationNavigation(pendingSimNavigationPath)
                if (selectedBottomNavigationItem == R.id.bottom_nav_simulation &&
                    ((activeScreen === simView && screenStack.isEmpty()) || isStaleEcuScreen(activeScreen))
                ) {
                    resolvedNavigation?.let(::restoreSimulationNavigation)
                } else if (suspendedSimulationNavigation?.active?.let(::isStaleEcuScreen) == true) {
                    suspendedSimulationNavigation = resolvedNavigation
                }
            }

            // autostart
            if ( ! connectedService.sim.isRunning() ) {
                prefs.getBoolean("app_emu_autostart", SETTING_DEFAULT_APP_EMU_AUTOSTART).let { autostart ->
                    if (autostart) {
                        runOnUiThread {
                            simView.toggleSimulation()
                        }
                    }
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            emulatorService?.log?.detachView()
            emulatorService?.sim?.detachView()
            emulatorService?.stats?.detachView()
            if (::statsView.isInitialized) statsView.detachLogController()
            emulatorService = null
            updateToolbarStatus()
            invalidateOptionsMenu()
        }
    }

    private var bluetoothEnableRequestPending = false
    private val enableBtLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            bluetoothEnableRequestPending = false
            if (result.resultCode != RESULT_OK) {
                appendLog(getString(R.string.log_main_bluetooth_enable_failed), LogLevel.ERROR)
            }
        }

    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    lateinit var contentFrame: FrameLayout
    lateinit var toolbar: Toolbar
    private lateinit var emulatorStatusBar: EmulatorStatusBar
    private lateinit var bottomNavigation: BottomNavigationView
    private var actionOptionsMenu: android.view.Menu? = null

    lateinit var simView: SimView
    lateinit var logView: LogView
    lateinit var logController: LogController
    private lateinit var settingsFragment: SettingsFragment
    private lateinit var settingsContainer: FrameLayout
    lateinit var statsView: StatsView
    private lateinit var simListView: SimList
    private val godotGui: GuiGodot? by lazy(LazyThreadSafetyMode.NONE) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            GuiGodot(this)
        } else {
            null
        }
    }

    val screenStack = ArrayDeque<View?>()
    var activeScreen: View? = null
    private var suspendedSimulationNavigation: TabNavigationState? = null
    private var selectedBottomNavigationItem = R.id.bottom_nav_simulation
    private var pendingSimNavigationPath: List<String> = listOf("overview")
    var pendingExportConfig: SimSummary? = null
    val prefs by lazy { getSharedPreferences("app_prefs", Context.MODE_PRIVATE) }
    private val serviceTitlePreferenceKeys = setOf(
        "com_ble_elm_enabled",
        "com_bt_enabled",
        "com_nt_enabled",
        "com_ble_tpms_enabled"
    )
    private val serviceTitlePreferenceListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key in serviceTitlePreferenceKeys) {
                runOnUiThread { updateToolbarStatus() }
            }
        }

    private var pendingWifiHotspotPermCallback: ((Boolean) -> Unit)? = null
    private val nearbyWifiPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if ( pendingWifiHotspotPermCallback != null ) {
                pendingWifiHotspotPermCallback?.invoke(granted)
                pendingWifiHotspotPermCallback = null
            }
        }
    
    val exportLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->

            val uri = result.data?.data ?: return@registerForActivityResult
            val config = pendingExportConfig ?: return@registerForActivityResult

            contentResolver.openOutputStream(uri)?.use { output ->
                val data = config.file.readBytes()
                output.write(data)
            }

            Toast.makeText(
                this,
                getString(R.string.sim_list_exported_file),
                Toast.LENGTH_SHORT
            ).show()

            pendingExportConfig = null
        }
    
    var fileExportPendingData: String? = null
    val fileExportLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->

            val uri = result.data?.data ?: return@registerForActivityResult
            val fileContent = fileExportPendingData ?: return@registerForActivityResult

            contentResolver.openOutputStream(uri)?.use { output ->
                output.write(fileContent.toByteArray())
            }

            Toast.makeText(
                this,
                getString(R.string.activity_export_file_success),
                Toast.LENGTH_SHORT
            ).show()

            fileExportPendingData = null
        }

    private lateinit var filePickerLauncher: ActivityResultLauncher<String>
    private var pendingFileCallback: ((Result<String>) -> Unit)? = null

    fun launchJsonPicker(callback: (Result<String>) -> Unit) {
        pendingFileCallback = callback
        filePickerLauncher.launch("application/json")
    }

    // -------------------------------
    // Navigation handling
    // -------------------------------

    fun onToolbarClicked() {
        if (screenStack.isNotEmpty()) {
            handleBack()
        }
    }

    private fun showTopLevelToolbar() {
        toolbar.navigationIcon = null
    }

    fun showBackArrow() {
        toolbar.navigationIcon =
            AppCompatResources.getDrawable(this, R.drawable.arrow_back_24dp)
    }

    fun handleBack() {
        if (screenStack.isNotEmpty()) {
            if (activeScreen is NestedScreen) {
                (activeScreen as NestedScreen).onBack()
            } else if (godotGui?.isVisible() ?: false) {
                godotGui?.onDestroy()
            }

            val previousScreen = screenStack.removeLast()

            if (previousScreen != null) {
                show(previousScreen)
            }
            restoreSimulationOverviewContent(previousScreen)

            if (screenStack.isEmpty()) {
                showTopLevelToolbar()
            } else {
                showBackArrow()
            }
            updateBottomNavigationForScreen()
            persistSimulationNavigation()
        }
    }

    fun showNestedScreen(view: View) {
        screenStack.addLast(activeScreen)
        show(view)
        showBackArrow()
        if ( view is NestedScreen ) {
            view.onShow()
        }
        updateBottomNavigationForScreen()
        persistSimulationNavigation()
    }

    private fun updateBottomNavigationForScreen() {
        if (!::bottomNavigation.isInitialized || !::simView.isInitialized) return
        val itemId = when (activeScreen) {
            simView -> R.id.bottom_nav_simulation
            logView -> R.id.bottom_nav_journal
            statsView -> R.id.bottom_nav_stats
            null -> R.id.bottom_nav_settings
            else -> if (screenStack.contains(simView)) R.id.bottom_nav_simulation else null
        } ?: return
        bottomNavigation.menu.findItem(itemId)?.isChecked = true
    }

    private fun selectBottomScreen(view: View, itemId: Int) {
        if (isCurrentScreenInSimulation()) {
            suspendedSimulationNavigation = TabNavigationState(activeScreen, screenStack.toList())
            persistSimulationNavigation()
        }

        selectedBottomNavigationItem = itemId
        prefs.edit().putInt(PREF_BOTTOM_NAVIGATION_TAB, itemId).apply()
        if (itemId == R.id.bottom_nav_simulation) {
            val savedNavigation = suspendedSimulationNavigation
            if (savedNavigation != null && !isStaleEcuScreen(savedNavigation.active)) {
                restoreSimulationNavigation(savedNavigation)
            } else {
                restoreSimulationNavigation(pendingSimNavigationPath)
            }
        } else {
            screenStack.clear()
            show(view)
            showTopLevelToolbar()
        }
        bottomNavigation.menu.findItem(itemId)?.isChecked = true
    }

    private fun selectSettingsScreen() {
        if (isCurrentScreenInSimulation()) {
            suspendedSimulationNavigation = TabNavigationState(activeScreen, screenStack.toList())
            persistSimulationNavigation()
        }
        selectedBottomNavigationItem = R.id.bottom_nav_settings
        prefs.edit().putInt(PREF_BOTTOM_NAVIGATION_TAB, R.id.bottom_nav_settings).apply()
        screenStack.clear()
        showSettings()
        showTopLevelToolbar()
        bottomNavigation.menu.findItem(R.id.bottom_nav_settings)?.isChecked = true
    }

    private fun isCurrentScreenInSimulation(): Boolean =
        ::simView.isInitialized && (activeScreen === simView || screenStack.contains(simView))

    private fun simulationScreenKey(screen: View?): String? {
        return when {
            screen === simView -> "overview"
            screen === simView.customViewContainer -> "custom-script"
            screen === simListView -> "vehicle-config-list"
            screen is EcuView -> {
                val ecu = service?.sim?.ecus?.firstOrNull { it.view === screen } ?: return null
                "ecu:${ecu.address.toUByte().toString(16).uppercase().padStart(2, '0')}"
            }
            else -> null
        }
    }

    private fun persistSimulationNavigation() {
        if (!isCurrentScreenInSimulation()) return
        val keys = (screenStack.toList() + activeScreen).map { simulationScreenKey(it) ?: return }
        if (keys.firstOrNull() != "overview") return
        pendingSimNavigationPath = keys
        prefs.edit().putString(PREF_SIM_NAVIGATION_PATH, keys.joinToString("|")).apply()
    }

    private fun resolveSimulationScreen(key: String): View? {
        return when {
            key == "overview" -> simView
            key == "custom-script" -> simView.customViewContainer
            key == "vehicle-config-list" -> simListView
            key.startsWith("ecu:") -> {
                val address = key.substringAfter(':').toIntOrNull(16)?.toByte() ?: return null
                service?.sim?.ecus?.firstOrNull { it.address == address }?.view?.also { view ->
                    (view as? EcuGuiView)?.setEmbeddedOverviewMode(false)
                }
            }
            else -> null
        }
    }

    private fun restoreSimulationOverviewContent(screen: View?) {
        if (screen === simView) {
            service?.sim?.view?.setManagedResponseEcus(service?.sim?.ecus.orEmpty())
        }
    }

    private fun isStaleEcuScreen(screen: View?): Boolean =
        screen is EcuView && service?.sim?.ecus?.none { it.view === screen } != false

    private fun resolveSimulationNavigation(path: List<String>): TabNavigationState? {
        if (!::simView.isInitialized) return null
        val resolved = mutableListOf<View>(simView)
        for (key in path.drop(1)) {
            val screen = resolveSimulationScreen(key) ?: break
            resolved.add(screen)
        }
        return TabNavigationState(resolved.last(), resolved.dropLast(1))
    }

    private fun restoreSimulationNavigation(path: List<String>) {
        val navigation = resolveSimulationNavigation(path) ?: return
        restoreSimulationNavigation(navigation)
        if (navigation.stack.size + 1 == path.size) {
            pendingSimNavigationPath = path
            persistSimulationNavigation()
        }
    }

    private fun restoreSimulationNavigation(navigation: TabNavigationState) {
        val active = navigation.active ?: simView
        screenStack.clear()
        navigation.stack.forEach(screenStack::addLast)
        show(active)
        if (active === simView && screenStack.isEmpty()) showTopLevelToolbar() else showBackArrow()
        if (active is NestedScreen) active.onShow()
        restoreSimulationOverviewContent(active)
        updateBottomNavigationForScreen()
        suspendedSimulationNavigation = TabNavigationState(active, screenStack.toList())
    }

    fun updateToolbarStatus() {
        if (!::toolbar.isInitialized || !::emulatorStatusBar.isInitialized) return
        val supportsBle = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP
        val bridges = service?.bridgeOrchestrator
        toolbar.title = getString(R.string.app_title_emulator)
        emulatorStatusBar.render(
            running = isEmulatorRunning,
            elmBle = supportsBle && prefs.getBoolean("com_ble_elm_enabled", Bridge.DEFAULT_ENABLED),
            bluetoothClassic = prefs.getBoolean("com_bt_enabled", Bridge.DEFAULT_ENABLED),
            networkEnabled = prefs.getBoolean("com_nt_enabled", Bridge.DEFAULT_ENABLED),
            tpmsEnabled = supportsBle && prefs.getBoolean("com_ble_tpms_enabled", DEFAULT_TPMS_ENABLED),
            bleFailed = bridges?.hasFailed(bridges.bleBridge) == true,
            bluetoothFailed = bridges?.hasFailed(bridges.btBridge) == true,
            networkFailed = bridges?.hasFailed(bridges.ntBridge) == true
        )
    }

    private fun configureBottomNavigationAppearance() {
        bottomNavigation.labelVisibilityMode = BottomNavigationView.LABEL_VISIBILITY_LABELED
        bottomNavigation.setItemActiveIndicatorEnabled(true)
        bottomNavigation.setItemActiveIndicatorHeight((40f * resources.displayMetrics.density).toInt())
        bottomNavigation.setItemActiveIndicatorWidth((72f * resources.displayMetrics.density).toInt())
        bottomNavigation.setItemActiveIndicatorMarginHorizontal((4f * resources.displayMetrics.density).toInt())

        val primary = android.util.TypedValue()
        theme.resolveAttribute(androidx.appcompat.R.attr.colorPrimary, primary, true)
        val color = if (primary.resourceId != 0) {
            androidx.core.content.ContextCompat.getColor(this, primary.resourceId)
        } else {
            primary.data
        }
        bottomNavigation.setItemActiveIndicatorColor(
            android.content.res.ColorStateList.valueOf(color)
        )
    }

    private fun show(view: View) {
        if (supportFragmentManager.isStateSaved) {
            lifecycleScope.launch {
                lifecycle.withResumed {
                    show(view)
                }
            }
            return
        }

        settingsContainer.visibility = View.GONE
        contentFrame.visibility = View.VISIBLE

        supportFragmentManager.popBackStack(
            null,
            androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE
        )

        (view.parent as? ViewGroup)?.removeView(view)
        contentFrame.removeAllViews()
        contentFrame.addView(view)

        activeScreen = view
        bottomNavigation.visibility = if (godotGui?.isScreen(view) == true) View.GONE else View.VISIBLE

        invalidateOptionsMenu()
    }

    private fun showSettings() {
        contentFrame.removeAllViews()
        contentFrame.visibility = View.GONE
        settingsContainer.visibility = View.VISIBLE
        if (!settingsFragment.isAdded) {
            supportFragmentManager
                .beginTransaction()
                .add(settingsContainer.id, settingsFragment)
                .commit()
        }

        activeScreen = null
        bottomNavigation.visibility = View.VISIBLE
        invalidateOptionsMenu()
    }

    var simListNumberOfSelectedItems = 0
        set(value) {
            field = value
            invalidateOptionsMenu() // forces onPrepareOptionsMenu refresh
        }

    override fun onPrepareOptionsMenu(menu: android.view.Menu): Boolean {

        menu.findItem(R.id.action_sim_toggle)?.let { item ->
            item.isVisible = true
            val isRunning = isEmulatorRunning
            item.setIcon(if (isRunning) R.drawable.ic_stop else R.drawable.ic_play)
            item.title = getString(
                if (isRunning) R.string.sim_stop_sim else R.string.sim_start_sim
            )
        }
        menu.findItem(R.id.action_show_connected_clients)?.let { item ->
            item.isVisible = true
            item.title = if (::simView.isInitialized) {
                simView.connectedClientsActionDescription
            } else {
                getString(R.string.sim_connected_clients_format, 0)
            }
        }

        menu.setGroupVisible(R.id.action_menu_group_sim, activeScreen == simView)

        menu.setGroupVisible(R.id.action_menu_group_sim_list_any_selection,
            activeScreen == simListView &&
            0 < simListNumberOfSelectedItems
        )
        menu.setGroupVisible(R.id.action_menu_group_sim_list_single_selection,
            activeScreen == simListView &&
            1 == simListNumberOfSelectedItems
        )
        menu.setGroupVisible(R.id.action_menu_group_sim_ecu_gui_default, 
            activeScreen is EcuGuiView
        )
        menu.setGroupVisible(R.id.action_menu_group_sim_custom_serial_script,
            activeScreen is CustomViewContainer
        )
        menu.setGroupVisible(R.id.action_menu_group_logview,
            activeScreen is LogView
        )
        menu.setGroupVisible(R.id.action_menu_group_logview_selection,
            activeScreen is LogView && logView.hasSelection()
        )
        menu.setGroupVisible(
            R.id.action_menu_group_stats,
            ::statsView.isInitialized && activeScreen === statsView
        )
        var simCustomSerialScreenIsSomeSelection = false
        var simCustomSerialScreenCanShadowCopy = false
        var simCustomSerialScreenCanAlignBlocks = false
        var simCustomSerialScreenCanExplainFailure = false
        var simCustomSerialScreenCanConvertContainer = false
        var simCustomSerialScreenCanConvertGate = false
        var selectedGateType: com.github.autodiag2.elm327emu.sim.serial.BlockController.Type? = null
        var selectedContainerIsEcu = false
        var selectedContainerIsControls = false
        if ( activeScreen is CustomViewContainer ) {
            val simCustomSerialScreenContainer = activeScreen as CustomViewContainer
            val simCustomSerialScreen = simCustomSerialScreenContainer.customView
            val customController = simCustomSerialScreen.model!!
            simCustomSerialScreenIsSomeSelection = customController.isSomeSelection()
            val selectedBlock = customController.selectedBlocks.singleOrNull()?.let { id ->
                customController.blocks.find { it.id == id }
            }
            simCustomSerialScreenCanShadowCopy =
                selectedBlock != null &&
                    selectedBlock !is ShadowBlockController &&
                    customController.selectedLinks.isEmpty()
            simCustomSerialScreenCanAlignBlocks = customController.canAlignSelectedBlocks()
            simCustomSerialScreenCanExplainFailure = customController.canExplainFailureForSelectedBlock()
            simCustomSerialScreenCanConvertContainer = customController.canConvertSelectedContainer()
            simCustomSerialScreenCanConvertGate = customController.canConvertSelectedGate()
            selectedGateType = selectedBlock
                ?.takeIf { it is GateBlockController }
                ?.type
            val selectedContainer = customController.selectedBlocks.singleOrNull()?.let { id ->
                customController.blocks.find { it.id == id } as? ContainerBlockController
            }
            selectedContainerIsEcu = selectedContainer is EcuContainerBlockController
            selectedContainerIsControls = selectedContainer is ControlsContainerBlockController
        }
        menu.setGroupVisible(R.id.action_menu_group_sim_custom_serial_script_any_element_selected,
            activeScreen is CustomViewContainer && simCustomSerialScreenIsSomeSelection
        )
        menu.setGroupVisible(R.id.action_menu_group_sim_custom_serial_script_single_block_selected,
            activeScreen is CustomViewContainer && simCustomSerialScreenCanShadowCopy
        )
        menu.setGroupVisible(R.id.action_menu_group_sim_custom_serial_script_single_convertible_selected,
            activeScreen is CustomViewContainer &&
                (simCustomSerialScreenCanConvertContainer || simCustomSerialScreenCanConvertGate)
        )
        menu.findItem(R.id.sim_custom_serial_script_convert_to_ecu)?.isVisible =
            simCustomSerialScreenCanConvertContainer && !selectedContainerIsEcu
        menu.findItem(R.id.sim_custom_serial_script_convert_to_controls)?.isVisible =
            simCustomSerialScreenCanConvertContainer && !selectedContainerIsControls
        menu.findItem(R.id.sim_custom_serial_script_convert_to_and)?.isVisible =
            simCustomSerialScreenCanConvertGate && selectedGateType != com.github.autodiag2.elm327emu.sim.serial.BlockController.Type.AND
        menu.findItem(R.id.sim_custom_serial_script_convert_to_or)?.isVisible =
            simCustomSerialScreenCanConvertGate && selectedGateType != com.github.autodiag2.elm327emu.sim.serial.BlockController.Type.OR
        menu.findItem(R.id.sim_custom_serial_script_convert_to_xor)?.isVisible =
            simCustomSerialScreenCanConvertGate && selectedGateType != com.github.autodiag2.elm327emu.sim.serial.BlockController.Type.XOR
        menu.findItem(R.id.sim_custom_serial_script_convert_to_not)?.isVisible =
            simCustomSerialScreenCanConvertGate && selectedGateType != com.github.autodiag2.elm327emu.sim.serial.BlockController.Type.NOT
        menu.findItem(R.id.sim_custom_serial_script_align_horizontally)?.isVisible =
            activeScreen is CustomViewContainer && simCustomSerialScreenCanAlignBlocks
        menu.findItem(R.id.sim_custom_serial_script_align_vertically)?.isVisible =
            activeScreen is CustomViewContainer && simCustomSerialScreenCanAlignBlocks
        menu.setGroupVisible(R.id.action_menu_group_sim_custom_serial_script_single_failed_block_selected,
            activeScreen is CustomViewContainer && simCustomSerialScreenCanExplainFailure
        )

        return super.onPrepareOptionsMenu(menu)
    }

    var lastConfigName: String = "car"

    fun showSaveAsDialog() {
        val input = android.widget.EditText(this).apply {
            setText(lastConfigName)
        }

        android.app.AlertDialog.Builder(this)
            .setTitle(R.string.sim_list_save_title)
            .setView(input)
            .setPositiveButton(getString(R.string.sim_list_save_validate)) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    lastConfigName = name
                    val file = File(filesDir, "config/${name}.json")
                    file.parentFile?.mkdirs()
                    service!!.sim.saveConfig(file.absolutePath)
                    appendLog(getString(R.string.sim_list_log_save_success, name), LogLevel.INFO)
                    simListView.refresh()
                }
            }
            .setNegativeButton(R.string.sim_list_save_cancel, null)
            .show()
    }

    // -------------------------------
    // Lifecycle
    // -------------------------------

    override fun onStart() {
        super.onStart()
        serviceBound = bindService(
            Intent(this, EmulatorForegroundService::class.java),
            serviceConnection,
            Context.BIND_AUTO_CREATE
        )
    }

    override fun onStop() {
        if (emulatorService != null) {
            emulatorService?.sim?.customSerialScreen?.view?.persistViewport()
            emulatorService?.sim?.customSerialScreen?.persistDraft()
            emulatorService?.log?.detachView()
            emulatorService?.sim?.detachView()
            emulatorService?.stats?.detachView()
        }
        if (serviceBound) {
            unbindService(serviceConnection)
            serviceBound = false
        }
        emulatorService = null
        super.onStop()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingSimNavigationPath = savedInstanceState
            ?.getStringArrayList(STATE_SIM_NAVIGATION_PATH)
            ?: prefs.getString(PREF_SIM_NAVIGATION_PATH, "overview")
                ?.split('|')
                ?.filter { it.isNotBlank() }
                ?.ifEmpty { listOf("overview") }
                ?: listOf("overview")
        selectedBottomNavigationItem = savedInstanceState?.getInt(STATE_BOTTOM_NAVIGATION_TAB)
            ?: prefs.getInt(PREF_BOTTOM_NAVIGATION_TAB, R.id.bottom_nav_simulation)
        if (savedInstanceState?.getStringArrayList(STATE_SIM_NAVIGATION_PATH) == null &&
            savedInstanceState?.getBoolean(STATE_CUSTOM_SERIAL_SCRIPT_OPEN) == true
        ) {
            pendingSimNavigationPath = listOf("overview", "custom-script")
        }
        EmulatorForegroundService.activity = this
        MainActivityRef.activity = this
        setContentView(R.layout.activity_main)
        settingsContainer = findViewById(R.id.settingsContainer)

        filePickerLauncher = registerForActivityResult(
            ActivityResultContracts.GetContent()
        ) { uri: Uri? ->
            val callback = pendingFileCallback
            pendingFileCallback = null

            if (uri != null && callback != null) {
                lifecycleScope.launch {
                    val result: Result<String> = try {
                        Result.success(
                            withContext(Dispatchers.IO) {
                                contentResolver.openInputStream(uri)
                                    ?.bufferedReader(Charsets.UTF_8)
                                    ?.use { it.readText() }
                                    ?: throw IllegalStateException("Unable to open selected file")
                            }
                        )
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Result.failure(error)
                    }

                    callback(result)
                }
            }
        }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (screenStack.isNotEmpty()) {
                        handleBack()
                    } else {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        )

        // ---- Bind views ----
        contentFrame = findViewById(R.id.contentFrame)
        bottomNavigation = findViewById(R.id.bottom_navigation)
        toolbar = findViewById(R.id.toolbar)
        emulatorStatusBar = findViewById(R.id.emulator_status_bar)
        configureBottomNavigationAppearance()

        // ---- Toolbar ----
        setSupportActionBar(toolbar)
        toolbar.setNavigationOnClickListener {
            onToolbarClicked()
        }
        showTopLevelToolbar()
        prefs.registerOnSharedPreferenceChangeListener(serviceTitlePreferenceListener)
        updateToolbarStatus()

        // ---- Views ----
        simView = SimView(this)
        logView = LogView(this)
        logView.onSelectionChanged = {
            invalidateOptionsMenu()
        }
        settingsFragment = SettingsFragment()
        statsView = StatsView(this)
        simListView = SimList(this) { file ->
            service!!.sim.loadConfig(file.absolutePath)
            handleBack()
        }

        // Default screen
        show(simView)
        bottomNavigation.menu.findItem(R.id.bottom_nav_simulation)?.isChecked = true
        bottomNavigation.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.bottom_nav_simulation -> {
                    selectBottomScreen(simView, R.id.bottom_nav_simulation)
                    true
                }
                R.id.bottom_nav_stats -> {
                    selectBottomScreen(statsView, R.id.bottom_nav_stats)
                    true
                }
                R.id.bottom_nav_journal -> {
                    selectBottomScreen(logView, R.id.bottom_nav_journal)
                    true
                }
                R.id.bottom_nav_settings -> {
                    selectSettingsScreen()
                    true
                }
                else -> false
            }
        }
        statsView.onOpenJournal = {
            bottomNavigation.selectedItemId = R.id.bottom_nav_journal
        }
        when (selectedBottomNavigationItem) {
            R.id.bottom_nav_stats -> {
                screenStack.clear()
                show(statsView)
                bottomNavigation.menu.findItem(R.id.bottom_nav_stats)?.isChecked = true
                showTopLevelToolbar()
            }
            R.id.bottom_nav_journal -> {
                screenStack.clear()
                show(logView)
                bottomNavigation.menu.findItem(R.id.bottom_nav_journal)?.isChecked = true
                showTopLevelToolbar()
            }
            R.id.bottom_nav_settings -> {
                screenStack.clear()
                showSettings()
                bottomNavigation.menu.findItem(R.id.bottom_nav_settings)?.isChecked = true
                showTopLevelToolbar()
            }
            else -> {
                selectedBottomNavigationItem = R.id.bottom_nav_simulation
                bottomNavigation.menu.findItem(R.id.bottom_nav_simulation)?.isChecked = true
            }
        }

        // ---- Insets ----
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(contentFrame) { v, insets ->
            val systemBars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars()
            )

            v.setPadding(
                systemBars.left,
                systemBars.top,
                systemBars.right,
                systemBars.bottom
            )

            insets
        }

        // ---- Permissions ----
        if (!isPermissionsGranted()) {
            requestPermissions()
        }

        startEmulatorService()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(
            STATE_CUSTOM_SERIAL_SCRIPT_OPEN,
            ::simView.isInitialized &&
                activeScreen === simView.customViewContainer
        )
        outState.putStringArrayList(
            STATE_SIM_NAVIGATION_PATH,
            pendingSimNavigationPath.toCollection(ArrayList())
        )
        outState.putInt(STATE_BOTTOM_NAVIGATION_TAB, selectedBottomNavigationItem)
        super.onSaveInstanceState(outState)
    }

    fun startEmulatorService() {
        if ( service == null ) {
            val intent = Intent(this, EmulatorForegroundService::class.java)
            startService(intent)
        }
    }

    fun stopEmulatorService() {
        if ( service != null ) {
            stopService(
                Intent(this, EmulatorForegroundService::class.java)
            )
        }
    }

    private fun decorateActionMenuBackItems(menu: android.view.Menu) {
        for (index in 0 until menu.size()) {
            val item = menu.getItem(index)
            if (item.itemId in setOf(
                    R.id.sim_action_menu_back_add_block,
                    R.id.sim_action_menu_back_logic,
                    R.id.sim_action_menu_back_block_state,
                    R.id.sim_action_menu_back_misc,
                    R.id.sim_action_menu_back_network,
                    R.id.sim_action_menu_back_send,
                    R.id.sim_action_menu_back_receive,
                    R.id.sim_action_menu_back_execution,
                    R.id.sim_action_menu_back_display,
                    R.id.sim_action_menu_back_import,
                    R.id.sim_action_menu_back_export
                )
            ) {
                val title = SpannableString("  " + getString(R.string.sim_custom_serial_script_menu_back))
                AppCompatResources.getDrawable(this, R.drawable.arrow_back_24dp)?.mutate()?.let { icon ->
                    val iconSize = (18f * resources.displayMetrics.density).toInt()
                    icon.setBounds(0, 0, iconSize, iconSize)
                    title.setSpan(
                        ImageSpan(icon, ImageSpan.ALIGN_BOTTOM),
                        0,
                        1,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
                item.title = title
            }
            item.subMenu?.let(::decorateActionMenuBackItems)
        }
    }

    private fun decorateActionMenuBlockIcons(menu: android.view.Menu) {
        (menu as? androidx.appcompat.view.menu.MenuBuilder)?.setOptionalIconsVisible(true)
        for (index in 0 until menu.size()) {
            val item = menu.getItem(index)
            BlockIconResources.forAddMenuItem(item.itemId)?.let(item::setIcon)
            item.subMenu?.let(::decorateActionMenuBlockIcons)
        }
    }

    override fun onCreateOptionsMenu(menu: android.view.Menu): Boolean {
        menuInflater.inflate(R.menu.menu, menu)
        decorateActionMenuBackItems(menu)
        decorateActionMenuBlockIcons(menu)
        actionOptionsMenu = menu
        return true
    }

    private fun navigateActionMenuTo(vararg path: Int) {
        val rootMenu = actionOptionsMenu ?: return
        window.decorView.post {
            openOptionsMenu()
            var currentMenu: android.view.Menu = rootMenu
            path.forEach { itemId ->
                val parentItem = currentMenu.findItem(itemId) ?: return@post
                currentMenu.performIdentifierAction(
                    itemId,
                    android.view.Menu.FLAG_PERFORM_NO_CLOSE
                )
                currentMenu = parentItem.subMenu ?: return@post
            }
        }
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_sim_toggle -> {
                if (::simView.isInitialized) simView.toggleSimulation()
                true
            }
            R.id.action_show_connected_clients -> {
                if (::simView.isInitialized) simView.showConnectedClients()
                true
            }
            R.id.sim_action_menu_back_add_block -> {
                navigateActionMenuTo()
                true
            }
            R.id.sim_action_menu_back_logic -> {
                navigateActionMenuTo(R.id.sim_custom_serial_script_add_block)
                true
            }
            R.id.sim_action_menu_back_block_state -> {
                navigateActionMenuTo(
                    R.id.sim_custom_serial_script_add_block,
                    R.id.sim_custom_serial_script_category_logic
                )
                true
            }
            R.id.sim_action_menu_back_send,
            R.id.sim_action_menu_back_receive -> {
                navigateActionMenuTo(
                    R.id.sim_custom_serial_script_add_block,
                    R.id.sim_custom_serial_script_category_network
                )
                true
            }
            R.id.sim_action_menu_back_misc,
            R.id.sim_action_menu_back_network -> {
                navigateActionMenuTo(R.id.sim_custom_serial_script_add_block)
                true
            }
            R.id.sim_action_menu_back_execution,
            R.id.sim_action_menu_back_display,
            R.id.sim_action_menu_back_import,
            R.id.sim_action_menu_back_export -> {
                navigateActionMenuTo()
                true
            }


            R.id.sim_menu_clear -> {
                service!!.sim.ecuClear()
                SimGeneratorGuiManager.clear()
                true
            }

            R.id.sim_ecu_gui_menu_start_godot -> {
                godotGui?.show()
                true
            }

            R.id.sim_menu_load_latest -> {
                val dir = File(filesDir, "config")
                val latest = dir.listFiles()
                    ?.filter { it.extension == "json" }
                    ?.maxByOrNull { it.lastModified() }

                if (latest != null) {
                    service!!.sim.loadConfig(latest.absolutePath)
                    appendLog(getString(R.string.sim_list_load_latest_success, latest.name), LogLevel.INFO)
                } else {
                    appendLog(getString(R.string.sim_list_load_latest_no_config), LogLevel.ERROR)
                }
                true
            }

            R.id.sim_menu_import_clipboard -> {

                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val clip = clipboard.primaryClip

                val text = clip?.getItemAt(0)?.text?.toString()

                if (text.isNullOrBlank()) {
                    return true
                }

                try {
                    service!!.sim.loadConfigJSON(text)
                } catch (e: Exception) {
                }

                true
            }

            R.id.sim_menu_export_clipboard -> {

                try {
                    val json = service!!.sim.saveConfigAsJson()

                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    val clip = android.content.ClipData.newPlainText(getString(R.string.sim_menu_export_clipboard_content_title), json)

                    clipboard.setPrimaryClip(clip)

                } catch (e: Exception) {
                }

                true
            }

            R.id.sim_menu_load -> {
                showNestedScreen(simListView)
                true
            }

            R.id.sim_menu_save_as -> {
                showSaveAsDialog()
                true
            }
            R.id.sim_list_menu_delete -> {
                simListView.onDelete()
                true
            }
            R.id.sim_list_menu_export -> {
                simListView.onExport()
                true
            }
            R.id.sim_list_menu_export_file -> {
                simListView.onExportFile()
                true
            }
            R.id.sim_list_menu_open -> {
                simListView.onOpenSimConfig()
                true
            }
            R.id.sim_list_menu_share -> {
                simListView.shareConfigAsText()
                true
            }
            R.id.sim_custom_serial_script_export_clipboard -> {
                service!!.sim.customSerialScreen.onExportClipboard()
                true
            }
            R.id.sim_custom_serial_script_import_clipboard -> {
                service!!.sim.customSerialScreen.onImportClipboard()
                true
            }
            R.id.sim_custom_serial_script_import_file -> {
                service!!.sim.customSerialScreen.onImportFile()
                true
            }
            R.id.sim_custom_serial_script_export_file -> {
                service!!.sim.customSerialScreen.onExportFile()
                true
            }
            R.id.sim_custom_serial_script_export_share -> {
                service!!.sim.customSerialScreen.shareConfigAsText()
                true
            }
            R.id.sim_custom_serial_script_add_start -> {
                service!!.sim.customSerialScreen.onAddStart()
                true
            }
            R.id.sim_custom_serial_script_add_log -> {
                service!!.sim.customSerialScreen.onAddLog()
                true
            }
            R.id.sim_custom_serial_script_add_delay -> {
                service!!.sim.customSerialScreen.onAddDelay()
                true
            }
            R.id.sim_custom_serial_script_add_receive_raw -> {
                service!!.sim.customSerialScreen.onAddRecv()
                true
            }
            R.id.sim_custom_serial_script_add_vehicle_commands_receive -> {
                service!!.sim.customSerialScreen.onAddVehicleCommandsReceive()
                true
            }
            R.id.sim_custom_serial_script_add_send_raw -> {
                service!!.sim.customSerialScreen.onAddSend()
                true
            }
            R.id.sim_custom_serial_script_add_vehicle_command_send -> {
                service!!.sim.customSerialScreen.onAddVehicleCommandSend()
                true
            }
            R.id.sim_custom_serial_script_add_custom_signal -> {
                service!!.sim.customSerialScreen.onAddCustomSignal()
                true
            }
            R.id.sim_custom_serial_script_add_send_signal -> {
                service!!.sim.customSerialScreen.onAddSendSignal()
                true
            }
            R.id.sim_custom_serial_script_add_signal_multiplexer -> {
                service!!.sim.customSerialScreen.onAddSignalMultiplexer()
                true
            }
            R.id.sim_custom_serial_script_add_variable_write -> {
                service!!.sim.customSerialScreen.onAddVariableWrite()
                true
            }
            R.id.sim_custom_serial_script_add_variable_controller -> {
                service!!.sim.customSerialScreen.onAddVariableController()
                true
            }
            R.id.sim_custom_serial_script_add_ecu -> {
                service!!.sim.customSerialScreen.onAddEcu()
                true
            }
            R.id.sim_custom_serial_script_add_container -> {
                service!!.sim.customSerialScreen.onAddContainer()
                true
            }
            R.id.sim_custom_serial_script_add_controls -> {
                service!!.sim.customSerialScreen.onAddControls()
                true
            }
            R.id.sim_custom_serial_script_add_and -> {
                service!!.sim.customSerialScreen.onAddAnd()
                true
            }
            R.id.sim_custom_serial_script_add_or -> {
                service!!.sim.customSerialScreen.onAddOr()
                true
            }
            R.id.sim_custom_serial_script_add_xor -> {
                service!!.sim.customSerialScreen.onAddXor()
                true
            }
            R.id.sim_custom_serial_script_add_not -> {
                service!!.sim.customSerialScreen.onAddNot()
                true
            }
            R.id.sim_custom_serial_script_add_path_router -> {
                service!!.sim.customSerialScreen.onAddPathRouter()
                true
            }
            R.id.sim_custom_serial_script_add_join -> {
                service!!.sim.customSerialScreen.onAddJoin()
                true
            }
            R.id.sim_custom_serial_script_add_client_connected -> {
                service!!.sim.customSerialScreen.onAddClientConnected()
                true
            }
            R.id.sim_custom_serial_script_add_client_disconnected -> {
                service!!.sim.customSerialScreen.onAddClientDisconnected()
                true
            }
            R.id.sim_custom_serial_script_clear -> {
                service!!.sim.customSerialScreen.clearWithDialog()
                true
            }
            R.id.sim_custom_serial_script_del -> {
                service!!.sim.customSerialScreen.onDelete()
                true
            }
            R.id.sim_custom_serial_script_dup -> {
                service!!.sim.customSerialScreen.onDuplicate()
                true
            }
            R.id.sim_custom_serial_script_shadow_copy -> {
                service!!.sim.customSerialScreen.onShadowCopy()
                true
            }
            R.id.sim_custom_serial_script_convert_to_ecu -> {
                service!!.sim.customSerialScreen.onConvertSelectedContainerToEcu()
                true
            }
            R.id.sim_custom_serial_script_convert_to_controls -> {
                service!!.sim.customSerialScreen.onConvertSelectedContainerToControls()
                true
            }
            R.id.sim_custom_serial_script_convert_to_and -> {
                service!!.sim.customSerialScreen.onConvertSelectedGateTo(
                    com.github.autodiag2.elm327emu.sim.serial.BlockController.Type.AND
                )
                true
            }
            R.id.sim_custom_serial_script_convert_to_or -> {
                service!!.sim.customSerialScreen.onConvertSelectedGateTo(
                    com.github.autodiag2.elm327emu.sim.serial.BlockController.Type.OR
                )
                true
            }
            R.id.sim_custom_serial_script_convert_to_xor -> {
                service!!.sim.customSerialScreen.onConvertSelectedGateTo(
                    com.github.autodiag2.elm327emu.sim.serial.BlockController.Type.XOR
                )
                true
            }
            R.id.sim_custom_serial_script_convert_to_not -> {
                service!!.sim.customSerialScreen.onConvertSelectedGateTo(
                    com.github.autodiag2.elm327emu.sim.serial.BlockController.Type.NOT
                )
                true
            }
            R.id.sim_custom_serial_script_explain_failure -> {
                service!!.sim.customSerialScreen.onExplainFailure()
                true
            }
            R.id.sim_custom_serial_script_start -> {
                service!!.sim.customSerialScreen.onStart()
                true
            }
            R.id.sim_custom_serial_script_stop -> {
                service!!.sim.customSerialScreen.onStop()
                true
            }
            R.id.sim_custom_serial_script_show_variables -> {
                service!!.sim.customSerialScreen.onShowVariables()
                true
            }
            R.id.sim_custom_serial_script_show_sources -> {
                service!!.sim.customSerialScreen.onShowSources()
                true
            }
            R.id.sim_custom_serial_script_auto_format -> {
                service!!.sim.customSerialScreen.autoFormatScript()
                true
            }
            R.id.sim_custom_serial_script_align_horizontally -> {
                service!!.sim.customSerialScreen.alignSelectedBlocksHorizontally()
                true
            }
            R.id.sim_custom_serial_script_align_vertically -> {
                service!!.sim.customSerialScreen.alignSelectedBlocksVertically()
                true
            }
            R.id.logview_search -> {
                logController.view?.toggleTopBar()
                true
            }
            R.id.logview_download -> {
                logController.download()
                true
            }
            R.id.logview_download_as -> {
                logController.save()
                true
            }
            R.id.logview_clear -> {
                logController.clear()
                true
            }
            R.id.stats_reset_data -> {
                emulatorService?.stats?.reset()
                if (::logController.isInitialized) logController.clear()
                true
            }
            R.id.logview_unselect_all -> {
                logView.unselectAll()
                true
            }
            R.id.logview_copy -> {
                val hasSelection = logView.hasSelection()
                val text = if (hasSelection) {
                    logView.selectedLogAscii()
                } else {
                    logView.allLogAscii()
                }
                if (text.isNotEmpty()) {
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    val clip = android.content.ClipData.newPlainText(
                        getString(
                            if (hasSelection) R.string.logview_copy_content_title
                            else R.string.logview_copy_log_content_title
                        ),
                        text
                    )
                    clipboard.setPrimaryClip(clip)
                    Toast.makeText(
                        this,
                        if (hasSelection) R.string.logview_copy_success else R.string.logview_copy_log_success,
                        Toast.LENGTH_SHORT
                    ).show()
                }
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    // -------------------------------
    // Permissions
    // -------------------------------

    fun isPermissionsGranted(): Boolean {
        val bluetoothGranted =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                (
                    checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
                    checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED
                )

        return bluetoothGranted
    }

    fun requestPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val permissions = mutableListOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE
            )

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                permissions.add(Manifest.permission.POST_NOTIFICATIONS)
            }

            requestPermissions(permissions.toTypedArray(), REQUEST_CODE)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                REQUEST_CODE
            )
        }
    }

    // -------------------------------
    // Logic
    // -------------------------------

    fun requestNearbyWifiPermission(callback: (Boolean) -> Unit) {
        pendingWifiHotspotPermCallback = callback;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            nearbyWifiPermissionLauncher.launch(
                Manifest.permission.NEARBY_WIFI_DEVICES
            )
        } else {
            nearbyWifiPermissionLauncher.launch(
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        }
    }

    fun showBluetoothEnablePopup() {
        runOnUiThread {
            if (isFinishing || isDestroyed || bluetoothEnableRequestPending ||
                service?.bridgeOrchestrator?.isStarted() != true ||
                BluetoothPermissions.missing(this, advertising = false).isNotEmpty()
            ) return@runOnUiThread

            bluetoothEnableRequestPending = true
            try {
                enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            } catch (e: SecurityException) {
                bluetoothEnableRequestPending = false
                appendLog(getString(R.string.log_main_bluetooth_enable_failed), LogLevel.ERROR)
            }
        }
    }

    fun appendLog(text: String, level: LogLevel = LogLevel.DEBUG) {
        logController.append(text, level)
    }

    override fun onDestroy() {
        prefs.unregisterOnSharedPreferenceChangeListener(serviceTitlePreferenceListener)
        MainActivityRef.activity = null
        EmulatorForegroundService.activity = null
        super.onDestroy()
    }

}
