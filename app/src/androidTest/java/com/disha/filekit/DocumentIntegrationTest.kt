package com.disha.filekit

import android.content.Intent
import android.provider.DocumentsContract
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.disha.filekit.core.DebArchive
import com.disha.filekit.core.FileProblem
import com.disha.filekit.core.TextCodec
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class DocumentIntegrationTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private fun grant(uri: android.net.Uri): android.net.Uri {
        // عملية الاختبارات بتشتغل بهوية التطبيق؛ منح الصلاحية لازم يحصل من مالك المزود نفسه.
        if (context.checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED) return uri
        context.startActivity(Intent().setClassName("com.disha.filekit.test", "com.disha.filekit.GrantTestUriActivity")
            .putExtra("uri", uri.toString()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val end = System.currentTimeMillis() + 10000
        while (System.currentTimeMillis() < end) {
            if (context.checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED) return uri
            Thread.sleep(100)
        }
        throw AssertionError("Test provider did not grant URI: $uri")
    }
    private fun uri(id: String) = grant(DocumentsContract.buildDocumentUri("com.disha.filekit.test.documents", id))
    @Test fun contentUriRoundTripTruncatesAndReadOnlyProviderIsDetected() {
        val store=DocumentStore(context)
        val source=uri("sample.json")
        val root=uri("root")
        val created=DocumentsContract.createDocument(context.contentResolver,root,"application/json","copy.json")!!
        grant(created)
        val original=store.read(source,"sample.json")
        assertEquals("CRLF",original.newline)
        store.writeNew(created,TextCodec.encode(original))
        try { store.writeNew(created,"unexpected".toByteArray()); fail("Existing documents must not be replaced implicitly") }
        catch (e: FileProblem) { assertEquals("exists",e.kind) }
        assertEquals(original.text,store.read(created,"copy.json").text)
        store.write(created,"{}".toByteArray())
        assertEquals("{}",store.read(created,"copy.json").text)
        val readOnly=uri("readonly.txt")
        assertFalse(store.meta(readOnly).writable)
        assertEquals("read-only عربي",store.read(readOnly,"readonly.txt").text)
        for (name in listOf("readonly.php", "readonly.phtml", "readonly.ts", "readonly.kt", "readonly.toml", "readonly.svg", "readonly.ndjson")) {
            assertEquals("read-only عربي",store.read(readOnly,name).text)
            assertFalse(store.meta(readOnly).writable)
        }
    }
    @Test fun readOnlyDebSupportsVerifiedCopyAndDraftRecovery() {
        val store = DocumentStore(context)
        val source = uri("readonly.deb")
        assertFalse(store.meta(source).writable)
        val original = store.digest(source)
        val deb = store.readDocument(source, "readonly.deb", null, false) as DebArchive
        val text = deb.sections.last().open().members.single().open()
        assertEquals("filekit fixture\n", text.text)
        assertTrue(text.bom)
        assertEquals("CRLF", text.newline)
        val id = java.util.UUID.randomUUID().toString()
        store.draft(id, "readonly.deb", text.copy(text = "تحرير 😀\n"))
        val recovered = store.readDraft(java.io.File(store.recoveryDir, "$id.json")).second
        val copy = DocumentsContract.createDocument(context.contentResolver, uri("root"), "application/vnd.debian.binary-package", "copy.deb")!!
        grant(copy)
        store.writeNew(copy, TextCodec.encode(recovered))
        val edited = store.readDocument(copy, "copy.deb", null, false) as DebArchive
        val updated = edited.sections.last().open().members.single().open()
        assertEquals("تحرير 😀\n", updated.text)
        assertEquals(text.newline, updated.newline)
        assertTrue(updated.bom)
        assertEquals(original, store.digest(source))
    }

    @Test fun backupBeforeOverwriteAndConflictDetection() {
        val store=DocumentStore(context)
        val source=uri("sample.json")
        val hash=store.digest(source)
        store.backup(source,"sample.json",hash,"UTF-8")
        assertTrue(store.recoveryDir.listFiles()!!.any { it.extension=="bin" })
        try { store.backup(source,"sample.json","wrong-hash","UTF-8"); fail("Expected conflict") }
        catch(e:FileProblem){assertEquals("conflict",e.kind)}
        assertEquals(hash,store.digest(source))
    }
    @Test fun actionViewLoadsContentUriThroughNativeLayer() {
        val source=uri("sample.json")
        val intent=Intent(context,MainActivity::class.java).setAction(Intent.ACTION_VIEW).setDataAndType(source,"application/json")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            val end=System.currentTimeMillis()+20000
            var loaded=false
            while(System.currentTimeMillis()<end){
                val latch=CountDownLatch(1)
                scenario.onActivity { activity -> activity.web.evaluateJavascript("Boolean(window.Disha && Disha.snapshot() && Disha.snapshot().text.includes('أهلا'))") { result -> loaded=result=="true";latch.countDown() } }
                assertTrue(latch.await(5,TimeUnit.SECONDS))
                if(loaded) break
                Thread.sleep(200)
            }
            assertTrue("ACTION_VIEW content URI must load Arabic text",loaded)
        }
    }
    private fun waitForScript(scenario: ActivityScenario<MainActivity>, script: String): Boolean {
        val end = System.currentTimeMillis() + 20000
        while (System.currentTimeMillis() < end) {
            val latch = CountDownLatch(1)
            var result = false
            scenario.onActivity { activity -> activity.web.evaluateJavascript(script) { result = it == "true"; latch.countDown() } }
            assertTrue(latch.await(5, TimeUnit.SECONDS))
            if (result) return true
            Thread.sleep(150)
        }
        return false
    }
    @Test fun extensionlessFlowsOpenWithInlineValuesAndCannotOverwriteOriginal() {
        val source = uri("flows (2)")
        val store = DocumentStore(context)
        val original = store.digest(source)
        assertFalse(store.meta(source).writable)
        val intent = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setDataAndType(source, "application/octet-stream")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            assertTrue("SAF Flow must show actual values automatically", waitForScript(scenario,
                "Boolean(document.querySelectorAll('.flow-summary').length===4 && document.querySelector('#flowRows').textContent.includes('demo@example.test') && document.querySelector('#flowRows').textContent.includes('sample123'))"))
            assertTrue(waitForScript(scenario, "Boolean(document.querySelector('#workspace').hidden && Disha.snapshot()===null)"))
            scenario.onActivity { activity -> activity.web.evaluateJavascript("Native.postMessage(JSON.stringify({action:'save'}));Native.postMessage(JSON.stringify({action:'saveAs'}));Native.postMessage(JSON.stringify({action:'home'}));", null) }
            assertTrue(waitForScript(scenario, "Boolean(!document.querySelector('#home').hidden && document.querySelector('#flowRows').textContent==='')"))
        }
        assertEquals("Opening/closing Flow must preserve bytes", original, store.digest(source))
    }

}
