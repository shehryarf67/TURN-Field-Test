package com.turn.fieldtest.data.export

import kotlinx.serialization.SerializationException

/**
 * One row's unique key, read slim from the database (or built from a backup row) so that clash checks never load
 * whole tables. [k1]..[k3] hold the parts of the secondary unique index in order; unused parts stay empty.
 */
data class KeyRow(val id: String, val k1: String, val k2: String = "", val k3: String = "")

/** An incoming row that would collide with a different row on a secondary unique index. */
data class RestoreClash(val table: String, val incomingId: String, val otherId: String, val description: String)

/** Thrown before any write when a backup cannot be merged safely. The message is written for the person using the app. */
class RestoreClashException(val clashes: List<RestoreClash>) : IllegalStateException(friendlyMessage(clashes)) {
    companion object {
        fun friendlyMessage(clashes: List<RestoreClash>): String {
            val more = if (clashes.size > 1) " (and ${clashes.size - 1} more like it)" else ""
            return "This backup doesn't fit with what's already on this phone: ${clashes.first().description}$more. Nothing was changed."
        }
    }
}

/**
 * Finds incoming rows whose unique key equals another row's key while the primary key differs. Room's @Upsert would
 * silently drop such a row (its fallback UPDATE matches nothing), so these must be refused up front. Two incoming rows
 * that share a key are a clash too. Updating the very same row (same id) is fine.
 */
fun findKeyClashes(
    table: String,
    incoming: List<KeyRow>,
    existing: List<KeyRow>,
    describe: (KeyRow) -> String,
): List<RestoreClash> {
    if (incoming.isEmpty()) return emptyList()
    fun key(row: KeyRow) = Triple(row.k1, row.k2, row.k3)
    val owner = HashMap<Triple<String, String, String>, String>(existing.size + incoming.size)
    existing.forEach { owner[key(it)] = it.id }
    val clashes = mutableListOf<RestoreClash>()
    val seenIncoming = HashMap<Triple<String, String, String>, String>(incoming.size)
    for (row in incoming) {
        val k = key(row)
        val other = owner[k]?.takeIf { it != row.id } ?: seenIncoming[k]?.takeIf { it != row.id }
        if (other != null) clashes += RestoreClash(table, row.id, other, describe(row))
        seenIncoming.putIfAbsent(k, row.id)
    }
    return clashes
}

/** Ids already on the phone, for the six kinds the confirm dialog counts. */
data class ExistingIds(
    val venues: Set<String> = emptySet(),
    val floors: Set<String> = emptySet(),
    val referencePoints: Set<String> = emptySet(),
    val surveySessions: Set<String> = emptySet(),
    val positioningSessions: Set<String> = emptySet(),
    val testRuns: Set<String> = emptySet(),
)

/** What a restore would do, small enough to keep in Compose state. */
data class RestoreSummary(
    val buildings: Counts, val floors: Counts, val wifiSpots: Counts,
    val wifiRecordings: Counts, val walks: Counts, val testRuns: Counts,
    /** Plain sentences about magnetic maps that are kept or replaced. */
    val notes: List<String> = emptyList(),
) {
    data class Counts(val added: Int, val updated: Int)

    val nothingToDo get() = listOf(buildings, floors, wifiSpots, wifiRecordings, walks, testRuns).all { it.added == 0 && it.updated == 0 }

    private fun parts(select: (Counts) -> Int): List<String> = listOf(
        select(buildings) to ("building" to "buildings"), select(floors) to ("floor" to "floors"),
        select(wifiSpots) to ("Wi-Fi spot" to "Wi-Fi spots"), select(wifiRecordings) to ("Wi-Fi recording" to "Wi-Fi recordings"),
        select(walks) to ("walk" to "walks"), select(testRuns) to ("test run" to "test runs"),
    ).filter { it.first > 0 }.map { (n, names) -> "$n ${if (n == 1) names.first else names.second}" }

    private fun join(parts: List<String>) = when (parts.size) {
        0 -> ""
        1 -> parts[0]
        else -> parts.dropLast(1).joinToString(", ") + " and " + parts.last()
    }

    /** "Adds 2 floors, 14 Wi-Fi spots and 3 walks. Updates 1 floor already on this phone." */
    fun describe(): String {
        val adds = parts { it.added }
        val updates = parts { it.updated }
        return buildString {
            if (adds.isNotEmpty()) append("Adds ${join(adds)}.")
            if (updates.isNotEmpty()) { if (isNotEmpty()) append(' '); append("Updates ${join(updates)} already on this phone.") }
            if (isEmpty()) append("Nothing new: everything in this backup is already on this phone.")
            notes.forEach { append(' ').append(it) }
        }
    }

    /** Past tense for the result line, e.g. "Restored: added 2 floors and 3 walks; updated 1 floor". */
    fun describeDone(): String {
        val adds = parts { it.added }
        val updates = parts { it.updated }
        val text = listOfNotNull(adds.takeIf { it.isNotEmpty() }?.let { "added ${join(it)}" },
            updates.takeIf { it.isNotEmpty() }?.let { "updated ${join(it)}" }).joinToString("; ")
        return if (text.isEmpty()) "Restored: nothing new, everything was already on this phone" else "Restored: $text"
    }
}

/** Counts new versus already-on-phone rows by primary key. Pure, so it can be tested without a database. */
fun buildRestoreSummary(value: TurnDatabaseExport, existing: ExistingIds): RestoreSummary {
    fun counts(ids: List<String>, have: Set<String>): RestoreSummary.Counts {
        val updated = ids.count { it in have }
        return RestoreSummary.Counts(added = ids.size - updated, updated = updated)
    }
    return RestoreSummary(
        buildings = counts(value.venues.map { it.id }, existing.venues),
        floors = counts(value.floors.map { it.id }, existing.floors),
        wifiSpots = counts(value.referencePoints.map { it.id }, existing.referencePoints),
        wifiRecordings = counts(value.surveySessions.map { it.id }, existing.surveySessions),
        walks = counts(value.positioningSessions.map { it.id }, existing.positioningSessions),
        testRuns = counts(value.testRuns.map { it.id }, existing.testRuns),
    )
}

/** Ready for the confirm dialog: the summary plus the file name. The decoded backup itself stays out of Compose state. */
data class PendingRestore(val fileLabel: String, val summary: RestoreSummary)

/** What to do with one floor's magnetic map (its cells are running averages, so they can't be merged row by row). */
enum class MagneticChoice { TAKE_BACKUP, KEEP_PHONE_NEWER, KEEP_PHONE_DIVERGED }

/**
 * Cells hold statistics merged from every accepted walk, so the side that has seen more walks must win whole.
 * Backup's walks all on the phone: the phone is newer or equal. Phone's walks all in the backup: take the backup.
 * Each has walks the other lacks: keep the phone's, because replacing it would lose walks for good.
 * A phone with no cells for the floor simply takes the backup's.
 */
fun chooseMagneticCells(backupAccepted: Set<String>, phoneAccepted: Set<String>, phoneHasCells: Boolean): MagneticChoice = when {
    !phoneHasCells -> MagneticChoice.TAKE_BACKUP
    phoneAccepted.containsAll(backupAccepted) -> MagneticChoice.KEEP_PHONE_NEWER
    backupAccepted.containsAll(phoneAccepted) -> MagneticChoice.TAKE_BACKUP
    else -> MagneticChoice.KEEP_PHONE_DIVERGED
}

/** Floors whose backup cells are skipped, plus the sentences for the summary. */
data class MagneticPlan(val keepPhoneFloors: Set<String>, val notes: List<String>, val skipWalkIds: Set<String> = emptySet())

fun buildMagneticPlan(
    value: TurnDatabaseExport,
    phoneAcceptedByFloor: Map<String, Set<String>>,
    floorsWithPhoneCells: Set<String>,
    /** Which of the backup's walk ids are already on the phone (any status). */
    phoneWalkIds: Set<String> = emptySet(),
): MagneticPlan {
    val floorNames = value.floors.associate { it.id to it.name }
    val backupFloors = (value.magneticCells.map { it.floorId } + value.magneticWalks.map { it.floorId }).toSortedSet()
    val keep = mutableSetOf<String>()
    val notes = mutableListOf<String>()
    for (floor in backupFloors) {
        val hasBackupCells = value.magneticCells.any { it.floorId == floor }
        if (!hasBackupCells) continue
        val backupAccepted = value.magneticWalks.filter { it.floorId == floor && it.status == "ACCEPTED" }.mapTo(hashSetOf()) { it.id }
        val choice = chooseMagneticCells(backupAccepted, phoneAcceptedByFloor[floor].orEmpty(), floor in floorsWithPhoneCells)
        val name = floorNames[floor] ?: "a floor"
        when (choice) {
            MagneticChoice.TAKE_BACKUP -> if (floor in floorsWithPhoneCells) notes += "Replaces this phone's magnetic map for $name with the backup's."
            MagneticChoice.KEEP_PHONE_NEWER -> keep += floor
            MagneticChoice.KEEP_PHONE_DIVERGED -> { keep += floor; notes += "Keeps this phone's magnetic map for $name (it has walks the backup doesn't)." }
        }
    }
    // Where the phone keeps its own cells, walks that only the backup has would be counted but never merged into them.
    val skip = value.magneticWalks.filter { it.floorId in keep && it.id !in phoneWalkIds }
    skip.groupBy { it.floorId }.forEach { (floor, walks) ->
        notes += "Leaves out ${walks.size} magnetic ${if (walks.size == 1) "walk" else "walks"} for ${floorNames[floor] ?: "a floor"} that this phone's map doesn't include."
    }
    return MagneticPlan(keep, notes, skip.mapTo(hashSetOf()) { it.id })
}

/** First part of a backup file, read leniently, to tell a newer backup from a file that isn't a backup at all. */
@kotlinx.serialization.Serializable
data class BackupHeader(val schemaVersion: Int? = null, val exportedAtEpochMillis: Long? = null)

object RestoreMessages {
    const val NOT_A_BACKUP = "This file isn't a TURN backup"
    const val NEWER_VERSION = "This backup was made by a newer version of TURN. Update the app first"
    const val UNREADABLE = "Couldn't read that file"
    const val DAMAGED = "This backup is damaged or incomplete"
    const val NOTHING_CHANGED = "Nothing was changed."
    const val PHONE_BUSY = "Stop recording Wi-Fi and navigation before restoring."

    /** Appends "Nothing was changed." unless the message already ends with it. */
    fun withNothingChanged(message: String): String {
        val trimmed = message.trim()
        return if (trimmed.endsWith(NOTHING_CHANGED)) trimmed else (trimmed.trimEnd('.') + ". " + NOTHING_CHANGED)
    }

    /**
     * Plain-words message for a failed read of a backup file. [header] is a lenient peek at the same file (null when
     * it could not be read): only a file that really is a backup, with a newer schema or extra keys, is "newer".
     */
    fun forReadFailure(error: Throwable, header: BackupHeader? = null): String {
        val chain = generateSequence(error) { it.cause }.take(6).toList()
        chain.firstOrNull { it is com.turn.fieldtest.platform.storage.ImportTooLargeException }?.let { return it.message.orEmpty() }
        val text = chain.mapNotNull { it.message }.joinToString(" ")
        // The error quotes part of the file after "JSON input:"; judge only the description before it.
        val lower = text.substringBefore("JSON input:").lowercase()
        if (chain.none { it is SerializationException || it is IllegalArgumentException }) return UNREADABLE
        val isBackup = header?.exportedAtEpochMillis != null
        if (isBackup && (header?.schemaVersion ?: 0) > TurnDatabaseExport.CURRENT_EXPORT_SCHEMA) return NEWER_VERSION
        if (isBackup && "unknown key" in lower) return NEWER_VERSION
        // EOF only as a whole word: a key such as "dateOfSurvey" must not look like a cut-off file.
        val cutOff = Regex("\\beof\\b|unexpected end|end of the input|truncated|trailing comma before the end")
        return if (cutOff.containsMatchIn(lower)) DAMAGED else NOT_A_BACKUP
    }

    /** True when the file was read but did not decode as JSON of the right shape (not too large, not an IO problem). */
    fun isDecodeFailure(error: Throwable): Boolean {
        val chain = generateSequence(error) { it.cause }.take(6).toList()
        return chain.none { it is com.turn.fieldtest.platform.storage.ImportTooLargeException || it is java.io.IOException } &&
            chain.any { it is SerializationException || it is IllegalArgumentException }
    }

    fun forClash(error: RestoreClashException) = error.message.orEmpty()
}
