package com.turn.fieldtest.data.repository

import com.turn.fieldtest.core.CBlockLinks
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

private const val MAX_PACKAGE_BYTES = 10_000_000
private val catalogueJson = Json { ignoreUnknownKeys = true }

@Serializable
internal data class MapCatalogue(val schema: Int, val buildings: List<CatalogueBuilding>)

@Serializable
internal data class CatalogueBuilding(val id: String, val floors: List<CatalogueFloor>)

@Serializable
internal data class CatalogueFloor(
    val id: String,
    val level: Int,
    val version: Int,
    val path: String,
    val sha256: String,
    val sizeBytes: Int,
    val frameChanged: Boolean,
)

internal data class DownloadedFloor(val entry: CatalogueFloor, val source: String, val map: MapperPackage)

internal fun parseCBlockCatalogue(source: String): List<CatalogueFloor> {
    val catalogue = catalogueJson.decodeFromString<MapCatalogue>(source)
    require(catalogue.schema == 1) { "Unsupported map catalogue version" }
    val block = requireNotNull(catalogue.buildings.singleOrNull { it.id == "c-block" }) {
        "C Block is missing from the map catalogue"
    }
    val levels = CBlockLinks.FLOORS.associate { (name, level) -> name.lowercase(Locale.ROOT) to level }
    require(block.floors.size == levels.size && block.floors.map { it.id }.toSet() == levels.keys) {
        "The catalogue must contain one entry for each C Block floor"
    }
    block.floors.forEach { floor ->
        require(floor.level == levels[floor.id] && floor.version > 0 &&
            floor.path == "maps/c-block/${floor.id}/v${floor.version}.json" &&
            floor.sizeBytes in 1..MAX_PACKAGE_BYTES && floor.sha256.matches(Regex("[0-9a-fA-F]{64}"))) {
            "Invalid catalogue entry for ${floor.id}"
        }
    }
    return block.floors.sortedBy { it.level }
}

internal fun validateCatalogueFloor(entry: CatalogueFloor, bytes: ByteArray): DownloadedFloor {
    require(bytes.size == entry.sizeBytes && sha256(bytes).equals(entry.sha256, ignoreCase = true)) {
        "${entry.id.uppercase(Locale.ROOT)} failed the download integrity check"
    }
    val source = bytes.decodeToString(throwOnInvalidSequence = true)
    val map = MapperPackage.parse(source)
    require(map.floorId.equals(entry.id, ignoreCase = true) && map.level == entry.level) {
        "The downloaded floor does not match ${entry.id}"
    }
    return DownloadedFloor(entry, source, map)
}

internal fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** Each explicit download uses a short-lived session. Credentials and tokens are never written to disk. */
internal class SupabaseMaps {
    suspend fun downloadCBlock(email: String, password: String, missing: List<String>): List<DownloadedFloor> =
        withContext(Dispatchers.IO) {
            val credentials = buildJsonObject { put("email", email.trim()); put("password", password) }
            val auth = request("/auth/v1/token?grant_type=password", body = credentials.toString(), limit = 64_000)
            val token = Json.parseToJsonElement(auth.decodeToString()).jsonObject["access_token"]?.jsonPrimitive?.content
            require(!token.isNullOrBlank()) { "Map sign-in did not return a session" }
            val manifest = request("$BUCKET/maps/manifest.json", token = token, limit = 512_000, fresh = true)
            val floors = parseCBlockCatalogue(manifest.decodeToString(throwOnInvalidSequence = true))
            floors.filter { it.id.uppercase(Locale.ROOT) in missing }.map { entry ->
                validateCatalogueFloor(entry, request("$BUCKET/${entry.path}", token = token, limit = entry.sizeBytes))
            }
        }

    private fun request(path: String, token: String? = null, body: String? = null, limit: Int, fresh: Boolean = false): ByteArray {
        val conn = URL(ORIGIN + path).openConnection() as HttpsURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.useCaches = false
            conn.setRequestProperty("apikey", PUBLISHABLE_KEY)
            if (fresh) conn.setRequestProperty("Cache-Control", "no-cache")
            token?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.encodeToByteArray()) }
            }
            val code = conn.responseCode
            if (code !in 200..299) throw IOException(when {
                body != null && code in listOf(400, 401, 403) -> "Map sign-in failed. Check your team account."
                code == 401 || code == 403 || code == 400 -> "Your account could not access the private map catalogue"
                code == 429 -> "Too many map requests. Try again shortly."
                else -> "The map service returned HTTP $code"
            })
            return conn.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= limit) { "Map service response exceeds the expected size" }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }

    private companion object {
        const val ORIGIN = "https://rpixaecafpojayqxgdhg.supabase.co"
        const val PUBLISHABLE_KEY = "sb_publishable_-zAgEFWuyIVr4rf-4YxI7Q_9LRAxLUj"
        const val BUCKET = "/storage/v1/object/authenticated/turn-maps"
    }
}
