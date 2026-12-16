package com.turn.fieldtest.data.export

import com.turn.fieldtest.data.local.FloorEntity
import com.turn.fieldtest.data.local.PositioningSessionEntity
import com.turn.fieldtest.data.local.ReferencePointEntity
import com.turn.fieldtest.data.local.VenueEntity
import com.turn.fieldtest.platform.storage.ImportTooLargeException
import com.turn.fieldtest.platform.storage.KotlinxJsonTransferCodec
import com.turn.fieldtest.platform.storage.SizeLimitedInputStream
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RestoreUnitTest {
    private val codec = KotlinxJsonTransferCodec(TurnDatabaseExport.serializer())

    private fun venue(id: String) = VenueEntity(id, "Library $id", null, 1, 1)
    private fun floor(id: String, venue: String = "v1", level: Int = 0) = FloorEntity(id, venue, "Floor $level", level, 10.0, 8.0, createdAtEpochMillis = 1, updatedAtEpochMillis = 1)
    private fun spot(id: String, floor: String) = ReferencePointEntity(id, floor, "RP $id", 1.0, 1.0, true, null, 1)
    private fun walk(id: String) = PositioningSessionEntity(id, "v1", dataMode = "REAL_DEVICE", particleCount = 100, startedAtEpochMillis = 1)
    private val sample = TurnDatabaseExport(exportedAtEpochMillis = 5, venues = listOf(venue("v1")), floors = listOf(floor("f1"), floor("f2", level = 1)),
        referencePoints = listOf(spot("r1", "f1")), positioningSessions = listOf(walk("w1")))

    private fun encode(value: TurnDatabaseExport) = ByteArrayOutputStream().also { codec.encode(value, it) }.toByteArray()

    @Test fun streamingRoundTrip() {
        assertEquals(sample, codec.decode(ByteArrayInputStream(encode(sample))))
    }

    @Test fun compactOutputIsNotPrettyPrinted() {
        assertTrue("\n" !in encode(sample).toString(Charsets.UTF_8))
    }

    @Test fun oldPrettyPrintedBackupsStillDecode() {
        val pretty = Json { prettyPrint = true; prettyPrintIndent = "  "; encodeDefaults = true; explicitNulls = false }
            .encodeToString(TurnDatabaseExport.serializer(), sample)
        assertTrue("\n  " in pretty)
        assertEquals(sample, codec.decode(ByteArrayInputStream(pretty.toByteArray())))
    }

    @Test fun garbageInputFails() {
        val error = assertFailsWith<SerializationException> { codec.decode(ByteArrayInputStream("not json at all".toByteArray())) }
        assertEquals(RestoreMessages.NOT_A_BACKUP, RestoreMessages.forReadFailure(error))
        assertFailsWith<SerializationException> { codec.decode(ByteArrayInputStream(ByteArray(0))) }
        assertFailsWith<SerializationException> { codec.decode(ByteArrayInputStream("[1,2]".toByteArray())) }
    }

    @Test fun tooLargeFileGivesTheSizeMessageThroughTheCodec() {
        val big = ByteArray(5000) { ' '.code.toByte() }
        val error = assertFailsWith<ImportTooLargeException> { codec.decode(SizeLimitedInputStream(ByteArrayInputStream(big), 1000)) }
        assertEquals(error.message, RestoreMessages.forReadFailure(error))
    }

    @Test fun readFailureMapping() {
        assertEquals(RestoreMessages.UNREADABLE, RestoreMessages.forReadFailure(IOException("disk")))
        assertEquals(RestoreMessages.NOT_A_BACKUP, RestoreMessages.forReadFailure(IllegalArgumentException("x")))
        assertEquals(RestoreMessages.NOT_A_BACKUP, RestoreMessages.forReadFailure(RuntimeException("wrap", SerializationException("Unexpected JSON token"))))
        assertEquals(RestoreMessages.UNREADABLE, RestoreMessages.forReadFailure(IllegalStateException("no")))
    }

    @Test fun summaryCountsNewAndExistingByPrimaryKey() {
        val summary = buildRestoreSummary(sample, ExistingIds(floors = setOf("f1"), venues = setOf("v1")))
        assertEquals(RestoreSummary.Counts(0, 1), summary.buildings)
        assertEquals(RestoreSummary.Counts(1, 1), summary.floors)
        assertEquals(RestoreSummary.Counts(1, 0), summary.wifiSpots)
        assertEquals(RestoreSummary.Counts(1, 0), summary.walks)
        assertEquals("Adds 1 floor, 1 Wi-Fi spot and 1 walk. Updates 1 building and 1 floor already on this phone.", summary.describe())
        assertEquals("Restored: added 1 floor, 1 Wi-Fi spot and 1 walk; updated 1 building and 1 floor", summary.describeDone())
    }

    @Test fun summaryWordingForPluralsAndNothingNew() {
        val all = ExistingIds(setOf("v1"), setOf("f1", "f2"), setOf("r1"), emptySet(), setOf("w1"), emptySet())
        val none = buildRestoreSummary(sample, all)
        assertTrue(none.nothingToDo.not())  // updates still count as something
        assertEquals("Updates 1 building, 2 floors, 1 Wi-Fi spot and 1 walk already on this phone.", none.describe())
        assertEquals("Nothing new: everything in this backup is already on this phone.",
            buildRestoreSummary(TurnDatabaseExport(exportedAtEpochMillis = 1), ExistingIds()).describe())
    }

    @Test fun keyClashNeedsADifferentPrimaryKey() {
        val existing = listOf(KeyRow("A", "v", "3"))
        assertEquals(emptyList(), findKeyClashes("floors", listOf(KeyRow("A", "v", "3")), existing) { "x" })
        val clash = findKeyClashes("floors", listOf(KeyRow("B", "v", "3")), existing) { "floor 3" }
        assertEquals(1, clash.size); assertEquals("A", clash[0].otherId)
        assertEquals(emptyList(), findKeyClashes("floors", listOf(KeyRow("B", "v", "4")), existing) { "x" })
    }

    @Test fun twoIncomingRowsWithOneKeyClash() {
        assertEquals(1, findKeyClashes("floors", listOf(KeyRow("B", "v", "3"), KeyRow("C", "v", "3")), emptyList()) { "x" }.size)
    }

    @Test fun clashMessageIsFriendly() {
        val message = RestoreClashException(listOf(RestoreClash("floors", "B", "A", "floor 3 of Library already exists as a different floor"))).message!!
        assertEquals("This backup doesn't fit with what's already on this phone: floor 3 of Library already exists as a different floor. Nothing was changed.", message)
    }

    private val lenient = Json { ignoreUnknownKeys = true }
    private fun failure(text: String): Throwable = assertFailsWith<SerializationException> { codec.decode(ByteArrayInputStream(text.toByteArray())) }
    private fun header(text: String): BackupHeader? = runCatching { lenient.decodeFromString(BackupHeader.serializer(), text) }.getOrNull()
    private fun message(text: String) = RestoreMessages.forReadFailure(failure(text), header(text))

    @Test fun aBackupWithAnUnknownKeyIsFromANewerVersion() {
        val text = encode(sample).toString(Charsets.UTF_8).replaceFirst("{", "{\"fromTheFuture\":1,")
        assertEquals(RestoreMessages.NEWER_VERSION, message(text))
    }

    @Test fun aNewerSchemaBackupIsFromANewerVersion() {
        val text = "{\"schemaVersion\":${TurnDatabaseExport.CURRENT_EXPORT_SCHEMA + 1},\"exportedAtEpochMillis\":5,\"newThings\":[]}"
        assertEquals(RestoreMessages.NEWER_VERSION, message(text))
    }

    @Test fun otherJsonFilesAreNotBackups() {
        // Looks like a Walk Mapper scan file: valid JSON, wrong shape, so it must not say "update the app".
        assertEquals(RestoreMessages.NOT_A_BACKUP, message("{\"version\":1,\"id\":\"scan\",\"floorId\":\"f\",\"venueId\":\"v\"}"))
        assertEquals(RestoreMessages.NOT_A_BACKUP, message("{\"schemaVersion\":99,\"somethingElse\":true}"))
    }

    @Test fun aTruncatedBackupIsDamaged() {
        val full = encode(sample).toString(Charsets.UTF_8)
        val half = full.substring(0, full.length / 2)
        assertEquals(RestoreMessages.DAMAGED, message(half), "message was: " + failure(half).message)
        assertEquals(RestoreMessages.DAMAGED, message(full.dropLast(1)))
    }

    @Test fun nothingChangedIsAppendedOnce() {
        assertEquals("This file isn't a TURN backup. Nothing was changed.", RestoreMessages.withNothingChanged(RestoreMessages.NOT_A_BACKUP))
        val clash = "This backup doesn't fit with what's already on this phone: x. Nothing was changed."
        assertEquals(clash, RestoreMessages.withNothingChanged(clash))
    }

    @Test fun lookupsNeverExceedTheChunkSizeAndCoverEveryId() = kotlinx.coroutines.runBlocking {
        val n = 1300
        val venues = (0 until n).map { venue("v$it") }
        val floors = (0 until n).map { floor("f$it", "v$it") }
        val spots = (0 until n).map { spot("r$it", "f$it") }
        val big = TurnDatabaseExport(exportedAtEpochMillis = 1, venues = venues, floors = floors, referencePoints = spots)
        val sizes = mutableListOf<Int>(); val asked = mutableSetOf<String>()
        val keys: KeyLookup = { ids -> sizes += ids.size; asked += ids; emptyList() }
        val ids: IdLookup = { ids -> sizes += ids.size; asked += ids; emptyList() }
        findRestoreClashes(big, RestoreLookups(keys, keys, keys, keys, keys, keys, keys, keys, keys, keys, keys, keys, keys))
        assertTrue(sizes.isNotEmpty() && sizes.all { it <= RESTORE_CHUNK }, "sizes=$sizes")
        assertTrue((0 until n).all { "v$it" in asked } && (0 until n).all { "f$it" in asked })
        sizes.clear(); asked.clear()
        existingIdsFor(big, IdLookups(ids, ids, ids, ids, ids, ids))
        assertTrue(sizes.all { it <= RESTORE_CHUNK }, "sizes=$sizes")
        assertTrue((0 until n).all { "v$it" in asked && "f$it" in asked && "r$it" in asked })
        assertEquals(listOf(500, 500, 300), lookupInChunks((0 until n).map { "x$it" }) { l: List<String> -> listOf(l.size) })
    }

    @Test fun magneticMapChoice() {
        val phone = setOf("1", "2", "3", "4", "5")
        assertEquals(MagneticChoice.KEEP_PHONE_NEWER, chooseMagneticCells(setOf("1", "2", "3"), phone, phoneHasCells = true))
        assertEquals(MagneticChoice.KEEP_PHONE_NEWER, chooseMagneticCells(phone, phone, true))
        assertEquals(MagneticChoice.TAKE_BACKUP, chooseMagneticCells(setOf("1", "2", "3"), setOf("1", "2"), true))
        assertEquals(MagneticChoice.KEEP_PHONE_DIVERGED, chooseMagneticCells(setOf("1", "9"), setOf("1", "2"), true))
        assertEquals(MagneticChoice.TAKE_BACKUP, chooseMagneticCells(emptySet(), phone, phoneHasCells = false))
    }

    @Test fun magneticNotesAppearInTheSummary() {
        val cell = com.turn.fieldtest.data.local.MagneticCellEntity("f1", 0, 0, 1.0, 3, 1.0, 0.0, 1.0, 0.0, 1)
        fun walk(id: String) = com.turn.fieldtest.data.local.MagneticWalkEntity(id, "f1", "a", "b", 1, 2, 1, 1.0, 1, "ACCEPTED", deviceModel = "m")
        val backup = sample.copy(magneticCells = listOf(cell), magneticWalks = listOf(walk("w1"), walk("w9")))
        val plan = buildMagneticPlan(backup, mapOf("f1" to setOf("w1", "w2")), setOf("f1"), phoneWalkIds = setOf("w1", "w2"))
        assertEquals(setOf("f1"), plan.keepPhoneFloors)
        assertEquals(listOf("Keeps this phone's magnetic map for Floor 0 (it has walks the backup doesn't).",
            "Leaves out 1 magnetic walk for Floor 0 that this phone's map doesn't include."), plan.notes)
        assertEquals(setOf("w9"), plan.skipWalkIds)
        val summary = buildRestoreSummary(backup, ExistingIds()).copy(notes = plan.notes)
        assertTrue(summary.describe().endsWith("that this phone's map doesn't include."))
    }

    @Test fun checkpointRowsLinkTheSampleAndHideTapPoints() {
        val sample0 = com.turn.fieldtest.data.local.TestSampleEntity(id = "S", testRunId = "x", checkpointId = "y", trueFloorId = "f1", trueXMetres = 2.0,
            trueYMetres = 3.0, stepCount = 4, wifiAccessPointCount = 1, timestampEpochMillis = 9)
        val device = com.turn.fieldtest.ui.TestDeviceInfo("D", "Maker", "Model", "14", "1.0")
        val fresh = com.turn.fieldtest.ui.checkpointRows("v1", "TEST-p", "p", "f1", "TRUE-1", 2.0, 3.0, auto = true, now = 9, runExists = false,
            existingCheckpoint = null, device = device, sample = sample0)
        assertEquals("TEST-p", fresh.run!!.id); assertEquals("p", fresh.run!!.positioningSessionId)
        assertEquals(false, fresh.checkpoint!!.enabled); assertEquals("CP-f1-TRUE-1", fresh.checkpoint!!.id)
        assertEquals("TEST-p" to "CP-f1-TRUE-1", fresh.sample.testRunId to fresh.sample.checkpointId)
        assertEquals(2.0, fresh.sample.trueXMetres)
        val typed = com.turn.fieldtest.ui.checkpointRows("v1", "TEST-p", "p", "f1", "CP-9", 2.0, 3.0, auto = false, now = 9, runExists = true,
            existingCheckpoint = null, device = device, sample = sample0)
        assertEquals(null, typed.run); assertEquals(true, typed.checkpoint!!.enabled)
        val existing = fresh.checkpoint!!
        val again = com.turn.fieldtest.ui.checkpointRows("v1", "TEST-p", "p", "f1", "TRUE-1", 2.0, 3.0, auto = true, now = 9, runExists = true,
            existingCheckpoint = existing.copy(id = "CP-old"), device = device, sample = sample0)
        assertEquals(null, again.checkpoint); assertEquals("CP-old", again.sample.checkpointId)
    }

    @Test fun anUnknownKeyThatContainsEofLettersIsStillANewerBackup() {
        val text = encode(sample).toString(Charsets.UTF_8).replaceFirst("{", "{\"dateOfSurvey\":1,")
        assertEquals(RestoreMessages.NEWER_VERSION, message(text))
        // Without the backup header it is just some other file, never a cut-off one.
        assertEquals(RestoreMessages.NOT_A_BACKUP, RestoreMessages.forReadFailure(failure("{\"dateOfSurvey\":1}"), null))
    }

    @Test fun onlyDecodeFailuresGetASecondLook() {
        assertEquals(true, RestoreMessages.isDecodeFailure(SerializationException("x")))
        assertEquals(false, RestoreMessages.isDecodeFailure(ImportTooLargeException(1)))
        assertEquals(false, RestoreMessages.isDecodeFailure(IOException("disk")))
        assertEquals(false, RestoreMessages.isDecodeFailure(IllegalStateException("x")))
    }
}
