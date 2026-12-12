package com.turn.fieldtest.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.turn.fieldtest.data.local.TurnDatabase
import com.turn.fieldtest.data.local.TurnDatabaseMigrations
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** A database from the very first release survives every migration in one go and still opens as the current schema. */
@RunWith(AndroidJUnit4::class)
class ChainedMigrationTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), TurnDatabase::class.java)
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "turn-chained-migration-${UUID.randomUUID()}.db"
    private var db: TurnDatabase? = null
    @After fun clean() { db?.close(); context.deleteDatabase(name) }

    @Test fun versionOneMigratesStraightToTheLatestSchemaAndKeepsItsRows() {
        helper.createDatabase(name, 1).apply {
            execSQL("INSERT INTO venues (id,name,createdAtEpochMillis,updatedAtEpochMillis) VALUES ('v','Home',1,1)")
            execSQL("INSERT INTO floors (id,venueId,name,levelNumber,widthMetres,heightMetres,originXMetres,originYMetres,imageYAxisPointsDown,createdAtEpochMillis,updatedAtEpochMillis) VALUES ('f','v','Ground',0,20,10,0,0,1,1,1)")
            close()
        }
        helper.runMigrationsAndValidate(name, TurnDatabase.SCHEMA_VERSION, true, *TurnDatabaseMigrations.ALL).apply {
            query("SELECT name FROM venues WHERE id = 'v'").use { assertEquals(true, it.moveToFirst()); assertEquals("Home", it.getString(0)) }
            query("SELECT name, levelNumber, widthMetres FROM floors WHERE id = 'f'").use {
                assertEquals(true, it.moveToFirst()); assertEquals("Ground", it.getString(0)); assertEquals(0, it.getInt(1)); assertEquals(20.0, it.getDouble(2), 1e-9)
            }
            query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
            close()
        }
        // The app's own builder (all migrations registered) opens the migrated file as well.
        val opened = TurnDatabase.build(context, name).also { db = it }
        assertEquals(TurnDatabase.SCHEMA_VERSION, opened.openHelper.readableDatabase.version)
    }
}
