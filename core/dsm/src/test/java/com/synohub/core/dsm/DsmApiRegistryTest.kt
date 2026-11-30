package com.synohub.core.dsm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DsmApiRegistryTest {

    @Test
    fun `parses api info, clamps version, and returns null for missing package`() {
        val registry = DsmApiRegistry()
        registry.loadFromJson(
            """
            {
              "success": true,
              "data": {
                "SYNO.API.Auth": {"path": "entry.cgi", "minVersion": 1, "maxVersion": 7},
                "SYNO.FileStation.List": {"path": "entry.cgi", "minVersion": 1, "maxVersion": 2}
              }
            }
            """.trimIndent()
        )

        val auth = registry.resolve("SYNO.API.Auth", preferredMaxVersion = 6)!!
        assertEquals("entry.cgi", auth.path)
        assertEquals(6, auth.version)

        val files = registry.resolve("SYNO.FileStation.List", preferredMaxVersion = 5)!!
        assertEquals(2, files.version)

        assertNull(registry.resolve("SYNO.Foto.Browse.Item", preferredMaxVersion = 4))
    }
}
