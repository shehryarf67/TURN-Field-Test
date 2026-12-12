package com.turn.fieldtest.platform.storage

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertEquals

class SessionBundleTest {
    @Test fun textsAndFilesBecomeEntriesOfOneZip() {
        val recording = File.createTempFile("turn-raw-", ".csv").apply { writeText("source,kind\nsensor:BAROMETER,PRESSURE\n"); deleteOnExit() }
        val out = ByteArrayOutputStream()
        SessionBundleCodec.encode(SessionBundle(listOf("info.txt" to "Build: test", "floor-events.csv" to "id\n1\n"), listOf("recording.csv" to recording)), out)
        val read = linkedMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
            generateSequence { zip.nextEntry }.forEach { read[it.name] = zip.readBytes().toString(Charsets.UTF_8) }
        }
        assertEquals(listOf("info.txt", "floor-events.csv", "recording.csv"), read.keys.toList())
        assertEquals("Build: test", read["info.txt"])
        assertEquals("source,kind\nsensor:BAROMETER,PRESSURE\n", read["recording.csv"])
    }
}
