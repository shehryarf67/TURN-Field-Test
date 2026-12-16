package com.turn.fieldtest.data.export

import kotlinx.serialization.SerializationException
import java.io.IOException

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

object RestoreMessages {
    const val NOT_A_BACKUP = "This file isn't a TURN backup"
    const val NEWER_VERSION = "This backup was made by a newer version of TURN. Update the app first"
    const val UNREADABLE = "Couldn't read that file"
    const val DAMAGED = "This backup is damaged or incomplete"
    const val NOTHING_CHANGED = "Nothing was changed."
    const val PHONE_BUSY = "Stop recording Wi-Fi and navigation before restoring."

    /** Plain-words message for a failed read of a backup file. [tooLarge] reuses the import size message as it is. */
    fun forReadFailure(error: Throwable): String {
        val chain = generateSequence(error) { it.cause }.take(6).toList()
        chain.firstOrNull { it is com.turn.fieldtest.platform.storage.ImportTooLargeException }?.let { return it.message.orEmpty() }
        val text = chain.mapNotNull { it.message }.joinToString(" ")
        return when {
            chain.any { it is SerializationException || it is IllegalArgumentException } ->
                if ("unknown key" in text.lowercase()) NEWER_VERSION else NOT_A_BACKUP
            chain.any { it is IOException } -> UNREADABLE
            else -> UNREADABLE
        }
    }

    fun forClash(error: RestoreClashException) = error.message.orEmpty()
}
