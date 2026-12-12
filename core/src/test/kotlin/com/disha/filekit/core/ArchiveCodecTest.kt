package com.disha.filekit.core

import org.apache.commons.compress.archivers.ar.ArArchiveEntry
import org.apache.commons.compress.archivers.ar.ArArchiveInputStream
import org.apache.commons.compress.archivers.ar.ArArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64

class ArchiveCodecTest {
    private val text = byteArrayOf(-17, -69, -65) + "عربي 😀\r\n".toByteArray()

    private fun content(bytes: ByteArray, name: String) = TextCodec.openDocument(bytes.inputStream(), name)

    private fun tar(vararg files: Pair<String, ByteArray>): ByteArray {
        val bytes = ByteArrayOutputStream()
        TarArchiveOutputStream(bytes, "UTF-8").use { output ->
            output.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            output.setAddPaxHeadersForNonAsciiNames(true)
            for ((name, contents) in files) {
                val entry = TarArchiveEntry(name)
                entry.size = contents.size.toLong()
                entry.mode = 493
                output.putArchiveEntry(entry)
                output.write(contents)
                output.closeArchiveEntry()
            }
        }
        return bytes.toByteArray()
    }

    private fun deb(dataCompression: Compression, extra: Boolean = false): ByteArray {
        val control = tar("./control" to "Package: filekit-test\n".toByteArray(),
            "./md5sums" to "d41d8cd98f00b204e9800998ecf8427e  usr/share/notes.lock\n".toByteArray())
        val data = tar("./usr/share/notes.lock" to byteArrayOf(), "./binary" to byteArrayOf(0, 1, 2))
        val bytes = ByteArrayOutputStream()
        ArArchiveOutputStream(bytes).use { output ->
            val entries = mutableListOf(
                "debian-binary" to "2.0\n".toByteArray(),
                "control.tar.gz" to Compression.GZIP.pack(control),
                "data.tar${dataCompression.suffix}" to dataCompression.pack(data)
            )
            if (extra) entries.add("_gpgorigin" to "test signature".toByteArray())
            for ((name, contents) in entries) {
                output.putArchiveEntry(ArArchiveEntry(name, contents.size.toLong()))
                output.write(contents)
                output.closeArchiveEntry()
            }
        }
        return bytes.toByteArray()
    }

    private fun assertProblem(kind: String, action: () -> Unit) {
        try { action(); fail("Expected $kind") } catch (e: FileProblem) { assertEquals(kind, e.kind) }
    }

    @Test fun textSuffixesAndSingleCompressionRoundTrip() {
        for (name in listOf("key.pem", "server.crt", "yarn.lock", "settings.php.dist")) {
            for (compression in listOf(Compression.NONE, Compression.GZIP, Compression.XZ)) {
                val file = content(compression.pack(text), name + compression.suffix) as TextFile
                assertEquals("عربي 😀\n", file.text)
                assertEquals(compression, file.compression)
                assertTrue(file.bom)
                assertEquals("CRLF", file.newline)
                assertArrayEquals(text, compression.unpack(TextCodec.encode(file)))
            }
        }
        for (compression in listOf(Compression.GZIP, Compression.XZ)) {
            val file = content(compression.pack(text), "backup${compression.suffix}") as TextFile
            assertEquals("عربي 😀\n", file.text)
            assertEquals(file, content(compression.pack(text), "backup.bin"))
            assertEquals("", (content(TextCodec.encode(TextCodec.newText("new${compression.suffix}")), "new${compression.suffix}") as TextFile).text)
        }
    }

    @Test fun xzChecksTruncationTrailingBytesAndInflateLimit() {
        val valid = Compression.XZ.pack(text)
        assertProblem("xz") { content(valid.dropLast(1).toByteArray(), "file.xz") }
        assertProblem("xz") { content(valid + byteArrayOf(1, 2, 3), "file.xz") }
        assertProblem("xz") { content(text, "file.xz") }
        assertProblem("bomb") { content(Compression.XZ.pack(ByteArray(TextCodec.INFLATE_LIMIT + 1)), "large.xz") }
        val hugeDictionary = ByteArrayOutputStream()
        val options = org.tukaani.xz.LZMA2Options(1).apply { dictSize = 64 * 1024 * 1024 }
        org.tukaani.xz.XZOutputStream(hugeDictionary, options).use { it.write(text) }
        assertProblem("xzMemory") { content(hugeDictionary.toByteArray(), "dict.xz") }
    }

    @Test fun tarUpdatesOneEntryAndPreservesOtherBytesAcrossRecordBoundary() {
        val memberName = "مجلد/" + "a".repeat(110) + ".dist"
        val binary = byteArrayOf(0, 1, 2, 3)
        val original = tar(memberName to text, "untouched.bin" to binary, "notes.lock" to "ok".toByteArray())
        for ((name, compression) in mapOf(
            "test.tar" to Compression.NONE, "test.tar.gz" to Compression.GZIP, "test.tgz" to Compression.GZIP,
            "test.tar.xz" to Compression.XZ, "test.txz" to Compression.XZ, "test.gz" to Compression.GZIP
        )) {
            val archive = content(compression.pack(original), name) as TarArchive
            assertEquals(listOf(memberName, "untouched.bin", "notes.lock"), archive.members.map { it.name })
            assertProblem("binary") { archive.members[1].open() }
            val file = archive.members[0].open()
            assertArrayEquals(original, compression.unpack(TextCodec.encode(file)))
            val edited = "أهلا\n" + "x".repeat(1017) + "\n"
            val updated = compression.unpack(TextCodec.encode(file, edited))
            TarArchiveInputStream(updated.inputStream(), "UTF-8").use { input ->
                assertEquals(memberName, input.nextEntry.name)
                assertEquals(493, input.currentEntry.mode)
                assertArrayEquals(byteArrayOf(-17, -69, -65) + edited.replace("\n", "\r\n").toByteArray(), input.readBytes())
                assertEquals("untouched.bin", input.nextEntry.name)
                assertArrayEquals(binary, input.readBytes())
                assertEquals("notes.lock", input.nextEntry.name)
                assertEquals("ok", input.readBytes().decodeToString())
                assertNull(input.nextEntry)
            }
        }
    }

    @Test fun tarRejectsMalformedHeaderFooterAndLossyFiles() {
        val tar = tar("file.lock" to byteArrayOf(-61, 40))
        val archive = content(tar, "file.tar") as TarArchive
        assertProblem("encoding") { archive.members.single().open() }
        assertProblem("archive") { content(tar.copyOf(1024), "file.tar") }
        assertProblem("archive") { content(tar + byteArrayOf(1), "file.tar") }
        assertProblem("archive") { content(tar.copyOf().apply { this[0] = 5 }, "file.tar") }
        val mixed = content(tar("mixed.dist" to "a\r\nb\n".toByteArray()), "mixed.tar") as TarArchive
        assertTrue(mixed.members.single().open().preview)
        assertProblem("preview") { TextCodec.encode(mixed.members.single().open()) }
    }

    @Test fun debRoundTripPreservesSectionsAndUpdatesListedPayloadChecksum() {
        for (compression in Compression.entries) {
            val original = deb(compression)
            val archive = content(original, "test.deb") as DebArchive
            val file = archive.sections[1].open().members.first().open()
            val updated = TextCodec.encode(file, "abc")
            ArArchiveInputStream(updated.inputStream()).use { input ->
                assertEquals("debian-binary", input.nextEntry.name)
                assertEquals("2.0\n", input.readBytes().decodeToString())
                assertEquals("control.tar.gz", input.nextEntry.name)
                val control = content(input.readBytes(), "control.tar.gz") as TarArchive
                assertEquals("Package: filekit-test\n", control.members.first().open().text)
                assertTrue(control.members.last().open().text.startsWith("900150983cd24fb0d6963f7d28e17f72"))
                assertEquals("data.tar${compression.suffix}", input.nextEntry.name)
                val data = TarArchive.open(compression.unpack(input.readBytes()), compression)
                assertEquals("abc", data.members.first().open().text)
                assertArrayEquals(byteArrayOf(0, 1, 2), data.members.last().originalBytes())
                assertNull(input.nextEntry)
            }
        }
    }

    @Test fun debExtraRecordsAreReadOnlyAndMalformedPackagesAreRejected() {
        val original = deb(Compression.XZ, extra = true)
        val archive = content(original, "signed.deb") as DebArchive
        assertFalse(archive.editable)
        val file = archive.sections[0].open().members.first().open()
        assertTrue(file.preview)
        assertProblem("preview") { TextCodec.encode(file) }
        assertProblem("deb") { content(original.copyOf(64), "bad.deb") }
        assertProblem("deb") { content(original + 10.toByte(), "bad.deb") }
    }

    @Test fun derCertificateIsShownAsPemAndEncodedLosslessly() {
        val pem = javaClass.getResourceAsStream("/filekit-test.crt")!!.bufferedReader().use { it.readText() }
        val der = Base64.getDecoder().decode(pem.lines().filter { it.isNotEmpty() && !it.startsWith("-") }.joinToString(""))
        val file = content(der, "server.crt") as TextFile
        assertTrue(file.derCertificate)
        assertEquals(pem, file.text)
        assertArrayEquals(der, TextCodec.encode(file))
        assertProblem("certificate") { TextCodec.encode(file, pem.replace("CERTIFICATE", "PUBLIC KEY")) }
        assertArrayEquals(pem.toByteArray(), TextCodec.encode(content(pem.toByteArray(), "server.crt") as TextFile))
    }
}
