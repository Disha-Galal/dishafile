package com.disha.filekit

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.AtomicFile
import com.disha.filekit.core.*
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

class DocumentStore(private val context: Context) {
    data class Meta(val name: String, val size: Long, val writable: Boolean)
    private val resolver get() = context.contentResolver
    val recoveryDir = File(context.filesDir, "recovery").apply { mkdirs() }
    fun cleanTemporaryFiles(now: Long = System.currentTimeMillis()) {
        context.cacheDir.listFiles()?.filter { it.isDirectory && it.name.startsWith("sqlite-") }?.forEach { it.deleteRecursively() }
        File(context.cacheDir, "exports").listFiles()?.filter { now - it.lastModified() > 24 * 60 * 60 * 1000L }?.forEach { it.deleteRecursively() }
    }
    fun meta(uri: Uri): Meta {
        var name = "document.txt"
        var size = -1L
        var supportsWrite = false
        resolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = cursor.getString(it) ?: name }
                cursor.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !cursor.isNull(it) }?.let { size = cursor.getLong(it) }
                cursor.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS).takeIf { it >= 0 }?.let {
                    supportsWrite = cursor.getLong(it) and DocumentsContract.Document.FLAG_SUPPORTS_WRITE.toLong() != 0L
                }
            }
        }
        val permission = context.checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        return Meta(name, size, supportsWrite && permission)
    }
    fun persist(uri: Uri) {
        try { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        catch (_: SecurityException) { try { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: SecurityException) { } }
    }
    fun read(uri: Uri, name: String, encoding: String? = null, preview: Boolean = false): TextFile =
        (resolver.openInputStream(uri) ?: throw FileProblem("permission")).use { TextCodec.open(it, name, encoding, preview) }
    fun readDocument(uri: Uri, name: String, encoding: String?, preview: Boolean): FileContent =
        (resolver.openInputStream(uri) ?: throw FileProblem("permission")).use { TextCodec.openDocument(it, name, encoding, preview) }

    fun readFlow(uri: Uri, name: String): FlowDocument? =
        (resolver.openInputStream(uri) ?: throw FileProblem("permission")).buffered().use { input ->
            input.mark(32)
            val prefix = ByteArray(16)
            var count = 0
            while (count < prefix.size) { val n = input.read(prefix, count, prefix.size - count); if (n < 0) break; if (n > 0) count += n }
            input.reset()
            if (!FlowTnetstringParser.candidate(prefix.copyOf(count), name)) null
            else {
                val bytes = try { TextCodec.readBounded(input, FlowTnetstringParser.FILE_LIMIT) }
                    catch (e: FileProblem) { if (e.kind == "tooLarge") throw FileProblem("flowLimit") else throw e }
                FlowTnetstringParser.parse(bytes)
            }
        }
    fun digest(uri: Uri): String = (resolver.openInputStream(uri) ?: throw FileProblem("permission")).use {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val count = it.read(buffer)
            if (count < 0) break
            total += count
            if (total > TextCodec.SOURCE_LIMIT) throw FileProblem("tooLarge")
            digest.update(buffer, 0, count)
        }
        digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }
    fun hash(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    fun writeNew(uri: Uri, bytes: ByteArray) {
        // مزود غير ملتزم قد يرجع مستندا موجودا من نافذة الإنشاء؛ نرفض استبداله ضمنيا.
        (resolver.openInputStream(uri) ?: throw FileProblem("permission")).use { if (it.read() != -1) throw FileProblem("exists") }
        write(uri, bytes)
    }
    fun write(uri: Uri, bytes: ByteArray) {
        // وضع wt مطلوب لعدم ترك ذيل من الملف القديم؛ الفشل لا يتحول تلقائيا لوضع أضعف.
        (resolver.openOutputStream(uri, "wt") ?: throw FileProblem("readOnly")).use { it.write(bytes); it.flush() }
        if (digest(uri) != hash(bytes)) throw FileProblem("verify")
    }
    fun backup(uri: Uri, name: String, expectedHash: String, encoding: String, member: TarMember? = null) {
        val bytes = (resolver.openInputStream(uri) ?: throw FileProblem("permission")).use { TextCodec.readBounded(it, TextCodec.SOURCE_LIMIT) }
        if (hash(bytes) != expectedHash) throw FileProblem("conflict")
        val id = "original-${System.currentTimeMillis()}"
        atomic(File(recoveryDir, "$id.bin"), bytes)
        val meta = JSONObject().put("name", name).put("encoding", encoding)
        if (member != null) meta.put("member", member.index).put("section", member.packageName)
        atomic(File(recoveryDir, "$id.meta"), meta.toString().toByteArray())
    }
    fun draft(id: String, name: String, file: TextFile) {
        val json = JSONObject().put("name", name).put("text", file.text).put("encoding", file.encoding)
            .put("bom", file.bom).put("newline", file.newline).put("compression", file.compression.name)
            .put("derCertificate", file.derCertificate)
        file.archive?.let { member ->
            val snapshot = File(recoveryDir, "$id.archive")
            if (!snapshot.isFile) atomic(snapshot, member.archive::writeOriginal)
            json.put("member", member.index).put("section", member.packageName)
        }
        atomic(File(recoveryDir, "$id.json"), json.toString().toByteArray(Charsets.UTF_8))
    }

    fun readDraft(file: File): Pair<String, TextFile> {
        val json = JSONObject(file.readText(Charsets.UTF_8))
        val compression = if (json.has("compression")) Compression.valueOf(json.getString("compression"))
            else if (json.optBoolean("gzip")) Compression.GZIP else Compression.NONE
        val member = if (json.has("member")) {
            val bytes = File(recoveryDir, "${file.nameWithoutExtension}.archive").inputStream().use {
                TextCodec.readBounded(it, TextCodec.SOURCE_LIMIT)
            }
            val archive = if (json.has("section")) openSection(DebArchive.open(bytes), json)
                else TarArchive.open(bytes, compression)
            archive.members.getOrNull(json.getInt("member")) ?: throw FileProblem("archive")
        } else null
        return json.getString("name") to TextFile(
            json.getString("text"), json.getString("encoding"), json.getBoolean("bom"),
            json.getString("newline"), compression, archive = member, derCertificate = json.optBoolean("derCertificate")
        )
    }

    fun readBackup(file: File): Pair<String, TextFile> {
        val json = JSONObject(file.readText(Charsets.UTF_8))
        val name = json.getString("name")
        val encoding = json.optString("encoding", "UTF-8")
        val content = File(recoveryDir, "${file.nameWithoutExtension}.bin").inputStream().use {
            TextCodec.openDocument(it, name, encoding)
        }
        val text = when (content) {
            is TextFile -> content
            is TarArchive -> openBackupMember(content, json, encoding)
            is DebArchive -> openBackupMember(openSection(content, json), json, encoding)
        }
        return name to text
    }

    private fun openSection(deb: DebArchive, json: JSONObject): TarArchive =
        (deb.sections.firstOrNull { it.name == json.optString("section") } ?: throw FileProblem("deb")).open()

    private fun openBackupMember(archive: TarArchive, json: JSONObject, encoding: String): TextFile =
        (archive.members.getOrNull(json.optInt("member", -1)) ?: throw FileProblem("archive")).open(encoding)

    private fun atomic(file: File, bytes: ByteArray) = atomic(file) { it.write(bytes) }

    private fun atomic(file: File, write: (java.io.OutputStream) -> Unit) {
        val atomic = AtomicFile(file)
        val stream = atomic.startWrite()
        try { write(stream); atomic.finishWrite(stream) }
        catch (e: Exception) { atomic.failWrite(stream); throw e }
    }
}
