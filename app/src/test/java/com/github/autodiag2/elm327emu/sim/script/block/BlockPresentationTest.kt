package com.github.autodiag2.elm327emu.sim.script.block

import com.github.autodiag2.elm327emu.sim.script.block.logic.PathRouterBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.StartBlockController
import com.github.autodiag2.elm327emu.sim.script.block.misc.ContainerBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.receive.VehicleCommandReceiveTrigger
import com.github.autodiag2.elm327emu.sim.script.block.network.receive.VehicleCommandsReceiveBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.send.CustomSignalBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.send.CustomSignalConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockPresentationTest {
    @Test
    fun selectsTheSameLayoutForDrawingAndSizing() {
        assertEquals(BlockPresentation.Layout.CONTAINER, BlockPresentation.layout(ContainerBlockController()))
        assertEquals(BlockPresentation.Layout.PATH_ROUTER, BlockPresentation.layout(PathRouterBlockController()))
        assertEquals(BlockPresentation.Layout.STANDARD, BlockPresentation.layout(StartBlockController()))

        val receive = VehicleCommandsReceiveBlockController()
        assertEquals(BlockPresentation.Layout.STANDARD, BlockPresentation.layout(receive))
        receive.commands.add(VehicleCommandReceiveTrigger("010D"))
        assertEquals(BlockPresentation.Layout.COMMAND_CHOICES, BlockPresentation.layout(receive))
    }

    @Test
    fun customSignalTitlesAndSwitchesUseTheSignalConfiguration() {
        val signal = CustomSignalBlockController(
            name = "Block name",
            customSignal = CustomSignalConfig(name = "ABS switch", min = 0.0, max = 1.0, step = 1.0)
        )
        assertEquals("ABS switch", BlockPresentation.title(signal))
        assertTrue(BlockPresentation.isBinarySignalSlider(signal))
        signal.customSignal = signal.customSignal?.copy(name = "", max = 100.0)
        assertEquals("Block name", BlockPresentation.title(signal))
        assertFalse(BlockPresentation.isBinarySignalSlider(signal))
    }

    @Test
    fun standardBlockSizesRespectMinimumsAndMaximumWidth() {
        assertEquals(260f, BlockPresentation.standardWidth(10f, false, 40f, 52f), 0f)
        assertEquals(300f, BlockPresentation.standardWidth(10f, true, 40f, 52f), 0f)
        assertEquals(420f, BlockPresentation.standardWidth(1000f, false, 40f, 52f), 0f)
        assertEquals(100f, BlockPresentation.standardHeight(10, null, false, 40f, 96f), 0f)
        assertEquals(212f, BlockPresentation.standardHeight(10, null, true, 40f, 96f), 0f)
        assertEquals(244f, BlockPresentation.standardHeight(40, 24, true, 40f, 96f), 0f)
    }
}
