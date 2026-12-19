package com.github.autodiag2.elm327emu.sim.script.engine

import com.github.autodiag2.elm327emu.sim.script.block.ShadowBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.StartBlockController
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
}
