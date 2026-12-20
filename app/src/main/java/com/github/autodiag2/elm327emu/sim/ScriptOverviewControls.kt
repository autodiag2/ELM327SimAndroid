package com.github.autodiag2.elm327emu.sim

import com.github.autodiag2.elm327emu.sim.script.block.BlockController
import com.github.autodiag2.elm327emu.sim.script.block.ShadowBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.PathRouterBlockController
import com.github.autodiag2.elm327emu.sim.script.block.misc.ControlsContainerBlockController

/** Selects overview controls from explicit Controls shadows and standalone path routers. */
internal object ScriptOverviewControls {
    data class Group(val container: ControlsContainerBlockController, val shadows: List<ShadowBlockController>)
    data class Selection(val groups: List<Group>, val standaloneRouters: List<PathRouterBlockController>)

    fun select(
        blocks: List<BlockController>,
        hasRouterTargets: (PathRouterBlockController) -> Boolean
    ): Selection {
        val byId = blocks.associateBy { it.id }
        val groups = blocks.filterIsInstance<ControlsContainerBlockController>().map { container ->
            Group(container, container.children.mapNotNull { byId[it] as? ShadowBlockController })
        }
        val controlledIds = groups.flatMap { it.shadows }.mapNotNull { it.shadowTargetId }.toSet()
        val standaloneRouters = blocks.filterIsInstance<PathRouterBlockController>().filter {
            it.id !in controlledIds && hasRouterTargets(it)
        }
        return Selection(groups, standaloneRouters)
    }
}
