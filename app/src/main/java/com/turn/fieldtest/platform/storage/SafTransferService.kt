package com.turn.fieldtest.platform.storage

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.InputStream
import java.io.OutputStream

interface TransferCodec<T> {
    fun encode(value: T, output: OutputStream)
    fun decode(input: InputStream): T
}

@OptIn(ExperimentalSerializationApi::class)
class KotlinxJsonTransferCodec<T>(
    private val serializer: KSerializer<T>,
    private val json: Json = Json {
        encodeDefaults = true
        explicitNulls = false
        ignoreUnknownKeys = false
    },
) : TransferCodec<T> {
    // Streamed both ways: a big backup is never held in memory as one string. Old pretty-printed files still decode.
    override fun encode(value: T, output: OutputStream) {
        output.buffered().use { json.encodeToStream(serializer, value, it) }
    }

    override fun decode(input: InputStream): T = input.buffered().use { json.decodeFromStream(serializer, it) }
}

sealed interface TransferResult<out T> {
    data class Success<T>(val value: T) : TransferResult<T>
    data class Failure(val message: String, val cause: Throwable? = null) : TransferResult<Nothing>
}

/**
 * Storage Access Framework bridge. Callers obtain a content Uri via ACTION_CREATE_DOCUMENT or
 * ACTION_OPEN_DOCUMENT; this class never assumes a filesystem path and is Windows/emulator safe.
 */
class SafTransferService(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val resolver: ContentResolver = context.applicationContext.contentResolver
    private val cacheDir: java.io.File = context.applicationContext.cacheDir

    suspend fun <T> export(uri: Uri, value: T, codec: TransferCodec<T>): TransferResult<Unit> =
        withContext(ioDispatcher) {
            // Encode to a temporary file first: the chosen document is opened (and emptied) only once the whole
            // backup exists, so a failure part-way never leaves a half-written or empty backup behind.
            val temp = java.io.File.createTempFile("turn-export-", ".tmp", cacheDir)
            runCatching {
                temp.outputStream().use { codec.encode(value, it) }
                val output = resolver.openOutputStream(uri, "wt")
                    ?: error("The selected document cannot be opened for writing")
                output.use { out -> temp.inputStream().use { it.copyTo(out) } }
            }.also { temp.delete() }.fold(
                onSuccess = { TransferResult.Success(Unit) },
                onFailure = { TransferResult.Failure(it.message ?: "Export failed", it) },
            )
        }

    suspend fun <T> import(uri: Uri, codec: TransferCodec<T>): TransferResult<T> =
        withContext(ioDispatcher) {
            runCatching {
                val input = resolver.openInputStream(uri)
                    ?: error("The selected document cannot be opened for reading")
                input.use { codec.decode(SizeLimitedInputStream(it, MAX_IMPORT_BYTES)) }
            }.fold(
                onSuccess = { TransferResult.Success(it) },
                onFailure = {
                    val message = if (it is ImportTooLargeException) it.message else it.message ?: "Import failed"
                    TransferResult.Failure(message ?: "Import failed", it)
                },
            )
        }

    companion object {
        /** Largest file an import reads; bigger ones get a friendly message instead of running out of memory. */
        const val MAX_IMPORT_BYTES = 200L * 1024 * 1024
    }

    fun retainDocumentPermission(uri: Uri, intentFlags: Int): TransferResult<Unit> = runCatching {
        val allowed = intentFlags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        resolver.takePersistableUriPermission(uri, allowed)
    }.fold(
        onSuccess = { TransferResult.Success(Unit) },
        onFailure = { TransferResult.Failure(it.message ?: "Could not retain document permission", it) },
    )
}

class ImportTooLargeException(limitBytes: Long) :
    java.io.IOException("That file is larger than ${limitBytes / (1024 * 1024)} MB, which is more than TURN can import. Choose a smaller backup.")

/** Fails with [ImportTooLargeException] once more than [limitBytes] have been read. */
class SizeLimitedInputStream(private val source: InputStream, private val limitBytes: Long) : InputStream() {
    private var total = 0L

    private fun count(read: Int): Int {
        if (read > 0) {
            total += read
            if (total > limitBytes) throw ImportTooLargeException(limitBytes)
        }
        return read
    }

    override fun read(): Int {
        val b = source.read()
        if (b >= 0) count(1)
        return b
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = count(source.read(buffer, offset, length))

    override fun close() = source.close()
}

data class CsvTable(
    val headers: List<String>,
    val rows: List<List<String?>>,
) {
    init {
        require(headers.isNotEmpty()) { "CSV headers cannot be empty" }
        require(rows.all { it.size == headers.size }) { "Every CSV row must match the header width" }
    }
}

object CsvTableCodec : TransferCodec<CsvTable> {
    override fun encode(value: CsvTable, output: OutputStream) {
        output.bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.appendLine(value.headers.joinToString(",", transform = ::escape))
            value.rows.forEach { row ->
                writer.appendLine(row.joinToString(",") { escape(it.orEmpty()) })
            }
        }
    }

    override fun decode(input: InputStream): CsvTable {
        val records = parse(input.bufferedReader(Charsets.UTF_8).use { it.readText() })
        require(records.isNotEmpty()) { "CSV is empty" }
        val width = records.first().size
        require(width > 0) { "CSV header is empty" }
        require(records.drop(1).all { it.size == width }) { "CSV contains rows with different column counts" }
        return CsvTable(records.first(), records.drop(1))
    }

    private fun escape(value: String): String {
        val escaped = value.replace("\"", "\"\"")
        return if (value.any { it == ',' || it == '\"' || it == '\r' || it == '\n' }) "\"$escaped\"" else escaped
    }

    internal fun parse(text: String): List<List<String>> {
        if (text.isEmpty()) return emptyList()
        val records = mutableListOf<MutableList<String>>()
        var record = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var index = 0
        while (index < text.length) {
            val char = text[index]
            when {
                quoted && char == '\"' && index + 1 < text.length && text[index + 1] == '\"' -> {
                    field.append('\"')
                    index++
                }
                char == '\"' -> quoted = !quoted
                !quoted && char == ',' -> {
                    record += field.toString()
                    field.clear()
                }
                !quoted && (char == '\r' || char == '\n') -> {
                    if (char == '\r' && index + 1 < text.length && text[index + 1] == '\n') index++
                    record += field.toString()
                    field.clear()
                    records += record
                    record = mutableListOf()
                }
                else -> field.append(char)
            }
            index++
        }
        require(!quoted) { "CSV has an unterminated quoted field" }
        if (field.isNotEmpty() || record.isNotEmpty()) {
            record += field.toString()
            records += record
        }
        return records
    }
}
