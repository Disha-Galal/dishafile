package com.disha.filekit.core

import com.github.luben.zstd.ZstdInputStream
import com.github.luben.zstd.ZstdOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.tukaani.xz.LZMAInputStream
import org.tukaani.xz.LZMAOutputStream
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.MemoryLimitException
import org.tukaani.xz.XZ as XzFormat
import org.tukaani.xz.XZInputStream
import org.tukaani.xz.XZOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPOutputStream

enum class Compression(val suffix: String, val mimeType: String, val error: String) {
    NONE("", "text/plain", "unsupported"),
    GZIP(".gz", "application/gzip", "gzip"),
    XZ(".xz", "application/x-xz", "xz"),
    ZSTD(".zst", "application/zstd", "deb"),
    BZIP2(".bz2", "application/x-bzip2", "deb"),
    LZMA(".lzma", "application/x-lzma", "deb");

    val label get() = if (this == NONE) "" else name

    fun unpack(bytes: ByteArray): ByteArray = when (this) {
        NONE -> bytes
        GZIP -> TextCodec.inflateSingle(bytes)
        else -> try {
            val source = bytes.inputStream()
            val stream = when (this) {
                XZ -> XZInputStream(source, 32 * 1024)
                ZSTD -> ZstdInputStream(source).setLongMax(25)
                BZIP2 -> BZip2CompressorInputStream(source, true)
                LZMA -> LZMAInputStream(source, 32 * 1024)
                else -> error("No decompression stream")
            }
            val payload = stream.use { TextCodec.readBounded(it, TextCodec.INFLATE_LIMIT) }
            if (source.available() != 0) throw IOException("Trailing compressed bytes")
            payload
        } catch (_: MemoryLimitException) {
            throw FileProblem("xzMemory")
        } catch (_: FileProblem) {
            throw FileProblem("bomb")
        } catch (_: IOException) {
            throw FileProblem(error)
        }
    }

    fun pack(bytes: ByteArray): ByteArray {
        if (this == NONE) return bytes
        val output = ByteArrayOutputStream()
        val stream = when (this) {
            GZIP -> GZIPOutputStream(output)
            XZ -> XZOutputStream(output, LZMA2Options(1), XzFormat.CHECK_CRC64)
            ZSTD -> ZstdOutputStream(output).setChecksum(true)
            BZIP2 -> BZip2CompressorOutputStream(output)
            LZMA -> LZMAOutputStream(output, LZMA2Options(1), bytes.size.toLong())
            NONE -> error("No compression stream")
        }
        stream.use { it.write(bytes) }
        return output.toByteArray()
    }

    companion object {
        fun named(name: String): Compression = when {
            name.endsWith(".gz", true) || name.endsWith(".tgz", true) -> GZIP
            name.endsWith(".xz", true) || name.endsWith(".txz", true) -> XZ
            else -> NONE
        }

        internal fun detect(prefix: ByteArray): Compression = when {
            prefix.size >= 2 && prefix[0] == 31.toByte() && prefix[1] == 139.toByte() -> GZIP
            prefix.size >= XzFormat.HEADER_MAGIC.size && XzFormat.HEADER_MAGIC.indices.all { prefix[it] == XzFormat.HEADER_MAGIC[it] } -> XZ
            else -> NONE
        }
    }
}
