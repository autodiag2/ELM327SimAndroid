package com.github.autodiag2.elm327emu.sim.script.block

import com.github.autodiag2.elm327emu.sim.script.block.network.send.VehicleCommandSendBlockController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockRegistrationTest {
    @Test
    fun everyTypeCreatesAndRoundTripsWithItsOwnBehavior() {
        val names = mutableSetOf<String>()
        for (type in BlockController.Type.values()) {
            val behavior = BlockControllerFactory.behaviorFor(type)
            assertTrue("Duplicate JSON name ${behavior.typeName}", names.add(behavior.typeName))
            val block = BlockController.create(type, name = "Test")
            assertEquals(type, block.type)
            assertSame(behavior, BlockControllerFactory.behaviorFor(block))

            val json = block.toJson()
            assertEquals(behavior.typeName, json.getString("type"))
            val restored = BlockController.fromJson(json, block.id, null)!!
            assertEquals(type, restored.type)
            assertSame(behavior, BlockControllerFactory.behaviorFor(restored))
        }
    }

    @Test
    fun missingNamesUseTheRegisteredResource() {
        for (type in BlockController.Type.values()) {
            val resource = BlockControllerFactory.defaultNameResource(type)
            val json = BlockController.create(type).toJson()
            json.getJSONObject("content").remove("name")
            val restored = BlockController.fromJson(json, 1, null) { id, _ -> "localized:$id" }!!
            if (type == BlockController.Type.SHADOW) {
                assertEquals(0, resource)
                assertEquals("Shadow", restored.name)
            } else {
                assertNotEquals(0, resource)
                assertEquals("localized:$resource", restored.name)
            }
        }
    }

    @Test
    fun legacyNamesLoadAndSerializeWithCanonicalNames() {
        val aliases = mapOf(
            "send_obd" to BlockController.Type.VEHICLE_COMMAND_SEND,
            "define_signal" to BlockController.Type.CUSTOM_SIGNAL
        )
        for ((alias, type) in aliases) {
            val json = BlockController.create(type).toJson().put("type", alias)
            val restored = BlockController.fromJson(json, 1, null)!!
            assertEquals(type, restored.type)
            assertEquals(BlockControllerFactory.behaviorFor(type).typeName, restored.toJson().getString("type"))
        }
    }

    @Test
    fun unknownTypesReportAnError() {
        val json = BlockController.create(BlockController.Type.START).toJson().put("type", "unknown")
        var error: String? = null
        assertNull(BlockController.fromJson(json, 1, { error = it }))
        assertEquals("Unknown block type: unknown", error)
    }

    @Test
    fun creationPreservesEscapeSetting() {
        val block = BlockController.create(BlockController.Type.VEHICLE_COMMAND_SEND, interpretEscapes = false)
            as VehicleCommandSendBlockController
        assertFalse(block.interpretEscapes)
    }
}
