package com.turn.fieldtest.core

import com.turn.fieldtest.data.repository.parseCBlockCatalogue
import com.turn.fieldtest.data.repository.validateCatalogueFloor
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class SupabaseMapsTest {
    private val manifest = CBlockLinks.FLOORS.joinToString(
        prefix = """{"schema":1,"buildings":[{"id":"c-block","floors":[""",
        postfix = """]}]}""",
    ) { (name, level) ->
        val id = name.lowercase(java.util.Locale.ROOT)
        """{"id":"$id","level":$level,"version":2,"path":"maps/c-block/$id/v2.json","sha256":"${"a".repeat(64)}","sizeBytes":3,"frameChanged":false,"extra":"ignored"}"""
    }

    @Test fun requiresEveryExpectedFloorAndRejectsPathsOutsideItsVersion() {
        assertEquals(CBlockLinks.FLOORS.map { it.second }, parseCBlockCatalogue(manifest).map { it.level })
        assertThrows(IllegalArgumentException::class.java) { parseCBlockCatalogue(manifest.replace("c-f4/v2", "c-f3/v2")) }
        assertThrows(IllegalArgumentException::class.java) { parseCBlockCatalogue(manifest.replace("c-f4", "c-f3")) }
    }

    @Test fun corruptAndTruncatedMapResponsesAreRejectedBeforeImport() {
        val entry = parseCBlockCatalogue(manifest).first()
        assertThrows(IllegalArgumentException::class.java) { validateCatalogueFloor(entry, byteArrayOf(1, 2, 3)) }
        assertThrows(IllegalArgumentException::class.java) { validateCatalogueFloor(entry, byteArrayOf(1, 2)) }
    }
}
