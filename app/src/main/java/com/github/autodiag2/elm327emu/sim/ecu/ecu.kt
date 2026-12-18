package com.github.autodiag2.elm327emu.sim.ecu

import android.content.Context
import androidx.constraintlayout.widget.ConstraintLayout
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.MainActivity
import com.github.autodiag2.elm327emu.MainActivityRef.activity
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.ui.JsonConfigurable
import com.github.autodiag2.elm327emu.ui.NestedScreen
import org.json.JSONObject
import com.github.autodiag2.elm327emu.libautodiag
import com.github.autodiag2.elm327emu.libautodiag.SignalReceivedHandler
import com.github.autodiag2.elm327emu.SimSignal
import com.github.autodiag2.elm327emu.EmulatorForegroundService
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

typealias EcuAddress = Byte

open class EcuView(context: Context) : ConstraintLayout(context), NestedScreen {
    
    public lateinit var onShowHandler: (() -> Unit)

    override fun onBack() {        

    }

    override fun onShow() {
        onShowHandler.invoke()
    }
}
abstract class Ecu(
    val type: EcuType,
    val service: EmulatorForegroundService,
    var address: EcuAddress = DEFAULT_ADDRESS,
    var displayName: String = type.toString()
) : JsonConfigurable {

    protected open fun loadStateFromGeneratorWhenShowing() {
        val json: String = libautodiag.simEcuToJson(address.toByte())
        fromJson(JSONObject(json))
    }

    public var view: EcuView? = null
    val prefs by lazy { service.getSharedPreferences("app_prefs", Context.MODE_PRIVATE) }

    public open fun detachView() {
        this.view = null
    }

    public open fun attachView(view: EcuView?) {
        this.view = view
        if ( view != null ) {
            view.onShowHandler = ::loadStateFromGeneratorWhenShowing
        }
    }

    protected val signalHandler = SignalReceivedHandler { signal, value ->
        onSignalReceived(signal, value)
    }
    protected val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    protected open fun onSignalReceived(signal: SimSignal, value: Double) {
        if ( prefs.getBoolean("log_signal_value", true) ) {
            scope.launch {
                service.log.setPendingSignal(Pair(signal, value))
            }
        }
    }

    public companion object {

        const val DEFAULT_ADDRESS: EcuAddress = 0xE8.toByte()
        const val SCHEMA: String = "autodiag/sim/ecu"
        const val SCHEMA_VERSION: Double = 1.0

        fun create(type: EcuType, service: EmulatorForegroundService, address: EcuAddress = DEFAULT_ADDRESS, displayName: String = service.getString(type.label_id)) : Ecu {
            return when ( type ) {
                EcuType.gui -> EcuGui(address, displayName, service)
                EcuType.bytearray -> EcuScript(address, displayName, service)
                EcuType.random -> EcuRandom(address, displayName, service)
                EcuType.cycle -> EcuCycle(address, displayName, service)
                EcuType.replay -> EcuReplay(address, displayName, service)
                EcuType.citroen_c5_x7 -> EcuCitroenC5X7(address, displayName, service)
            }
        }
        fun createFromJSON(desc: JSONObject, service: EmulatorForegroundService): Ecu? {

            val schema = desc.optString("schema")

            if(schema.isEmpty() || !schema.startsWith(SCHEMA)) {
                service.log.append(
                    service.getString(R.string.sim_ecu_invalid_ecu_schema, schema),
                    LogLevel.ERROR
                )
                return null
            }
            val schemaVersion = desc.optDouble("version")
            if ( schemaVersion != SCHEMA_VERSION ) {
                service.log.append(
                    service.getString(R.string.sim_ecu_unsupported_ecu_schema_version, schemaVersion),
                    LogLevel.ERROR
                )
                return null
            }

            val typeName = schema.removePrefix("${SCHEMA}/")
            service.log.append("schema = ${schema} typeName = ${typeName}")
            var type = try {
                EcuType.valueOf(typeName)
            } catch (e: IllegalArgumentException) {
                service.log.append(
                    service.getString(R.string.sim_ecu_unknown_ecu_type, typeName),
                    LogLevel.ERROR
                )
                return null
            }
            type = type!!

            val content = desc.optJSONObject("content")
            if ( content == null ) {
                service.log.append(
                    service.getString(R.string.sim_ecu_no_content),
                    LogLevel.ERROR
                )
                return null
            }
            val address = content.optInt("address", DEFAULT_ADDRESS.toInt()).toByte()
            val displayName = type.normalizeLegacyDefaultName(
                service, content.optString("displayName", service.getString(type.label_id))
            )
            val ecu = create(type, service, address, displayName)

            ecu.fromJson(desc)

            return ecu
        }
    }


    override fun fromJson(desc: JSONObject, parseErrorHandler: ((String) -> Unit)?) {
        val schema = desc.optString("schema")

        if(schema.isEmpty() || !schema.startsWith(SCHEMA)) {
            activity?.getString(R.string.sim_ecu_invalid_ecu_schema, schema)?.let {
                activity?.appendLog(
                    it,
                    LogLevel.ERROR
                )
            }
            return
        }

        val schemaVersion = desc.optDouble("version")
        if ( schemaVersion != SCHEMA_VERSION ) {
            activity?.getString(R.string.sim_ecu_unsupported_ecu_schema_version, schemaVersion)?.let {
                activity?.appendLog(
                    it,
                    LogLevel.ERROR
                )
            }
            return
        }

        val typeName = schema.removePrefix("${SCHEMA}/")

        var type = try {
            EcuType.valueOf(typeName)
        } catch (e: IllegalArgumentException) {
            activity?.getString(R.string.sim_ecu_unknown_ecu_type, typeName)?.let {
                activity?.appendLog(
                    it,
                    LogLevel.ERROR
                )
            }
            return
        }
        type = type!!

        val content = desc.optJSONObject("content")
        if ( content == null ) {
            activity?.getString(R.string.sim_ecu_no_content)?.let {
                activity?.appendLog(
                    it,
                    LogLevel.ERROR
                )
            }
            return
        }
        val address = content.optInt("address", DEFAULT_ADDRESS.toInt()).toByte()
        // TODO

        fromJsonInternal(content)
        libautodiag.simEcuLoadFromJson(address.toByte(), desc.toString())

    }

    protected open fun fromJsonInternal(content: JSONObject) {

    }

    override fun toJson(): JSONObject {
        val desc = JSONObject()

        desc.put("schema", "${SCHEMA}/${type.name}")
        desc.put("version", SCHEMA_VERSION)

        val content = JSONObject()
        desc.put("content", content)

        content.put("address", address)
        content.put("displayName", displayName)
        val objSpecialization = toJsonInternal()
        objSpecialization.keys().forEach { key ->
            content.put(key, objSpecialization.get(key))
        }
        return desc
    }

    protected open fun toJsonInternal(): JSONObject {
        return JSONObject()
    }

}

enum class EcuType(val label_id: Int) {
    gui(R.string.sim_ecu_type_gui),
    random(R.string.sim_ecu_type_random),
    cycle(R.string.sim_ecu_type_cycle),
    replay(R.string.sim_ecu_type_replay),
    citroen_c5_x7(R.string.sim_ecu_type_citroen_c5_x7),
    bytearray(R.string.sim_ecu_type_bytearray);

    /** Replace names generated by older versions while keeping custom names intact. */
    fun normalizeLegacyDefaultName(context: Context, name: String): String {
        val label = context.getString(label_id)
        val legacyName = context.getString(R.string.sim_ecu_config_ecu_name, label)
        return if (name == legacyName ||
            (this == gui && name == context.getString(R.string.sim_ecu_gui_ecu_name))
        ) label else name
    }

    companion object {
        fun labels(): List<Int> = entries.map { it.label_id }
    }

}
