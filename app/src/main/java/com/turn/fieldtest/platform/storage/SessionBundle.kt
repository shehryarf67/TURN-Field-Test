package com.turn.fieldtest.platform.storage

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Everything "Share this session" puts into one zip: small text files plus optional existing files (the raw recording). */
class SessionBundle(val texts: List<Pair<String, String>>, val files: List<Pair<String, File>> = emptyList())

/** Writes a [SessionBundle] as a zip; reading one back is not needed by the app. */
object SessionBundleCodec : TransferCodec<SessionBundle> {
    override fun encode(value: SessionBundle, output: OutputStream) {
        val zip = ZipOutputStream(output)
        value.texts.forEach { (name, text) ->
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
