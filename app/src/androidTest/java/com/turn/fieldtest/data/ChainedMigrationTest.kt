package com.turn.fieldtest.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.turn.fieldtest.data.local.TurnDatabase
import com.turn.fieldtest.data.local.TurnDatabaseMigrations
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
        assertEquals("the chain must reach schema 10", 10, TurnDatabase.SCHEMA_VERSION)
        // One row of each table family that exists at version 1: the building, Wi-Fi survey data and its observations.
        helper.createDatabase(name, 1).apply {
            execSQL("INSERT INTO venues (id,name,createdAtEpochMillis,updatedAtEpochMillis) VALUES ('v','Home',1,1)")
            execSQL("INSERT INTO floors (id,venueId,name,levelNumber,widthMetres,heightMetres,originXMetres,originYMetres,imageYAxisPointsDown,createdAtEpochMillis,updatedAtEpochMillis) VALUES ('f','v','Ground',0,20,10,0,0,1,1,1)")
            execSQL("INSERT INTO reference_points (id,floorId,name,xMetres,yMetres,isInsideWalkableSpace,notes,updatedAtEpochMillis) VALUES ('rp','f','Door',2,3,1,NULL,1)")
            execSQL("INSERT INTO survey_sessions (id,venueId,floorId,referencePointId,knownXMetres,knownYMetres,deviceManufacturer,deviceModel,androidVersion,appVersion,dataMode,startedAtEpochMillis) VALUES ('ss','v','f','rp',2,3,'Acme','Phone','14','0.0.1','REAL_DEVICE',5)")
            execSQL("INSERT INTO wifi_scan_snapshots (id,surveySessionId,scanSequence,requestedAtEpochMillis,resultsReceivedAtEpochMillis,requestAccepted,resultsUpdated,isFresh,isCached,visibleAccessPointCount,throttled) VALUES ('snap','ss',1,6,7,1,1,1,0,1,0)")
            execSQL("INSERT INTO wifi_observations (id,snapshotId,surveySessionId,referencePointId,bssid,rssiDbm,frequencyMhz,scanTimestampMicros,observedAtEpochMillis,isFresh) VALUES ('obs','snap','ss','rp','aa:bb:cc:dd:ee:ff',-55,2412,1000,7,1)")
            close()
        }
        helper.runMigrationsAndValidate(name, TurnDatabase.SCHEMA_VERSION, true, *TurnDatabaseMigrations.ALL).apply {
            query("SELECT name FROM venues WHERE id = 'v'").use { assertEquals(true, it.moveToFirst()); assertEquals("Home", it.getString(0)) }
            query("SELECT name, levelNumber, widthMetres FROM floors WHERE id = 'f'").use {
                assertEquals(true, it.moveToFirst()); assertEquals("Ground", it.getString(0)); assertEquals(0, it.getInt(1)); assertEquals(20.0, it.getDouble(2), 1e-9)
            }
            query("SELECT deviceModel, startedAtEpochMillis FROM survey_sessions WHERE id = 'ss'").use {
                assertEquals(true, it.moveToFirst()); assertEquals("Phone", it.getString(0)); assertEquals(5L, it.getLong(1))
            }
            query("SELECT bssid, rssiDbm FROM wifi_observations WHERE id = 'obs'").use {
                assertEquals(true, it.moveToFirst()); assertEquals("aa:bb:cc:dd:ee:ff", it.getString(0)); assertEquals(-55, it.getInt(1))
            }
            // Families added after version 1 (floor events, magnetic cells) take a row on the migrated file, and a session
            // written by the new app carries its build, commit, phone and settings.
            execSQL("INSERT INTO positioning_sessions (id,venueId,initialFloorId,dataMode,wifiOnlyEnabled,particleCount,startedAtEpochMillis,appVersion,gitSha,deviceModel,settingsJson) VALUES ('ps','v','f','REAL_DEVICE',1,600,9,'0.1.0+abc1234','abc1234','Acme Phone','{\"particleCount\":\"600\"}')")
            execSQL("INSERT INTO floor_transition_events (id,positioningSessionId,sequence,type,barometerHealth,timestampEpochMillis,detail) VALUES ('fte','ps',1,'CONFIG','OK',10,'')")
            execSQL("INSERT INTO magnetic_cells (floorId,cellX,cellY,cellSizeMetres,count,meanMagnitude,m2Magnitude,meanVertical,m2Vertical,updatedAtEpochMillis) VALUES ('f',1,2,1.0,3,45.0,0.5,-20.0,0.25,11)")
            query("SELECT appVersion, gitSha, deviceModel, settingsJson FROM positioning_sessions WHERE id = 'ps'").use {
                assertTrue(it.moveToFirst()); assertEquals("abc1234", it.getString(1)); assertEquals("Acme Phone", it.getString(2))
            }
            query("SELECT count(*) FROM floor_transition_events").use { assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0)) }
            query("SELECT count(*) FROM magnetic_cells").use { assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0)) }
            query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
            close()
        }
        // The app's own builder (all migrations registered) opens the migrated file as well.
        val opened = TurnDatabase.build(context, name).also { db = it }
        assertEquals(TurnDatabase.SCHEMA_VERSION, opened.openHelper.readableDatabase.version)
    }
}
