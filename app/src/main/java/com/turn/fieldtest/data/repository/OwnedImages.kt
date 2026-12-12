package com.turn.fieldtest.data.repository

import java.io.File

/**
 * Deletes the floor-plan image behind [contentUri] when it is a `file://` image inside [filesDir]; anything else (a
 * content Uri from the picker, a path outside the app's own storage) is left alone. Never throws.
 */
fun deleteOwnedImage(filesDir: File, contentUri: String) {
    runCatching {
        val parsed = android.net.Uri.parse(contentUri)
        if (parsed.scheme != "file") return
        val file = File(parsed.path ?: return)
        if (file.isFile && file.canonicalPath.startsWith(filesDir.canonicalPath + File.separator)) file.delete()
    }
}
