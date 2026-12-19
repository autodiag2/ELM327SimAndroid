package com.github.autodiag2.elm327emu.sim.script

import com.github.autodiag2.elm327emu.sim.script.block.ShadowBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.PathRouterBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.StartBlockController
import com.github.autodiag2.elm327emu.sim.script.block.misc.ContainerBlockController
import com.github.autodiag2.elm327emu.sim.script.block.misc.LogBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.receive.VehicleCommandReceiveTrigger
import com.github.autodiag2.elm327emu.sim.script.block.network.receive.VehicleCommandsReceiveBlockController
import com.github.autodiag2.elm327emu.sim.script.engine.BlockConfigurationExpression
import com.github.autodiag2.elm327emu.sim.script.engine.ConfigurationExpressionType
import com.github.autodiag2.elm327emu.sim.script.link.LinkController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptGraphDuplicatorTest {
    @Test
    fun copiesNestedSubtreesOnceAndOnlyTheirInternalLinks() {
        val outer = ContainerBlockController(children = mutableListOf(2, 3), id = 1)
        val inner = ContainerBlockController(children = mutableListOf(4, 5), parent = outer, id = 2)
        val start = StartBlockController(parent = outer, id = 3)
        val target = LogBlockController(text = "hello", parent = inner, id = 4)
        val shadow = ShadowBlockController(targetId = 4, parent = inner, id = 5)
        val outside = LogBlockController(id = 6)
        val blocks = listOf(outer, inner, start, target, shadow, outside)
        val links = listOf(LinkController(3, 4), LinkController(4, 6))
        var next = 100
        val result = ScriptGraphDuplicator(blocks, links) { next++ }.duplicate(listOf(1, 2, 4, 1))
        val copies = result.blocksByOriginalId
        assertEquals(setOf(1, 2, 3, 4, 5), copies.keys)
        val outerCopy = copies.getValue(1) as ContainerBlockController
        val innerCopy = copies.getValue(2) as ContainerBlockController
        assertNull(outerCopy.parent)
        assertSame(outerCopy, innerCopy.parent)
        assertSame(innerCopy, copies.getValue(4).parent)
        assertEquals(listOf(innerCopy.id, copies.getValue(3).id), outerCopy.children)
        assertEquals(listOf(copies.getValue(4).id, copies.getValue(5).id), innerCopy.children)
        assertEquals(copies.getValue(4).id, (copies.getValue(5) as ShadowBlockController).shadowTargetId)
        assertEquals("hello", (copies.getValue(4) as LogBlockController).text)
        assertEquals(listOf(copies.getValue(3).id to copies.getValue(4).id), result.links.map { it.from to it.to })
        assertEquals(listOf(2, 3), outer.children)
        assertEquals(4, shadow.shadowTargetId)
        assertEquals(listOf(3 to 4, 4 to 6), links.map { it.from to it.to })
    }

    @Test
    fun shadowKeepsOriginalTargetWhenOnlyShadowIsCopied() {
        val target = LogBlockController(id = 1)
        val shadow = ShadowBlockController(targetId = 1, id = 2)
        val result = ScriptGraphDuplicator(listOf(target, shadow), emptyList()) { 100 }
            .duplicate(listOf(2))
        assertEquals(1, (result.blocksByOriginalId.getValue(2) as ShadowBlockController).shadowTargetId)
        assertTrue(result.links.isEmpty())
    }

    @Test
    fun remapsRouterLabelsExpressionsAndVehicleCommandTargets() {
        val router = PathRouterBlockController(
            id = 1,
            disabledPathTargets = mutableSetOf(3, 4),
            pathButtonLabels = mutableMapOf(3 to "A", 4 to "B")
        )
        val expression = BlockConfigurationExpression("\$label", ConfigurationExpressionType.STRING, "1")
        router.configurationExpressions["pathButtonLabel.3"] = expression
        router.configurationExpressions["pathButtonLabel.4"] = expression
        router.configurationExpressions["name"] = expression
        val receive = VehicleCommandsReceiveBlockController(
            id = 2,
            commands = mutableListOf(
                VehicleCommandReceiveTrigger("010C", 3, false, "RPM"),
                VehicleCommandReceiveTrigger("010D", 4)
            )
        )
        val target = LogBlockController(id = 3)
        val outside = LogBlockController(id = 4)
        val links = listOf(LinkController(1, 3), LinkController(2, 3), LinkController(2, 4))
        var next = 100
        val result = ScriptGraphDuplicator(listOf(router, receive, target, outside), links) { next++ }
            .duplicate(listOf(1, 2, 3))
        val copies = result.blocksByOriginalId
        val targetId = copies.getValue(3).id
        val routerCopy = copies.getValue(1) as PathRouterBlockController
        assertEquals(setOf(targetId), routerCopy.disabledPathTargets)
        assertEquals(mapOf(targetId to "A"), routerCopy.pathButtonLabels)
        assertEquals(mapOf("pathButtonLabel.$targetId" to expression, "name" to expression), routerCopy.configurationExpressions)
        val receiveCopy = copies.getValue(2) as VehicleCommandsReceiveBlockController
        assertEquals(VehicleCommandReceiveTrigger("010C", targetId, false, "RPM"), receiveCopy.commands[0])
        assertNull(receiveCopy.commands[1].targetId)
        assertEquals(2, result.links.size)
        assertEquals(setOf(3, 4), router.disabledPathTargets)
        assertEquals(4, receive.commands[1].targetId)
    }

    @Test
    fun ignoresMissingOrEmptySelection() {
        val result = ScriptGraphDuplicator(listOf(LogBlockController(id = 1)), emptyList())
            .duplicate(listOf(99))
        assertTrue(result.blocksByOriginalId.isEmpty())
        assertTrue(result.links.isEmpty())
    }
}
