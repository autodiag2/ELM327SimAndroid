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
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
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
import androidx.core.content.ContextCompat
import com.github.autodiag2.elm327emu.EmulatorForegroundService
import com.github.autodiag2.elm327emu.ui.CodeTypeface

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
class EcuGuiView(context: Context, allSignals: Array<SimSignal>, address: EcuAddress): EcuView(context) {
    private val settingsRoot: ConstraintLayout
    private val settingsScroll: ScrollView
    private var embeddedOverviewMode = false
    public val dynamicSignalsContainer: LinearLayout
    private val emptySignalsMessage: View
    private val configContent: LinearLayout
    public val dtcContainer: DtcChipGroup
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
        emptySignalsMessage = findViewById(R.id.signal_empty_message)
        configContent = findViewById(R.id.ecu_config_content)
        dtcContainer = findViewById(R.id.dtc_list)
        val signalSectionContent = findViewById<View>(R.id.signal_section_content)
        val signalChooser = findViewById<View>(R.id.signal_chooser)
        val signalSectionToggle = findViewById<ImageButton>(R.id.signal_section_toggle)
        val sectionPrefs = context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
        val sectionKey = "ecu_gui_signals_expanded_${address.toInt() and 0xff}"
        fun updateSignalSection(expanded: Boolean, save: Boolean = false) {
            signalSectionContent.visibility = if (expanded) View.VISIBLE else View.GONE
            if (!expanded) signalChooser.visibility = View.GONE
            signalSectionToggle.rotation = if (expanded) 180f else 0f
            signalSectionToggle.contentDescription = context.getString(
                if (expanded) R.string.sim_ecu_gui_collapse_signals else R.string.sim_ecu_gui_expand_signals
            )
            if (save) sectionPrefs.edit().putBoolean(sectionKey, expanded).apply()
        }
        updateSignalSection(sectionPrefs.getBoolean(sectionKey, false))
        signalSectionToggle.setOnClickListener {
            updateSignalSection(signalSectionContent.visibility != View.VISIBLE, save = true)
        }
        findViewById<ImageButton>(R.id.signal_section_add).setOnClickListener {
            updateSignalSection(true, save = true)
            signalChooser.visibility = if (signalChooser.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        ecuName = findViewById(R.id.ecu_name)
        ecuName.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            }

            override fun afterTextChanged(s: Editable?) {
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
        dtcInput.typeface = CodeTypeface.bold(context)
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
        val inset = if (enabled) 0 else dp(8)
        configContent.layoutParams = (configContent.layoutParams as LinearLayout.LayoutParams).apply {
            setMargins(inset, inset, inset, inset)
        }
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
        emptySignalsMessage.visibility = View.GONE
        val isBooleanSignal = signal.isBooleanSignal
        val unit = signal.displayUnit
        fun formatValue(value: Double): String = if (unit == null) "$value" else "$value $unit"
        val title = TextView(context).apply {
            text = getName(context, signal)
            textSize = 14f
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
        }

        val step = if (signal.step <= 0.0) 1.0 else signal.step
        val scale = (1.0 / step).toInt().coerceAtLeast(1)
        val minI = (signal.min * scale).toInt()
        val maxI = (signal.max * scale).toInt()
        val initialI = (((getSignalInitialValue(get_Address.invoke(), signal)).coerceIn(signal.min, signal.max)) * scale).toInt()

        val valueText by lazy {
            TextView(context).apply {
                val shown = initialI.toDouble() / scale
                text = formatValue(shown)
                textSize = 14f
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(6), dp(3), dp(6), dp(3))
                setBackgroundResource(R.drawable.sim_signal_value_badge)
            }
        }
        // Keep the badge width stable as the slider moves, including signed and fractional values.
        val valueWidth by lazy {
            val widthSamples = listOf(
                formatValue(signal.min), formatValue(signal.max),
                formatValue(minI.toDouble() / scale), formatValue(maxI.toDouble() / scale),
                formatValue((if (minI < maxI) minI + 1 else minI).toDouble() / scale),
                formatValue((if (minI < maxI) maxI - 1 else maxI).toDouble() / scale),
                valueText.text.toString()
            )
            kotlin.math.ceil(widthSamples.maxOf { valueText.paint.measureText(it) }).toInt() +
                valueText.paddingLeft + valueText.paddingRight
        }

        val valueControl: View = if (isBooleanSignal) {
            Switch(context).apply {
                contentDescription = getName(context, signal)
                showText = false
                minimumHeight = dp(48)
                isChecked = initialI >= 1
                setOnCheckedChangeListener { _, checked ->
                    val v = if (checked) 1.0 else 0.0
                    onSignalValueChanged.invoke(signal, v)
                }
            }
        } else {
            SeekBar(context).apply {
                contentDescription = getName(context, signal)
                setPadding(0, paddingTop, 0, paddingBottom)
                thumbOffset = 0
                max = (maxI - minI).coerceAtLeast(0)
                progress = (initialI - minI).coerceIn(0, max)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                        val v = (p + minI).toDouble() / scale
                        valueText.text = formatValue(v)
                        onSignalValueChanged.invoke(signal, v)
                    }
                    override fun onStartTrackingTouch(s: SeekBar) {}
                    override fun onStopTrackingTouch(s: SeekBar) {}
                })
            }
        }
        
        val removeBtn = createTrashButton(R.string.sim_ecu_gui_remove_signal)

        val controls = if (isBooleanSignal) null else LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(removeBtn)
            })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL or Gravity.END
                addView(valueControl, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(valueText, LinearLayout.LayoutParams(
                    valueWidth, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(6) })
            })
        }

        val signalIcon = AppCompatImageView(context).apply {
            setImageResource(SignalIcons.forSignal(signal))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val block = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(4), dp(4))
            addView(signalIcon, LinearLayout.LayoutParams(dp(32), dp(32)))
            addView(View(context).apply {
                setBackgroundColor(ContextCompat.getColor(context, R.color.sol_base0))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(1), LinearLayout.LayoutParams.MATCH_PARENT).apply {
                marginStart = dp(8)
                marginEnd = dp(10)
                topMargin = dp(6)
                bottomMargin = dp(6)
            })
            if (controls == null) {
                addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(valueControl, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(6) })
                addView(removeBtn)
            } else {
                addView(controls, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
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
            emptySignalsMessage.visibility = if (displayedSignals.isEmpty()) View.VISIBLE else View.GONE
            for (index in 0 until dynamicSignalsContainer.childCount) {
                val remainingRow = dynamicSignalsContainer.getChildAt(index) as LinearLayout
                styleSignalRow(remainingRow, index, index == dynamicSignalsContainer.childCount - 1)
            }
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
            ))
        }
        removeSignalRowSpacer(row)
        row.addView(block, LinearLayout.LayoutParams(
            0,
            LinearLayout.LayoutParams.MATCH_PARENT,
            1f
        ))
        signalBlockRows[signal.path] = row
        updateSignalRowSpacer(row, columns, signalRowSignalCount(row))
        val rowIndex = dynamicSignalsContainer.indexOfChild(row)
        if (rowIndex > 0) {
            val previousRow = dynamicSignalsContainer.getChildAt(rowIndex - 1) as LinearLayout
            styleSignalRow(previousRow, rowIndex - 1, false)
        }
        styleSignalRow(row, rowIndex, true)
    }

    private fun styleSignalRow(row: LinearLayout, rowIndex: Int, lastRow: Boolean) {
        val columns = signalGridColumns()
        val alternate = ContextCompat.getColor(context, R.color.compat_signal_alternate)
        for (column in 0 until row.childCount) {
            val card = row.getChildAt(column)
            if (card.tag == "signal-grid-spacer") continue
            if ((rowIndex + column) % 2 == 0) {
                card.setBackgroundColor(Color.TRANSPARENT)
            } else if (lastRow) {
                val radius = dp(10).toFloat()
                val left = if (column == 0) radius else 0f
                val right = if (column == columns - 1) radius else 0f
                card.background = GradientDrawable().apply {
                    setColor(alternate)
                    cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, right, right, left, left)
                }
            } else {
                card.setBackgroundColor(alternate)
            }
        }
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
        emptySignalsMessage.visibility = View.VISIBLE
    }
    fun onClearDTCs() {
        dtcContainer.clearCodes()
    }
    fun addDtcByCode(code: String) {
        val entry = findViewById<EditText>(R.id.dtc_entry)
        if (entry.text.toString() == context.getString(R.string.sim_ecu_gui_dtc_entry)) {
            entry.text.clear()
        }
        dtcContainer.addCode(code) { onDTCRemove.invoke(it) }
    }

    private fun createTrashButton(descriptionRes: Int): ImageButton =
        (LayoutInflater.from(context).inflate(R.layout.trash_button, null) as ImageButton).apply {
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
    var ecuName: String = getString(EcuType.gui.label_id)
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
        set_EcuName(EcuType.gui.normalizeLegacyDefaultName(
            service, content.optString("ecuName", getString(EcuType.gui.label_id))
        ))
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
