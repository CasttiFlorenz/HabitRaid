package com.habitraid.app.data

import java.io.ByteArrayInputStream
import java.io.InputStream
import org.junit.Assert.*
import org.junit.Test

class Issue354EvidenceTest {
    @Test fun readAcceptsLimitAndRejectsEmptyAndOversizedWithoutReadingWholeStream() {
        assertEquals(MAX_EVIDENCE_BYTES, EvidenceImageRules.read(ByteArrayInputStream(ByteArray(MAX_EVIDENCE_BYTES))).size)
        for (bytes in listOf(ByteArray(0), ByteArray(MAX_EVIDENCE_BYTES + 1))) {
            assertThrows(EvidenceImageException::class.java) { EvidenceImageRules.read(ByteArrayInputStream(bytes)) }
        }
        var read = 0
        val endless = object : InputStream() {
            override fun read(): Int { read++; return 1 }
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int { read += length; return length }
        }
        assertThrows(EvidenceImageException::class.java) { EvidenceImageRules.read(endless) }
        assertEquals(MAX_EVIDENCE_BYTES + 1, read)
    }

    @Test fun rejectsWrongFormatHugeDimensionsAndPixelCount() {
        EvidenceImageRules.validate("image/png", "image/png", 4000, 4000)
        EvidenceImageRules.validate("image/jpeg", "image/jpeg", 8192, 1)
        for (invalid in listOf(Triple("image/gif", 10, 10), Triple("image/png", 8193, 1),
            Triple("image/png", 0, 1), Triple("image/png", 4001, 4000))) {
            assertThrows(EvidenceImageException::class.java) {
                EvidenceImageRules.validate(invalid.first, invalid.first, invalid.second, invalid.third)
            }
        }
        assertThrows(EvidenceImageException::class.java) { EvidenceImageRules.validate("image/png", "image/jpeg", 1, 1) }
    }
}
