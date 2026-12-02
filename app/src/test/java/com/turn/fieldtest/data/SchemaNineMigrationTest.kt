package com.turn.fieldtest.data

import androidx.sqlite.db.SupportSQLiteDatabase
import com.turn.fieldtest.data.export.TurnDatabaseExport
import com.turn.fieldtest.data.local.TurnDatabase
import com.turn.fieldtest.data.local.TurnDatabaseMigrations
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * JVM check of the additive schema 8 -> 9 change (FloorGeometryMigrationTest runs it on SQLite on a device): the exported
 * schemas differ only by the nullable floors.elevationSigmaMetres, and the migration adds exactly that column.
 */
class SchemaNineMigrationTest {
    private fun schema(version: Int): JsonObject {
        val file = listOf("schemas", "app/schemas").map { File(it, "com.turn.fieldtest.data.local.TurnDatabase/$version.json") }.first { it.exists() }
        return Json.parseToJsonElement(file.readText()).jsonObject.getValue("database").jsonObject
    }

    private fun entities(version: Int): Map<String, JsonObject> =
        schema(version).getValue("entities").jsonArray.associate { it.jsonObject.getValue("tableName").jsonPrimitive.content to it.jsonObject }

    private fun fields(entity: JsonObject): Map<String, Pair<String, Boolean>> = (entity.getValue("fields") as JsonArray).associate {
        val f = it.jsonObject
        f.getValue("columnName").jsonPrimitive.content to (f.getValue("affinity").jsonPrimitive.content to f.getValue("notNull").jsonPrimitive.boolean)
    }

    @Test
    fun schemaNineOnlyAddsTheNullableElevationUncertainty() {
        assertEquals(9, TurnDatabase.SCHEMA_VERSION)
        val eight = entities(8); val nine = entities(9)
        assertEquals(eight.keys, nine.keys, "no table added or removed")
        eight.keys.filter { it != "floors" && it != "venues" }.forEach { table -> assertEquals(eight.getValue(table), nine.getValue(table), "$table is unchanged") }
        val added = mapOf(
            "floors" to mapOf("elevationSigmaMetres" to ("REAL" to false)),
            "venues" to mapOf("latitude" to ("REAL" to false), "longitude" to ("REAL" to false), "locationRadiusMetres" to ("REAL" to false)),
        )
        added.forEach { (table, columns) ->
            val before = fields(eight.getValue(table)); val after = fields(nine.getValue(table))
            before.forEach { (column, type) -> assertEquals(type, after[column], "$table.$column keeps its type") }
            assertEquals(columns, after - before.keys, table)
            assertEquals(eight.getValue(table)["indices"], nine.getValue(table)["indices"])
            assertEquals(eight.getValue(table)["foreignKeys"], nine.getValue(table)["foreignKeys"])
        }
    }

    @Test
    fun migrationEightToNineAddsExactlyTheExportedColumn() {
        val statements = mutableListOf<String>()
        val db = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SupportSQLiteDatabase::class.java)) { _, method, args ->
            if (method.name == "execSQL") statements += args!![0] as String else error("Unexpected call ${method.name}")
            null
        } as SupportSQLiteDatabase
        TurnDatabaseMigrations.FROM_8_TO_9.migrate(db)
        assertEquals(listOf("ALTER TABLE `floors` ADD COLUMN `elevationSigmaMetres` REAL", "ALTER TABLE `venues` ADD COLUMN `latitude` REAL",
            "ALTER TABLE `venues` ADD COLUMN `longitude` REAL", "ALTER TABLE `venues` ADD COLUMN `locationRadiusMetres` REAL"), statements)
        assertTrue(statements.none { it.contains("NOT NULL") || it.contains("DROP") || it.contains("UPDATE") })
        assertEquals(8, TurnDatabaseMigrations.FROM_8_TO_9.startVersion)
        assertEquals(9, TurnDatabaseMigrations.FROM_8_TO_9.endVersion)
        assertTrue(TurnDatabaseMigrations.ALL.last() === TurnDatabaseMigrations.FROM_8_TO_9)
    }

    @Test
    fun exportSchemaSixCarriesTheUncertaintyAndSchemaFiveStillImports() {
        assertEquals(6, TurnDatabaseExport.CURRENT_EXPORT_SCHEMA)
        val five = Json.decodeFromString<TurnDatabaseExport>("""{"schemaVersion":5,"exportedAtEpochMillis":1,"venues":[{"id":"v","name":"Home","createdAtEpochMillis":1,"updatedAtEpochMillis":1}],"floors":[{"id":"f","venueId":"v","name":"G","levelNumber":0,"widthMetres":10.0,"heightMetres":8.0,"createdAtEpochMillis":1,"updatedAtEpochMillis":1,"elevationMetres":0.0}]}""")
        assertTrue(five.validationErrors().isEmpty(), five.validationErrors().toString())
        assertNull(five.floors.single().elevationSigmaMetres)
        val six = five.copy(schemaVersion = 6, floors = five.floors.map { it.copy(elevationSigmaMetres = 0.15) })
        assertEquals(six.floors, Json.decodeFromString<TurnDatabaseExport>(Json.encodeToString(TurnDatabaseExport.serializer(), six)).floors)
    }
}
