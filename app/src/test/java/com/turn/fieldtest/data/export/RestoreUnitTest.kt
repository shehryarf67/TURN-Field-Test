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

    @Test fun unknownKeyIsRejected() {
        val text = encode(sample).toString(Charsets.UTF_8).replaceFirst("{", "{\"fromTheFuture\":1,")
        val error = assertFailsWith<SerializationException> { codec.decode(ByteArrayInputStream(text.toByteArray())) }
        assertEquals(RestoreMessages.NEWER_VERSION, RestoreMessages.forReadFailure(error))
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
}
