package com.github.autodiag2.elm327emu.sim

import com.github.autodiag2.elm327emu.sim.script.block.ShadowBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.PathRouterBlockController
import com.github.autodiag2.elm327emu.sim.script.block.misc.ControlsContainerBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.receive.VehicleCommandReceiveTrigger
import com.github.autodiag2.elm327emu.sim.script.block.network.receive.VehicleCommandsReceiveBlockController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptOverviewControlsTest {
    @Test
    fun receiveCommandsAppearOnlyThroughExplicitControlsShadows() {
        val receive = VehicleCommandsReceiveBlockController(
            id = 2,
            commands = mutableListOf(VehicleCommandReceiveTrigger("010C"), VehicleCommandReceiveTrigger("010D"))
        )
        val standaloneReceive = VehicleCommandsReceiveBlockController(
            id = 3,
            commands = mutableListOf(VehicleCommandReceiveTrigger("0105"), VehicleCommandReceiveTrigger("0104"))
        )
        val container = ControlsContainerBlockController(id = 1, children = mutableListOf(4, 99))
        val shadow = ShadowBlockController(targetId = receive.id, parent = container, id = 4)
        val selection = ScriptOverviewControls.select(listOf(container, receive, standaloneReceive, shadow)) { true }

        assertEquals(listOf(shadow), selection.groups.single().shadows)
        assertTrue(selection.standaloneRouters.isEmpty())
        val withoutControls = ScriptOverviewControls.select(listOf(receive, standaloneReceive)) { true }
        assertTrue(withoutControls.groups.isEmpty())
        assertTrue(withoutControls.standaloneRouters.isEmpty())
    }

    @Test
    fun standaloneRoutersRemainVisibleWithoutDuplicatingControlledRouters() {
        val container = ControlsContainerBlockController(id = 1, children = mutableListOf(5))
        val controlled = PathRouterBlockController(id = 2)
        val standalone = PathRouterBlockController(id = 3)
        val empty = PathRouterBlockController(id = 4)
        val shadow = ShadowBlockController(targetId = controlled.id, parent = container, id = 5)
        val selection = ScriptOverviewControls.select(listOf(container, controlled, standalone, empty, shadow)) {
            it.id != empty.id
        }

        assertEquals(listOf(shadow), selection.groups.single().shadows)
        assertEquals(listOf(standalone), selection.standaloneRouters)
    }
}
