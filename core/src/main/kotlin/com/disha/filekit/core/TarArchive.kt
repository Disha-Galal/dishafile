package com.disha.filekit.core

import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarUtils
import java.io.IOException
import java.io.OutputStream

class TarMember internal constructor(
    val archive: TarArchive, val index: Int, val name: String, val size: Int, private val dataOffset: Int
) {
    val packageName get() = archive.debSection?.name

    fun open(encoding: String? = null, preview: Boolean = false): TextFile =
        archive.openMember(this, dataOffset, encoding, preview)

    internal fun replace(bytes: ByteArray): ByteArray {
        val updated = archive.replace(this, dataOffset, bytes)
        return archive.debSection?.replace(name, bytes, updated) ?: archive.compression.pack(updated)
    }

    internal fun replaceInTar(bytes: ByteArray): ByteArray = archive.replace(this, dataOffset, bytes)
    internal fun originalBytes(): ByteArray = archive.memberBytes(dataOffset, size)
}

class TarArchive private constructor(
    private val bytes: ByteArray, val compression: Compression, val debSection: DebSection?
) : FileContent {
    val members: List<TarMember> = indexMembers()

    fun writeOriginal(output: OutputStream) {
        val section = debSection
        if (section == null) output.write(bytes) else section.deb.writeOriginal(output)
    }

    fun canEdit() = debSection?.deb?.editable ?: true

    internal fun memberBytes(offset: Int, length: Int): ByteArray = bytes.copyOfRange(offset, offset + length)

    internal fun openMember(member: TarMember, offset: Int, encoding: String?, preview: Boolean): TextFile {
        if (!preview && member.size > TextCodec.EDIT_LIMIT) throw FileProblem("largeText")
        val length = if (preview) minOf(member.size, TextCodec.PREVIEW_LIMIT + 4) else member.size
        val payload = memberBytes(offset, length)
        val certificate = if (!preview) Certificates.open(member.name, payload, compression) else null
        val file = certificate ?: TextCodec.decode(payload, encoding, preview || !canEdit(), compression)
        return file.copy(archive = member, preview = file.preview || !canEdit())
    }

    internal fun replace(member: TarMember, offset: Int, replacement: ByteArray): ByteArray {
        val end = offset + padded(member.size)
        val next = offset + padded(replacement.size)
        val newSize = bytes.size - end + next
        if (newSize > TextCodec.INFLATE_LIMIT) throw FileProblem("archiveLimit")
        val updated = ByteArray(newSize)
        bytes.copyInto(updated, endIndex = offset)
        replacement.copyInto(updated, offset)
        if (replacement.size == member.size) bytes.copyInto(updated, offset + member.size, offset + member.size, end)
        bytes.copyInto(updated, next, end)
        if (replacement.size != member.size) {
            // تعديل حقل الحجم والمجموع فقط؛ باقي الترويسات والملفات تفضل بنفس البايتات.
            val headerStart = offset - RECORD
            val header = updated.copyOfRange(headerStart, offset)
            TarUtils.formatLongOctalOrBinaryBytes(replacement.size.toLong(), header, SIZE_OFFSET, SIZE_LENGTH)
            header.fill(32, CHECKSUM_OFFSET, CHECKSUM_OFFSET + CHECKSUM_LENGTH)
            TarUtils.formatCheckSumOctalBytes(TarUtils.computeCheckSum(header), header, CHECKSUM_OFFSET, CHECKSUM_LENGTH)
            header.copyInto(updated, headerStart)
            val verified = open(updated, compression).members
            if (verified.size != members.size || verified.zip(members).any { (actual, original) ->
                    actual.name != original.name ||
                        actual.size != (if (original.index == member.index) replacement.size else original.size)
                }) throw FileProblem("archive")
        }
        return updated
    }

    private fun indexMembers(): List<TarMember> {
        val records = scanRecords()
        val members = mutableListOf<TarMember>()
        TarArchiveInputStream(bytes.inputStream(), "UTF-8").use { input ->
            for ((offset, size, type) in records) {
                val entry = input.nextEntry ?: throw FileProblem("archive")
                if (input.bytesRead != offset.toLong() || entry.size != size.toLong() || entry.isSparse) throw FileProblem("archive")
                if ((type == '\u0000' || type == '0' || type == '7') && !entry.isDirectory) {
                    members.add(TarMember(this, members.size, entry.name, size, offset))
                }
            }
            if (input.nextEntry != null) throw FileProblem("archive")
        }
        return members.toList()
    }

    private data class Record(val dataOffset: Int, val size: Int, val type: Char)

    private fun scanRecords(): List<Record> {
        val entries = mutableListOf<Record>()
        var position = 0
        var headerCount = 0
        var extensionCount = 0
        while (position + RECORD <= bytes.size) {
            val offset = position + RECORD
            val header = bytes.copyOfRange(position, offset)
            if (header.all { it == 0.toByte() }) {
                if (extensionCount != 0 || bytes.size - position < 2 * RECORD ||
                    (position until bytes.size).any { bytes[it] != 0.toByte() }) throw FileProblem("archive")
                return entries
            }
            if (++headerCount > 4096) throw FileProblem("archiveLimit")
            if (!TarUtils.verifyCheckSum(header)) throw FileProblem("archive")
            val size = TarUtils.parseOctalOrBinary(header, SIZE_OFFSET, SIZE_LENGTH)
            if (size !in 0L..(bytes.size - offset).toLong()) throw FileProblem("archive")
            val type = header[TYPE_OFFSET].toInt().toChar()
            when (type) {
                'L', 'K', 'x', 'X', 'g' -> {
                    // تحديد طول وتتابع الرؤوس الممتدة قبل تمريرها لمحلل المكتبة.
                    if (++extensionCount > 8 || size > 16 * 1024) throw FileProblem("archiveLimit")
                    if (type in "xXg") {
                        val metadata = String(bytes, offset, size.toInt(), Charsets.UTF_8)
                        if (metadata.contains("GNU.sparse.") || metadata.contains("SCHILY.realsize=")) throw FileProblem("archive")
                    }
                }
                'S' -> throw FileProblem("archive")
                else -> {
                    extensionCount = 0
                    entries.add(Record(offset, size.toInt(), type))
                }
            }
            position = offset + padded(size.toInt())
        }
        throw FileProblem("archive")
    }

    companion object {
        private const val RECORD = 512
        private const val SIZE_OFFSET = 124
        private const val SIZE_LENGTH = 12
        private const val CHECKSUM_OFFSET = 148
        private const val CHECKSUM_LENGTH = 8
        private const val TYPE_OFFSET = 156

        private fun padded(size: Int): Int = (size + RECORD - 1) / RECORD * RECORD

        fun named(name: String): Boolean = listOf(".tar", ".tar.gz", ".tgz", ".tar.xz", ".txz").any { name.endsWith(it, true) }

        internal fun matches(bytes: ByteArray): Boolean {
            if (bytes.size < RECORD) return false
            if (TarArchiveInputStream.matches(bytes, bytes.size)) return true
            if (bytes[0] == 0.toByte() || (CHECKSUM_OFFSET until CHECKSUM_OFFSET + CHECKSUM_LENGTH)
                    .none { bytes[it] in 48.toByte()..55.toByte() }) return false
            return try {
                TarUtils.verifyCheckSum(bytes.copyOf(RECORD))
            } catch (_: IllegalArgumentException) {
                false
            }
        }

        fun open(bytes: ByteArray, compression: Compression, debSection: DebSection? = null): TarArchive {
            if (bytes.size > TextCodec.INFLATE_LIMIT) throw FileProblem("archiveLimit")
            if (bytes.size % RECORD != 0) throw FileProblem("archive")
            return try {
                TarArchive(bytes, compression, debSection)
            } catch (e: FileProblem) {
                throw e
            } catch (_: IOException) {
                throw FileProblem("archive")
            } catch (_: IllegalArgumentException) {
                throw FileProblem("archive")
            }
        }
    }
}
