package com.github.autodiag2.elm327emu.sim.script.block.logic

import com.github.autodiag2.elm327emu.sim.script.block.BlockController
import com.github.autodiag2.elm327emu.sim.script.block.BlockView
import com.github.autodiag2.elm327emu.sim.script.block.BlockControllerBehavior
import com.github.autodiag2.elm327emu.sim.script.block.logic.block_state.GateBlockController
import org.json.JSONObject

class JoinBlockController(
    name: String = "Join",
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null
) : GateBlockController(name = name, view = view, parent = parent, id = id)

internal object JoinBlockBehavior : BlockControllerBehavior {
    override val typeName = "join"

    override fun toJsonContent(block: BlockController): JSONObject =
        JSONObject().apply {
            put("name", block.name)
        }

    override fun fromJson(content: JSONObject, id: Int): BlockController =
        JoinBlockController(
            name = content.optString("name", "Join"),
            id = id
        )
}
