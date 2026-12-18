package com.github.autodiag2.elm327emu.sim

import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.text.TextWatcher
import androidx.core.content.ContextCompat
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import androidx.core.view.ViewCompat
import androidx.core.widget.ImageViewCompat
import androidx.appcompat.widget.AppCompatToggleButton
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import android.widget.ToggleButton
import android.widget.SeekBar
import android.widget.Switch
import androidx.cardview.widget.CardView
import java.io.File
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.MainActivity
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.libautodiag
import com.github.autodiag2.elm327emu.sim.ecu.Ecu
import com.github.autodiag2.elm327emu.sim.ecu.EcuAddress
import com.github.autodiag2.elm327emu.sim.ecu.EcuType
import com.github.autodiag2.elm327emu.sim.ecu.EcuGuiView
import com.github.autodiag2.elm327emu.ui.JsonConfigurable
import com.github.autodiag2.elm327emu.sim.Sim.CustomSerialExample
import com.github.autodiag2.elm327emu.IgnitionState
import android.widget.FrameLayout
import android.widget.ImageView
import com.github.autodiag2.elm327emu.com.Bridge
import com.github.autodiag2.elm327emu.sim.serial.CustomViewContainer
import com.github.autodiag2.elm327emu.sim.serial.CustomView
import com.github.autodiag2.elm327emu.sim.serial.BlockController
import com.github.autodiag2.elm327emu.sim.serial.ShadowBlockController
import com.github.autodiag2.elm327emu.sim.serial.ControlsContainerBlockController
import com.github.autodiag2.elm327emu.sim.serial.PathRouterBlockController
import com.github.autodiag2.elm327emu.sim.serial.CustomSignalBlockController
import com.github.autodiag2.elm327emu.sim.serial.SignalSendBlockController
import android.util.Log
import com.github.autodiag2.elm327emu.com.BridgeOrchestrator
import java.util.Locale

const val SELECTED_SCRIPT_KEY = "sim_custom_serial_script_selected_script"
const val SELECTED_SCRIPT_NAME = "elm327 basic"

class SimView(private val context: Context): FrameLayout(context) {

    lateinit var customViewContainer: CustomViewContainer
    val prefs by lazy { context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE) }

    public val ecuListView: ViewGroup
    private val ecuAddSelect: Spinner
    private lateinit var customSerialScriptSpinner: Spinner
    private lateinit var customSerialScriptAdapter: ArrayAdapter<String>
    private var customSerialExamples = emptyList<CustomSerialExample>()
    private var customSerialScriptsSetup = false
    private var initializingCustomSerialScripts = false
    private var loadedCustomSerialScriptSelector: String? = null
    private var managedResponseEcus: List<Ecu> = emptyList()
    private var managedResponsesEditMode =
        prefs.getBoolean("sim_managed_responses_edit_mode", false)
    private var customSerialScriptEditMode =
        prefs.getBoolean("sim_custom_serial_script_edit_mode", false)
    private var connectedClientCount = 0
    val connectedClientsActionDescription: String
        get() = getString(R.string.sim_connected_clients_format, connectedClientCount)
    private val ecuAddressPattern = Regex("^[0-9A-Fa-f]{2}$")
    private fun selectedType(): EcuType = EcuType.entries[ecuAddSelect.selectedItemPosition]
    private val activity: MainActivity

    // -- Controller events --
    public lateinit var onAddEcu: ((address: EcuAddress, name: String, type: EcuType) -> Unit)
    public lateinit var getCustomSerialExamples: (() -> List<CustomSerialExample>)
    public lateinit var loadCustomSerialExample: ((example: CustomSerialExample) -> Unit)
    public lateinit var onToggleStart: (() -> Unit)
    public lateinit var onScriptOpen: (() -> Unit)
    public lateinit var isRunning: (() -> Boolean)
    public lateinit var getJson: (() -> String)
    public lateinit var onStop: (() -> Unit)
    public lateinit var onStart: (() -> Unit)
    public lateinit var onEcuRemoveByAddress: ((address: EcuAddress) -> Unit)
    public lateinit var onShowConnectedClients: (() -> Unit)
    public var onControlValueChanged: ((block: BlockController, value: Double, committed: Boolean) -> Unit) = { _, _, _ -> }
    public var onPathRouterTargetToggle: ((router: PathRouterBlockController, targetId: Int) -> Boolean) = { _, _ -> false }
    public var isScriptBlockInactive: ((block: BlockController) -> Boolean) = { false }
    // -- End Controller events --

    init {
        this.activity = context as MainActivity
        LayoutInflater.from(context).inflate(R.layout.sim, this, true)
        ecuListView = findViewById(R.id.ecu_list)
        val addEcuBtn = findViewById<ImageButton>(R.id.add_ecu)
        val ecuIdInput = findViewById<EditText>(R.id.ecu_id_input)
        val ecuAddressError = findViewById<TextView>(R.id.ecu_address_error)
        ecuAddSelect = findViewById(R.id.ecu_type_spinner)

        val types = EcuType.entries
        val labels = types.map { activity.getString(it.label_id) }

        val adapter = ArrayAdapter(
            activity,
            R.layout.sim_ecu_type_selected,
            labels
        )

        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        ecuAddSelect.adapter = adapter
        ecuAddSelect.isFocusable = false
        ecuAddSelect.setOnTouchListener { _, _ -> true }
        ecuIdInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                updateEcuAddressAppearance(ecuIdInput, ecuAddressError)
            }
        })
        updateEcuAddressAppearance(ecuIdInput, ecuAddressError)
        addEcuBtn.setOnClickListener {
            val type = selectedType()
            val hexStr = ecuIdInput.text.toString().trim()

            if (!isValidEcuAddress(hexStr)) {
                updateEcuAddressAppearance(ecuIdInput, ecuAddressError)
                ecuIdInput.requestFocus()
                return@setOnClickListener
            }

            val address = try {
                if (hexStr.isEmpty()) Ecu.DEFAULT_ADDRESS.toInt() and 0xFF
                else hexStr.toInt(16) and 0xFF
            } catch (e: Exception) {
                updateEcuAddressAppearance(ecuIdInput, ecuAddressError)
                return@setOnClickListener
            }

            onAddEcu.invoke(address.toByte(), getString(type.label_id), type)
        }
        findViewById<ImageButton>(R.id.ecu_type_edit).setOnClickListener {
            ecuAddSelect.performClick()
        }
        findViewById<ImageButton>(R.id.managed_responses_edit_mode).setOnClickListener {
            setManagedResponsesEditMode(!managedResponsesEditMode)
        }
        findViewById<ImageButton>(R.id.managed_responses_view_mode).setOnClickListener {
            val showingControls = isManagedResponseControlsMode()
            prefs.edit().putBoolean("sim_managed_responses_display_controls", !showingControls).apply()
            renderManagedResponseEcus()
        }
        findViewById<ImageButton>(R.id.custom_serial_script_edit_mode).setOnClickListener {
            setCustomSerialScriptEditMode(!customSerialScriptEditMode)
        }

        findViewById<ImageButton>(R.id.custom_serial_script_select).setOnClickListener {
            if (::customSerialScriptSpinner.isInitialized) {
                customSerialScriptSpinner.performClick()
            }
        }
        findViewById<ImageButton>(R.id.custom_serial_script_edit).setOnClickListener {
            if (::onScriptOpen.isInitialized) onScriptOpen.invoke()
        }
        applyManagedResponsesEditMode()
        applyCustomSerialScriptEditMode()
        updateConnectedClientsButton()

        findViewById<Button>(
            R.id.sim_custom_serial_script_save
        ).setOnClickListener {
            showSaveCustomSerialDialog(getJson.invoke())
        }
        findViewById<ImageButton>(R.id.sim_custom_serial_script_delete).setOnClickListener {
            deleteSelectedCustomSerialScript()
        }
        
        findViewById<ImageButton>(
            R.id.sim_custom_serial_script_play_pause
        ).setOnClickListener {
            onToggleStart.invoke()
        }
        findViewById<ToggleButton>(R.id.ignition_state).apply {
            val attributes = context.theme.obtainStyledAttributes(
                intArrayOf(
                    R.attr.colorAccentSuccess,
                    R.attr.colorAccentInProgress
                )
            )
            val colorSuccess = attributes.getColor(
                0,
                0xff00ff00.toInt()
            )
            val colorInProgress = attributes.getColor(
                1,
                0xff009688.toInt()
            )
            attributes.recycle()
            ViewCompat.setBackgroundTintList(this, ColorStateList(
                arrayOf(
                    intArrayOf(android.R.attr.state_checked),
                    intArrayOf()
                ),
                intArrayOf(
                    colorSuccess,
                    colorInProgress
                )
            ))

            isChecked = libautodiag.getIgnitionStateAs() == IgnitionState.ON
            contentDescription = getString(
                if (isChecked) R.string.sim_ignition_on else R.string.sim_ignition_off
            )

            setOnCheckedChangeListener { _, isChecked ->
                contentDescription = getString(
                    if (isChecked) R.string.sim_ignition_on else R.string.sim_ignition_off
                )
                libautodiag.setIgnitionState(
                    if (isChecked) IgnitionState.ON else IgnitionState.OFF
                )
            }
        }
        customViewContainer = CustomViewContainer(context)
        refreshScriptControls(emptyList())
    }

    fun refreshScriptControls(blocks: List<BlockController>) {
        val controlsArea = findViewById<LinearLayout>(R.id.custom_serial_controls)
        controlsArea.removeAllViews()
        val controls = blocks.filterIsInstance<ControlsContainerBlockController>()
        val hasConfiguredPathRouters = blocks.filterIsInstance<PathRouterBlockController>()
            .any { it.view?.getPathRouterTargets()?.isNotEmpty() == true }
        if (controls.isEmpty() && !hasConfiguredPathRouters) {
            controlsArea.addView(TextView(context).apply {
                setText(R.string.sim_custom_serial_controls_empty)
                setPadding(dp(12), dp(12), dp(12), dp(12))
            })
            return
        }

        if (controls.isNotEmpty()) {
            val titleColors = context.obtainStyledAttributes(intArrayOf(android.R.attr.textColorPrimary)).let { attributes ->
                try {
                    attributes.getColorStateList(0)
                } finally {
                    attributes.recycle()
                }
            }
            val columns = if (resources.configuration.smallestScreenWidthDp >= 600 ||
                resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            ) 2 else 1
            controls.forEach { container ->
                val group = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                }
                if (container.name.isNotBlank()) {
                    group.addView(TextView(context).apply {
                        text = container.name
                        textSize = 16f
                        titleColors?.let { setTextColor(it) }
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        setPadding(dp(8), dp(8), dp(8), dp(4))
                    })
                }

                val grid = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                val shadows = container.children.mapNotNull { childId ->
                    blocks.find { it.id == childId } as? ShadowBlockController
                }
                shadows.chunked(columns).forEach { rowShadows ->
                    val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                    rowShadows.forEach { shadow ->
                        row.addView(createControlCard(shadow), LinearLayout.LayoutParams(
                            0,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            1f
                        ).apply {
                            setMargins(dp(4), dp(4), dp(4), dp(4))
                        })
                    }
                    if (rowShadows.size < columns) {
                        row.addView(View(context), LinearLayout.LayoutParams(
                            0,
                            1,
                            (columns - rowShadows.size).toFloat()
                        ))
                    }
                    grid.addView(row, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ))
                }
                group.addView(grid)
                controlsArea.addView(group, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(12)
                })
            }
        }
        refreshPathRouters(blocks, controlsArea)
    }

    fun setManagedResponseEcus(ecus: List<Ecu>) {
        managedResponseEcus = ecus.toList()
        renderManagedResponseEcus()
    }

    private fun setManagedResponsesEditMode(enabled: Boolean) {
        if (managedResponsesEditMode == enabled) return
        managedResponsesEditMode = enabled
        prefs.edit().putBoolean("sim_managed_responses_edit_mode", enabled).apply()
        applyManagedResponsesEditMode()
    }

    private fun applyManagedResponsesEditMode() {
        findViewById<View>(R.id.managed_responses_editor).visibility =
            if (managedResponsesEditMode) View.VISIBLE else View.GONE
        findViewById<ImageButton>(R.id.ecu_type_edit).visibility =
            if (managedResponsesEditMode) View.VISIBLE else View.GONE
        findViewById<ImageButton>(R.id.managed_responses_edit_mode).apply {
            isSelected = managedResponsesEditMode
            contentDescription = getString(
                if (managedResponsesEditMode) R.string.sim_managed_responses_finish_editing
                else R.string.sim_managed_responses_edit_mode
            )
            ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(
                ContextCompat.getColor(
                    context,
                    if (managedResponsesEditMode) R.color.sol_base3 else R.color.sol_blue
                )
            ))
        }
        findViewById<ImageButton>(R.id.managed_responses_view_mode).visibility =
            if (managedResponsesEditMode || managedResponseEcus.isEmpty()) View.GONE else View.VISIBLE
        renderManagedResponseEcus()
    }

    private fun isManagedResponseControlsMode(): Boolean =
        if (prefs.contains("sim_managed_responses_display_controls")) {
            prefs.getBoolean("sim_managed_responses_display_controls", false)
        } else {
            managedResponseEcus.size == 1
        }

    private fun updateManagedResponsesViewModeButton() {
        val button = findViewById<ImageButton>(R.id.managed_responses_view_mode)
        val showingControls = !managedResponsesEditMode && isManagedResponseControlsMode()
        button.visibility = if (managedResponsesEditMode || managedResponseEcus.isEmpty()) View.GONE else View.VISIBLE
        button.setImageResource(if (showingControls) R.drawable.ic_ecu_list else R.drawable.ic_ecu_controls)
        button.contentDescription = getString(
            if (showingControls) R.string.sim_managed_responses_show_list
            else R.string.sim_managed_responses_show_controls
        )
    }

    private fun setCustomSerialScriptEditMode(enabled: Boolean) {
        if (customSerialScriptEditMode == enabled) return
        customSerialScriptEditMode = enabled
        prefs.edit().putBoolean("sim_custom_serial_script_edit_mode", enabled).apply()
        applyCustomSerialScriptEditMode()
    }

    private fun applyCustomSerialScriptEditMode() {
        findViewById<View>(R.id.custom_serial_script_edit_actions).visibility =
            if (customSerialScriptEditMode) View.VISIBLE else View.GONE
        findViewById<ImageButton>(R.id.custom_serial_script_edit).visibility =
            if (customSerialScriptEditMode) View.VISIBLE else View.GONE
        findViewById<ImageButton>(R.id.custom_serial_script_edit_mode).apply {
            isSelected = customSerialScriptEditMode
            contentDescription = getString(
                if (customSerialScriptEditMode) R.string.sim_custom_serial_script_finish_editing
                else R.string.sim_custom_serial_script_edit_mode
            )
            ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(
                ContextCompat.getColor(
                    context,
                    if (customSerialScriptEditMode) R.color.sol_base3 else R.color.sol_blue
                )
            ))
        }
    }

    private fun renderManagedResponseEcus() {
        ecuListView.removeAllViews()
        updateManagedResponsesViewModeButton()
        if (managedResponseEcus.isEmpty()) {
            if (!managedResponsesEditMode) {
                ecuListView.addView(TextView(context).apply {
                    setText(R.string.sim_no_ecu_in_content)
                    setPadding(dp(8), dp(12), dp(8), dp(12))
                })
            }
            return
        }

        if (!managedResponsesEditMode && isManagedResponseControlsMode()) {
            managedResponseEcus.forEach { ecu ->
                if (managedResponseEcus.size > 1) {
                    ecuListView.addView(TextView(context).apply {
                        text = ecuTitle(ecu)
                        textSize = 16f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        setPadding(dp(4), dp(10), dp(4), dp(8))
                    })
                }
                ecu.view?.let { ecuView ->
                    (ecuView.parent as? ViewGroup)?.removeView(ecuView)
                    val guiView = ecuView as? EcuGuiView
                    guiView?.setEmbeddedOverviewMode(true)
                    ecuView.onShow()
                    ecuListView.addView(
                        ecuView,
                        ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            when (ecu.type) {
                                EcuType.gui, EcuType.random, EcuType.cycle, EcuType.citroen_c5_x7 ->
                                    ViewGroup.LayoutParams.WRAP_CONTENT
                                else -> embeddedEcuViewHeight()
                            }
                        )
                    )
                }
            }
            return
        }

        managedResponseEcus.forEach { ecu ->
            (ecu.view as? EcuGuiView)?.setEmbeddedOverviewMode(false)
            addEcuRow(ecu)
        }
    }

    private fun ecuTitle(ecu: Ecu): String =
        "ECU 0x${ecu.address.toUByte().toString(16).uppercase()} (${ecu.displayName})"

    private fun embeddedEcuViewHeight(): Int {
        val fallbackHeightDp = (resources.displayMetrics.heightPixels / resources.displayMetrics.density).toInt() - 160
        return maxOf(height.takeIf { it > dp(200) } ?: dp(fallbackHeightDp), dp(520))
    }

    private fun refreshPathRouters(blocks: List<BlockController>, controlsArea: LinearLayout) {
        val controlsRouterIds = blocks.filterIsInstance<ControlsContainerBlockController>()
            .flatMap { container -> container.children }
            .mapNotNull { childId ->
                (blocks.find { it.id == childId } as? ShadowBlockController)
                    ?.resolveShadowTarget()?.id
            }
            .toSet()
        val routers = blocks.filterIsInstance<PathRouterBlockController>().mapNotNull { router ->
            val targets = router.view?.getPathRouterTargets().orEmpty()
            router.takeIf { targets.isNotEmpty() && it.id !in controlsRouterIds }?.let { it to targets }
        }
        routers.forEach { (router, targets) ->
            val routerActive = !isScriptBlockInactive(router)
            val card = CardView(context).apply {
                radius = dp(8).toFloat()
                cardElevation = 0f
                useCompatPadding = false
                preventCornerOverlap = false
                alpha = if (routerActive) 1f else 0.45f
                setCardBackgroundColor(android.graphics.Color.TRANSPARENT)
            }
            val content = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(8), dp(12), dp(12))
                setBackgroundResource(R.drawable.sim_overview_control_border)
            }
            content.addView(TextView(context).apply {
                text = router.name
                textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            appendPathRouterControls(content, router, routerActive, targets)
            card.addView(content)
            controlsArea.addView(card, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            })
        }
    }

    private fun createControlCard(shadow: ShadowBlockController): View {
        val target = shadow.resolveShadowTarget()
        val shadowView = shadow.view
        val controlActive = target != null && !isScriptBlockInactive(target)
        val card = CardView(context).apply {
            radius = dp(8).toFloat()
            cardElevation = 0f
            useCompatPadding = false
            preventCornerOverlap = false
            alpha = if (controlActive) 1f else 0.45f
            setCardBackgroundColor(android.graphics.Color.TRANSPARENT)
        }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(12))
            setBackgroundResource(R.drawable.sim_overview_control_border)
        }
        content.addView(TextView(context).apply {
            text = shadowView?.controlsDisplayTitle()
                ?: target?.name.orEmpty()
            textSize = 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        val details = TextView(context).apply {
            text = shadowView?.controlsDisplaySummary().orEmpty()
            textSize = 13f
        }
        if (details.text.isNotBlank()) content.addView(details)

        if (target is PathRouterBlockController) {
            appendPathRouterControls(
                content,
                target,
                controlActive,
                target.view?.getPathRouterTargets().orEmpty()
            )
        } else if (target != null && target.hasSignalSlider()) {
            val minimum = target.getSignalMin()
            val maximum = target.getSignalMax()
            val slider = target as? com.github.autodiag2.elm327emu.sim.serial.SignalSliderController
            if (minimum != null && maximum != null && slider != null && maximum >= minimum) {
                if (shadowView?.hasBinaryControlsWidget() == true || isBinarySignal(target)) {
                    val toggle = Switch(context).apply {
                        contentDescription = shadowView?.controlsDisplayTitle() ?: target.name
                        isEnabled = controlActive
                        isChecked = slider.signalValue >= 0.5
                    }
                    toggle.setOnCheckedChangeListener { _, checked ->
                        onControlValueChanged(target, if (checked) 1.0 else 0.0, true)
                        details.text = shadowView?.controlsDisplaySummary().orEmpty()
                    }
                    content.addView(toggle)
                } else {
                    val seekBar = SeekBar(context).apply {
                        max = 1000
                        isEnabled = controlActive && maximum > minimum
                        progress = if (maximum == minimum) 0 else
                            (((slider.signalValue - minimum) / (maximum - minimum)) * max).toInt().coerceIn(0, max)
                    }
                    seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                            if (!fromUser || maximum == minimum) return
                            val value = minimum + (maximum - minimum) * progress.toDouble() / bar.max
                            onControlValueChanged(target, value, false)
                            details.text = shadowView?.controlsDisplaySummary().orEmpty()
                        }

                        override fun onStartTrackingTouch(bar: SeekBar) {}

                        override fun onStopTrackingTouch(bar: SeekBar) {
                            onControlValueChanged(target, slider.signalValue, true)
                        }
                    })
                    content.addView(seekBar)
                }
            }
        }
        card.addView(content)
        return card
    }

    private fun appendPathRouterControls(
        content: LinearLayout,
        router: PathRouterBlockController,
        routerActive: Boolean,
        targets: List<BlockController>
    ) {
        val screenWidthDp = resources.configuration.screenWidthDp
        val columns = when {
            screenWidthDp >= 720 -> 3
            screenWidthDp >= 320 -> 2
            else -> 1
        }
        val grid = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val rows = List((targets.size + columns - 1) / columns) {
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                weightSum = columns.toFloat()
                grid.addView(this, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ))
            }
        }

        targets.forEachIndexed { index, target ->
            val label = router.view?.getPathRouterButtonLabel(index)
                ?.takeIf { it.isNotBlank() } ?: (index + 1).toString()
            var acceptedState = target.id !in router.disabledPathTargets
            val button = AppCompatToggleButton(context).apply {
                textOn = label
                textOff = label
                isSingleLine = false
                gravity = android.view.Gravity.CENTER
                minWidth = 0
                minHeight = dp(48)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                textSize = 14f
                isChecked = acceptedState
                isEnabled = routerActive
                contentDescription = label
            }
            updatePathRouterButtonStyle(button, acceptedState, routerActive)

            lateinit var listener: android.widget.CompoundButton.OnCheckedChangeListener
            listener = android.widget.CompoundButton.OnCheckedChangeListener { _, checked ->
                if (onPathRouterTargetToggle(router, target.id)) {
                    acceptedState = checked
                    updatePathRouterButtonStyle(button, acceptedState, routerActive)
                } else {
                    button.setOnCheckedChangeListener(null)
                    button.isChecked = acceptedState
                    updatePathRouterButtonStyle(button, acceptedState, routerActive)
                    button.setOnCheckedChangeListener(listener)
                }
            }
            button.setOnCheckedChangeListener(listener)

            val params = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(4), dp(4), dp(4), dp(4))
            }
            rows[index / columns].addView(button, params)
        }
        content.addView(grid, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
    }

    private fun isBinarySignal(block: BlockController): Boolean {
        if (block !is CustomSignalBlockController && block !is SignalSendBlockController) return false
        val minimum = block.getSignalMin() ?: return false
        val maximum = block.getSignalMax() ?: return false
        val step = block.getSignalStep() ?: return false
        return minimum == 0.0 && maximum == 1.0 && step >= 1.0
    }

    private fun updatePathRouterButtonStyle(
        button: ToggleButton,
        checked: Boolean,
        routerActive: Boolean
    ) {
        val isEnabledRoute = checked && routerActive
        val backgroundColor = if (isEnabledRoute) {
            ContextCompat.getColor(context, R.color.sol_blue)
        } else {
            resolveThemeColor(androidx.appcompat.R.attr.colorPrimary, R.color.sol_base2)
        }
        val foregroundColor = if (isEnabledRoute) {
            ContextCompat.getColor(context, R.color.sol_base3)
        } else {
            resolveThemeColor(com.google.android.material.R.attr.colorOnPrimary, R.color.sol_base00)
        }
        ViewCompat.setBackgroundTintList(button, ColorStateList.valueOf(backgroundColor))
        button.setTextColor(ColorStateList.valueOf(foregroundColor))
    }

    private fun resolveThemeColor(attribute: Int, fallbackColor: Int): Int {
        val value = android.util.TypedValue()
        if (!activity.theme.resolveAttribute(attribute, value, true)) {
            return ContextCompat.getColor(context, fallbackColor)
        }
        return if (value.resourceId != 0) {
            ContextCompat.getColor(context, value.resourceId)
        } else {
            value.data
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun isValidEcuAddress(value: String): Boolean {
        val address = value.trim()
        return address.isEmpty() || ecuAddressPattern.matches(address)
    }

    private fun updateEcuAddressAppearance(input: EditText, error: TextView) {
        error.visibility = if (isValidEcuAddress(input.text.toString())) View.GONE else View.VISIBLE
    }

    fun refreshRunState() {
        activity.updateToolbarStatus()
        activity.invalidateOptionsMenu()
    }

    fun toggleSimulation() {
        if (!activity.isPermissionsGranted()) {
            activity.requestPermissions()
            return
        }
        if (!::isRunning.isInitialized || !::onStart.isInitialized || !::onStop.isInitialized) {
            return
        }

        val wasRunning = isRunning.invoke()
        if (wasRunning) onStop.invoke() else onStart.invoke()
        refreshRunState()
    }

    fun showConnectedClients() {
        if (::onShowConnectedClients.isInitialized) {
            onShowConnectedClients.invoke()
        }
    }
    private fun runOnUi(block: () -> Unit) {
        post { 
            block() 
        }
    }
    fun onRunStateChanged(newState: Boolean) {
        runOnUi {
            val button =
                findViewById<ImageButton>(
                    R.id.sim_custom_serial_script_play_pause
                )
    
            if (newState) {
                button.setImageResource(R.drawable.ic_stop)
                button.contentDescription =
                    getString(R.string.sim_custom_serial_script_stop)
            } else {
                button.setImageResource(R.drawable.ic_play)
                button.contentDescription =
                    getString(R.string.sim_custom_serial_script_play)
            }
        }
    }

    fun getString(resId: Int, vararg formatArgs: Any?): String {
        return context.getString(resId, *formatArgs.map { it ?: "" }.toTypedArray())
    }

    fun doOnScriptOpen(view: CustomViewContainer?) {
        if ( view != null) {
            activity.showNestedScreen(view)
        }
    }

    private fun showSaveCustomSerialDialog(json: String) {
        val currentName =
            customSerialExamples
                .getOrNull(customSerialScriptSpinner.selectedItemPosition)
                ?.name
                ?: ""

        val input =
            EditText(context).apply {
                hint = getString(
                    R.string.sim_custom_serial_script_save_name
                )
                setText(currentName)
                setSelection(text.length)
                inputType =
                    android.text.InputType.TYPE_CLASS_TEXT or
                        android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }

        val density = resources.displayMetrics.density
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                (24 * density).toInt(),
                (8 * density).toInt(),
                (24 * density).toInt(),
                0
            )
            addView(
                input,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }

        val factoryNameError = TextView(context).apply {
            setText(R.string.sim_custom_serial_script_save_factory_name_error)
            setTextColor(ContextCompat.getColor(context, R.color.sol_red))
            visibility = View.GONE
            setPadding(0, (8 * density).toInt(), 0, 0)
        }
        val overwriteWarning = TextView(context).apply {
            setText(R.string.sim_custom_serial_script_save_overwrite_warning)
            setTextColor(ContextCompat.getColor(context, R.color.sol_yellow))
            visibility = View.GONE
            setPadding(0, (8 * density).toInt(), 0, 0)
        }
        content.addView(factoryNameError)
        content.addView(overwriteWarning)

        assert(context is MainActivity)
        val dialog = AlertDialog.Builder(context)
            .setTitle(
                R.string.sim_custom_serial_script_save
            )
            .setView(content)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            val positiveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)

            fun updateValidation() {
                val name = input.text.toString()
                val isFactoryName = isFactoryCustomSerialScriptName(name)
                val existingScript = findExistingCustomSerialScript(name)

                factoryNameError.visibility = if (isFactoryName) View.VISIBLE else View.GONE
                overwriteWarning.visibility =
                    if (!isFactoryName && existingScript != null) View.VISIBLE else View.GONE
                positiveButton.isEnabled = !isFactoryName
            }

            input.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(
                    text: CharSequence?,
                    start: Int,
                    count: Int,
                    after: Int
                ) {
                }

                override fun onTextChanged(
                    text: CharSequence?,
                    start: Int,
                    before: Int,
                    count: Int
                ) {
                    updateValidation()
                }

                override fun afterTextChanged(text: android.text.Editable?) {
                }
            })

            positiveButton.setOnClickListener {
                val name = input.text.toString()
                if (isFactoryCustomSerialScriptName(name)) {
                    updateValidation()
                    return@setOnClickListener
                }
                saveCustomSerialScript(name, json)
                dialog.dismiss()
            }

            updateValidation()
        }

        dialog.show()
    }

    private fun normalizeCustomSerialScriptName(name: String): String {
        val trimmedName = name.trim()
        val withoutExtension = if (trimmedName.endsWith(".json", ignoreCase = true)) {
            trimmedName.dropLast(5)
        } else {
            trimmedName
        }
        return withoutExtension
            .replace('_', ' ')
            .trim()
            .split(Regex("\\s+"))
            .joinToString(" ")
            .lowercase(Locale.ROOT)
    }

    private fun isFactoryCustomSerialScriptName(name: String): Boolean {
        val normalizedName = normalizeCustomSerialScriptName(name)
        return normalizedName.isNotEmpty() && customSerialExamples.any { example ->
            example.resourceId != null &&
                normalizeCustomSerialScriptName(example.name) == normalizedName
        }
    }

    private fun findExistingCustomSerialScript(name: String): File? {
        val normalizedName = normalizeCustomSerialScriptName(name)
        if (normalizedName.isEmpty()) return null

        val directory = File(activity.filesDir, "sim/elm327/serialscript")
        return directory.listFiles { file ->
            file.isFile &&
                file.extension.equals("json", ignoreCase = true) &&
                normalizeCustomSerialScriptName(file.nameWithoutExtension) == normalizedName
        }?.firstOrNull()
    }

    private fun toast(text: Any) {
        Handler(Looper.getMainLooper()).post {
            val message = when (text) {
                is String -> text
                is Int -> context.getString(text)
                else -> return@post
            }

            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun saveCustomSerialScript(
        name: String,
        json: String
    ) {
        var filename =
            name.trim()
                .replace(' ', '_')

        if (filename.isEmpty()) {
            toast(R.string.sim_custom_serial_script_save_invalid_name)
            return
        }

        if (isFactoryCustomSerialScriptName(name)) {
            toast(R.string.sim_custom_serial_script_save_factory_name_error)
            return
        }

        val existingScript = findExistingCustomSerialScript(name)

        if (!filename.endsWith(".json", ignoreCase = true)) {
            filename += ".json"
        }

        val directory =
            File(
                activity.filesDir,
                "sim/elm327/serialscript"
            )

        if (!directory.exists() &&
            !directory.mkdirs()
        ) {
            toast(R.string.sim_custom_serial_script_save_error)
            return
        }

        try {
            val file =
                existingScript ?: File(
                    directory,
                    filename
                )

            file.writeText(
                json
            )

            toast(
                getString(
                    R.string.sim_custom_serial_script_save_success,
                    filename
                )
            )

            val savedExample =
                CustomSerialExample(
                    name = file.nameWithoutExtension
                        .replace('_', ' '),
                    file = file
                )

            refreshCustomSerialScripts(
                preferredExample = savedExample
            )

        } catch (e: Exception) {

            toast(getString(
                R.string.sim_custom_serial_script_save_error_detail,
                e.message ?: ""
            ))
        }
    }

    public fun updateConnectedClientsButton(clients: List<BridgeOrchestrator.ConnectedClient> = listOf()) {
        post {
            connectedClientCount = clients.size
            activity.invalidateOptionsMenu()
        }
    }

    private fun bridgeType(bridge: Bridge): String {
        return when (bridge) {
            is com.github.autodiag2.elm327emu.com.NetworkBridge ->
                getString(R.string.com_bridge_nt)

            is com.github.autodiag2.elm327emu.com.BluetoothBridge ->
                getString(R.string.com_bridge_bt_classic)

            is com.github.autodiag2.elm327emu.com.BLEBridge ->
                getString(R.string.com_bridge_ble)

            else ->
                bridge.javaClass.simpleName
        }
    }

    public fun showConnectedClients(clients: List<BridgeOrchestrator.ConnectedClient>?) {
        activity.runOnUiThread {
            val clients = clients.orEmpty()
            val view =
                activity.layoutInflater.inflate(
                    R.layout.sim_connected_clients,
                    null
                )
            val list =
                view.findViewById<ViewGroup>(
                    R.id.sim_connected_clients_list
                )

            for (client in clients) {
                val row = activity.layoutInflater.inflate(
                    R.layout.item_sim_connected_client,
                    list,
                    false
                )
                val isBluetooth = client.bridge is com.github.autodiag2.elm327emu.com.BluetoothBridge ||
                    client.bridge is com.github.autodiag2.elm327emu.com.BLEBridge
                row.findViewById<ImageView>(R.id.sim_connected_client_icon).apply {
                    setImageResource(
                        if (isBluetooth) R.drawable.ic_bluetooth else R.drawable.ic_link_white
                    )
                    contentDescription = bridgeType(client.bridge)
                }
                row.findViewById<TextView>(R.id.sim_connected_client_name).text =
                    client.clientName?.takeIf { it.isNotBlank() }
                        ?: getString(
                            if (isBluetooth) R.string.sim_connected_clients_bluetooth_unknown_name
                            else R.string.sim_connected_clients_network_unknown_name
                        )
                row.findViewById<TextView>(R.id.sim_connected_client_protocol).text =
                    bridgeType(client.bridge)
                row.findViewById<TextView>(R.id.sim_connected_client_identifier).text =
                    client.clientIdentifier
                list.addView(row)
            }

            view.findViewById<View>(R.id.sim_connected_clients_empty).visibility =
                if (clients.isEmpty()) View.VISIBLE else View.GONE
            view.findViewById<View>(R.id.sim_connected_clients_warning_panel).visibility =
                if (clients.size > 1) View.VISIBLE else View.GONE

            val dialog = android.app.Dialog(activity)
            dialog.setContentView(view)
            dialog.setCanceledOnTouchOutside(true)
            dialog.window?.apply {
                setBackgroundDrawable(
                    android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
                )
                addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0.6f)
            }
            view.findViewById<View>(R.id.sim_connected_clients_close_icon)
                .setOnClickListener { dialog.dismiss() }
            view.findViewById<View>(R.id.sim_connected_clients_close)
                .setOnClickListener { dialog.dismiss() }
            dialog.show()
            dialog.window?.apply {
                setBackgroundDrawable(
                    android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
                )
                setLayout(
                    minOf(resources.displayMetrics.widthPixels - dp(32), dp(480)),
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
        }
    }

    public fun setupCustomSerialScripts(keepCurrentScript: Boolean = false) {
        if (customSerialScriptsSetup) return
        customSerialScriptsSetup = true
        initializingCustomSerialScripts = true

        customSerialScriptSpinner =
            findViewById(
                R.id.custom_serial_script_spinner
            )

        customSerialScriptAdapter =
            ArrayAdapter(
                context,
                R.layout.sim_script_spinner_item,
                mutableListOf()
            )

        customSerialScriptAdapter.setDropDownViewResource(
            android.R.layout.simple_spinner_dropdown_item
        )

        customSerialScriptSpinner.adapter = customSerialScriptAdapter
        customSerialScriptSpinner.isFocusable = false
        customSerialScriptSpinner.setOnTouchListener { _, _ -> true }
        customSerialScriptSpinner.onItemSelectedListener =
            object : AdapterView.OnItemSelectedListener {

                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long
                ) {
                    if (initializingCustomSerialScripts) return
                    val example =
                        customSerialExamples.getOrNull(position)
                            ?: return

                    loadCustomSerialScript(example)
                }

                override fun onNothingSelected(
                    parent: AdapterView<*>?
                ) {
                }
            }

        val selected = refreshCustomSerialScripts(
            preferredExample = getCustomSerialScriptByPathOrName(prefs.getString(SELECTED_SCRIPT_KEY, SELECTED_SCRIPT_NAME) ?: SELECTED_SCRIPT_NAME)
        )
        initializingCustomSerialScripts = false
        selected?.let {
            if (keepCurrentScript) {
                loadedCustomSerialScriptSelector = it.file?.absolutePath ?: it.name
            }
            loadCustomSerialScript(it)
        }
    }

    private fun loadCustomSerialScript(example: CustomSerialExample) {
        val selector = example.file?.absolutePath ?: example.name
        prefs.edit().putString(SELECTED_SCRIPT_KEY, selector).apply()
        if (loadedCustomSerialScriptSelector == selector) return
        loadedCustomSerialScriptSelector = selector
        loadCustomSerialExample.invoke(example)
    }

    private fun showCustomSerialScriptDeleteError(messageRes: Int) {
        AlertDialog.Builder(context)
            .setTitle(R.string.sim_custom_serial_script_delete_error_title)
            .setMessage(messageRes)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun deleteSelectedCustomSerialScript() {
        val selectedPosition = customSerialScriptSpinner.selectedItemPosition
        val selectedExample = customSerialExamples.getOrNull(selectedPosition) ?: return

        val file = selectedExample.file
        if (selectedExample.resourceId != null || file == null) {
            showCustomSerialScriptDeleteError(
                R.string.sim_custom_serial_script_delete_system_error
            )
            return
        }

        AlertDialog.Builder(context)
            .setTitle(R.string.sim_custom_serial_script_delete_confirm_title)
            .setMessage(R.string.sim_custom_serial_script_delete_confirm_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.sim_custom_serial_script_delete) { _, _ ->
                deleteCustomSerialScript(selectedPosition, file)
            }
            .show()
    }

    private fun deleteCustomSerialScript(selectedPosition: Int, file: File) {
        if (!file.delete()) {
            showCustomSerialScriptDeleteError(
                R.string.sim_custom_serial_script_delete_error
            )
            return
        }

        val nextExample = customSerialExamples.getOrNull(selectedPosition + 1)
            ?: customSerialExamples.getOrNull(selectedPosition - 1)
        refreshCustomSerialScripts(nextExample)?.let(::loadCustomSerialScript)
    }

    private fun getCustomSerialScriptByPathOrName(selector: String): CustomSerialExample? {
        val customSerialExamples = getCustomSerialExamples.invoke()
        var res = customSerialExamples.firstOrNull {
            it.file?.absolutePath == selector
        }
        if ( res == null ) {
            res = customSerialExamples.firstOrNull {
                it.name == selector
            }
        }
        return res
    }

    private fun refreshCustomSerialScripts(
        preferredExample: CustomSerialExample?
    ): CustomSerialExample? {
        customSerialExamples = getCustomSerialExamples.invoke()

        customSerialScriptAdapter.clear()

        customSerialScriptAdapter.addAll(
            customSerialExamples.map {
                it.name
            }
        )

        customSerialScriptAdapter.notifyDataSetChanged()

        val preferredIndex =
            if (preferredExample != null) {
                customSerialExamples.indexOfFirst {
                    it.resourceId == preferredExample.resourceId &&
                        it.file?.absolutePath ==
                        preferredExample.file?.absolutePath
                }
            } else -1
        val selectedIndex = preferredIndex.takeIf { it >= 0 }
            ?: customSerialExamples.indexOfFirst { it.name == SELECTED_SCRIPT_NAME }.takeIf { it >= 0 }
            ?: if (customSerialExamples.isNotEmpty()) 0 else -1

        if (selectedIndex >= 0) {
            customSerialScriptSpinner.setSelection(
                selectedIndex,
                false
            )
        }
        return customSerialExamples.getOrNull(selectedIndex)
    }

    fun addEcuRow(ecu: Ecu) {
        val row = activity.layoutInflater.inflate(R.layout.sim_ecu_overview_item, ecuListView, false)
        val cardView = row.findViewById<CardView>(R.id.ecu_row_cardview)
        val title = row.findViewById<TextView>(R.id.ecu_title)
        val address = ecu.address.toUByte().toString(16).uppercase().padStart(2, '0')

        title.text = "ECU 0x$address"
        row.findViewById<TextView>(R.id.ecu_overview_address).text = address
        row.findViewById<TextView>(R.id.ecu_overview_type).text = ecu.displayName

        row.setOnClickListener {
            val view = ecu.view
            if ( view != null ) {
                (view as? EcuGuiView)?.setEmbeddedOverviewMode(false)
                activity.showNestedScreen(view)
            }
        }

        cardView.isLongClickable = managedResponsesEditMode
        cardView.setOnLongClickListener {
            if (!managedResponsesEditMode) return@setOnLongClickListener false

            val popup = PopupMenu(activity, cardView)
            popup.menuInflater.inflate(R.menu.sim_ecu_row, popup.menu)

            popup.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    R.id.sim_list_menu_delete -> {
                        onEcuRemoveByAddress.invoke(ecu.address)
                        true
                    }
                    else -> false
                }
            }

            popup.show()
            true
        }

        ecuListView.addView(row)
    }
}
