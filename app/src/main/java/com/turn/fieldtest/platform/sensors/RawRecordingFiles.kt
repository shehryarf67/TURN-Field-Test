package com.turn.fieldtest.platform.sensors

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Where a raw recording stands: still being written, waiting to be saved, saved, or cut short. */
enum class RawRecordingStatus(val label: String) {
    RECORDING("Recording"), PENDING("Pending export"), EXPORTED("Exported"), INTERRUPTED("Interrupted");
}

/** One raw recording on the phone, for the Diagnostics list. */
data class RawRecordingInfo(val name: String, val sizeBytes: Long, val modifiedEpochMillis: Long, val status: RawRecordingStatus)

/**
 * One timestamped CSV per raw recording (so a new recording never overwrites an unsaved one), with empty side files
 * recording its state: `<name>.open` while it is written (left behind if TURN was killed), `<name>.interrupted` when TURN
 * left the screen, `<name>.exported` once it was saved somewhere. Nothing here deletes a recording.
 */
object RawRecordingFiles {
    private const val OPEN = ".open"
    private const val INTERRUPTED = ".interrupted"
    private const val EXPORTED = ".exported"

    /** A new, unused file in [dir] named after [nowMillis] ("turn-raw-20261202-153012.csv"). */
    fun newFile(dir: File, nowMillis: Long): File {
        dir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(nowMillis))
        return generateSequence(0) { it + 1 }.map { n -> File(dir, "turn-raw-$stamp${if (n == 0) "" else "-$n"}.csv") }
            .first { !it.exists() }
    }

    fun markOpen(file: File) { side(file, OPEN).createNewFile() }

    /** A recording finished normally ([interrupted] false) or was cut short when TURN left the screen. */
    fun markFinished(file: File, interrupted: Boolean) {
        side(file, OPEN).delete()
        if (interrupted) side(file, INTERRUPTED).createNewFile()
    }

    fun markExported(file: File) { side(file, EXPORTED).createNewFile() }

    fun status(file: File, active: File?): RawRecordingStatus = when {
        file == active -> RawRecordingStatus.RECORDING
        side(file, EXPORTED).exists() -> RawRecordingStatus.EXPORTED
        side(file, INTERRUPTED).exists() || side(file, OPEN).exists() -> RawRecordingStatus.INTERRUPTED
        else -> RawRecordingStatus.PENDING
    }

    /** Every recording in [dir], newest first; [active] is the one being written now. */
    fun list(dir: File, active: File?): List<RawRecordingInfo> =
        (dir.listFiles { f -> f.isFile && f.name.endsWith(".csv") } ?: emptyArray())
            .sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })
            .map { RawRecordingInfo(it.name, it.length(), it.lastModified(), status(it, active)) }

    /** The recording called [name] in [dir], refusing anything that is not a plain recording file there. */
    fun find(dir: File, name: String): File? =
        File(dir, name).takeIf { name.endsWith(".csv") && !name.contains('/') && !name.contains('\\') && it.isFile }

    private fun side(file: File, suffix: String) = File(file.parentFile, file.name + suffix)
}
