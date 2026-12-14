package com.turn.fieldtest.platform.storage

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Everything "Share this session" puts into one zip: small text files plus optional existing files (the raw recording). */
class SessionBundle(val texts: List<Pair<String, String>>, val files: List<Pair<String, File>> = emptyList())

/** Writes a [SessionBundle] as a zip (names and text in UTF-8); reading one back is not needed by the app. */
object SessionBundleCodec : TransferCodec<SessionBundle> {
    override fun encode(value: SessionBundle, output: OutputStream) {
        val zip = ZipOutputStream(output, Charsets.UTF_8)
        // A zip with no entry at all is rejected by some readers, so an empty bundle still holds one small note.
        val texts = if (value.texts.isEmpty() && value.files.isEmpty()) listOf("README.txt" to "TURN session bundle: nothing was recorded.\n") else value.texts
        texts.forEach { (name, text) ->
            zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray(Charsets.UTF_8)); zip.closeEntry()
        }
        value.files.forEach { (name, file) ->
            zip.putNextEntry(ZipEntry(name)); file.inputStream().use { it.copyTo(zip) }; zip.closeEntry()
        }
        zip.finish()
        zip.flush()
    }

    override fun decode(input: InputStream): SessionBundle = throw UnsupportedOperationException("A session bundle is only written")
}
