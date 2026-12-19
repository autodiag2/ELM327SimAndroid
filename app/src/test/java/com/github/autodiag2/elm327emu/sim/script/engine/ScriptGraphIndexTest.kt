package com.github.autodiag2.elm327emu.sim.script.engine

import com.github.autodiag2.elm327emu.sim.script.block.ShadowBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.StartBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.PathRouterBlockController
import com.github.autodiag2.elm327emu.sim.script.block.misc.LogBlockController
import com.github.autodiag2.elm327emu.sim.script.link.LinkController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptGraphIndexTest {
    @Test
    fun distancesFollowEnabledRoutesAndHandleCyclesAndShadows() {
        val start = StartBlockController(id = 1)
        val router = PathRouterBlockController(id = 2, disabledPathTargets = mutableSetOf(4))
        val first = LogBlockController(id = 3)
        val second = LogBlockController(id = 4)
        val shadow = ShadowBlockController(targetId = first.id, id = 5)
        val index = ScriptGraphIndex(
            listOf(start, router, first, second, shadow),
            listOf(
                LinkController(1, 2), LinkController(2, 3), LinkController(2, 4),
                LinkController(3, 1), LinkController(3, 5), LinkController(1, 3)
            )
        )

        assertEquals(mapOf(1 to 0, 2 to 1, 3 to 1, 5 to 2), index.distancesFrom(listOf(1)))
        assertEquals(setOf(1, 2, 3), index.distancesFrom(listOf(1), executableTargetsOnly = true).keys)
        router.disabledPathTargets.clear()
        assertEquals(2, index.distancesFrom(listOf(1))[4])
        assertEquals(mapOf(2 to 0, 4 to 0), index.distancesFrom(listOf(2, 4)).filterValues { it == 0 })
    }

    @Test
    fun indexesBlocksAndPreservesLinkOrder() {
        val start = StartBlockController(id = 1)
        val first = LogBlockController(id = 2)
        val second = LogBlockController(id = 3)
        val shadow = ShadowBlockController(targetId = first.id, id = 4)
        val a = LinkController(start.id, second.id)
        val b = LinkController(start.id, first.id)
        val c = LinkController(first.id, second.id)
        val index = ScriptGraphIndex(listOf(start, first, second, shadow), listOf(a, b, c))

        assertSame(first, index.block(first.id))
        assertSame(shadow, index.block(shadow.id))
        assertNull(index.executableBlock(shadow.id))
        assertNull(index.block(99))
        assertEquals(listOf(a, b), index.outgoing(start.id))
        assertEquals(listOf(a, c), index.incoming(second.id))
        assertTrue(index.hasLink(start.id, first.id))
        assertFalse(index.hasLink(second.id, start.id))
        assertTrue(index.outgoing(second.id).isEmpty())
    }

    @Test
    fun snapshotIsUnaffectedByListEditsUntilRebuilt() {
        val start = StartBlockController(id = 1)
        val first = LogBlockController(id = 2)
        val second = LogBlockController(id = 3)
        val blocks = mutableListOf(start, first)
        val links = mutableListOf(LinkController(start.id, first.id))
        val before = ScriptGraphIndex(blocks, links)

        blocks.remove(first)
        blocks.add(second)
        links.clear()
        links.add(LinkController(start.id, second.id))
        val after = ScriptGraphIndex(blocks, links)

        assertSame(first, before.block(first.id))
        assertTrue(before.hasLink(start.id, first.id))
        assertNull(before.block(second.id))
        assertNull(after.block(first.id))
        assertSame(second, after.block(second.id))
        assertTrue(after.hasLink(start.id, second.id))
    }

    @Test
    fun incomingSourceLookupsPreserveValidationOrderAndSkipMissingBlocks() {
        val first = LogBlockController(id = 1)
        val duplicateId = LogBlockController(id = 1)
        val second = LogBlockController(id = 2)
        val target = LogBlockController(id = 3)
        val index = ScriptGraphIndex(
            listOf(first, duplicateId, second, target),
            listOf(
                LinkController(2, 3), LinkController(3, 3), LinkController(99, 3),
                LinkController(1, 3), LinkController(2, 3), LinkController(1, 2)
            )
        )

        val sources = index.incoming(target.id)
            .filter { it.from != target.id }
            .mapNotNull { index.block(it.from) }
        assertEquals(listOf(second, first, second), sources)
    }
}
