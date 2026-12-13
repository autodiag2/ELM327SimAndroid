package com.github.autodiag2.elm327emu.sim.serial

// view imports
import android.util.TypedValue
import android.content.Context
// end view imports

open class ElementController<V>(
    var view: V? = null,
    id: Int? = null
) {
    var id: Int = if (id == null) {
        gen_id_track()
    } else {
        use_id(id)
    }

    companion object {
        private var id_track: Int = 1

        public fun gen_id_track(): Int {
            return id_track++
        }

        public fun use_id(id: Int): Int {
            if (id_track <= id) {
                id_track = id + 1
            }

            return id
        }
    }

    open fun attachView(view_arg: V) {
        view = view_arg
    }

    open fun detachView() {
        view = null
    }

}

open class ElementView<M>(
    public var context: Context,
    var model: M? = null
) {
    private val themeColors = android.util.SparseIntArray()
    private val themeColorValue = TypedValue()

    fun modelLink(model_arg: M) {
        model = model_arg
    }

    protected fun getThemeColor(
        attr: Int
    ): Int {
        val cachedIndex = themeColors.indexOfKey(attr)
        if (cachedIndex >= 0) return themeColors.valueAt(cachedIndex)

        context.theme.resolveAttribute(
            attr,
            themeColorValue,
            true
        )
        val color = themeColorValue.data
        themeColors.put(attr, color)
        return color
    }
}