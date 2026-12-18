package com.github.autodiag2.elm327emu.sim.ecu

import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.Spinner
import android.widget.TextView
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.Gravity
import android.widget.ScrollView
import androidx.constraintlayout.widget.ConstraintLayout
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import com.github.autodiag2.elm327emu.MainActivity
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.SimGeneratorGuiManager
import com.github.autodiag2.elm327emu.SimSignal
import com.github.autodiag2.elm327emu.libautodiag
import org.json.JSONArray
import org.json.JSONObject
import com.github.autodiag2.elm327emu.libautodiag.SignalReceivedHandler
import com.github.autodiag2.elm327emu.sim.ecu.Ecu
import android.util.Log
import androidx.appcompat.widget.AppCompatImageView
import com.github.autodiag2.elm327emu.EmulatorForegroundService

fun getName(context: Context, signal: SimSignal): String {
    val key = "signal_" + signal.path.replace(".", "_")

    val resId = context.resources.getIdentifier(
        key,
        "string",
        context.packageName
    )

    return if (resId != 0) context.getString(resId) else signal.name.ifBlank { signal.path }
}

fun getString(context: Context,resId: Int, vararg formatArgs: Any?): String {
    return context.getString(resId, *formatArgs.map { it ?: "" }.toTypedArray())
}
fun getSignalInitialValue(address: EcuAddress, signal: SimSignal): Double {
    val v = libautodiag.getSignalValue(address, signal.path)
    if (!v.isNaN()) {
        return v
    }
    return signal.min
}
class EcuGuiView(context: Context, allSignals:  Array<SimSignal>): EcuView(context) {
    private val settingsRoot: ConstraintLayout
    private val settingsScroll: ScrollView
    private var embeddedOverviewMode = false
    public val dynamicSignalsContainer: LinearLayout
    public val dtcContainer: LinearLayout
    public val dtcClearedCheck: CheckBox
    public val ecuName: EditText
    public val vin: EditText
    public val milState: CheckBox
    private val displayedSignals: MutableList<String> = mutableListOf()
    private val signalBlockRows: MutableMap<String, LinearLayout> = mutableMapOf()
    public lateinit var onSignalAdd: ((signal: SimSignal) -> Unit)
    public lateinit var onSignalValueChanged: ((signal: Any, value: Double) -> Unit)
    public lateinit var onDtcAddByCode: ((code: String) -> Unit)
    public lateinit var onSignalRemoved: ((signal: SimSignal) -> Unit)
    public lateinit var get_Address: (() -> EcuAddress)
    public lateinit var onDTCRemove: ((code: String) -> Unit)
    public lateinit var onDTCsClearedStateChange: ((newState: Boolean) -> Unit)
    public lateinit var onMilStateChange: ((newState: Boolean) -> Unit)
    public lateinit var onVinChanged: ((newVin: String) -> Unit)
    public lateinit var onEcuNameChanged: ((newEcuName: String) -> Unit)

    init {
        LayoutInflater.from(context).inflate(R.layout.sim_ecu_gui, this, true)
        settingsRoot = findViewById(R.id.frameLayout)
        settingsScroll = findViewById(R.id.sim_settings)
        dynamicSignalsContainer = findViewById(R.id.signal_container)
        dtcContainer = findViewById(R.id.dtc_list)
        val signalSectionTitle = findViewById<TextView>(R.id.signal_section_title)
        val signalSectionContent = findViewById<View>(R.id.signal_section_content)
        val signalChooser = findViewById<View>(R.id.signal_chooser)
        val signalSectionToggle = findViewById<ImageButton>(R.id.signal_section_toggle)
        fun updateSignalSection(expanded: Boolean) {
            signalSectionContent.visibility = if (expanded) View.VISIBLE else View.GONE
            if (!expanded) signalChooser.visibility = View.GONE
            signalSectionToggle.rotation = if (expanded) 180f else 0f
            signalSectionToggle.contentDescription = context.getString(
                if (expanded) R.string.sim_ecu_gui_collapse_signals else R.string.sim_ecu_gui_expand_signals
            )
        }
        updateSignalSection(true)
        signalSectionToggle.setOnClickListener {
            updateSignalSection(signalSectionContent.visibility != View.VISIBLE)
        }
        findViewById<ImageButton>(R.id.signal_section_add).setOnClickListener {
            updateSignalSection(true)
            signalChooser.visibility = if (signalChooser.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        ecuName = findViewById(R.id.ecu_name)
        signalSectionTitle.text = context.getString(R.string.sim_ecu_gui_signal_section_title, ecuName.text)
        ecuName.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            }

            override fun afterTextChanged(s: Editable?) {
                signalSectionTitle.text = context.getString(R.string.sim_ecu_gui_signal_section_title, s.toString())
                onEcuNameChanged.invoke(s.toString())
            }
        })
        vin = findViewById(R.id.vin)
        vin.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            }
            
            override fun afterTextChanged(s: Editable?) {
                onVinChanged.invoke(s.toString())
            }
        })
        milState = findViewById(R.id.mil_state)
        milState.setOnCheckedChangeListener { _, isChecked ->
            onMilStateChange.invoke(isChecked)
        }
        dtcClearedCheck = findViewById(R.id.dtcs_cleared)
        dtcClearedCheck.setOnCheckedChangeListener { _, isChecked ->
            onDTCsClearedStateChange.invoke(isChecked)
        }
        val signalSpinner = findViewById<Spinner>(R.id.signal_choice)
        val spinnerAdapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_item,
            allSignals.map { getName(context, it) }
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        signalSpinner.adapter = spinnerAdapter

        findViewById<ImageButton>(R.id.signal_add).apply {
            setOnClickListener {
                val index = signalSpinner.selectedItemPosition
                if (!(index in allSignals.indices)) {
                    return@setOnClickListener
                }
                val signal = allSignals[index]
                onSignalAdd.invoke(signal)
                signalChooser.visibility = View.GONE
            }
        }

        val dtcInput = findViewById<EditText>(R.id.dtc_entry)
        val dtcFeedback = findViewById<TextView>(R.id.dtc_entry_feedback)

        findViewById<ImageButton>(R.id.dtc_entry_validate).apply {
            setOnClickListener {
                val value = SaeJ1979DtcValidator.normalize(dtcInput.text)
                val isValidDtc = SaeJ1979DtcValidator.isValid(value)
                if (isValidDtc) {
                    dtcFeedback.visibility = View.GONE
                    onDtcAddByCode.invoke(value)
                    dtcInput.text.clear()
                } else {
                    dtcFeedback.setText(
                        if (value.isEmpty()) R.string.sim_ecu_gui_dtc_feedback_empty
                        else R.string.sim_ecu_gui_dtc_feedback_invalid
                    )
                    dtcFeedback.visibility = View.VISIBLE
                }
            }
        }
    }

    fun setEmbeddedOverviewMode(enabled: Boolean) {
        if (embeddedOverviewMode == enabled) return
        embeddedOverviewMode = enabled
        val scrollParams = settingsScroll.layoutParams as ConstraintLayout.LayoutParams
        if (enabled) {
            scrollParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
            scrollParams.bottomToBottom = -1
            settingsScroll.isFillViewport = false
            settingsScroll.isVerticalScrollBarEnabled = false
            settingsScroll.overScrollMode = View.OVER_SCROLL_NEVER
            settingsRoot.layoutParams = settingsRoot.layoutParams.apply {
                height = ViewGroup.LayoutParams.WRAP_CONTENT
            }
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        } else {
            scrollParams.height = 0
            scrollParams.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
            settingsScroll.isFillViewport = true
            settingsScroll.isVerticalScrollBarEnabled = true
            settingsScroll.overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            settingsRoot.layoutParams = settingsRoot.layoutParams.apply {
                height = ViewGroup.LayoutParams.MATCH_PARENT
            }
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        settingsScroll.layoutParams = scrollParams
        requestLayout()
    }
    fun addSignal(signal: SimSignal) {
        val signalFound = displayedSignals.find { signal.path == it }
        if ( signalFound == null ) {
            displayedSignals.add(signal.path)
        } else {
            return
        }
        val title = TextView(context).apply {
            text = if (signal.unit.isNullOrBlank()) getName(context, signal) else "${getName(context, signal)} (${signal.unit})"
            textSize = 14f
        }

        val step = if (signal.step <= 0.0) 1.0 else signal.step
        val scale = (1.0 / step).toInt().coerceAtLeast(1)
        val minI = (signal.min * scale).toInt()
        val maxI = (signal.max * scale).toInt()
        val initialI = (((getSignalInitialValue(get_Address.invoke(), signal)).coerceIn(signal.min, signal.max)) * scale).toInt()

        val valueText = TextView(context).apply {
            val shown = initialI.toDouble() / scale
            text = if (signal.unit.isNullOrBlank()) "$shown" else "$shown ${signal.unit}"
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(3), dp(6), dp(3))
            setBackgroundResource(R.drawable.sim_signal_value_badge)
        }

        val isBooleanSignal = signal.unit.equals("bool", ignoreCase = true) ||
            (signal.min == 0.0 && signal.max == 1.0 && signal.step >= 1.0)
        val valueControl: View = if (isBooleanSignal) {
            Switch(context).apply {
                contentDescription = getName(context, signal)
                isChecked = initialI >= 1
                setOnCheckedChangeListener { _, checked ->
                    val v = if (checked) 1.0 else 0.0
                    valueText.text = if (signal.unit.isNullOrBlank()) "$v" else "$v ${signal.unit}"
                    onSignalValueChanged.invoke(signal, v)
                }
            }
        } else {
            SeekBar(context).apply {
                contentDescription = getName(context, signal)
                max = (maxI - minI).coerceAtLeast(0)
                progress = (initialI - minI).coerceIn(0, max)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                        val v = (p + minI).toDouble() / scale
                        valueText.text = if (signal.unit.isNullOrBlank()) "$v" else "$v ${signal.unit}"
                        onSignalValueChanged.invoke(signal, v)
                    }
                    override fun onStartTrackingTouch(s: SeekBar) {}
                    override fun onStopTrackingTouch(s: SeekBar) {}
                })
            }
        }
        
        val removeBtn = createTrashButton(R.string.sim_ecu_gui_remove_signal)

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(if (isBooleanSignal) valueControl else valueText)
        }

        val signalIcon = AppCompatImageView(context).apply {
            setImageResource(SignalIcons.forSignal(signal))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val controls = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(headerRow)
            if (!isBooleanSignal) addView(valueControl)
        }
        val block = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(4), dp(4))
            setBackgroundResource(R.drawable.sim_overview_control_border)
            addView(signalIcon, LinearLayout.LayoutParams(dp(32), dp(32)).apply {
                marginEnd = dp(8)
            })
            addView(controls, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(removeBtn)
        }

        removeBtn.setOnClickListener {
            onSignalRemoved.invoke(signal)
            val row = signalBlockRows.remove(signal.path)
            row?.removeView(block)
            if (row != null) {
                val count = signalRowSignalCount(row)
                if (count == 0) dynamicSignalsContainer.removeView(row)
                else updateSignalRowSpacer(row, signalGridColumns(), count)
            }
            displayedSignals.remove(signal.path)
        }

        val columns = signalGridColumns()
        var row = (0 until dynamicSignalsContainer.childCount)
            .mapNotNull { dynamicSignalsContainer.getChildAt(it) as? LinearLayout }
            .lastOrNull()
        if (row == null || signalRowSignalCount(row) >= columns) {
            row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.TOP
            }
            dynamicSignalsContainer.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
        }
        removeSignalRowSpacer(row)
        row.addView(block, LinearLayout.LayoutParams(
            0,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            1f
        ).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
        signalBlockRows[signal.path] = row
        updateSignalRowSpacer(row, columns, signalRowSignalCount(row))
    }

    private fun signalGridColumns(): Int =
        if (resources.configuration.smallestScreenWidthDp >= 600 ||
            resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        ) 2 else 1

    private fun signalRowSignalCount(row: LinearLayout): Int =
        (0 until row.childCount).count { row.getChildAt(it).tag != "signal-grid-spacer" }

    private fun removeSignalRowSpacer(row: LinearLayout) {
        for (index in row.childCount - 1 downTo 0) {
            if (row.getChildAt(index).tag == "signal-grid-spacer") {
                row.removeViewAt(index)
            }
        }
    }

    private fun updateSignalRowSpacer(row: LinearLayout, columns: Int, signalCount: Int) {
        removeSignalRowSpacer(row)
        val emptyCells = columns - signalCount
        if (emptyCells > 0) {
            row.addView(View(context).apply { tag = "signal-grid-spacer" }, LinearLayout.LayoutParams(
                0,
                1,
                emptyCells.toFloat()
            ))
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    fun onClearSignals() {
        displayedSignals.clear()
        signalBlockRows.clear()
        dynamicSignalsContainer.removeAllViews()
    }
    fun onClearDTCs() {
        dtcContainer.removeAllViews()
    }
    fun addDtcByCode(code: String) {
        val text = TextView(context).apply {
            text = code
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(48)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val removeBtn = createTrashButton(R.string.sim_ecu_gui_remove_dtc)

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8, 0, 8)
            addView(text)
            addView(removeBtn)
        }

        removeBtn.setOnClickListener {
            dtcContainer.removeView(row)
            onDTCRemove.invoke(code)
        }

        dtcContainer.addView(row)
    }

    private fun createTrashButton(descriptionRes: Int): ImageButton =
        (LayoutInflater.from(context).inflate(R.layout.trash_button, null) as ImageButton).apply {
            val background = context.obtainStyledAttributes(
                intArrayOf(androidx.appcompat.R.attr.selectableItemBackgroundBorderless)
            )
            setBackgroundResource(background.getResourceId(0, 0))
            background.recycle()
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            contentDescription = context.getString(descriptionRes)
        }
}

class EcuGui(
    address: EcuAddress = DEFAULT_ADDRESS,
    name: String? = null,
    service: EmulatorForegroundService,
) : Ecu(EcuType.gui, service, address, name ?: service.getString(EcuType.gui.label_id)) {
    val allSignals: List<SimSignal> = libautodiag.getSimSignals().sortedBy { it.name.lowercase() }
    val dtcs: MutableList<String> = mutableListOf()
    val signals: MutableMap<String, Double> = linkedMapOf()

    var dtcClearedChecked: Boolean = false
    var ecuName: String = getString(R.string.sim_ecu_gui_ecu_name)
    var vin: String = getString(R.string.sim_ecu_gui_vin_entry)
    var milState: Boolean = false

    init {
        addDefaultSignals()
        SimGeneratorGuiManager.add(address, this)
        libautodiag.setResponseGuiByAddress(address)
        libautodiag.registerOnSignalReceived(address, signalHandler)
    }

    fun getString(resId: Int, vararg formatArgs: Any?): String {
        return service.getString(resId, *formatArgs.map { it ?: "" }.toTypedArray())
    }

    override fun attachView(view: EcuView?) {
        super.attachView(view)
        assert(view is EcuGuiView?)
        val guiView = view as EcuGuiView?
        this.view = view
        if ( guiView != null ) {
            guiView.onSignalAdd = ::onSignalAdd
            guiView.onDtcAddByCode = ::addDtcByCode
            guiView.onSignalValueChanged = ::onSignalValueChanged
            guiView.onSignalRemoved = ::onSignalRemoved
            guiView.get_Address = ::get_Address
            guiView.onDTCRemove = ::onDTCRemove
            guiView.onDTCsClearedStateChange = { newState ->
                dtcClearedChecked = newState
            }
            guiView.onMilStateChange = { newState ->
                milState = newState
            }
            guiView.onEcuNameChanged = { newEcuName ->
                this.ecuName = newEcuName
            }
            guiView.onVinChanged = { newVin ->
                this.vin = newVin
            }
            guiView.post {
                guiView.ecuName.setText(ecuName)
                guiView.vin.setText(vin)
                guiView.milState.isChecked = milState
                guiView.dtcClearedCheck.isChecked = dtcClearedChecked

                guiView.onClearDTCs()
                for (dtc in dtcs) {
                    guiView.addDtcByCode(dtc)
                }

                for(signal_entry in signals) {
                    val signal = allSignals.find { it.path == signal_entry.key }
                    if ( signal == null ) {
                        Log.e("EcuGui", "signal not found")
                        continue
                    }
                    guiView.addSignal(signal)
                }
            }
        }
    }

    fun get_Address(): EcuAddress {
        return address
    }

    fun onSignalRemoved(signal: SimSignal) {
        signals.remove(signal.path)
    }
    fun onSignalValueChanged(signal: Any, value: Double) {
        if ( signal is SimSignal ) {
            setSignalValue(signal.path, value)
        } else if ( signal is String ) {
            setSignalValue(signal, value)
        } else {
            Log.e("EcuGui", "onSignalValueChanged: signal is not SimSignal or String")
        }
    }

    fun onSignalAdd(signal: SimSignal) {
        addSignal(signal)
    }

    fun onDTCRemove(code: String) {
        dtcs.remove(code)
    }

    override fun loadStateFromGeneratorWhenShowing() {
        // leave empty state stored externally
    }

    fun getECUName(): String {
        return ecuName
    }

    fun getVIN(): String {
        return vin
    }

    fun getMILState(): Boolean {
        return milState
    }

    fun setMILChecked(state: Boolean) {
        milState = state
        val view = this.view as EcuGuiView?
        if ( view != null ) {
            val activity = view.context as MainActivity
            val mil = view.findViewById<CheckBox>(R.id.mil_state)
            activity.runOnUiThread {
                mil.isChecked = state
            }
        }
    }

    fun areDTCsCleared(): Boolean {
        return dtcClearedChecked
    }

    fun setDTCsCleared(state: Boolean) {
        dtcClearedChecked = state
        val view = this.view as EcuGuiView?
        if ( view != null ) {
            val activity = view.context as MainActivity
            activity.runOnUiThread {
                view.dtcClearedCheck.isChecked = state
            }
        }
    }

    fun setSignalValue(path: String, value: Double) {
        signals[path] = value
    }

    fun addSignal(signal: SimSignal) {
        if (signals.containsKey(signal.path)) {
            return
        }
        signals.put(signal.path, 0.0)

        val step = if (signal.step <= 0.0) 1.0 else signal.step
        val scale = (1.0 / step).toInt().coerceAtLeast(1)
        val initialI = (((getSignalInitialValue(address, signal)).coerceIn(signal.min, signal.max)) * scale).toInt()

        setSignalValue(signal.path, initialI.toDouble() / scale)
        val view = this.view as EcuGuiView?
        if ( view != null ) {
            view.post {
                view.addSignal(signal)
            }
        }
    }

    fun addSignalByPath(path: String) {
        allSignals.firstOrNull { it.path == path }?.let { addSignal(it) }
    }

    fun addDefaultSignals() {
        addSignalByPath("SAEJ1979.engine_speed")
        addSignalByPath("SAEJ1979.vehicle_speed")
        addSignalByPath("SAEJ1979.coolant_temp")
    }
    fun clearSignals() {
        val view = this.view as EcuGuiView?
        if ( view != null ) {
            view.onClearSignals()
        }
        signals.clear()
    }

    fun clearDTCs() {
        dtcs.clear()
        val view = this.view as EcuGuiView?
        if ( view != null ) {
            view.onClearDTCs()
        }
    }

    fun addDtcByCode(code: String) {
        if (code.isBlank()) return

        dtcs.add(code)

        val view = this.view as EcuGuiView?
        if ( view != null ) {
            view.addDtcByCode(code)
        }
    }

    fun set_EcuName(name: String) {
        ecuName = name
        val view = this.view as EcuGuiView?
        if ( view != null ) {
            val activity = view.context as MainActivity
            activity.runOnUiThread {
                view.ecuName.setText(name)
            }
        }
    }

    fun setVIN(name: String) {
        vin = name
        val view = this.view as EcuGuiView?
        if ( view != null ) {
            val activity = view.context as MainActivity
            activity.runOnUiThread {
                view.vin.setText(name)
            }
        }
    }

    override fun fromJsonInternal(content: JSONObject) {
        set_EcuName(content.optString("ecuName", ""))
        setVIN(content.optString("vin", ""))
        setMILChecked(content.optBoolean("mil", false))
        setDTCsCleared(content.optBoolean("dtcCleared", false))

        // dtcs
        clearDTCs()
        val dtcs = content.optJSONArray("dtcs")
        if (dtcs != null) {
            for (j in 0 until dtcs.length()) {
                addDtcByCode(dtcs.getString(j))
            }
        }

        // signals
        clearSignals()
        val signals = content.optJSONArray("signals")
        if (signals != null) {
            for (j in 0 until signals.length()) {
                val s = signals.getJSONObject(j)
                val path = s.getString("path")
                val value = s.getDouble("value")

                addSignalByPath(path)
                setSignalValue(path, value)
            }
        }
    }

    override fun toJsonInternal(): JSONObject {
        val state = JSONObject()

        state.put("ecuName", getECUName())
        state.put("vin", getVIN())
        state.put("mil", getMILState())
        state.put("dtcCleared", areDTCsCleared())

        val dtcs = JSONArray()
        this.dtcs.forEach { dtcs.put(it) }
        state.put("dtcs", dtcs)

        // signals
        val signals = JSONArray()
        this.signals.forEach { entry ->
            val value = libautodiag.getSignalValue(address, entry.key)
            if (!value.isNaN()) {
                val s = JSONObject()
                s.put("path", entry.key)
                s.put("value", value)
                signals.put(s)
            }
        }

        state.put("signals", signals)
        return state
    }
}
