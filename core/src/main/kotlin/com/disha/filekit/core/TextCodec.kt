package com.disha.filekit.core

import java.io.*
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.CRC32
import java.util.zip.Inflater

class FileProblem(val kind: String) : IOException(kind)

data class TextFile(
    val text: String, val encoding: String = "UTF-8", val bom: Boolean = false,
    val newline: String = "LF", val compression: Compression = Compression.NONE, val preview: Boolean = false,
    val archive: TarMember? = null, val derCertificate: Boolean = false
) : FileContent {
    val gzip get() = compression == Compression.GZIP
}

sealed interface FileContent

object TextCodec {
    const val EDIT_LIMIT = 8 * 1024 * 1024
    const val INFLATE_LIMIT = 32 * 1024 * 1024
    const val SOURCE_LIMIT = 40 * 1024 * 1024
    const val PREVIEW_LIMIT = 256 * 1024
    private val extensions = setOf("php", "php3", "php4", "php5", "php7", "php8", "phtml", "phps", "txt", "md", "markdown", "json", "jsonl", "sql", "html", "htm", "css", "js", "xml", "yaml", "yml", "log", "csv", "ini", "conf", "sh", "py", "ts", "tsx", "jsx", "mjs", "cjs", "kt", "kts", "java", "c", "h", "cpp", "hpp", "cc", "cs", "go", "rs", "rb", "toml", "properties", "gradle", "bash", "zsh", "ps1", "bat", "cmd", "tsv", "ndjson", "svg", "srt", "vtt", "env", "cfg", "config", "dockerfile", "gitignore", "editorconfig", "pem", "crt", "lock", "dist")

    fun readBounded(input: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(limit, 8192))
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (n == 0) continue
            if (out.size().toLong() + n > limit) throw FileProblem("tooLarge")
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    fun newText(name: String): TextFile {
        val compression = Compression.named(name)
        if (TarArchive.named(name) || DebArchive.named(name)) throw FileProblem("archiveCreate")
        if (compression == Compression.NONE) checkExtension(name)
        return TextFile("", compression = compression)
    }

    fun open(input: InputStream, name: String, encoding: String? = null, preview: Boolean = false): TextFile =
        openDocument(input, name, encoding, preview) as? TextFile ?: throw FileProblem("archive")

    fun openDocument(input: InputStream, name: String, encoding: String? = null, preview: Boolean = false): FileContent {
        val source = PushbackInputStream(input, 512)
        val prefix = source.readNBytesCompat(512)
        source.unread(prefix)
        val compression = Compression.detect(prefix)
        val expected = Compression.named(name)
        if (expected != Compression.NONE && expected != compression) throw FileProblem(expected.error)
        val namedArchive = TarArchive.named(name)
        if (compression != Compression.NONE) {
            val payload = compression.unpack(readBounded(source, SOURCE_LIMIT))
            if (namedArchive || TarArchive.matches(payload)) return TarArchive.open(payload, compression)
            val innerName = if (name.endsWith(compression.suffix, true)) name.dropLast(compression.suffix.length) else name
            val certificate = if (!preview) Certificates.open(innerName, payload, compression) else null
            return certificate ?: decode(payload, encoding, preview, compression)
        }
        if (DebArchive.named(name) || DebArchive.matches(prefix)) {
            return DebArchive.open(readBounded(source, SOURCE_LIMIT))
        }
        if (namedArchive || TarArchive.matches(prefix)) {
            val bytes = try { readBounded(source, INFLATE_LIMIT) }
                catch (e: FileProblem) { throw FileProblem("archiveLimit") }
            return TarArchive.open(bytes, compression)
        }
        checkExtension(name)
        val payload = if (preview) source.readNBytesCompat(PREVIEW_LIMIT + 4) else readBounded(source, EDIT_LIMIT)
        val certificate = if (!preview) Certificates.open(name, payload, Compression.NONE) else null
        return certificate ?: decode(payload, encoding, preview)
    }

    private fun checkExtension(name: String) {
        if (name.lowercase().substringAfterLast('.', "txt") !in extensions) throw FileProblem("unsupported")
    }

    internal fun decode(
        payload: ByteArray, encoding: String?, preview: Boolean, compression: Compression = Compression.NONE
    ): TextFile {
        if (payload.size > EDIT_LIMIT && !preview) throw FileProblem("largeText")
        val bytes = if (preview && payload.size > PREVIEW_LIMIT) payload.copyOf(PREVIEW_LIMIT) else payload
        var charset = encoding ?: "UTF-8"
        var bom = false
        var skip = 0
        if (bytes.size >= 4 && ((bytes[0] == 0.toByte() && bytes[1] == 0.toByte() && bytes[2] == 0xfe.toByte() && bytes[3] == 0xff.toByte()) || (bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte() && bytes[2] == 0.toByte() && bytes[3] == 0.toByte()))) throw FileProblem("encoding")
        if (bytes.size >= 3 && bytes.take(3) == listOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte())) { charset = "UTF-8"; bom = true; skip = 3 }
        else if (bytes.size >= 2 && bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte()) { charset = "UTF-16LE"; bom = true; skip = 2 }
        else if (bytes.size >= 2 && bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte()) { charset = "UTF-16BE"; bom = true; skip = 2 }
        if (charset !in setOf("UTF-8", "UTF-16LE", "UTF-16BE", "windows-1256")) throw FileProblem("encoding")
        // ممكن المعاينة تقطع آخر حرف متعدد البايتات؛ بنشيل نهاية غير مكتملة فقط.
        var decoded: String? = null
        val attempts = if (preview && payload.size > PREVIEW_LIMIT) 4 else 1
        for (cut in 0 until attempts) {
            if (bytes.size - skip - cut < 0) break
            try {
                decoded = Charset.forName(charset).newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes, skip, bytes.size - skip - cut)).toString()
                break
            } catch (_: java.nio.charset.CharacterCodingException) { }
        }
        val text = decoded ?: throw FileProblem("encoding")
        checkText(text)
        val crlf = text.contains("\r\n")
        val remaining = text.replace("\r\n", "")
        val lf = remaining.contains('\n')
        val cr = remaining.contains('\r')
        val mixed = listOf(crlf, lf, cr).count { it } > 1
        val newline = when { mixed -> "MIXED"; crlf -> "CRLF"; cr -> "CR"; else -> "LF" }
        return TextFile(text.replace("\r\n", "\n").replace('\r', '\n'), charset, bom, newline, compression, preview || mixed)
    }

    fun encode(file: TextFile, text: String = file.text): ByteArray {
        if (file.preview) throw FileProblem("preview")
        if (file.derCertificate) {
            val bytes = Certificates.encode(text)
            return file.archive?.replace(bytes) ?: file.compression.pack(bytes)
        }
        val newline = when (file.newline) { "CRLF" -> "\r\n"; "CR" -> "\r"; else -> "\n" }
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n').replace("\n", newline)
        val raw = try {
            val buffer = Charset.forName(file.encoding).newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(normalized))
            ByteArray(buffer.remaining()).also { buffer.get(it) }
        } catch (_: java.nio.charset.CharacterCodingException) { throw FileProblem("lossy") }
        val prefix = if (!file.bom) byteArrayOf() else when (file.encoding) {
            "UTF-8" -> byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte())
            "UTF-16LE" -> byteArrayOf(0xff.toByte(), 0xfe.toByte())
            "UTF-16BE" -> byteArrayOf(0xfe.toByte(), 0xff.toByte())
            else -> byteArrayOf()
        }
        if (raw.size + prefix.size > EDIT_LIMIT) throw FileProblem("tooLarge")
        checkText(normalized)
        val bytes = prefix + raw
        return file.archive?.replace(bytes) ?: file.compression.pack(bytes)
    }

    private fun checkText(text: String) {
        if (text.any { it == '\u0000' || (it.code < 32 && it !in "\n\r\t\u000c") || it in '\u007f'..'\u009f' }) throw FileProblem("binary")
    }

    // محلل عضو واحد: يمنع الجزيب المتسلسل والذيل الخفي ويفحص الحجم وCRC.
    fun inflateSingle(bytes: ByteArray, limit: Int = INFLATE_LIMIT): ByteArray {
        try {
            var pos = 0
            fun u8(): Int { if (pos >= bytes.size) throw FileProblem("gzip"); return bytes[pos++].toInt() and 255 }
            fun u16(): Int = u8() or (u8() shl 8)
            if (u8() != 31 || u8() != 139 || u8() != 8) throw FileProblem("gzip")
            val flags = u8()
            if (flags and 224 != 0) throw FileProblem("gzip")
            repeat(6) { u8() }
            if (flags and 4 != 0) { val len = u16(); repeat(len) { u8() } }
            if (flags and 8 != 0) { while (u8() != 0) { } }
            if (flags and 16 != 0) { while (u8() != 0) { } }
            if (flags and 2 != 0) {
                val crc = CRC32().apply { update(bytes, 0, pos) }.value.toInt() and 65535
                if (u16() != crc) throw FileProblem("gzip")
            }
            val inflater = Inflater(true)
            val output = ByteArrayOutputStream()
            val trailer: Int
            try {
                inflater.setInput(bytes, pos, bytes.size - pos)
                val buffer = ByteArray(8192)
                while (!inflater.finished()) {
                    val count = inflater.inflate(buffer)
                    if (output.size().toLong() + count > limit) throw FileProblem("bomb")
                    if (count > 0) output.write(buffer, 0, count)
                    else if (!inflater.finished()) throw FileProblem("gzip")
                }
                trailer = bytes.size - inflater.remaining
            } finally { inflater.end() }
            if (trailer + 8 != bytes.size) throw FileProblem("gzip")
            fun u32(offset: Int): Long = (0..3).fold(0L) { acc, index -> acc or ((bytes[offset + index].toLong() and 255) shl (8 * index)) }
            val result = output.toByteArray()
            if (u32(trailer) != CRC32().apply { update(result) }.value || u32(trailer + 4) != result.size.toLong()) throw FileProblem("gzip")
            return result
        } catch (e: FileProblem) { throw e } catch (_: Exception) { throw FileProblem("gzip") }
    }

    private fun InputStream.readNBytesCompat(count: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (output.size() < count) {
            val n = read(buffer, 0, minOf(buffer.size, count - output.size()))
            if (n < 0) break
            if (n > 0) output.write(buffer, 0, n)
        }
        return output.toByteArray()
    }
}
