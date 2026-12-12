package com.disha.filekit.core

import org.apache.commons.compress.archivers.ar.ArArchiveInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest

class DebSection internal constructor(
    val deb: DebArchive, val name: String, private val offset: Int, private val size: Int
) {
    private val compression = Compression.entries.firstOrNull { it.suffix.isNotEmpty() && name.endsWith(it.suffix) }
        ?: Compression.NONE

    fun open(): TarArchive = TarArchive.open(compression.unpack(deb.memberBytes(offset, size)), compression, this)

    internal fun replace(path: String, bytes: ByteArray, tar: ByteArray): ByteArray =
        deb.replace(this, path, bytes, tar)

    internal fun pack(tar: ByteArray): ByteArray = compression.pack(tar)
}

class DebArchive private constructor(private val bytes: ByteArray) : FileContent {
    private data class Member(val name: String, val offset: Int, val size: Int)

    private val records = indexMembers()
    private val standard = records.filterNot { it.name.startsWith("_") }.take(3)

    init {
        if (standard.size != 3 || records.first().name != "debian-binary" ||
            !validSection(standard[1].name, "control", false) || !validSection(standard[2].name, "data", true)) {
            throw FileProblem("deb")
        }
        val version = standard[0]
        if (version.size > 1024 ||
            !String(bytes, version.offset, version.size, Charsets.US_ASCII).substringBefore('\n').matches(Regex("2\\.[0-9]+"))) {
            throw FileProblem("deb")
        }
    }

    val sections: List<DebSection> = standard.drop(1).map { DebSection(this, it.name, it.offset, it.size) }
    val editable: Boolean = records.size == 3

    fun writeOriginal(output: OutputStream) = output.write(bytes)

    internal fun memberBytes(offset: Int, size: Int): ByteArray = bytes.copyOfRange(offset, offset + size)

    internal fun replace(section: DebSection, path: String, payload: ByteArray, tar: ByteArray): ByteArray {
        if (!editable) throw FileProblem("preview")
        val replacements = mutableMapOf(section.name to section.pack(tar))
        if (section === sections[1]) {
            val control = sections[0].open()
            val sums = control.members.filter { it.name.removePrefix("./") == "md5sums" }
            if (sums.size > 1) throw FileProblem("deb")
            sums.singleOrNull()?.let { member ->
                if (member.size > TextCodec.EDIT_LIMIT || path.any { it == '\n' || it == '\r' || it == '\\' }) throw FileProblem("deb")
                val original = member.originalBytes()
                // اللاتينية هنا خريطة مباشرة للبايتات؛ أسماء الملفات الأخرى تفضل بدون إعادة ترميز.
                val text = String(original, Charsets.ISO_8859_1)
                val nameBytes = String(path.removePrefix("./").toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)
                val pattern = Regex("(?m)^[0-9a-fA-F]{32}(?= [ *](?:\\./)?${Regex.escape(nameBytes)}\\r?$)")
                val digest = MessageDigest.getInstance("MD5").digest(payload).joinToString("") { "%02x".format(it) }
                val updated = pattern.replace(text, digest)
                if (updated != text) {
                    val updatedControl = member.replaceInTar(updated.toByteArray(Charsets.ISO_8859_1))
                    replacements[sections[0].name] = sections[0].pack(updatedControl)
                }
            }
        }
        val size = bytes.size + records.sumOf { entry ->
            replacements[entry.name]?.let { aligned(it.size) - aligned(entry.size) } ?: 0
        }
        if (size > TextCodec.SOURCE_LIMIT) throw FileProblem("archiveLimit")
        val output = ByteArrayOutputStream(size)
        output.write(bytes, 0, MAGIC_SIZE)
        for (entry in records) {
            val replacement = replacements[entry.name]
            val start = entry.offset - HEADER_SIZE
            if (replacement == null) {
                output.write(bytes, start, HEADER_SIZE + aligned(entry.size))
            } else {
                val header = bytes.copyOfRange(start, entry.offset)
                val length = replacement.size.toString().padEnd(10).toByteArray(Charsets.US_ASCII)
                length.copyInto(header, 48)
                output.write(header)
                output.write(replacement)
                if (replacement.size % 2 != 0) output.write(10)
            }
        }
        return output.toByteArray()
    }

    private fun indexMembers(): List<Member> = buildList {
        ArArchiveInputStream(bytes.inputStream()).use { input ->
            var position = MAGIC_SIZE
            while (position < bytes.size) {
                if (size >= 32 || position + HEADER_SIZE > bytes.size) throw FileProblem("deb")
                val first = bytes[position].toInt().toChar()
                if (first == '/' || first == '#') throw FileProblem("deb")
                val entry = input.nextEntry ?: throw FileProblem("deb")
                val offset = position + HEADER_SIZE
                val length = entry.length
                if (length !in 0L..(bytes.size - offset).toLong()) throw FileProblem("deb")
                position = offset + aligned(length.toInt())
                if (position > bytes.size || (length % 2 != 0L && bytes[position - 1] != 10.toByte())) throw FileProblem("deb")
                add(Member(entry.name, offset, length.toInt()))
            }
        }
    }

    companion object {
        private const val MAGIC_SIZE = 8
        private const val HEADER_SIZE = 60
        private fun aligned(size: Int) = size + size % 2

        private fun validSection(name: String, prefix: String, data: Boolean): Boolean {
            val suffixes = if (data) listOf("", ".gz", ".xz", ".zst", ".bz2", ".lzma") else listOf("", ".gz", ".xz", ".zst")
            return suffixes.any { name == "$prefix.tar$it" }
        }

        fun named(name: String) = name.endsWith(".deb", true)
        internal fun matches(bytes: ByteArray): Boolean = ArArchiveInputStream.matches(bytes, bytes.size)

        fun open(bytes: ByteArray): DebArchive {
            if (bytes.size > TextCodec.SOURCE_LIMIT) throw FileProblem("archiveLimit")
            if (!matches(bytes)) throw FileProblem("deb")
            return try {
                DebArchive(bytes)
            } catch (e: FileProblem) {
                throw e
            } catch (_: IOException) {
                throw FileProblem("deb")
            } catch (_: IllegalArgumentException) {
                throw FileProblem("deb")
            }
        }
    }
}
