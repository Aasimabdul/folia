package com.simbuild.folia.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.xml.parsers.ParserConfigurationException
import org.xml.sax.InputSource
import java.io.StringReader

class SafeIoTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun limitedInputStreamAllowsExactlyTheConfiguredLimit() {
        val bytes = byteArrayOf(1, 2, 3, 4)
        val stream = LimitedInputStream(ByteArrayInputStream(bytes), bytes.size.toLong())

        assertArrayEquals(bytes, stream.readBytes())
    }

    @Test
    fun limitedInputStreamRejectsTheFirstByteBeyondTheLimit() {
        val stream = LimitedInputStream(ByteArrayInputStream(byteArrayOf(1, 2, 3)), 2)

        try {
            stream.readBytes()
            throw AssertionError("Expected DocumentTooLargeException")
        } catch (_: DocumentTooLargeException) {
            // Expected: reading beyond the configured limit must fail closed.
        }
    }

    @Test
    fun mediaBudgetEnforcesPerImageAndTotalLimits() {
        val budget = MediaBudget(total = 10)

        assertTrue(budget.tryTake(6))
        assertFalse(budget.tryTake(5))
        assertFalse(budget.tryTake(SafeLimits.MAX_MEDIA_BYTES + 1))
        assertFalse(budget.tryTake(-1))
        assertTrue(budget.tryTake(4))
        assertFalse(budget.tryTake(1))
    }

    @Test
    fun safeZipReadBytesRejectsOversizedExpandedEntry() {
        val zipFile = File(tempFolder.root, "fixture.zip")
        ZipOutputStream(zipFile.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("payload.txt"))
            zip.write(ByteArray(128) { 7 })
            zip.closeEntry()
        }

        java.util.zip.ZipFile(zipFile).use { zip ->
            val entry = zip.getEntry("payload.txt")
            try {
                SafeZip.readBytes(zip, entry, limit = 32)
                throw AssertionError("Expected DocumentTooLargeException")
            } catch (_: DocumentTooLargeException) {
                // Expected: expanded entry size is bounded, even when the ZIP itself is small.
            }
        }
    }

    @Test
    fun safeXmlRejectsDocumentTypeDeclarations() {
        val malicious = """<!DOCTYPE root [<!ENTITY xxe SYSTEM "file:///etc/passwd">]><root>&xxe;</root>"""
        try {
            SafeXml.factory().newDocumentBuilder().parse(InputSource(StringReader(malicious)))
            throw AssertionError("Expected the parser to reject a DOCTYPE declaration")
        } catch (_: Exception) {
            // Expected: unsafe declarations must not be accepted.
        }
    }
}
