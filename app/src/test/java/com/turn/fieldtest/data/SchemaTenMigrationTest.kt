package com.turn.fieldtest.data

import androidx.sqlite.db.SupportSQLiteDatabase
import com.turn.fieldtest.data.local.PositioningSessionEntity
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

/** JVM check of the additive schema 9 -> 10 change: four nullable session-record columns, nothing else. */
class SchemaTenMigrationTest {
    private fun entities(version: Int): Map<String, JsonObject> {
        val file = listOf("schemas", "app/schemas").map { File(it, "com.turn.fieldtest.data.local.TurnDatabase/$version.json") }.first { it.exists() }
        return Json.parseToJsonElement(file.readText()).jsonObject.getValue("database").jsonObject.getValue("entities").jsonArray
            .associate { it.jsonObject.getValue("tableName").jsonPrimitive.content to it.jsonObject }
    }

    private fun fields(entity: JsonObject): Map<String, Pair<String, Boolean>> = (entity.getValue("fields") as JsonArray).associate {
        val f = it.jsonObject
        f.getValue("columnName").jsonPrimitive.content to (f.getValue("affinity").jsonPrimitive.content to f.getValue("notNull").jsonPrimitive.boolean)
    }

    @Test
    fun schemaTenOnlyAddsTheNullableSessionRecordColumns() {
        assertEquals(10, TurnDatabase.SCHEMA_VERSION)
        val nine = entities(9); val ten = entities(10)
        assertEquals(nine.keys, ten.keys, "no table added or removed")
        nine.keys.filter { it != "positioning_sessions" }.forEach { assertEquals(nine.getValue(it), ten.getValue(it), "$it is unchanged") }
        val before = fields(nine.getValue("positioning_sessions")); val after = fields(ten.getValue("positioning_sessions"))
        before.forEach { (column, type) -> assertEquals(type, after[column], "positioning_sessions.$column keeps its type") }
        assertEquals(listOf("appVersion", "deviceModel", "gitSha", "settingsJson"), (after - before.keys).keys.sorted())
        assertTrue((after - before.keys).values.all { it == ("TEXT" to false) })
        assertEquals(nine.getValue("positioning_sessions")["foreignKeys"], ten.getValue("positioning_sessions")["foreignKeys"])
    }

    @Test
    fun migrationNineToTenAddsExactlyThoseColumns() {
        val statements = mutableListOf<String>()
        val db = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SupportSQLiteDatabase::class.java)) { _, method, args ->
            if (method.name == "execSQL") statements += args!![0] as String else error("Unexpected call ${method.name}")
            null
        } as SupportSQLiteDatabase
        TurnDatabaseMigrations.FROM_9_TO_10.migrate(db)
        assertEquals(listOf("appVersion", "gitSha", "deviceModel", "settingsJson").map { "ALTER TABLE `positioning_sessions` ADD COLUMN `$it` TEXT" }, statements)
        assertEquals(9, TurnDatabaseMigrations.FROM_9_TO_10.startVersion)
        assertEquals(10, TurnDatabaseMigrations.FROM_9_TO_10.endVersion)
        assertTrue(TurnDatabaseMigrations.ALL.last() === TurnDatabaseMigrations.FROM_9_TO_10)
    }

    @Test
    fun anOldSessionRowHasNoRecordAndABackupWithoutTheFieldsStillDecodes() {
        val old = Json.decodeFromString<PositioningSessionEntity>("""{"id":"p","venueId":"v","dataMode":"REAL_DEVICE","particleCount":100,"startedAtEpochMillis":1}""")
        assertNull(old.appVersion); assertNull(old.gitSha); assertNull(old.deviceModel); assertNull(old.settingsJson)
    }
}
