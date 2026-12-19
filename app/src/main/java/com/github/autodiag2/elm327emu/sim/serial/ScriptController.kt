package com.github.autodiag2.elm327emu.sim.serial

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.method.LinkMovementMethod
import android.text.util.Linkify
import android.util.AtomicFile
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.setPadding
import com.github.autodiag2.elm327emu.BuildConfig
import com.github.autodiag2.elm327emu.EmulatorForegroundService
import com.github.autodiag2.elm327emu.MainActivity
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.libautodiag
import com.github.autodiag2.elm327emu.log.LogEntry
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.sim.EmuInterface
import com.github.autodiag2.elm327emu.sim.SELECTED_SCRIPT_KEY
import com.github.autodiag2.elm327emu.sim.serial.block.BlockController
import com.github.autodiag2.elm327emu.sim.serial.block.BlockView
import com.github.autodiag2.elm327emu.sim.serial.block.ShadowBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.hasIncomingPort
import com.github.autodiag2.elm327emu.sim.serial.block.logic.PathRouterBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.StartBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.VariableControllerBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.VariableDrive
import com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.AndBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.GateBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.NotBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.OrBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.XorBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.misc.ContainerBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.misc.ControlsContainerBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.misc.EcuContainerBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.receive.VehicleCommandsReceiveBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.CustomSignalBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.SignalMergeException
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.SignalMergeIssue
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.SignalMultiplexerBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.SignalResponseMerger
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.SignalSendBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.VehicleCommandSendBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.toSignalMergeSource
import com.github.autodiag2.elm327emu.sim.serial.engine.BlockAlignment
import com.github.autodiag2.elm327emu.sim.serial.engine.BlockAlignmentItem
import com.github.autodiag2.elm327emu.sim.serial.engine.BlockAutoLayout
import com.github.autodiag2.elm327emu.sim.serial.engine.BlockAutoLayoutNode
import com.github.autodiag2.elm327emu.sim.serial.engine.ScriptEngine
import com.github.autodiag2.elm327emu.sim.serial.link.LinkController
import com.github.autodiag2.elm327emu.sim.serial.link.LinkView
import com.github.autodiag2.elm327emu.sim.serial.log.LogPanel
import com.github.autodiag2.elm327emu.sim.serial.replay.LogReplayController
import com.github.autodiag2.elm327emu.sim.serial.replay.ReplayClock
import com.github.autodiag2.elm327emu.sim.serial.replay.ReplayToolbar
import com.github.autodiag2.elm327emu.ui.JsonConfigurable
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

const val PREF_SCRIPT_OVERLAY = "elm_custom_serial_overlay"
const val SCHEMA = "autodiag/sim/elm327/serialscript"
const val VERSION = 1.0

class ScriptController(
    public val service: EmulatorForegroundService,
    private val listener: ScriptController.Listener? = null,
    private val replayStateProvider: (() -> String?)? = null,
    private val replayClock: ReplayClock? = null,
    replayOutput: ScriptEngine.ExecutionOutput? = null,
    private val replayBlockStateListener: ((Int, BlockController.State) -> Unit)? = null
) : ScriptView.Listener,
    JsonConfigurable,
    ScriptEngine.Listener,
    ScriptEngine.Host {

    interface Listener {
        abstract fun onScriptRunStateChange(newState: Boolean)
        fun onScriptChanged() {}
    }

    @Volatile public var view: ScriptView? = null

    val scriptEngine =
        ScriptEngine(
            this,
            this,
            simulatorStateProvider = replayStateProvider ?: { libautodiag.simToJson() },
            replayClock = replayClock,
            executionOutput = replayOutput ?: this
        )

    private val scope =
        CoroutineScope(
            Dispatchers.IO +
                SupervisorJob()
        )

    private val liveScript by lazy {
        LiveScript(scriptEngine, service.bridgeOrchestrator, logReplay::stopAndWait)
    }
    val logReplay: LogReplayController = LogReplayController(
        service = service,
        scope = scope,
        executionOutput = this,
        prepareScript = {
            withContext(Dispatchers.Main) {
                liveScript.stopAndWait()
                toJson()
            }
        },
        onBlockStatesChanged = { view?.postInvalidateOnAnimation() }
    )
    @Volatile private var logPanel: LogPanel? = null
    @Volatile private var scriptStatusWidget: ScriptStatusWidget? = null
    private val scriptDraftFile = File(service.filesDir, "custom_serial_script_autosave.json")
    private val scriptDraft = AtomicFile(scriptDraftFile)
    private var autosaveRestored = false
    var hasInitializedScript = false
        private set
    private var overlayPreferences: SharedPreferences? = null
    private val overlayPreferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == PREF_SCRIPT_OVERLAY) {
            Handler(Looper.getMainLooper()).post {
                refreshOverlayButton()
                if (scriptEngine.isRunning()) updateEmuMode()
            }
        }
    }

    private val replayToolbar = ReplayToolbar(service = service, this, scope)
    override val blocks = mutableListOf<BlockController>()
    override val links = mutableListOf<LinkController>()
    var sources: JSONArray = JSONArray()
    val selectedBlocks = mutableSetOf<Int>()
    val selectedLinks = mutableSetOf<Pair<Int, Int>>()

    override fun onRunStateChanged(newState: Boolean) {
        Handler(Looper.getMainLooper()).post {
            view?.parentView?.setScriptRunState(newState)
        }
        listener?.onScriptRunStateChange(newState)
    }

    fun attachView(view: ScriptView?) {
        this.view = view
        if ( view != null ) {
            for (block in blocks) {
                block.view?.let {
                    it.context = view.context
                    it.parentView = view
                }
            }
            for (link in links) {
                link.view?.let {
                    it.context = view.context
                    it.parentView = view
                }
            }
            replayToolbar.setupReplayToolbar()
            logPanel = LogPanel(view.parentView)
            scriptStatusWidget = ScriptStatusWidget(view.parentView).apply { setup() }
            view.parentView.findViewById<ImageButton>(R.id.custom_serial_script_toggle)
                .apply {
                    setOnClickListener { toggleStart() }
                    setOnLongClickListener {
                        Toast.makeText(
                            context,
                            R.string.sim_custom_serial_script_toggle_hint,
                            Toast.LENGTH_SHORT
                        ).show()
                        true
                    }
                }
            view.parentView.findViewById<ImageButton>(R.id.custom_serial_managed_overlay_toggle)
                .apply {
                    setOnClickListener {
                        val preferences = service.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
                        val enabled = preferences.getBoolean(
                            PREF_SCRIPT_OVERLAY,
                            service.resources.getBoolean(R.bool.elm_custom_serial_overlay_default)
                        )
                        val newEnabled = !enabled
                        preferences.edit().putBoolean(PREF_SCRIPT_OVERLAY, newEnabled).apply()
                        view?.parentView?.setManagedResponsesOverlayEnabled(newEnabled)
                    }
                    setOnLongClickListener {
                        Toast.makeText(
                            context,
                            R.string.sim_custom_serial_overlay_toggle_hint,
                            Toast.LENGTH_SHORT
                        ).show()
                        true
                    }
                }
            overlayPreferences?.unregisterOnSharedPreferenceChangeListener(overlayPreferenceListener)
            overlayPreferences = service.getSharedPreferences("app_prefs", Context.MODE_PRIVATE).also {
                it.registerOnSharedPreferenceChangeListener(overlayPreferenceListener)
            }
            refreshOverlayButton()
            view.parentView.setScriptRunState(isRunning())
            restoreAutosavedScript()
            if (hasInitializedScript && !view.restoreViewport()) {
                view.focusBlock(blocks.firstOrNull { it is StartBlockController } ?: blocks.firstOrNull())
            }
        }
    }

    fun detachView() {
        this.view = null
        logPanel = null
        scriptStatusWidget = null
        overlayPreferences?.unregisterOnSharedPreferenceChangeListener(overlayPreferenceListener)
        overlayPreferences = null
    }

    private fun refreshOverlayButton() {
        val enabled = service.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
            .getBoolean(
                PREF_SCRIPT_OVERLAY,
                service.resources.getBoolean(R.bool.elm_custom_serial_overlay_default)
            )
        view?.parentView?.setManagedResponsesOverlayEnabled(enabled)
    }

    fun isRunning(): Boolean {
        return scriptEngine.isRunning()
    }

    fun loadScript(
        desc: JSONObject,
        parseErrorHandler: ((String) -> Unit)? = null
    ) {
        if (Looper.myLooper() == Looper.getMainLooper() && !scriptEngine.isRunning()) {
            view?.prepareForScriptLoad()
            fromJson(desc, parseErrorHandler)
            return
        }
        scope.launch(Dispatchers.Main.immediate) {
            if (scriptEngine.isRunning()) {
                logReplay.stop()
                liveScript.stopAndWait()
            }
            view?.prepareForScriptLoad()
            fromJson(desc, parseErrorHandler)
        }
    }

    // ------------ Replay ------------

    fun setReplayEntriesProvider(
        provider: suspend () -> List<LogEntry>
    ) {
        logReplay.logEntriesProvider = provider
    }

    // ------------ Data change ------------

    /**
     * Called whenever the script model has changed.
     *
     * This is deliberately separate from selection and runtime
     * state changes.
     */
    private fun validateEcuContainerNesting() {
        val reason = getString(R.string.sim_custom_serial_script_failure_reason_ecu_nested)
        for (ecu in blocks.filterIsInstance<EcuContainerBlockController>()) {
            if (ecu.hasEcuAncestor()) {
                ecu.markNestingViolation(reason)
            } else {
                ecu.clearNestingViolation()
            }
        }
    }

    private fun validateSignalMultiplexers() {
        for (multiplexer in blocks.filterIsInstance<SignalMultiplexerBlockController>()) {
            val sources = links
                .filter { it.to == multiplexer.id && it.from != multiplexer.id }
                .mapNotNull { link -> blocks.find { it.id == link.from } }
            val issue = if (sources.isEmpty()) {
                null
            } else {
                try {
                    val unsupported = sources.firstOrNull {
                        it !is CustomSignalBlockController &&
                            it !is SignalSendBlockController &&
                            !(it is VehicleCommandSendBlockController && it.customSignal != null)
                    }
                    if (unsupported != null) {
                        SignalMergeIssue(
                            R.string.sim_custom_serial_script_signal_multiplexer_unsupported_source,
                            listOf(unsupported.name)
                        )
                    } else {
                        SignalResponseMerger.incompatibility(
                            sources.map { it.toSignalMergeSource(
                                interpolate = { expression -> expression },
                                valueExpressionEvaluator = { _, _ -> 0.0 }
                            ) },
                            multiplexer.optimizeMultipleObdPids
                        )
                    }
                } catch (error: Exception) {
                    (error as? SignalMergeException)?.issue
                        ?: SignalMergeIssue(R.string.sim_custom_serial_script_signal_multiplexer_merge_failed)
                }
            }
            if (issue != null) {
                multiplexer.linkValidationError = issue.localizedMessage(service)
                multiplexer.linkValidationErrorFromAttempt = false
            } else if (!multiplexer.linkValidationErrorFromAttempt) {
                multiplexer.linkValidationError = null
            }
        }
    }

    public fun onDataChanged() {
        hasInitializedScript = true
        validateSignalMultiplexers()
        validateEcuContainerNesting()
        scriptEngine.customModelChanged()
        view?.refreshLayoutBounds()
        view?.refresh()
        listener?.onScriptChanged()
        invalidateActionMenu()
        if (replayStateProvider == null) persistDraft()
    }

    override fun onPathRouterTargetsChanged() {
        Handler(Looper.getMainLooper()).post {
            onDataChanged()
        }
    }

    fun persistDraft() {
        if (!hasInitializedScript) return
        synchronized(scriptDraft) {
            val output = try {
                scriptDraft.startWrite()
            } catch (error: Exception) {
                Log.e("sim.serial.ScriptController", "Failed to start script autosave", error)
                return
            }

            try {
                output.write(toJson().toString().toByteArray(Charsets.UTF_8))
                scriptDraft.finishWrite(output)
            } catch (error: Exception) {
                runCatching { scriptDraft.failWrite(output) }
                Log.e("sim.serial.ScriptController", "Failed to persist script", error)
            }
        }
    }

    private fun restoreAutosavedScript() {
        if (autosaveRestored) return
        autosaveRestored = true

        if (blocks.isNotEmpty() || links.isNotEmpty()) return
        if (!scriptDraftFile.exists() && !File(scriptDraftFile.path + ".bak").exists()) return

        synchronized(scriptDraft) {
            try {
                val json = scriptDraft.openRead().bufferedReader(Charsets.UTF_8).use {
                    JSONObject(it.readText())
                }
                val preferences = service.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
                val blockCount = json.optJSONObject("content")?.optJSONArray("block")?.length()
                // Older versions could autosave an uninitialized editor on app exit.
                if (blockCount == 0 && !preferences.contains(SELECTED_SCRIPT_KEY)) return
                fromJson(json) { error ->
                    Log.e("sim.serial.ScriptController", "Failed to restore script: $error")
                }
            } catch (error: Exception) {
                Log.e("sim.serial.ScriptController", "Failed to read autosaved script", error)
            }
        }
    }

    // ------------ script engine listener ------------

    private fun invalidateActionMenu() {
        val activity = view?.context as? MainActivity ?: return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            activity.invalidateOptionsMenu()
        } else {
            Handler(Looper.getMainLooper()).post {
                activity.invalidateOptionsMenu()
            }
        }
    }

    override fun onBlockStateChanged(
        block: BlockController,
        state: BlockController.State
    ) {
        replayBlockStateListener?.let {
            it(block.id, state)
            return
        }
        Handler(Looper.getMainLooper()).post {
            view?.refresh()
            invalidateActionMenu()
        }
    }

    override fun onExecutionFailure(block: BlockController) {
        Handler(Looper.getMainLooper()).post {
            view?.focusBlock(block)
            view?.refresh()
            invalidateActionMenu()
        }
    }

    override fun resetBlockStates() {
        for(block in blocks) {
            block.resetState()
        }
        logReplay.clearBlockStates()
        validateEcuContainerNesting()
        view?.refresh()
        invalidateActionMenu()
    }

    // ------------ Listeners of view ------------

    override fun onElementClicked(
        element: ElementView<*>
    ) {
        if ( element is BlockView ) {
            element.model!!.edit()
        } else if ( element is LinkView ) {
            toggleLinkSelection(element.model!!)
        }
    }

    override fun onElementLongPress(
        element: ElementView<*>
    ) {
        if ( element is BlockView ) {
            toggleBlockSelection(element.model!!)
        } else if ( element is LinkView ) {
            toggleLinkSelection(element.model!!)
        }
    }

    override fun onLinkToBlock(
        from: BlockView,
        to: BlockView
    ) {
        val to_model = to.model ?: return
        val from_model = from.model ?: return
        if (from_model is ShadowBlockController ||
            to_model is ShadowBlockController ||
            from_model is ControlsContainerBlockController ||
            to_model is ControlsContainerBlockController ||
            !to_model.hasIncomingPort()
        ) return
        val existingLink = links.find {
            it.from == from_model.id &&
                it.to == to_model.id
        }
        if (existingLink != null) {
            onDataChanged()
            return
        }
        if (to_model is SignalMultiplexerBlockController &&
            from_model.id != to_model.id
        ) {
            val sourceBlocks = links
                .filter { it.to == to_model.id && it.from != to_model.id }
                .mapNotNull { link -> blocks.find { it.id == link.from } } + from_model
            val multiplexer = to_model as SignalMultiplexerBlockController
            val issue = try {
                val unsupported = sourceBlocks.firstOrNull {
                    it !is CustomSignalBlockController &&
                        it !is SignalSendBlockController &&
                        !(it is VehicleCommandSendBlockController && it.customSignal != null)
                }
                if (unsupported != null) {
                    SignalMergeIssue(
                        R.string.sim_custom_serial_script_signal_multiplexer_unsupported_source,
                        listOf(unsupported.name)
                    )
                } else {
                    SignalResponseMerger.incompatibility(
                        sourceBlocks.map { it.toSignalMergeSource(
                                interpolate = { expression -> expression },
                                valueExpressionEvaluator = { _, _ -> 0.0 }
                            ) },
                        multiplexer.optimizeMultipleObdPids
                    )
                }
            } catch (error: Exception) {
                (error as? SignalMergeException)?.issue
                    ?: SignalMergeIssue(R.string.sim_custom_serial_script_signal_multiplexer_merge_failed)
            }
            if (issue != null) {
                multiplexer.linkValidationError = null
                multiplexer.linkValidationErrorFromAttempt = false
                AlertDialog.Builder(view!!.context)
                    .setTitle(R.string.sim_custom_serial_script_signal_multiplexer_incompatible_title)
                    .setMessage(issue.localizedMessage(service))
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
                view?.refresh()
                return
            }
            multiplexer.linkValidationError = null
            multiplexer.linkValidationErrorFromAttempt = false
        }
        val linkModel =
            LinkController(
                from_model.id,
                to_model.id
            )

        val view = this.view
        if ( view != null ) {
            val linkView =
                view.addLink(
                    model = linkModel
                )
    
            linkModel.attachView(linkView)
        }
        (from_model as? PathRouterBlockController)?.disabledPathTargets?.remove(to_model.id)
        links.add(linkModel)

        onDataChanged()
    }

    override fun onBlockIncluded(
        parent: BlockView,
        child: BlockView
    ) {
        assert(parent != child)

        val parentModel = parent.model as? ContainerBlockController ?: return
        val childModel = child.model ?: return
        if (parentModel is ControlsContainerBlockController && childModel !is ShadowBlockController) {
            showControlsChildError()
            return
        }
        if (!parentModel.children.contains(child.model!!.id)) {
            parentModel.children.add(child.model!!.id)
        }
        child.model!!.parent = parentModel

        debugBlockTree()
        onDataChanged()
    }

    override fun onBlockExcluded(
        parent: BlockView,
        child: BlockView
    ) {
        assert(parent != child)

        val parentModel = parent.model as? ContainerBlockController ?: return
        parentModel.children.remove(child.model!!.id)
        child.model!!.parent = null

        onDataChanged()
    }

    override fun onUnselectAll() {
        selectedBlocks.clear()
        selectedLinks.clear()
        invalidateActionMenu()
    }

    // ------------ End Listeners view ------------

    // ------------ ScriptEngine ------------

    private fun start() {
        scope.launch(Dispatchers.Main.immediate) {
            liveScript.start(overlayEnabled())
        }
    }

    fun updateEmuMode() {
        liveScript.updateOverlay(overlayEnabled())
    }

    private fun overlayEnabled(): Boolean =
        service.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
            .getBoolean(
                PREF_SCRIPT_OVERLAY,
                service.resources.getBoolean(R.bool.elm_custom_serial_overlay_default)
            )

    override fun showNoExecutionEntryError() {
        val activity = view?.context as? MainActivity ?: return

        Handler(Looper.getMainLooper()).post {
            if (!activity.isFinishing) {
                AlertDialog.Builder(activity)
                    .setTitle(R.string.sim_custom_serial_script_no_entry_title)
                    .setMessage(R.string.sim_custom_serial_script_no_entry_message)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        }
    }

    private fun stop() {
        scope.launch(Dispatchers.Main.immediate) {
            liveScript.stopAndWait()
        }
    }

    // ------------ End ScriptEngine ------------

    fun toggleStart() {
        if ( isRunning() ) {
            stop()
        } else {
            start()
        }
    }

    fun updateVariableControllerValue(block: VariableControllerBlockController) {
        scriptEngine.updateVariableController(block)
    }

    fun previewVariableDrives(
        inputValue: Double,
        drives: List<VariableDrive>
    ) = scriptEngine.previewVariableDrives(inputValue, drives)

    fun evaluateNumericExpression(expression: String): Double? =
        scriptEngine.evaluateNumericExpression(expression)

    fun evaluateDisplayExpression(expression: String): String =
        scriptEngine.evaluateDisplayExpression(expression)

    fun onShowVariables() {
        val activity = view?.context as? MainActivity ?: return
        val variables = scriptEngine.getVariablesSnapshot()
        val message = if (variables.isEmpty()) {
            activity.getString(R.string.sim_custom_serial_script_variables_empty)
        } else {
            variables.entries.joinToString("\n") { (name, value) ->
                activity.getString(
                    R.string.sim_custom_serial_script_variable_value,
                    name,
                    scriptEngine.formatVariableValue(value)
                )
            }
        }
        val text = TextView(activity).apply {
            this.text = message
            textSize = 14f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(24, 16, 24, 16)
        }
        val scroll = android.widget.ScrollView(activity).apply {
            addView(text)
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.sim_custom_serial_script_variables_title)
            .setView(scroll)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }


    fun onShowSources() {
        val activity = view?.context as? MainActivity ?: return
        val entries = parseScriptSources(sources)
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 16, 24, 16)
        }

        if (entries.isEmpty()) {
            content.addView(TextView(activity).apply {
                setText(R.string.sim_custom_serial_script_sources_empty)
                textSize = 14f
            })
        } else {
            entries.forEachIndexed { index, entry ->
                content.addView(TextView(activity).apply {
                    text = entry.title
                    textSize = 18f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setPadding(0, if (index == 0) 0 else 16, 0, 8)
                })
                entry.fields.forEach { (label, value) ->
                    content.addView(TextView(activity).apply {
                        text = label
                        textSize = 11f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        setPadding(0, 8, 0, 2)
                    })
                    content.addView(TextView(activity).apply {
                        text = value
                        textSize = 14f
                        setTextIsSelectable(true)
                        autoLinkMask = Linkify.WEB_URLS
                        linksClickable = true
                        Linkify.addLinks(this, Linkify.WEB_URLS)
                        movementMethod = LinkMovementMethod.getInstance()
                        setPadding(0, 0, 0, 4)
                    })
                }
                if (index < entries.lastIndex) {
                    content.addView(View(activity).apply {
                        setBackgroundColor(0x33000000)
                    }, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(1)
                    ).apply {
                        topMargin = dp(12)
                    })
                }
            }
        }

        val scroll = android.widget.ScrollView(activity).apply {
            addView(content)
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.sim_custom_serial_script_sources_title)
            .setView(scroll)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }


    fun autoFormatScript() {
        if (feedbackIfRunning()) return

        val blocksById = blocks.associateBy { it.id }

        val visitedContainers = mutableSetOf<Int>()

        fun layoutScope(container: ContainerBlockController?, top: Float) {
            if (container != null && !visitedContainers.add(container.id)) return

            val scopeBlocks = (if (container == null) {
                blocks.filter { it.parent == null }
            } else {
                container.children.mapNotNull { blocksById[it] }
                    .filter { it.parent === container }
            }).distinctBy { it.id }

            scopeBlocks.forEach { block ->
                when (block) {
                    is ContainerBlockController -> layoutScope(
                        block,
                        BlockAutoLayout.CONTAINER_CONTENT_TOP
                    )
                    else -> block.view?.updateBlockContentSize()
                }
            }

            container?.view?.updateContainerBounds()

            val visibleBlocks = scopeBlocks.filter { it.view != null }
            if (visibleBlocks.isEmpty()) return
            val visibleIds = visibleBlocks.map { it.id }.toSet()
            val positions = BlockAutoLayout.arrange(
                nodes = visibleBlocks.map { block ->
                    val blockView = block.view!!
                    BlockAutoLayoutNode(
                        block.id,
                        blockView.width,
                        blockView.height
                    )
                },
                links = links.filter { it.from in visibleIds && it.to in visibleIds }
                    .map { it.from to it.to },
                startIds = visibleBlocks.filterIsInstance<StartBlockController>().map { it.id },
                top = top
            ).associateBy { it.id }

            visibleBlocks.forEach { block ->
                val position = positions[block.id] ?: return@forEach
                block.view?.let { blockView ->
                    blockView.x = position.x
                    blockView.y = position.y
                }
            }

            container?.view?.updateContainerBounds()
        }

        layoutScope(null, BlockAutoLayout.EDGE_PADDING)
        onDataChanged()
    }

    private fun selectedBlocksForAlignment(): List<BlockController> {
        val selected = selectedBlocks.mapNotNull { id ->
            blocks.find { it.id == id }
        }.filter { block ->
            block.view != null && !hasFoldedAncestor(block)
        }
        val selectedIds = selected.map { it.id }.toSet()

        return selected.filter { block ->
            var ancestor = block.parent
            var hasSelectedAncestor = false
            while (ancestor != null) {
                if (ancestor.id in selectedIds) {
                    hasSelectedAncestor = true
                    break
                }
                ancestor = ancestor.parent
            }
            !hasSelectedAncestor
        }
    }

    private fun hasFoldedAncestor(block: BlockController): Boolean {
        var ancestor = block.parent
        while (ancestor != null) {
            if (ancestor.view?.isFolded == true) return true
            ancestor = ancestor.parent
        }
        return false
    }

    fun canAlignSelectedBlocks(): Boolean = selectedBlocksForAlignment().size >= 2

    fun alignSelectedBlocksHorizontally() {
        alignSelectedBlocks(BlockAlignment.Axis.HORIZONTAL)
    }

    fun alignSelectedBlocksVertically() {
        alignSelectedBlocks(BlockAlignment.Axis.VERTICAL)
    }

    private fun alignSelectedBlocks(axis: BlockAlignment.Axis) {
        if (feedbackIfRunning()) return
        val selected = selectedBlocksForAlignment()
        if (selected.size < 2) return

        val items = selected.map { block ->
            val blockView = block.view!!
            val position = blockView.getWorldCoords()
            BlockAlignmentItem(
                block.id,
                position.x,
                position.y,
                blockView.width,
                blockView.height
            )
        }
        val positionsById = BlockAlignment.alignCenters(items, axis).associateBy { it.id }

        for (block in selected) {
            val blockView = block.view ?: continue
            val position = positionsById[block.id] ?: continue
            val parentPosition = block.parent?.view?.getWorldCoords()
            when (axis) {
                BlockAlignment.Axis.HORIZONTAL -> blockView.x = position.x - (parentPosition?.x ?: 0f)
                BlockAlignment.Axis.VERTICAL -> blockView.y = position.y - (parentPosition?.y ?: 0f)
            }
        }

        onDataChanged()
    }

    fun isBlockSelected(
        block: Any?
    ): Boolean {
        val blockId =
            when (block) {
                is Int ->
                    block

                is BlockController ->
                    block.id

                null ->
                    return false

                else ->
                    return false
            }

        return selectedBlocks.contains(
            blockId
        )
    }

    fun isLinkSelected(
        link: Any?
    ): Boolean {
        val linkKey =
            when (link) {
                is Pair<*, *> -> {
                    val from =
                        link.first as? Int
                            ?: return false

                    val to =
                        link.second as? Int
                            ?: return false

                    Pair(
                        from,
                        to
                    )
                }

                is Int -> {
                    val linkModel =
                        links.find {
                            it.id == link
                        } ?: return false

                    Pair(
                        linkModel.from,
                        linkModel.to
                    )
                }

                is LinkController ->
                    Pair(
                        link.from,
                        link.to
                    )

                null ->
                    return false

                else ->
                    return false
            }

        return selectedLinks.contains(
            linkKey
        )
    }

    fun toggleBlockSelection(
        block: BlockController
    ) {
        if (!selectedBlocks.add(block.id)) {
            selectedBlocks.remove(block.id)
        }

        view?.refresh()
        invalidateActionMenu()
    }

    fun toggleLinkSelection(
        link: LinkController
    ) {
        val key =
            Pair(
                link.from,
                link.to
            )

        if (!selectedLinks.add(key)) {
            selectedLinks.remove(key)
        }

        view?.refresh()
        invalidateActionMenu()
    }

    fun clearSelection() {
        selectedBlocks.clear()
        selectedLinks.clear()
        view?.refresh()
        invalidateActionMenu()
    }

    fun hasSelection(): Boolean {
        return selectedBlocks.isNotEmpty() ||
            selectedLinks.isNotEmpty()
    }

    public fun logDebug(
        message: String
    ) {
        if (BuildConfig.DEBUG) {
            Log.d(
                "sim.serial.ScriptController",
                message
            )
        }
    }

    override fun getString(
        resId: Int,
        vararg formatArgs: Any?
    ): String {
        return service.getString(
            resId,
            *formatArgs.map {
                it ?: ""
            }.toTypedArray()
        )
    }

    override fun getEol(): String {
        replayStateProvider?.let { provider ->
            return runCatching {
                JSONObject(provider() ?: "{}")
                    .optJSONObject("content")?.optJSONObject("elm327")?.optString("eol")
                    ?.takeIf { it.isNotEmpty() } ?: "\r\n"
            }.getOrDefault("\r\n")
        }
        val overlayEnabled = service.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
            .getBoolean(
                PREF_SCRIPT_OVERLAY,
                service.resources.getBoolean(R.bool.elm_custom_serial_overlay_default)
            )

        return if (overlayEnabled) {
            libautodiag.getEol().ifEmpty { "\r\n" }
        } else {
            "\r\n"
        }
    }

    internal suspend fun closeReplay() {
        try {
            scriptEngine.close()
        } finally {
            scope.cancel()
        }
    }

    private fun feedbackIfRunning(): Boolean {
        if ( scriptEngine.isRunning() ) {
            AlertDialog.Builder(
                view!!.context as MainActivity
            )
                .setTitle(
                    R.string.sim_custom_serial_script_clear_emu_running
                )
                .setPositiveButton(
                    android.R.string.ok
                ) { _, _ ->

                }
                .show()
            return true
        }
        return false
    }
    public fun clear() {
        if ( ! feedbackIfRunning() ) {
            logReplay.clearBlockStates()
            blocks.clear()
            links.clear()
            sources = JSONArray()
            onUnselectAll()
    
            onDataChanged()
        }
    }

    public fun clearWithDialog() {
        AlertDialog.Builder(
            view!!.context as MainActivity
        )
            .setTitle(
                R.string.sim_custom_serial_script_clear_confirm
            )
            .setPositiveButton(
                android.R.string.ok
            ) { _, _ ->
                clear()
            }
            .setNegativeButton(
                android.R.string.cancel,
                null
            )
            .show()
    }

    private fun rmLink(
        link: Any
    ) {
        if ( feedbackIfRunning() ) {
            return
        }
        var linko = link

        if (link is Int) {
            if (0 < link) {
                linko =
                    links.find {
                        it.id == link
                    } as LinkController
            }
        }

        assert(
            linko is LinkController
        )

        val linkm =
            linko as LinkController

        selectedLinks.remove(
            Pair(
                linkm.from,
                linkm.to
            )
        )

        links.remove(linkm)
        (blocks.find { it.id == linkm.from } as? PathRouterBlockController)
            ?.disabledPathTargets?.remove(linkm.to)
        (blocks.find { it.id == linkm.to } as? SignalMultiplexerBlockController)?.let {
            it.linkValidationError = null
            it.linkValidationErrorFromAttempt = false
        }

        onDataChanged()
    }

    private fun rmBlock(
        block: Any
    ) {
        if ( feedbackIfRunning() ) {
            return
        }
        val blockm = when (block) {
            is BlockController -> block
            is Int -> blocks.find { it.id == block } ?: return
            else -> return
        }

        for (shadow in blocks.filterIsInstance<ShadowBlockController>().filter {
            it.shadowTargetId == blockm.id
        }.toList()) {
            rmBlock(shadow)
        }

        for (childblock in (blockm as? ContainerBlockController)?.children?.toList().orEmpty()) {
            rmBlock(childblock)
        }

        (blockm.parent as? ContainerBlockController)?.children?.removeAll {
            it == blockm.id
        }
        if (blockm.parent != null) {
            blockm.parent = null
        }

        blocks.remove(blockm)

        if (isBlockSelected(blockm)) {
            toggleBlockSelection(blockm)
        }

        for (link in links.toList()) {
            if (
                link.from == blockm.id ||
                link.to == blockm.id
            ) {
                rmLink(link)
            }
        }

        onDataChanged()
    }

    private fun addBlock(
        type: BlockController.Type,
        to: BlockController? = null,
        name: String = ""
    ): BlockController? {
        if ( feedbackIfRunning() ) {
            return null
        }
        var blockName = name

        if (name.isEmpty()) {
            blockName =
                when (type) {
                    BlockController.Type.START ->
                        getString(
                            R.string.sim_custom_serial_script_block_name_start
                        )
                    BlockController.Type.LOG -> getString(
                            R.string.sim_custom_serial_script_block_name_log
                        )
                    BlockController.Type.CLIENT_CONNECTED ->
                        getString(
                            R.string.sim_custom_serial_script_block_name_client_connected
                        )
                    BlockController.Type.CLIENT_DISCONNECTED ->
                        getString(
                            R.string.sim_custom_serial_script_block_name_client_disconnected
                        )
                    BlockController.Type.DELAY ->
                        getString(
                            R.string.sim_custom_serial_script_block_name_delay
                        )
                    BlockController.Type.JOIN ->
                        getString(
                            R.string.sim_custom_serial_script_block_name_join
                        )
                    BlockController.Type.RECV ->
                        getString(
                            R.string.sim_custom_serial_script_block_name_recv
                        )
                    BlockController.Type.VEHICLE_COMMANDS_RECEIVE ->
                        getString(
                            R.string.sim_custom_serial_script_block_name_receive_vehicle_commands
                        )

                    BlockController.Type.SEND ->
                        getString(
                            R.string.sim_custom_serial_script_block_name_send
                        )

                    BlockController.Type.VEHICLE_COMMAND_SEND ->
                        getString(
                            R.string.sim_custom_serial_script_block_name_vehicle_command
                        )

                    BlockController.Type.SEND_SIGNAL ->
                        getString(
                            R.string.sim_custom_serial_script_block_name_send_signal
                        )

                    BlockController.Type.CUSTOM_SIGNAL ->
                        getString(
                            R.string.sim_custom_serial_script_block_name_custom_signal
                        )

                    BlockController.Type.SIGNAL_MULTIPLEXER ->
                        getString(
                            R.string.sim_custom_serial_script_block_name_signal_multiplexer
                        )

                    BlockController.Type.VARIABLE_WRITE ->
                        getString(
                            R.string.sim_custom_serial_script_block_name_variable_write
                        )

                    BlockController.Type.VARIABLE_CONTROLLER ->
                        getString(
                            R.string.sim_custom_serial_script_block_name_variable_controller
                        )

                    BlockController.Type.ECU ->
                        getString(
                            R.string.sim_custom_serial_script_block_name_ecu
                        )
                    BlockController.Type.CONTROLS ->
                        getString(R.string.sim_custom_serial_script_block_name_controls)
                    BlockController.Type.CONTAINER ->
                        getString(
                            R.string.sim_custom_serial_script_block_name_container
                        )
                    BlockController.Type.AND ->
                        getString(
                            R.string.sim_custom_serial_script_block_name_and
                        )
                    BlockController.Type.OR ->
                        getString(
                            R.string.sim_custom_serial_script_block_name_or
                        )
                    BlockController.Type.XOR ->
                        getString(
                            R.string.sim_custom_serial_script_block_name_xor
                        )
                    BlockController.Type.NOT ->
                        getString(
                            R.string.sim_custom_serial_script_block_name_not
                        )
                    BlockController.Type.PATH_ROUTER ->
                        getString(
                            R.string.sim_custom_serial_script_block_name_path_router
                        )
                    BlockController.Type.SHADOW -> ""
                }
        }

        val block = BlockController.create(
            type = type,
            name = blockName,
            interpretEscapes = type != BlockController.Type.VEHICLE_COMMAND_SEND
        )

        val view = this.view
        if ( view != null ) {
            val blockView =
                view.addBlock(
                    model = block
                )

            block.attachView(
                blockView
            )
        }

        blocks.add(block)

        if (to is ContainerBlockController) {
            to.children.add(block.id)
            block.parent = to
        }

        debugBlockTree()
        onDataChanged()
        if (view != null && block.shouldOpenConfigurationOnAdd) {
            block.edit()
        }
        return block
    }

    private fun getScriptName(): String {
        return getString(R.string.sim_custom_serial_script_file_name)
    }

    fun onClientConnected(descriptor: String) {
        scriptEngine.onClientConnected(descriptor)
    }

    fun onClientDisconnected(descriptor: String) {
        scriptEngine.onClientDisconnected(descriptor)
    }

    // ------- Action Menu listener -------

    public fun onImportClipboard() {
        if ( feedbackIfRunning() ) {
            return
        }
        val clipboard =
            service.getSystemService(
                Context.CLIPBOARD_SERVICE
            ) as android.content.ClipboardManager

        if (!clipboard.hasPrimaryClip()) {
            Toast.makeText(
                service,
                getString(
                    R.string.sim_custom_serial_script_import_clipboard_empty
                ),
                Toast.LENGTH_SHORT
            ).show()

            return
        }

        val clip =
            clipboard.primaryClip
                ?: return

        if (clip.itemCount == 0) {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(
                    service,
                    getString(
                        R.string.sim_custom_serial_script_import_clipboard_empty
                    ),
                    Toast.LENGTH_SHORT
                ).show()
            }

            return
        }

        val text =
            clip.getItemAt(0)
                .coerceToText(service)
                .toString()

        if (text.isBlank()) {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(
                    service,
                    getString(
                        R.string.sim_custom_serial_script_import_clipboard_empty
                    ),
                    Toast.LENGTH_SHORT
                ).show()
            }

            return
        }

        importScriptText(
            text,
            R.string.sim_custom_serial_script_import_clipboard_success,
            R.string.sim_custom_serial_script_import_clipboard_error
        )
    }

    public fun onExportClipboard() {
        val text =
            toJson().toString()

        val clipboard =
            service.getSystemService(
                android.content.Context.CLIPBOARD_SERVICE
            ) as android.content.ClipboardManager

        val clip =
            android.content.ClipData.newPlainText(
                getScriptName(),
                text
            )

        clipboard.setPrimaryClip(clip)

        Handler(Looper.getMainLooper()).post {
            Toast.makeText(
                service,
                getString(
                    R.string.sim_custom_serial_script_export_clipboard_success
                ),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    fun onImportFile() {
        val activity = view?.context as? MainActivity ?: return
        activity.launchJsonPicker { result ->
            result.fold(
                onSuccess = { text ->
                    if (!feedbackIfRunning()) {
                        importScriptText(
                            text,
                            R.string.sim_custom_serial_script_import_file_success,
                            R.string.sim_custom_serial_script_import_file_error
                        )
                    }
                },
                onFailure = { error ->
                    Log.e("sim.serial.ScriptController", "Failed to read script file", error)
                    Handler(Looper.getMainLooper()).post {
                        Toast.makeText(
                            service,
                            getString(
                                R.string.sim_custom_serial_script_import_file_error,
                                error.message ?: error.javaClass.simpleName
                            ),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            )
        }
    }

    private fun importScriptText(
        text: String,
        successMessage: Int,
        errorMessage: Int
    ) {
        try {
            val normalizedText = text.removePrefix("\uFEFF").trim()
            if (normalizedText.isEmpty()) {
                throw IllegalArgumentException("Script is empty")
            }

            val json = JSONObject(normalizedText)
            var parseError: String? = null
            fromJson(json) { error ->
                parseError = error
            }

            if (parseError != null) {
                throw IllegalArgumentException(parseError)
            }

            Handler(Looper.getMainLooper()).post {
                Toast.makeText(
                    service,
                    getString(successMessage),
                    Toast.LENGTH_SHORT
                ).show()
            }
        } catch (error: Exception) {
            Log.e("sim.serial.ScriptController", "Failed to import script", error)
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(
                    service,
                    getString(
                        errorMessage,
                        error.message ?: error.javaClass.simpleName
                    ),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    public fun onExportFile() {
        val activity = view!!.context as MainActivity
        activity.fileExportPendingData =
            toJson().toString()

        val intent =
            Intent(
                Intent.ACTION_CREATE_DOCUMENT
            ).apply {
                addCategory(
                    Intent.CATEGORY_OPENABLE
                )

                type = "application/json"

                putExtra(
                    Intent.EXTRA_TITLE,
                    getScriptName()
                )
            }

        activity.fileExportLauncher.launch(
            intent
        )
    }

    public fun shareConfigAsText() {
        val text =
            toJson().toString()

        val intent =
            Intent(
                Intent.ACTION_SEND
            ).apply {
                type = "text/plain"

                putExtra(
                    Intent.EXTRA_SUBJECT,
                    getScriptName()
                )

                putExtra(
                    Intent.EXTRA_TEXT,
                    text
                )
            }

        val activity = view!!.context as MainActivity

        activity.startActivity(
            Intent.createChooser(
                intent,
                getString(
                    R.string.sim_custom_serial_script_share_script_title
                )
            )
        )
    }

    override fun onExecutionStarted() {
        logPanel?.clear()
        scriptStatusWidget?.clear()
    }

    override fun onExecutionLog(text: String, level: LogLevel) {
        logPanel?.appendLog(text, level)
    }

    override fun onExecutionStatus(
        title: String,
        message: String,
        details: String?,
        level: LogLevel
    ) {
        onExecutionLog(message, level)
        scriptStatusWidget?.show(title, message, details, level)
    }

    public fun onAddStart() {
        addBlock(
            BlockController.Type.START
        )
    }

    public fun onAddLog() {
        addBlock(BlockController.Type.LOG)
    }

    override fun appendLog(text: String, level: LogLevel) {
        service.log.append(text, level)
    }

    override fun appendLogUnfiltered(text: String, level: LogLevel) {
        service.log.append(text, level, ignoreCurrentLogLevel = true)
    }
    public fun onAddClientConnected() {
        addBlock(
            BlockController.Type.CLIENT_CONNECTED
        )
    }
    public fun onAddClientDisconnected() {
        addBlock(
            BlockController.Type.CLIENT_DISCONNECTED
        )
    }
    public fun onAddAnd() {
        addBlock(
            BlockController.Type.AND
        )
    }

    public fun onAddOr() {
        addBlock(
            BlockController.Type.OR
        )
    }

    public fun onAddXor() {
        addBlock(
            BlockController.Type.XOR
        )
    }

    public fun onAddNot() {
        addBlock(
            BlockController.Type.NOT
        )
    }

    public fun onAddPathRouter() {
        addBlock(BlockController.Type.PATH_ROUTER)
    }

    public fun onAddJoin() {
        addBlock(BlockController.Type.JOIN)
    }

    fun toggleVehicleCommandsReceive(
        receive: VehicleCommandsReceiveBlockController,
        commandIndex: Int
    ) {
        if (feedbackIfRunning()) return
        if (blocks.none { it === receive } || commandIndex !in receive.commands.indices) return
        val trigger = receive.commands[commandIndex]
        receive.commands[commandIndex] = trigger.copy(enabled = !trigger.enabled)
        onDataChanged()
    }

    fun togglePathRouterPath(
        router: BlockController,
        targetId: Int
    ): Boolean {
        val pathRouter = router as? PathRouterBlockController ?: return false
        if (
            blocks.none { it === pathRouter } ||
            links.none { it.from == pathRouter.id && it.to == targetId }
        ) {
            return false
        }
        return scriptEngine.togglePathRouterTarget(pathRouter.id, targetId)
    }

    fun isBlockInactive(block: BlockController): Boolean =
        view?.isBlockInactive(block) ?: false

    public fun onAddDelay() {
        addBlock(
            BlockController.Type.DELAY
        )
    }

    public fun onAddRecv() {
        addBlock(
            BlockController.Type.RECV
        )
    }

    public fun onAddVehicleCommandsReceive() {
        addBlock(BlockController.Type.VEHICLE_COMMANDS_RECEIVE)
    }

    public fun onAddSend() {
        addBlock(
            BlockController.Type.SEND
        )
    }

    public fun onAddVehicleCommandSend() {
        addBlock(
            BlockController.Type.VEHICLE_COMMAND_SEND
        )
    }

    public fun onAddSendSignal() {
        addBlock(
            BlockController.Type.SEND_SIGNAL
        )
    }

    public fun onAddCustomSignal() {
        addBlock(BlockController.Type.CUSTOM_SIGNAL)
    }

    public fun onAddSignalMultiplexer() {
        addBlock(BlockController.Type.SIGNAL_MULTIPLEXER)
    }

    public fun onAddVariableWrite() {
        addBlock(
            BlockController.Type.VARIABLE_WRITE
        )
    }

    public fun onAddVariableController() {
        addBlock(BlockController.Type.VARIABLE_CONTROLLER)
    }

    public fun onAddContainer() {
        addBlock(
            BlockController.Type.CONTAINER
        )
    }

    public fun onAddControls() {
        addBlock(BlockController.Type.CONTROLS)
    }

    public fun onAddEcu() {
        addBlock(BlockController.Type.ECU)
    }
    fun onStart() {
        if ( ! isRunning() ) {
            toggleStart()
        }
    }
    fun onStop() {
        if ( isRunning() ) {
            toggleStart()
        }
    }
    public fun onDuplicate() {
        if ( feedbackIfRunning() ) {
            return
        }
        val selected =
            selectedBlocks
                .mapNotNull { id ->
                    blocks.find {
                        it.id == id
                    }
                }

        if (selected.isEmpty()) {
            return
        }

        /*
        * If both a container and one of its children are selected,
        * duplicate the child through the container only once.
        */
        val roots =
            selected.filter { block ->
                var parent = block.parent

                while (parent != null) {
                    if (selected.contains(parent)) {
                        return@filter false
                    }

                    parent = parent.parent
                }

                true
            }

        val originalToDuplicate =
            mutableMapOf<Int, BlockController>()

        fun duplicateBlock(
            original: BlockController,
            parent: BlockController?
        ): BlockController {
            val newId =
                ElementController.gen_id_track()

            val json =
                original.toJson()

            val duplicate =
                BlockController.fromJson(
                    json,
                    newId,
                    null
                ) ?: throw IllegalStateException(
                    "Unable to duplicate block #${original.id}"
                )

            /*
            * Children are rebuilt below, so don't keep the original IDs.
            */
            (duplicate as? ContainerBlockController)?.children?.clear()
            duplicate.parent = parent

            val view = this.view
            if ( view != null ) {
                val blockView =
                    view.addBlock(
                        model = duplicate
                    )
    
                duplicate.attachView(
                    blockView
                )
            }

            blocks.add(duplicate)

            originalToDuplicate[
                original.id
            ] = duplicate

            /*
            * Preserve the original block position with an offset.
            */
            original.view?.let { sourceView ->
                duplicate.view?.let { targetView ->
                    targetView.x =
                        sourceView.x +
                            dp(20)

                    targetView.y =
                        sourceView.y +
                            dp(20)
                }
            }

            /*
            * Rebuild the container hierarchy using the new IDs.
            */
            for (childId in (original as? ContainerBlockController)?.children.orEmpty()) {
                val child =
                    blocks.find {
                        it.id == childId
                    } ?: continue

                val duplicateChild =
                    duplicateBlock(
                        child,
                        duplicate
                    )

                (duplicate as? ContainerBlockController)?.children?.add(
                    duplicateChild.id
                )
            }

            return duplicate
        }

        /*
        * Duplicate the selected root subtrees.
        */
        for (root in roots) {
            duplicateBlock(
                root,
                null
            )
        }

        for ((originalId, duplicate) in originalToDuplicate) {
            val original = blocks.find { it.id == originalId } as? PathRouterBlockController ?: continue
            val duplicateRouter = duplicate as? PathRouterBlockController ?: continue
            duplicateRouter.disabledPathTargets.clear()
            duplicateRouter.pathButtonLabels.clear()
            for (targetId in original.disabledPathTargets) {
                originalToDuplicate[targetId]?.id?.let {
                    duplicateRouter.disabledPathTargets.add(it)
                }
            }
            for ((targetId, label) in original.pathButtonLabels) {
                originalToDuplicate[targetId]?.id?.let {
                    duplicateRouter.pathButtonLabels[it] = label
                }
            }
        }

        for ((originalId, duplicate) in originalToDuplicate) {
            val original = blocks.find { it.id == originalId } as? VehicleCommandsReceiveBlockController ?: continue
            val duplicateVehicleCommandsReceive = duplicate as? VehicleCommandsReceiveBlockController ?: continue
            duplicateVehicleCommandsReceive.commands = original.commands.map { trigger ->
                trigger.copy(
                    targetId = trigger.targetId?.let { originalToDuplicate[it]?.id }
                )
            }.toMutableList()
        }

        /*
        * Duplicate links whose source and destination were
        * both duplicated.
        *
        * This includes links inside containers and links between
        * selected root blocks.
        */
        val duplicatedLinks =
            links.filter { link ->
                val source = blocks.find { it.id == link.from }
                val destination = blocks.find { it.id == link.to }
                source !is ShadowBlockController &&
                    destination !is ShadowBlockController &&
                    originalToDuplicate.containsKey(link.from) &&
                    originalToDuplicate.containsKey(link.to)
            }

        for (link in duplicatedLinks) {
            val newFrom =
                originalToDuplicate[
                    link.from
                ] ?: continue

            val newTo =
                originalToDuplicate[
                    link.to
                ] ?: continue

            val duplicateLink =
                LinkController(
                    from = newFrom.id,
                    to = newTo.id
                )

            val view = this.view
            if ( view != null ) {
                val linkView =
                    view.addLink(
                        model = duplicateLink
                    )
    
                duplicateLink.attachView(
                    linkView
                )
            }

            links.add(
                duplicateLink
            )
        }

        /*
        * Select the duplicated blocks instead of the originals.
        */
        selectedBlocks.clear()

        for (duplicate in originalToDuplicate.values) {
            selectedBlocks.add(
                duplicate.id
            )
        }

        selectedLinks.clear()

        for (link in duplicatedLinks) {
            val from =
                originalToDuplicate[
                    link.from
                ] ?: continue

            val to =
                originalToDuplicate[
                    link.to
                ] ?: continue

            selectedLinks.add(
                Pair(
                    from.id,
                    to.id
                )
            )
        }

        debugBlockTree()
        onDataChanged()
    }

    fun canExplainFailureForSelectedBlock(): Boolean {
        if (selectedBlocks.size != 1 || selectedLinks.isNotEmpty()) return false
        val selected = blocks.find { it.id == selectedBlocks.first() } ?: return false
        return selected.contentBlock().state == BlockController.State.FAILED
    }

    fun onExplainFailure() {
        if (!canExplainFailureForSelectedBlock()) return
        val selected = blocks.find { it.id == selectedBlocks.first() } ?: return
        val block = selected.contentBlock()
        val context = view?.context ?: return
        val displayName = block.name.ifBlank { block.type.name }
        val reason = block.failureReason
            ?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.sim_custom_serial_script_failure_reason_missing)

        AlertDialog.Builder(context)
            .setTitle(
                context.getString(
                    R.string.sim_custom_serial_script_failure_dialog_title,
                    displayName,
                    block.id
                )
            )
            .setMessage(reason)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    public fun onShadowCopy() {
        if (feedbackIfRunning()) return
        if (selectedBlocks.size != 1 || selectedLinks.isNotEmpty()) return
        val target = blocks.find { it.id == selectedBlocks.first() } ?: return
        if (target is ShadowBlockController) return
        val blockView = view?.addBlock(
            model = ShadowBlockController(targetId = target.id)
        ) ?: return
        val shadow = blockView.model ?: return
        shadow.attachView(blockView)
        blocks.add(shadow)
        selectedBlocks.clear()
        selectedBlocks.add(shadow.id)
        selectedLinks.clear()
        onDataChanged()
        (view?.context as? MainActivity)?.invalidateOptionsMenu()
    }

    fun canConvertSelectedContainer(): Boolean {
        if (selectedBlocks.size != 1 || selectedLinks.isNotEmpty()) return false
        return blocks.find { it.id == selectedBlocks.first() } is ContainerBlockController
    }

    fun canConvertSelectedGate(): Boolean {
        if (selectedBlocks.size != 1 || selectedLinks.isNotEmpty()) return false
        return blocks.find { it.id == selectedBlocks.first() } is GateBlockController
    }

    fun onConvertSelectedGateTo(type: BlockController.Type) {
        if (feedbackIfRunning() || !canConvertSelectedGate()) return
        if (type !in setOf(
                BlockController.Type.AND,
                BlockController.Type.OR,
                BlockController.Type.XOR,
                BlockController.Type.NOT
            )
        ) return

        val gate = blocks.find { it.id == selectedBlocks.first() } as? GateBlockController ?: return
        if (gate.type == type) return

        val context = view?.context
        val oldDefaultName = context?.getString(gateNameResource(gate.type))
        val oldDefaultNames = setOfNotNull(oldDefaultName, gate.type.name)
        val newDefaultName = context?.getString(gateNameResource(type)) ?: when (type) {
            BlockController.Type.AND -> "AND"
            BlockController.Type.OR -> "OR"
            BlockController.Type.XOR -> "XOR"
            BlockController.Type.NOT -> "NOT"
            else -> gate.name
        }
        val name = if (gate.name in oldDefaultNames) {
            newDefaultName
        } else {
            gate.name
        }
        val replacement = when (type) {
            BlockController.Type.AND -> AndBlockController(name, gate.view, gate.parent, gate.id)
            BlockController.Type.OR -> OrBlockController(name, gate.view, gate.parent, gate.id)
            BlockController.Type.XOR -> XorBlockController(name, gate.view, gate.parent, gate.id)
            BlockController.Type.NOT -> NotBlockController(name, gate.view, gate.parent, gate.id)
            else -> return
        }
        val index = blocks.indexOf(gate)
        if (index < 0) return
        blocks[index] = replacement
        replacement.view?.modelLink(replacement)
        gate.detachView()
        onDataChanged()
    }

    private fun gateNameResource(type: BlockController.Type): Int = when (type) {
        BlockController.Type.AND -> R.string.sim_custom_serial_script_block_name_and
        BlockController.Type.OR -> R.string.sim_custom_serial_script_block_name_or
        BlockController.Type.XOR -> R.string.sim_custom_serial_script_block_name_xor
        BlockController.Type.NOT -> R.string.sim_custom_serial_script_block_name_not
        else -> 0
    }

    fun onConvertSelectedContainerToEcu() {
        if (feedbackIfRunning() || !canConvertSelectedContainer()) return
        val container = blocks.find { it.id == selectedBlocks.first() } as? ContainerBlockController ?: return
        if (container is EcuContainerBlockController) return
        replaceContainer(container) { name, children, view, parent, id ->
            EcuContainerBlockController(
                name = name,
                children = children,
                view = view,
                parent = parent,
                id = id
            )
        }
    }

    fun onConvertSelectedContainerToControls() {
        if (feedbackIfRunning() || !canConvertSelectedContainer()) return
        val container = blocks.find { it.id == selectedBlocks.first() } as? ContainerBlockController ?: return
        if (container is ControlsContainerBlockController) return
        val nonShadowChild = container.children
            .mapNotNull { childId -> blocks.find { it.id == childId } }
            .firstOrNull { it !is ShadowBlockController }
        if (nonShadowChild != null) {
            val context = view?.context ?: return
            AlertDialog.Builder(context)
                .setTitle(R.string.sim_custom_serial_script_convert_controls_error_title)
                .setMessage(context.getString(
                    R.string.sim_custom_serial_script_convert_controls_error_message,
                    nonShadowChild.name.ifBlank { nonShadowChild.type.name }
                ))
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        replaceContainer(container) { name, children, view, parent, id ->
            ControlsContainerBlockController(
                name = name,
                children = children,
                view = view,
                parent = parent,
                id = id
            )
        }
    }

    private fun replaceContainer(
        oldContainer: ContainerBlockController,
        createReplacement: (
            String,
            MutableList<Int>,
            BlockView?,
            BlockController?,
            Int
        ) -> ContainerBlockController
    ) {
        val replacement = createReplacement(
            oldContainer.name,
            oldContainer.children.toMutableList(),
            oldContainer.view,
            oldContainer.parent,
            oldContainer.id
        )
        val index = blocks.indexOf(oldContainer)
        if (index < 0) return
        blocks[index] = replacement
        replacement.view?.modelLink(replacement)
        oldContainer.children.forEach { childId ->
            blocks.find { it.id == childId }?.parent = replacement
        }
        oldContainer.detachView()
        if (replacement is ControlsContainerBlockController) {
            links.filter { it.from == replacement.id || it.to == replacement.id }
                .toList()
                .forEach { link ->
                    selectedLinks.remove(link.from to link.to)
                    links.remove(link)
                }
        }
        onDataChanged()
    }

    private fun showControlsChildError() {
        val context = view?.context ?: return
        AlertDialog.Builder(context)
            .setTitle(R.string.sim_custom_serial_script_controls_child_error_title)
            .setMessage(R.string.sim_custom_serial_script_controls_child_error_message)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    public fun onDelete() {
        val blocksToDelete =
            selectedBlocks
                .mapNotNull { blockId ->
                    blocks.find {
                        it.id == blockId
                    }
                }
                .toList()

        val linksToDelete =
            selectedLinks
                .mapNotNull { (from, to) ->
                    links.find {
                        it.from == from &&
                            it.to == to
                    }
                }
                .toList()

        for (block in blocksToDelete) {
            rmBlock(block)
        }

        for (link in linksToDelete) {
            rmLink(link)
        }

        onDataChanged()
    }

    // ------- End Action Menu listener -------

    fun isSomeSelection(): Boolean {
        return !selectedBlocks.isEmpty() ||
            !selectedLinks.isEmpty()
    }

    override fun toJson(): JSONObject {
        val root =
            JSONObject()

        root.put(
            "schema",
            SCHEMA
        )

        root.put(
            "version",
            VERSION
        )

        root.put(
            "sources",
            copyScriptSources(sources)
        )

        val content =
            JSONObject()

        root.put(
            "content",
            content
        )

        val jsonBlocks =
            JSONArray()

        for (block in blocks) {
            jsonBlocks.put(
                block.toJson()
            )
        }

        content.put(
            "block",
            jsonBlocks
        )

        val jsonFlow =
            JSONArray()

        for (link in links) {
            val linkObject =
                JSONObject()

            linkObject.put(
                "from",
                link.from
            )

            linkObject.put(
                "to",
                link.to
            )

            jsonFlow.put(
                linkObject
            )
        }

        content.put(
            "flow",
            jsonFlow
        )

        return root
    }

    override fun fromJson(
        desc: JSONObject,
        parseErrorHandler: ((String) -> Unit)?
    ) {
        if ( feedbackIfRunning() ) {
            return
        }
        val schema =
            desc.optString(
                "schema",
                ""
            )

        if (schema != SCHEMA) {
            parseErrorHandler?.invoke(
                getString(R.string.sim_custom_serial_script_import_unsupported_schema, schema)
            )
            return
        }

        val version =
            desc.optDouble(
                "version",
                -VERSION
            )

        if (version != VERSION) {
            parseErrorHandler?.invoke(
                getString(R.string.sim_custom_serial_script_import_unsupported_version, version)
            )
            return
        }

        val content =
            desc.optJSONObject(
                "content"
            )

        if (content == null) {
            parseErrorHandler?.invoke(
                getString(R.string.sim_custom_serial_script_import_missing_content)
            )
            return
        }

        val jsonBlocks =
            content.optJSONArray(
                "block"
            ) ?: JSONArray()

        val jsonFlow =
            content.optJSONArray(
                "flow"
            ) ?: JSONArray()

        /*
         * Build the models first. This allows container references
         * to refer to blocks appearing later in the JSON array.
         */
        val importedBlocks =
            mutableListOf<BlockController>()

        val blockIds =
            mutableSetOf<Int>()

        for (
            i in 0 until jsonBlocks.length()
        ) {
            val jsonBlock =
                jsonBlocks.getJSONObject(i)

            val id =
                jsonBlock.getInt("id")

            if (!blockIds.add(id)) {
                parseErrorHandler?.invoke(
                    getString(R.string.sim_custom_serial_script_import_duplicate_block_id, id)
                )
                return
            }

            val block =
                BlockController.fromJson(
                    jsonBlock,
                    id,
                    parseErrorHandler,
                    stringResolver = { resourceId, arguments ->
                        getString(resourceId, *arguments)
                    }
                )

            if (block != null) {
                importedBlocks.add(block)
            }
        }

        for (shadow in importedBlocks.filterIsInstance<ShadowBlockController>()) {
            val target = importedBlocks.find { it.id == shadow.shadowTargetId }
            if (target == null || target is ShadowBlockController) {
                parseErrorHandler?.invoke(
                    getString(R.string.sim_custom_serial_script_import_invalid_shadow_target, shadow.id)
                )
                return
            }
        }

        /*
         * Validate and rebuild parent relationships.
         */
        for (parent in importedBlocks) {
            for (childId in (parent as? ContainerBlockController)?.children.orEmpty()) {
                val child =
                    importedBlocks.find {
                        it.id == childId
                    }

                if (child == null) {
                    parseErrorHandler?.invoke(
                        getString(R.string.sim_custom_serial_script_import_missing_container_child, childId, parent.id)
                    )
                    return
                }

                if (child === parent) {
                    parseErrorHandler?.invoke(
                        getString(R.string.sim_custom_serial_script_import_container_self_reference, parent.id)
                    )
                    return
                }

                if (parent is ControlsContainerBlockController && child !is ShadowBlockController) {
                    parseErrorHandler?.invoke(
                        getString(R.string.sim_custom_serial_script_controls_child_error_message)
                    )
                    return
                }

                if (
                    child.parent != null &&
                    child.parent !== parent
                ) {
                    parseErrorHandler?.invoke(
                        getString(R.string.sim_custom_serial_script_import_multiple_parents, childId)
                    )
                    return
                }

                child.parent = parent
            }
        }

        val importedLinks = mutableListOf<Pair<Int, Int>>()
        val importedLinkKeys = mutableSetOf<Pair<Int, Int>>()

        for (i in 0 until jsonFlow.length()) {
            val jsonLink = jsonFlow.getJSONObject(i)
            val from = jsonLink.getInt("from")
            val to = jsonLink.getInt("to")
            val source = importedBlocks.find { it.id == from }
            val destination = importedBlocks.find { it.id == to }

            if (source == null) {
                parseErrorHandler?.invoke(
                    getString(R.string.sim_custom_serial_script_import_missing_link_source, from)
                )
                return
            }

            if (destination == null) {
                parseErrorHandler?.invoke(
                    getString(R.string.sim_custom_serial_script_import_missing_link_destination, to)
                )
                return
            }

            if (source is ShadowBlockController || destination is ShadowBlockController) {
                parseErrorHandler?.invoke(
                    getString(R.string.sim_custom_serial_script_import_shadow_link)
                )
                continue
            }

            if (source is ControlsContainerBlockController || destination is ControlsContainerBlockController) {
                parseErrorHandler?.invoke(
                    getString(R.string.sim_custom_serial_script_import_controls_link)
                )
                continue
            }

            val key = from to to
            if (!importedLinkKeys.add(key)) return
            importedLinks.add(key)
        }

        /*
         * Replace the current script only after all references are valid.
         */
        sources = copyScriptSources(desc.optJSONArray("sources"))
        logReplay.clearBlockStates()
        blocks.clear()
        links.clear()
        onUnselectAll()

        /*
         * Add blocks to the view.
         */
        val view = this.view
        if ( view != null ) {
            for (block in importedBlocks) {
                val blockView =
                    view.addBlock(
                        model = block
                    )
    
                block.attachView(
                    blockView
                )
            }
        }

        for (block in importedBlocks) {
            blocks.add(block)
        }

        /*
         * Restore exact saved coordinates.
         *
         * x/y are:
         *   - world coordinates for root blocks
         *   - parent-relative coordinates for children
         */
        for (
            i in 0 until jsonBlocks.length()
        ) {
            val jsonBlock =
                jsonBlocks.getJSONObject(i)

            val blockId =
                jsonBlock.getInt("id")

            val block =
                blocks.find {
                    it.id == blockId
                } ?: continue

            val jsonView =
                jsonBlock.optJSONObject(
                    "view"
                ) ?: continue

            block.view?.x =
                jsonView.optDouble(
                    "x",
                    block.view?.x?.toDouble()
                        ?: 0.0
                ).toFloat()

            block.view?.y =
                jsonView.optDouble(
                    "y",
                    block.view?.y?.toDouble()
                        ?: 0.0
                ).toFloat()
        }

        /*
         * Restore validated links.
         */
        for ((from, to) in importedLinks) {
            val link = LinkController(
                from = from,
                to = to
            )

            val view = this.view
            if (view != null) {
                val linkView = view.addLink(model = link)
                link.attachView(linkView)
            }

            links.add(link)
        }

        debugBlockTree()

        onDataChanged()
        view?.focusBlock(
            blocks.firstOrNull { it is StartBlockController }
                ?: blocks.firstOrNull()
        )
    }

    public fun dp(
        value: Int
    ): Int {
        return view?.dp(value) ?: value
    }

    private fun debugBlockTree() {
        if (!BuildConfig.DEBUG) {
            return
        }

        fun printBlock(
            block: BlockController,
            depth: Int
        ) {
            val indent =
                "  ".repeat(depth)

            val parentId =
                block.parent
                    ?.id
                    ?.toString()
                    ?: "null"

            val children = (block as? ContainerBlockController)?.children.orEmpty()
            val childrenIds = if (children.isEmpty()) {
                "[]"
            } else {
                children.joinToString(prefix = "[", postfix = "]")
            }

            logDebug(
                "${indent}Block #${block.id} " +
                    "type=${block.type} " +
                    "parent=$parentId " +
                    "children=$childrenIds"
            )

            for (childId in (block as? ContainerBlockController)?.children.orEmpty()) {
                val child =
                    blocks.find {
                        it.id == childId
                    }

                if (child != null) {
                    printBlock(
                        child,
                        depth + 1
                    )
                } else {
                    logDebug(
                        "${indent}  MISSING CHILD #$childId"
                    )
                }
            }
        }

        logDebug(
            "========== BLOCK TREE =========="
        )

        val roots =
            blocks.filter {
                it.parent == null
            }

        for (root in roots) {
            printBlock(
                root,
                0
            )
        }

        logDebug(
            "========== BLOCKS NOT REACHED =========="
        )

        val reached =
            mutableSetOf<Int>()

        fun collect(
            block: BlockController
        ) {
            if (!reached.add(block.id)) {
                return
            }

            for (childId in (block as? ContainerBlockController)?.children.orEmpty()) {
                blocks.find {
                    it.id == childId
                }?.let {
                    collect(it)
                }
            }
        }

        for (root in roots) {
            collect(root)
        }

        for (block in blocks) {
            if (!reached.contains(block.id)) {
                logDebug(
                    "UNREACHED Block #${block.id} " +
                        "type=${block.type} " +
                        "parent=${block.parent?.id ?: "null"} " +
                        "children=${(block as? ContainerBlockController)?.children.orEmpty()}"
                )
            }
        }

        logDebug(
            "================================"
        )
    }
}

internal class ScriptOverlayEmu(
    private val scriptEmu: ScriptEngine,
    private val managedEmu: EmuInterface
) : EmuInterface(LOG_TAG = "sim.serial.Overlay") {

    override suspend fun transact(
        request: ByteArray,
        size: Int,
        response: ByteArray,
        timeoutMs: Long
    ): Int = ioMutex.withLock {
        var requestOffset = 0
        var responseSize = 0

        while (requestOffset < size && responseSize < response.size) {
            var requestEnd = requestOffset
            while (
                requestEnd < size &&
                request[requestEnd] != '\r'.code.toByte()
            ) {
                requestEnd++
            }

            if (requestEnd < size) {
                requestEnd++
                if (
                    requestEnd < size &&
                    request[requestEnd] == '\n'.code.toByte()
                ) {
                    requestEnd++
                }
            }

            val command = request.copyOfRange(requestOffset, requestEnd)
            val commandResponse = ByteArray(response.size - responseSize)
            val scriptHandlesCommand =
                scriptEmu.canHandle(command, command.size)

            val n = if (scriptHandlesCommand) {
                scriptEmu.transact(
                    command,
                    command.size,
                    commandResponse,
                    timeoutMs
                )
            } else {
                managedEmu.transact(
                    command,
                    command.size,
                    commandResponse,
                    timeoutMs
                )
            }

            if (n <= 0) {
                break
            }

            if (n > commandResponse.size) {
                throw IndexOutOfBoundsException(
                    "Response size $n exceeds buffer size ${commandResponse.size}"
                )
            }

            System.arraycopy(
                commandResponse,
                0,
                response,
                responseSize,
                n
            )

            responseSize += n
            requestOffset = requestEnd
        }

        responseSize
    }

    private val pendingInput = ByteArrayOutputStream()
    private var pendingOutput: ((ByteArray) -> Unit)? = null

    @Synchronized
    override fun submit(
        buffer: ByteArray,
        size: Int,
        timeoutMs: Long,
        onOutput: (ByteArray) -> Unit
    ) {
        if (size <= 0) {
            return
        }

        require(size <= buffer.size)

        if (pendingInput.size() == 0) {
            pendingOutput = onOutput
        }

        pendingInput.write(buffer, 0, size)

        val data = pendingInput.toByteArray()
        var commandStart = 0
        var index = 0

        while (index < data.size) {
            if (data[index] != '\r'.code.toByte()) {
                index++
                continue
            }

            var commandEnd = index + 1
            if (
                commandEnd < data.size &&
                data[commandEnd] == '\n'.code.toByte()
            ) {
                commandEnd++
            }

            val command = data.copyOfRange(commandStart, commandEnd)
            val output = pendingOutput ?: onOutput

            if (scriptEmu.canHandle(command, command.size)) {
                scriptEmu.submit(
                    command,
                    command.size,
                    timeoutMs,
                    output
                )
            } else {
                managedEmu.submit(
                    command,
                    command.size,
                    timeoutMs,
                    output
                )
            }

            commandStart = commandEnd
            index = commandEnd
        }

        pendingInput.reset()

        if (commandStart < data.size) {
            pendingInput.write(
                data,
                commandStart,
                data.size - commandStart
            )
        } else {
            pendingOutput = null
        }
    }

    override fun send(
        buffer: ByteArray,
        size: Int,
        timeoutMs: Long
    ) {
        managedEmu.send(buffer, size, timeoutMs)
    }

    override fun recv(
        buffer: ByteArray,
        timeoutMs: Long
    ): Int {
        return managedEmu.recv(buffer, timeoutMs)
    }
}
