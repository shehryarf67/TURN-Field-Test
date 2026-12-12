package com.turn.fieldtest.platform.storage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SizeLimitedInputStreamTest {
    @Test fun readsUpToTheLimit() {
        val data = ByteArray(1000) { 1 }
        assertEquals(1000, SizeLimitedInputStream(data.inputStream(), 1000).readBytes().size)
    }

    @Test fun overTheLimitGivesAFriendlyError() {
        val error = assertFailsWith<ImportTooLargeException> {
            SizeLimitedInputStream(ByteArray(2_000_000).inputStream(), 1_048_576).readBytes()
        }
        assertTrue("larger than 1 MB" in error.message.orEmpty())
    }
}
