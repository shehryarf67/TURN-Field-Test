package com.turn.fieldtest.data

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.turn.fieldtest.data.export.RestoreClashException
import com.turn.fieldtest.data.export.TurnDatabaseExport
import com.turn.fieldtest.data.local.*
import com.turn.fieldtest.platform.storage.KotlinxJsonTransferCodec
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class RestoreBackupTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val dbs = mutableListOf<TurnDatabase>()
    private fun freshDb() = Room.inMemoryDatabaseBuilder(context, TurnDatabase::class.java).build().also { dbs += it }
    @After fun close() = dbs.forEach { it.close() }
    private val codec = KotlinxJsonTransferCodec(TurnDatabaseExport.serializer())

    private fun venue(id: String = "v1") = VenueEntity(id, "Library", null, 1, 1)
    private fun floor(id: String, level: Int, venue: String = "v1") =
        FloorEntity(id, venue, "Floor $id", level, 20.0, 10.0, createdAtEpochMillis = 1, updatedAtEpochMillis = 1)
    private fun spot(id: String, floor: String, name: String = "RP-$id") = ReferencePointEntity(id, floor, name, 1.0, 2.0, true, null, 1)
    private fun survey(id: String, floor: String, spot: String) = SurveySessionEntity(id, "v1", floor, spot, 1.0, 2.0, "Maker", "Model", "14", "1.0",
        dataMode = "REAL_DEVICE", startedAtEpochMillis = 1)
    private fun snapshot(id: String, survey: String, seq: Long) = WifiScanSnapshotEntity(id, survey, seq, 1, 2, null, true, true, true, false, 1, false)
    private fun observation(id: String, snap: String, survey: String, spot: String, bssid: String = "aa:bb:cc:dd:ee:ff") =
        WifiObservationEntity(id, snap, survey, spot, bssid, "Net", -50, 2412, 1, 10, 11, true)

    private suspend fun seedFamily(db: TurnDatabase) = db.backupDao().run {
        upsertVenues(listOf(venue()))
        upsertFloors(listOf(floor("f1", 0)))
        upsertReferencePoints(listOf(spot("r1", "f1")))
        upsertSurveySessions(listOf(survey("s1", "f1", "r1")))
        upsertWifiScanSnapshots(listOf(snapshot("n1", "s1", 1)))
        upsertWifiObservations(listOf(observation("o1", "n1", "s1", "r1")))
        upsertPositioningSessions(listOf(PositioningSessionEntity("p1", "v1", initialFloorId = "f1", dataMode = "REAL_DEVICE", particleCount = 50, startedAtEpochMillis = 1)))
        upsertPositionEstimates(listOf(PositionEstimateEntity("e1", "p1", 1, "FUSED", "f1", 1.0, 2.0, null, null, 0.9, 0.9, null, null, null, 3, 5, null, "OK")))
        upsertTestRuns(listOf(TestRunEntity("t1", "v1", "p1", "anon", "Maker", "Model", "14", "1.0", null, 1)))
        upsertTestCheckpoints(listOf(TestCheckpointEntity("c1", "v1", "f1", "CP-1", 1.0, 1.0)))
    }

    private fun counts(db: TurnDatabase): Map<String, Int> {
        val sql = db.openHelper.readableDatabase
        val tables = sql.query("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name NOT IN ('android_metadata','room_master_table')")
            .use { c -> generateSequence { if (c.moveToNext()) c.getString(0) else null }.toList() }
        return tables.associateWith { t -> sql.query("SELECT COUNT(*) FROM $t").use { it.moveToFirst(); it.getInt(0) } }
    }

    private fun viaFile(value: TurnDatabaseExport): TurnDatabaseExport {
        val out = ByteArrayOutputStream().also { codec.encode(value, it) }
        return codec.decode(ByteArrayInputStream(out.toByteArray()))
    }

    @Test fun backupRestoresIntoAFreshDatabaseExactly() = runBlocking {
        val source = freshDb(); seedFamily(source)
        val exported = source.backupDao().createExport(1)
        val target = freshDb()
        target.backupDao().mergeValidated(viaFile(exported))
        assertEquals(exported.copy(exportedAtEpochMillis = 0), target.backupDao().createExport(2).copy(exportedAtEpochMillis = 0))
        assertEquals(1, exported.testCheckpoints.size); assertEquals(1, exported.wifiObservations.size)
    }

    @Test fun clashOnASecondaryUniqueKeyIsRefusedAndNothingChanges() = runBlocking {
        val phone = freshDb()
        phone.backupDao().upsertVenues(listOf(venue()))
        phone.backupDao().upsertFloors(listOf(floor("A", 3)))
        val before = counts(phone)
        val backup = TurnDatabaseExport(exportedAtEpochMillis = 1, venues = listOf(venue()),
            floors = listOf(floor("B", 3)), referencePoints = listOf(spot("rB", "B")))
        val preview = runCatching { phone.backupDao().previewRestore(backup) }.exceptionOrNull()
        assertTrue(preview is RestoreClashException)
        assertTrue(preview!!.message!!.contains("floor 3") && preview.message!!.endsWith("Nothing was changed."))
        val error = runCatching { phone.backupDao().mergeValidated(backup) }.exceptionOrNull()
        assertTrue("got $error", error is RestoreClashException)
        assertEquals(before, counts(phone))
        assertEquals(listOf("A"), phone.backupDao().floors().map { it.id })
    }

    @Test fun clashDeepInTheDataIsCaughtToo() = runBlocking {
        val phone = freshDb(); seedFamily(phone)
        val before = counts(phone)
        // Same scan and Wi-Fi network as o1, but a different row id.
        val backup = phone.backupDao().createExport(1).let {
            it.copy(wifiObservations = it.wifiObservations + observation("o2", "n1", "s1", "r1"))
        }
        assertTrue(runCatching { phone.backupDao().mergeValidated(backup) }.exceptionOrNull() is RestoreClashException)
        assertEquals(before, counts(phone))
    }

    @Test fun restoringTheSameBackupTwiceChangesNothing() = runBlocking {
        val source = freshDb(); seedFamily(source)
        val backup = viaFile(source.backupDao().createExport(1))
        val phone = freshDb()
        phone.backupDao().mergeValidated(backup)
        val afterFirst = counts(phone)
        val summary = phone.backupDao().previewRestore(backup)
        assertTrue(summary.floors.added == 0 && summary.floors.updated == 1)
        phone.backupDao().mergeValidated(backup)
        assertEquals(afterFirst, counts(phone))
    }

    @Test fun aFailureHalfwayThroughRollsEverythingBack() = runBlocking {
        val phone = freshDb()
        val before = counts(phone)
        // Passes every check, then fails when the test run is written: its walk does not exist anywhere.
        val backup = TurnDatabaseExport(exportedAtEpochMillis = 1, venues = listOf(venue()), floors = listOf(floor("f1", 0)),
            referencePoints = listOf(spot("r1", "f1")),
            testRuns = listOf(TestRunEntity("t1", "v1", "ghost-walk", "anon", "M", "M", "14", "1", null, 1)))
        assertTrue(backup.validationErrors().isEmpty())
        val error = runCatching { phone.backupDao().mergeValidated(backup) }.exceptionOrNull()
        assertNotNull(error)
        assertEquals(before, counts(phone))
        assertTrue(phone.backupDao().venues().isEmpty())
    }

    @Test fun manyRowsAreCheckedInChunks() = runBlocking {
        val source = freshDb()
        val dao = source.backupDao()
        dao.upsertVenues(listOf(venue())); dao.upsertFloors(listOf(floor("f1", 0))); dao.upsertReferencePoints(listOf(spot("r1", "f1")))
        dao.upsertSurveySessions(listOf(survey("s1", "f1", "r1")))
        val n = 1300
        dao.upsertWifiScanSnapshots((0 until n).map { snapshot("n$it", "s1", it.toLong()) })
        dao.upsertWifiObservations((0 until n).map { observation("o$it", "n$it", "s1", "r1") })
        val backup = dao.createExport(1)
        val phone = freshDb()
        phone.backupDao().mergeValidated(backup)
        val summary = phone.backupDao().previewRestore(backup)   // every key now exists on the phone, none clashes
        assertEquals(1, summary.wifiRecordings.updated)
        // A clash far into the list (past the first 500) is still found.
        val clashing = backup.copy(wifiObservations = backup.wifiObservations.map { if (it.id == "o1200") it.copy(id = "o1200-new") else it })
        assertTrue(runCatching { phone.backupDao().mergeValidated(clashing) }.exceptionOrNull() is RestoreClashException)
        assertEquals(n, phone.backupDao().wifiObservations().size)
    }

    private fun mWalk(id: String) = MagneticWalkEntity(id, "f1", "a", "b", 1, 2, 5, 3.0, 10, "ACCEPTED", deviceModel = "m")
    private fun mCell(count: Int) = MagneticCellEntity("f1", 0, 0, 1.0, count, 40.0, 1.0, 20.0, 1.0, 1)

    private suspend fun magneticDb(walks: List<String>) = freshDb().also {
        it.backupDao().upsertVenues(listOf(venue())); it.backupDao().upsertFloors(listOf(floor("f1", 0)))
        it.backupDao().upsertMagneticWalks(walks.map(::mWalk)); it.backupDao().upsertMagneticCells(listOf(mCell(walks.size)))
    }

    @Test fun aPhoneWithMoreMagneticWalksKeepsItsOwnMap() = runBlocking {
        val backup = magneticDb(listOf("1", "2", "3")).backupDao().createExport(1)
        val phone = magneticDb(listOf("1", "2", "3", "4", "5"))
        val summary = phone.backupDao().previewRestore(backup)
        assertTrue(summary.notes.isEmpty())   // quietly keeps the newer phone map
        phone.backupDao().mergeValidated(backup)
        assertEquals(5, phone.backupDao().magneticCells().single().count)
        assertEquals(5, phone.backupDao().magneticWalks().size)
    }

    @Test fun aBackupWithMoreMagneticWalksReplacesThePhonesMap() = runBlocking {
        val backup = magneticDb(listOf("1", "2", "3")).backupDao().createExport(1)
        val phone = magneticDb(listOf("1", "2"))
        assertEquals(listOf("Replaces this phone's magnetic map for Floor f1 with the backup's."), phone.backupDao().previewRestore(backup).notes)
        phone.backupDao().mergeValidated(backup)
        assertEquals(3, phone.backupDao().magneticCells().single().count)
        assertEquals(3, phone.backupDao().magneticWalks().size)
    }

    @Test fun divergingMagneticWalksKeepThePhoneMapAndSayso() = runBlocking {
        val backup = magneticDb(listOf("1", "9")).backupDao().createExport(1)
        val phone = magneticDb(listOf("1", "2", "3"))
        val summary = phone.backupDao().previewRestore(backup)
        assertEquals(2, summary.notes.size)
        assertTrue(summary.notes[0].startsWith("Keeps this phone's magnetic map for"))
        assertEquals("Leaves out 1 magnetic walk for Floor f1 that this phone's map doesn't include.", summary.notes[1])
        phone.backupDao().mergeValidated(backup)
        assertEquals(3, phone.backupDao().magneticCells().single().count)
        assertEquals(listOf("1", "2", "3"), phone.backupDao().magneticWalks().map { it.id }.sorted())   // the backup-only walk 9 stays out
    }
}
