package com.disha.filekit

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.*
import android.net.Uri
import android.os.Bundle
import android.webkit.*
import android.widget.EditText
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.IntentCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.disha.filekit.core.*
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.Future

class MainActivity : ComponentActivity() {
    lateinit var web: WebView
        private set
    private lateinit var store: DocumentStore
    private lateinit var ai: AiController
    private val io = Executors.newSingleThreadExecutor()
    private val prefs by lazy { getSharedPreferences("ui", MODE_PRIVATE) }
    private var ready = false
    private var busy = false
    private var pendingIntent: Intent? = null
    private var current: Session? = null
    private data class DatabaseSession(val id: String, val name: String, val snapshot: DatabaseStore.Snapshot)
    private var databaseSession: DatabaseSession? = null
    private var pendingSave: Pair<Session, ByteArray>? = null
    private data class FlowSession(val id: String, val name: String, val uri: Uri, val document: FlowDocument)
    private var flowSession: FlowSession? = null
    private var flowExport: Pair<Uri, ByteArray>? = null
    private var flowTask: Future<*>? = null
    private var flowGeneration = 0
    private val flowCache = linkedMapOf<Int, FlowDetail>()
    private val createFlowExport = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val export = flowExport
        flowExport = null
        if (uri != null && export != null) {
            if (uri == export.first) error(FileProblem("flowReadOnly"))
            else background({ store.writeNew(uri, export.second) }) { notice(tr("اتصدرت نسخة JSON واتراجعت.", "Exported and verified a new JSON copy.")) }
        }
    }
    private var lang = "ar"
    private data class Session(val id: String, var name: String, var file: TextFile, var uri: Uri? = null, var writable: Boolean = false, var hash: String = "", var savedText: String = "\u0000")
    private data class ArchiveSource(val name: String, val uri: Uri, val writable: Boolean, val hash: String)
    private data class ArchiveSelection(val source: ArchiveSource, val content: FileContent)
    private val openDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { store.persist(uri); loadUri(uri) }
    }
    private val createDocument = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val save = pendingSave
        pendingSave = null
        if (uri != null && save != null) writeCopy(uri, save.first, save.second)
    }
    private fun tr(ar: String, en: String) = if (lang == "en") en else ar

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        store = DocumentStore(this)
        io.execute { store.cleanTemporaryFiles() }
        ai = AiController(this, ::emit) { lang == "en" }
        lang = prefs.getString("lang", "ar") ?: "ar"
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        val root = FrameLayout(this).apply { setBackgroundColor(android.graphics.Color.rgb(9, 13, 20)) }
        web = WebView(this)
        root.addView(web, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            cacheMode = WebSettings.LOAD_NO_CACHE
        }
        CookieManager.getInstance().setAcceptCookie(false)
        val loader = WebViewAssetLoader.Builder().addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this)).build()
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                val uri = request.url
                if (uri.scheme == "https" && uri.host == HOST && uri.path?.startsWith("/assets/editor/") == true)
                    loader.shouldInterceptRequest(uri)?.let { return it }
                return WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(byteArrayOf()))
            }
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                AlertDialog.Builder(this@MainActivity).setMessage(tr("المحرر اتوقف. افتح التطبيق تاني واسترجع آخر مسودة.", "Editor stopped. Reopen the app and recover the last draft.")).setPositiveButton("OK") { _, _ -> finish() }.show()
                return true
            }
        }
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            AlertDialog.Builder(this).setMessage(tr("حدّث Android System WebView لتشغيل المحرر الآمن.", "Update Android System WebView to use the secure editor.")).setPositiveButton("OK") { _, _ -> finish() }.setCancelable(false).show()
            return
        }
        // الجسر متاح للأصل المحلي والإطار الرئيسي فقط؛ نص الملف لا يدخل HTML أبدا.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) WebViewCompat.addWebMessageListener(web, "Native", setOf(ORIGIN)) { _, message, source, main, _ ->
            if (main && source.toString() == ORIGIN) {
                val data = message.data
                if (data != null && data.length <= 64 * 1024 * 1024) {
                    try { route(JSONObject(data)) } catch (e: Exception) { error(e) }
                }
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (busy) return
                web.evaluateJavascript("JSON.stringify(window.Disha.snapshot())") { value ->
                    try { val raw = JSONTokener(value).nextValue(); if (raw is String && raw != "null") updateSnapshot(JSONObject(raw)) } catch (_: Exception) { }
                    guard { if (current == null && flowSession == null && databaseSession == null) finish() else showHome() }
                }
            }
        })
        pendingIntent = if (savedInstanceState == null) intent else null
        web.loadUrl("$ORIGIN/assets/editor/index.html")
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent); setIntent(intent)
        if (!ready) { pendingIntent = intent; return }
        web.evaluateJavascript("JSON.stringify(window.Disha.snapshot())") { value ->
            try { val raw = JSONTokener(value).nextValue(); if (raw is String && raw != "null") updateSnapshot(JSONObject(raw)) } catch (_: Exception) { }
            if (!busy) handleIntent(intent) else notice(tr("استنى العملية الحالية تخلص وبعدين افتح الملف.", "Wait for the current operation, then open the file."))
        }
    }
    override fun onPause() { if (ready) emit(JSONObject().put("type", "flush")); super.onPause() }
    override fun onDestroy() { clearDatabase(); ai.destroy(); web.destroy(); io.shutdown(); super.onDestroy() }

    private fun emit(message: JSONObject) {
        if (isDestroyed || !ready) return
        // JSON.quote يحافظ على النص كبيانات حتى لو احتوى على </script> أو أوامر جافاسكربت.
        web.evaluateJavascript("window.Disha.receive(JSON.parse(${JSONObject.quote(message.toString())}))", null)
    }
    private fun notice(text: String) = emit(JSONObject().put("type", "notice").put("text", text))
    private fun setBusy(value: Boolean) { busy = value; emit(JSONObject().put("type", "busy").put("value", value)) }
    private fun <T> background(task: () -> T, done: (T) -> Unit) {
        setBusy(true)
        io.execute {
            val result = runCatching(task)
            runOnUiThread { if (!isDestroyed) { setBusy(false); result.fold(done, ::error) } }
        }
    }
    private fun route(message: JSONObject) {
        val action = message.optString("action")
        if (action == "ready") {
            ready = true
            emit(JSONObject().put("type", "settings").put("lang", lang).put("dark", prefs.getBoolean("dark", true)).put("wrap", prefs.getBoolean("wrap", true)).put("fontSize", prefs.getInt("fontSize", 15)).put("controlsCollapsed", prefs.getBoolean("controlsCollapsed", false)))
            recentList()
            pendingIntent?.let { pendingIntent = null; handleIntent(it) }
            return
        }
        if (action == "settings") {
            lang = if (message.optString("lang") == "en") "en" else "ar"
            prefs.edit().putString("lang", lang).putBoolean("dark", message.optBoolean("dark", true)).putBoolean("wrap", message.optBoolean("wrap", true)).putInt("fontSize", message.optInt("fontSize", 15).coerceIn(11, 32)).putBoolean("controlsCollapsed", message.optBoolean("controlsCollapsed", false)).apply()
            return
        }
        if (action == "aiCancel") { ai.cancel(); return }
        if (busy && action != "draft") return
        if (message.has("docId")) updateSnapshot(message)
        when (action) {
            "aiSettings" -> ai.configure()
            "aiRequest" -> if (current?.id == message.optString("docId")) ai.request(message)
            "open" -> guard { openDocument.launch(arrayOf("*/*")) }
            "new" -> guard { newFile() }
            "home" -> guard { showHome() }
            "recent" -> guard { val uri = Uri.parse(message.getString("uri")); if (uri.scheme == "content") loadUri(uri) }
            "recover" -> guard { recover() }
            "archiveEntries" -> current?.takeIf { it.file.archive != null }?.uri?.let { uri ->
                guard { loadUri(uri) }
            }
            "databasePage" -> databaseSession?.takeIf { it.id == message.optString("databaseId") }?.let { session ->
                val table = message.optString("table")
                val offset = message.optInt("offset", -1)
                background({ session.snapshot.page(table, offset) }) { page ->
                    if (databaseSession?.id == session.id) emit(page.put("type", "databasePage").put("databaseId", session.id))
                }
            }
            "flowDetail" -> flowSession?.takeIf { it.id == message.optString("flowId") }?.let { session ->
                val index = message.optInt("index", -1)
                if (index in session.document.summaries.indices) {
                    cancelFlowDetail()
                    val generation = flowGeneration
                    val cached = flowCache[index]
                    flowTask = io.submit {
                        val result = runCatching {
                            val detail = cached ?: session.document.detail(index)
                            detail to detailJson(detail).put("type", "flowDetail").put("flowId", session.id)
                        }
                        runOnUiThread {
                            if (!isDestroyed && flowSession?.id == session.id && generation == flowGeneration) result.fold({ (detail, json) ->
                                if (flowCache.size >= 2) flowCache.remove(flowCache.keys.first())
                                flowCache[index] = detail
                                emit(json)
                            }, ::error)
                        }
                    }
                }
            }
            "flowExport" -> flowSession?.takeIf { it.id == message.optString("flowId") }?.let { session ->
                val index = message.optInt("index", -1)
                if (index in session.document.summaries.indices) background({
                    val json = detailJson(session.document.detail(index)).put("name", session.name)
                        .put("credit", "This project By Gogo & Disha ®").put("scope", "Selected flow; bounded decoded rows and previews, not a lossless flow dump")
                    json.toString(2).toByteArray(Charsets.UTF_8).also { if (it.size > TextCodec.EDIT_LIMIT) throw FileProblem("tooLarge") }
                }) { bytes -> flowExport = session.uri to bytes; createFlowExport.launch("${safeName(session.name)}-flow-${index + 1}.json") }
            }
            "draft" -> Unit
            "copy" -> (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Disha FileKit", message.getString("text")))
            "save" -> current?.takeUnless { it.file.preview }?.let { save(it.copy()) }
            "saveAs" -> current?.takeUnless { it.file.preview }?.let { saveAs(it.copy()) }
            "share" -> current?.takeUnless { it.file.preview }?.let { share(it.copy()) }
            "encoding" -> chooseEncoding()
        }
    }
    private fun updateSnapshot(message: JSONObject) {
        val session = current ?: return
        if (session.id != message.optString("docId") || session.file.preview || !message.has("text")) return
        val text = message.getString("text")
        if (text.length > TextCodec.EDIT_LIMIT) throw FileProblem("tooLarge")
        session.file = session.file.copy(text = text)
        if (text != session.savedText) {
            val copy = session.copy()
            io.execute { try { store.draft(copy.id, copy.name, copy.file) } catch (_: Exception) { runOnUiThread { notice(tr("المسودة ما اتحفظتش؛ راجع المساحة واحفظ نسخة.", "Draft failed; check free space and Save As.")) } } }
        }
    }
    private fun guard(next: () -> Unit) {
        val session = current
        if (session != null && !session.file.preview && session.file.text != session.savedText) {
            AlertDialog.Builder(this).setMessage(tr("في تعديلات مش محفوظة. تكمل وتسيبها كمسودة استرجاع؟", "Unsaved changes. Continue and keep a recovery draft?"))
                .setNegativeButton(tr("إلغاء", "Cancel"), null).setPositiveButton(tr("حفظ مسودة ومتابعة", "Keep draft & continue")) { _, _ ->
                    background({ store.draft(session.id, session.name, session.file) }) { next() }
                }.show()
        } else next()
    }
    private fun showHome() { clearDatabase(); clearFlow(); current = null; emit(JSONObject().put("type", "home")); recentList() }
    private fun newFile() {
        val input = EditText(this).apply { setText("untitled.txt"); selectAll(); isSingleLine = true }
        AlertDialog.Builder(this).setTitle(tr("اسم الملف (مثال: notes.md)", "Filename (e.g. notes.md)" )).setView(input)
            .setNegativeButton(tr("إلغاء", "Cancel"), null).setPositiveButton(tr("إنشاء", "Create")) { _, _ ->
                val name = safeName(input.text.toString())
                try { display(Session(UUID.randomUUID().toString(), name, TextCodec.newText(name))) }
                catch (e: FileProblem) { error(e) }
            }.show()
    }
    private fun loadUri(uri: Uri, encoding: String? = null, preview: Boolean = false) {
        if (uri.scheme != "content") { error(FileProblem("permission")); return }
        cancelFlowDetail()
        setBusy(true)
        io.execute {
            val result = runCatching {
                val meta = store.meta(uri)
                val database = DatabaseStore(this).open(uri, meta.name)
                if (database != null) return@runCatching DatabaseSession(UUID.randomUUID().toString(), meta.name, database)
                val flow = store.readFlow(uri, meta.name)
                if (flow != null) return@runCatching FlowSession(UUID.randomUUID().toString(), meta.name, uri, flow)
                val before = if (preview) "" else store.digest(uri)
                val content = store.readDocument(uri, meta.name, encoding, preview)
                if (!preview && before != store.digest(uri)) throw FileProblem("conflict")
                when (content) {
                    is TextFile -> Session(UUID.randomUUID().toString(), meta.name, content, uri, meta.writable, before, content.text)
                    else -> ArchiveSelection(ArchiveSource(meta.name, uri, meta.writable && !preview, before), content)
                }
            }
            runOnUiThread {
                if (isDestroyed) { (result.getOrNull() as? DatabaseSession)?.snapshot?.close(); return@runOnUiThread }
                setBusy(false)
                result.fold({ loaded ->
                    when (loaded) {
                        is DatabaseSession -> { displayDatabase(loaded); addRecent(uri, loaded.name) }
                        is FlowSession -> { displayFlow(loaded); addRecent(uri, loaded.name) }
                        is Session -> { display(loaded); addRecent(uri, loaded.name) }
                        is ArchiveSelection -> showArchive(loaded.source, loaded.content)
                        else -> error(FileProblem("io"))
                    }
                }, { e -> offerOpenOptions(e, encoding, preview) { charset, partial -> loadUri(uri, charset, partial) } })
            }
        }
    }

    private fun showArchive(source: ArchiveSource, content: FileContent) {
        when (content) {
            is TarArchive -> {
                if (content.members.isEmpty()) { error(FileProblem("archiveEmpty")); return }
                val labels = content.members.map { it.name }.toTypedArray()
                val title = content.debSection?.name ?: source.name
                AlertDialog.Builder(this).setTitle(title).setItems(labels) { _, index ->
                    loadMember(source, content.members[index])
                }.setNegativeButton(tr("إلغاء", "Cancel"), null).show()
            }
            is DebArchive -> AlertDialog.Builder(this).setTitle(source.name)
                .setItems(content.sections.map { it.name }.toTypedArray()) { _, index ->
                    background({ content.sections[index].open() }) { showArchive(source, it) }
                }.setNegativeButton(tr("إلغاء", "Cancel"), null).show()
            is TextFile -> error(FileProblem("archive"))
        }
    }

    private fun loadMember(source: ArchiveSource, member: TarMember, encoding: String? = null, preview: Boolean = false) {
        setBusy(true)
        io.execute {
            val result = runCatching { member.open(encoding, preview) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                setBusy(false)
                result.fold({ file ->
                    display(Session(UUID.randomUUID().toString(), source.name, file, source.uri, source.writable, source.hash, file.text))
                    addRecent(source.uri, source.name)
                }, { e -> offerOpenOptions(e, encoding, preview) { charset, partial -> loadMember(source, member, charset, partial) } })
            }
        }
    }

    private fun offerOpenOptions(
        e: Throwable, encoding: String?, preview: Boolean, open: (String?, Boolean) -> Unit
    ) {
        when {
            (e as? FileProblem)?.kind == "encoding" && encoding == null -> AlertDialog.Builder(this)
                .setMessage(tr("الترميز مش UTF-8 صالح. تفتحه صراحة بـ Windows-1256؟ راجع الحروف قبل الحفظ.", "Open with Windows-1256? Review the decoded text before saving."))
                .setNegativeButton(tr("إلغاء", "Cancel"), null)
                .setPositiveButton("Windows-1256") { _, _ -> open("windows-1256", preview) }.show()
            (e as? FileProblem)?.kind in setOf("tooLarge", "largeText") && !preview -> AlertDialog.Builder(this)
                .setMessage(tr("الملف أكبر من 8 MiB. افتح أول 256 KiB للقراءة فقط؟", "File exceeds 8 MiB. Open a read-only 256 KiB preview?"))
                .setNegativeButton(tr("إلغاء", "Cancel"), null)
                .setPositiveButton(tr("معاينة", "Preview")) { _, _ -> open(encoding, true) }.show()
            else -> error(e)
        }
    }
    private fun cancelFlowDetail() { flowGeneration++; flowTask?.cancel(true); flowTask = null }
    private fun clearFlow() { cancelFlowDetail(); flowSession = null; flowCache.clear(); flowExport = null }
    private fun clearDatabase() {
        val old = databaseSession
        databaseSession = null
        if (old != null) io.execute { old.snapshot.close() }
    }
    private fun displayDatabase(session: DatabaseSession) {
        clearDatabase(); clearFlow(); current = null; databaseSession = session
        emit(JSONObject().put("type", "databaseLoad").put("databaseId", session.id).put("name", session.name)
            .put("tables", JSONArray(session.snapshot.tables)))
    }
    private fun displayFlow(session: FlowSession) {
        clearDatabase(); clearFlow(); current = null; flowSession = session
        val summaries = JSONArray()
        session.document.summaries.forEach { item -> summaries.put(JSONObject().put("index", item.index).put("type", item.type)
            .put("method", item.method).put("host", item.host).put("path", item.path).put("status", item.status)
            .put("requestBytes", item.requestBytes).put("responseBytes", item.responseBytes).put("timestamp", item.timestamp)) }
        emit(JSONObject().put("type", "flowLoad").put("flowId", session.id).put("name", session.name)
            .put("size", session.document.sourceSize).put("summaries", summaries))
    }
    private fun detailJson(detail: FlowDetail): JSONObject {
        fun rows(items: List<FlowRow>): JSONArray = JSONArray().also { output -> items.forEach { row ->
            output.put(JSONObject().put("section", row.section).put("group", row.group).put("key", row.key).put("value", row.value)
                .put("source", row.source).put("sensitive", row.sensitive).put("type", row.type))
        } }
        return JSONObject().put("index", detail.index).put("rows", rows(detail.rows)).put("extracted", rows(detail.extracted)).put("notices", JSONArray(detail.notices))
    }
    private fun display(session: Session) {
        clearDatabase(); clearFlow()
        current = session
        val file = session.file
        emit(editorDocument("load", session, session.name, session.uri)
            .put("preview", file.preview).put("dirty", file.text != session.savedText))
        if (file.newline == "MIXED") notice(tr("نهايات السطور مختلطة؛ الملف للقراءة فقط عشان نحافظ عليه.", "Mixed line endings: read-only to preserve the original bytes."))
        if (file.archive?.archive?.canEdit() == false) notice(tr("الحزمة فيها بيانات إضافية، وتفتح للقراءة فقط.", "This package has extra metadata and opens read-only."))
    }

    private fun editorDocument(type: String, session: Session, name: String, uri: Uri?): JSONObject {
        val file = session.file
        val member = file.archive
        return JSONObject().put("type", type).put("docId", session.id).put("name", member?.name ?: name)
            .put("text", file.text).put("encoding", file.encoding).put("newline", file.newline).put("bom", file.bom)
            .put("compression", file.compression.label).put("derCertificate", file.derCertificate)
            .put("container", if (member == null) "" else listOfNotNull(name, member.packageName).joinToString(" · "))
            .put("canBrowseArchive", member != null && uri != null)
    }

    private fun outputName(session: Session): String {
        val name = session.name
        val file = session.file
        return when {
            file.archive?.packageName != null && !DebArchive.named(name) -> "$name.deb"
            file.archive?.packageName != null -> name
            file.compression != Compression.NONE && Compression.named(name) != file.compression -> name + file.compression.suffix
            file.archive != null && file.compression == Compression.NONE && !TarArchive.named(name) -> "$name.tar"
            else -> name
        }
    }

    private fun save(session: Session) {
        if (session.uri == null) { saveAs(session); return }
        if (!session.writable) {
            AlertDialog.Builder(this).setMessage(tr("المصدر للقراءة فقط. احفظ نسخة جديدة.", "This provider is read-only. Save a new copy."))
                .setNegativeButton(tr("إلغاء", "Cancel"), null).setPositiveButton(tr("حفظ باسم", "Save As")) { _, _ -> saveAs(session) }.show()
            return
        }
        val target = session.file.archive?.let { "${session.name} · ${it.name}" } ?: session.name
        val compression = session.file.compression.label
        val operation = when {
            session.file.archive != null -> tr("هتتحدّث محتويات الأرشيف.", "The archive will be updated.")
            compression.isNotEmpty() -> tr("هيُعاد الضغط بـ $compression.", "The file will be recompressed with $compression.")
            else -> ""
        }
        AlertDialog.Builder(this).setMessage(tr(
            "تأكيد استبدال $target؟ $operation هنحتفظ بالمسودة ونسخة من الأصل. مزود الملفات ممكن ما يدعمش الحفظ الذري.",
            "Replace $target? $operation A draft and original backup will be kept. Providers may not support atomic writes."
        ))
            .setNegativeButton(tr("إلغاء", "Cancel"), null).setPositiveButton(tr("استبدال", "Replace")) { _, _ ->
                background({
                    val bytes = TextCodec.encode(session.file)
                    store.draft(session.id, session.name, session.file)
                    store.backup(session.uri!!, session.name, session.hash, session.file.encoding, session.file.archive)
                    store.write(session.uri!!, bytes)
                    store.hash(bytes)
                }) { hash -> saved(session, session.uri!!, session.name, hash, true) }
            }.show()
    }
    private fun saveAs(session: Session) {
        background({ TextCodec.encode(session.file) }) { bytes ->
            pendingSave = session to bytes
            createDocument.launch(outputName(session))
        }
    }
    private fun writeCopy(uri: Uri, session: Session, bytes: ByteArray) {
        if (uri == session.uri || uri == current?.uri) { error(FileProblem("exists")); return }
        background({
            store.draft(session.id, session.name, session.file)
            store.writeNew(uri, bytes)
            store.persist(uri)
            store.meta(uri) to store.hash(bytes)
        }) { (meta, hash) -> saved(session, uri, meta.name, hash, meta.writable) }
    }
    private fun saved(session: Session, uri: Uri, name: String, hash: String, writable: Boolean) {
        current?.takeIf { it.id == session.id }?.let {
            it.uri = uri; it.name = name; it.hash = hash; it.writable = writable; it.savedText = session.file.text; it.file = session.file.copy(text = it.file.text)
        }
        emit(editorDocument("saved", session, name, uri))
        notice(tr("اتحفظ واتراجع. نسخة الاسترجاع لسه موجودة.", "Saved and verified. Recovery copy retained."))
        addRecent(uri, name)
    }
    private fun share(session: Session) {
        background({
            store.draft(session.id, session.name, session.file)
            val dir = File(cacheDir, "exports/${UUID.randomUUID()}").apply { mkdirs() }
            val file = File(dir, safeName(outputName(session)))
            file.writeBytes(TextCodec.encode(session.file))
            FileProvider.getUriForFile(this, "$packageName.exports", file)
        }) { uri ->
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = when {
                    session.file.archive?.packageName != null -> "application/vnd.debian.binary-package"
                    session.file.compression != Compression.NONE -> session.file.compression.mimeType
                    session.file.archive != null -> "application/x-tar"
                    session.file.derCertificate -> "application/x-x509-ca-cert"
                    else -> "text/plain"
                }
                putExtra(Intent.EXTRA_STREAM, uri); clipData = ClipData.newRawUri("File", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, tr("مشاركة نسخة", "Share a copy")))
        }
    }
    private fun chooseEncoding() {
        val session = current?.takeUnless { it.file.preview || it.file.derCertificate } ?: return
        val options = arrayOf("UTF-8", "windows-1256", "UTF-16LE", "UTF-16BE")
        AlertDialog.Builder(this).setTitle(tr("ترميز الحفظ — التغيير محتاج حفظ باسم", "Save encoding — creates a new copy"))
            .setItems(options) { _, index ->
                val file = session.file.copy(encoding = options[index], bom = options[index].startsWith("UTF-16"))
                saveAs(session.copy(file = file, uri = null, writable = false))
            }.show()
    }
    private fun recover() {
        background({ store.recoveryDir.listFiles()?.filter { it.extension in setOf("json", "meta") }?.sortedByDescending { it.lastModified() }?.map { file ->
            file to runCatching { JSONObject(file.readText()).optString("name") }.getOrDefault(file.name)
        } ?: emptyList() }) { entries ->
            val files = entries.map { it.first }
            if (files.isEmpty()) { notice(tr("مفيش مسودات أو نسخ أمان.", "No recovery drafts or backups.")); return@background }
            val labels = entries.map { (file, name) ->
                "${if (file.extension == "meta") tr("الأصل", "Original") else tr("مسودة", "Draft")}: $name · ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(file.lastModified()))}"
            }.toTypedArray()
            AlertDialog.Builder(this).setTitle(tr("استرجاع — الحفظ باسم جديد", "Recover — save to a new file")).setItems(labels) { _, index ->
                val file = files[index]
                background({
                    if (file.extension == "json") store.readDraft(file) else store.readBackup(file)
                }) { (name, data) -> display(Session(UUID.randomUUID().toString(), name, data)) }
            }.setNegativeButton(tr("إلغاء", "Cancel"), null).show()
        }
    }
    private fun addRecent(uri: Uri, name: String) {
        val old = JSONArray(prefs.getString("recent", "[]"))
        val next = JSONArray().put(JSONObject().put("uri", uri.toString()).put("name", name))
        for (i in 0 until old.length()) if (old.getJSONObject(i).getString("uri") != uri.toString() && next.length() < 12) next.put(old.getJSONObject(i))
        prefs.edit().putString("recent", next.toString()).apply(); recentList()
    }
    private fun recentList() = emit(JSONObject().put("type", "recents").put("items", JSONArray(prefs.getString("recent", "[]"))))
    @Suppress("DEPRECATION")
    private fun handleIntent(intent: Intent) {
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            else -> null
        }
        if (uri != null) { guard { loadUri(uri) }; return }
        if (intent.action == Intent.ACTION_SEND) intent.getStringExtra(Intent.EXTRA_TEXT)?.let { text ->
            if (text.length <= TextCodec.EDIT_LIMIT) guard { display(Session(UUID.randomUUID().toString(), "shared.txt", TextFile(text))) }
            else error(FileProblem("tooLarge"))
        }
    }
    private fun safeName(value: String): String = value.replace(Regex("[\\\\/\\p{Cntrl}]"), "_").take(160).ifBlank { "untitled.txt" }
    private fun error(error: Throwable) {
        val kind = (error as? FileProblem)?.kind ?: when (error) { is SecurityException -> "permission"; else -> "io" }
        val messages = mapOf(
            "databaseUnsupported" to ("ملف DB غير مدعوم. افتح نسخة SQLite 3 مستقلة غير مشفرة." to "Unsupported DB file. Open a standalone, unencrypted SQLite 3 copy."),
            "databaseEncoding" to ("الجدول يحتوي نصًا بترميز غير صالح؛ لا يمكن عرضه دون فقد بيانات." to "Table contains invalid text encoding; it cannot be displayed losslessly."),
            "databaseInvalid" to ("قاعدة البيانات تالفة أو غير مكتملة أو الجدول غير مدعوم. افتح نسخة SQLite مصدرة بعد إغلاق التطبيق المصدر." to "Invalid or incomplete database, or unsupported table. Open a SQLite copy exported after closing the source app."),
            "databaseLimit" to ("قاعدة البيانات تجاوزت حدود العرض: 40 MiB، 256 جدولًا و64 عمودًا." to "Database exceeds preview limits: 40 MiB, 256 tables, 64 columns or 256 KiB of cell text per page."),
            "exists" to ("المزود رجّع ملفًا موجودًا. اختار اسمًا جديدًا؛ الاستبدال يحتاج مسار الحفظ المؤكد." to "Provider returned an existing document. Choose a new name; replacement requires the confirmed Save flow."),
            "flowInvalid" to ("ملف Flow تالف أو ناقص أو بنيته غير صالحة. الأصل ما اتغيرش." to "Invalid or truncated Flow file. Original unchanged."),
            "flowLimit" to ("ملف Flow تجاوز حدود الحجم أو التعقيد الآمنة." to "Flow file exceeds safe size or complexity limits."),
            "flowReadOnly" to ("ملف Flow للقراءة فقط؛ اختار ملف جديد للتصدير." to "Flow files are read-only; choose a new export file."),
            "gzip" to ("ملف GZIP تالف أو متعدد الأعضاء. الأصل ما اتغيرش." to "Invalid, truncated or multi-member GZIP. Original unchanged."),
            "bomb" to ("فك الضغط تجاوز حد الأمان 32 MiB." to "Decompression exceeds the 32 MiB safety limit."),
            "archive" to ("أرشيف TAR تالف أو فيه بنية مش مدعومة." to "Invalid TAR or unsupported TAR structure."),
            "archiveLimit" to ("الأرشيف تجاوز حدود الحجم أو عدد الترويسات." to "Archive exceeds size or metadata limits."),
            "archiveEmpty" to ("الأرشيف مفيهوش ملفات عادية للفتح." to "This archive has no regular files to open."),
            "archiveCreate" to ("افتح أرشيف موجود عشان تعدله." to "Open an existing TAR or DEB to edit its entries."),
            "deb" to ("حزمة DEB تالفة، أو تنسيقها غير مدعوم." to "Invalid DEB package or unsupported package structure."),
            "certificate" to ("الحفظ بصيغة DER يحتاج شهادة X.509 واحدة بصيغة PEM صالحة." to "Saving as DER requires one valid PEM X.509 certificate."),
            "xz" to ("ملف XZ تالف أو غير مكتمل." to "Invalid or truncated XZ file."),
            "xzMemory" to ("فك الضغط تجاوز حد ذاكرة 32 MiB." to "Decoder memory exceeds the 32 MiB limit."),
            "binary" to ("ده ملف ثنائي مش نص قابل للتعديل." to "This is binary data, not editable text."),
            "unsupported" to ("نوع الملف مش مدعوم." to "Unsupported file type."),
            "encoding" to ("مش قادر نفك الترميز من غير فقد بيانات." to "Cannot decode losslessly."),
            "lossy" to ("الترميز الحالي مش بيدعم بعض الحروف. اختار UTF-8 من ترميز الحفظ." to "Some characters cannot be saved in this encoding. Choose UTF-8 in Save encoding."),
            "permission" to ("صلاحية الملف انتهت. افتحه تاني من اختيار الملفات." to "Access was revoked. Reopen using Open file."),
            "readOnly" to ("المزود رفض الكتابة. استخدم حفظ باسم." to "Provider refused writing. Use Save As."),
            "conflict" to ("الملف اتغير بره التطبيق. استخدم حفظ باسم عشان ما نكتبش فوق التغيير." to "Source changed outside the app. Use Save As to avoid overwriting it."),
            "verify" to ("فشل التحقق من الحفظ. استرجع النسخة الأصلية أو المسودة واحفظ باسم جديد." to "Save verification failed. Recover the original or draft and Save As."),
            "tooLarge" to ("الملف أكبر من حد التعديل 8 MiB." to "File exceeds the 8 MiB edit limit."),
            "preview" to ("المعاينة للقراءة فقط؛ مش مسموح بحفظ جزء فوق الأصل." to "Preview is read-only; partial content cannot replace the original."),
            "io" to ("فشل الوصول أو الحفظ. راجع مساحة الجهاز وصلاحيات المزود. لو الكتابة بدأت، استرجع نسخة الأمان واحفظ باسم." to "File access or save failed. Check disk space and provider permissions. If writing began, recover the backup and Save As.")
        )
        val pair = messages[kind] ?: messages.getValue("io")
        notice(tr(pair.first, pair.second))
    }
    companion object { const val HOST = "appassets.androidplatform.net"; const val ORIGIN = "https://$HOST" }
}
