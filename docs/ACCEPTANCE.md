# Acceptance and remaining device checks

Automated test results and actual workflow URLs are recorded in `docs/BUILD_STATUS.md`. This checklist is for an Android 13 physical device, especially OPPO CPH2203. An emulator result does not prove a vendor provider's behavior.

1. In airplane mode, Open file → Downloads → sample.json. Select/copy a line, edit a key, Save As example-edited.json. Reopen and Validate.
2. From Downloads choose Open with Disha FileKit when offered. From Telegram share a compatible content URI. `application/octet-stream` is deliberately not claimed: use Open file if not offered.
3. Open malformed.json. Format must refuse, preserve content and show line/column.
4. Repeat editing, selection, Find/Replace, undo/redo and Save As with .md, .sql, .html, .txt. HTML must remain inert text.
5. Open config.json.gz and backup.sql.gz, edit, Save As .gz. Verify independently with `gzip -t` and `gzip -dc`. Save to original must explicitly confirm recompression.
6. Reject fake/corrupt/concatenated gzip and >32 MiB decompressed payloads. Reject malformed TAR and binary file contents. Original stays unchanged on open failure.
7. Preserve Arabic, UTF-8 BOM and CRLF in arabic-crlf.txt; test UTF-16 BOM and Windows-1256. Unrepresentable added characters must refuse save and offer explicit UTF-8 Save As.
8. A provider with no write flag or grant must offer Save As. Revoke a recent URI grant and verify Open file guidance. Simulate disk-full/provider write failure; recover both draft and original backup.
9. Change a file externally after opening. Save must refuse overwriting and request Save As.
10. >8 MiB text: read-only 256 KiB preview, disabled export/save. Mixed line endings are read-only to avoid silent normalization.
11. Background/rotate/relaunch the app, Recover draft; verify content and Save As. Recovery intentionally has no original URI and cannot silently overwrite it.
12. Install the APK from Actions on Android 8+ and Android 13. Confirm no network/storage permissions and usable keyboard, insets, long-press selection and touch targets.

Known v1 limits: one document or archive entry at a time; no general binary editing, execution, rendered document previews or folder browsing; bounded read-only Flow/hex viewing is supported. Drafts debounce 700 ms; immediate process death may lose the latest keystrokes. Recovery opens from Home after process death/rotation. Backups/drafts are app-private and unencrypted at application level, not backed up to cloud; uninstall deletes them. Recovery entries are retained (no automatic pruning). Share exports live in app cache and Android can clear them. Providers do not guarantee atomic writes. Mixed newline files are read-only. Encoding selection is explicit for Windows-1256; no probabilistic autodetection. Large gzip is fully verified (bounded 32 MiB) before preview, so decompression is not instantaneous. Android 8 requires an updated compatible WebView. New debug signing keys on different GitHub runners may require uninstalling an earlier debug build; export drafts before uninstalling.


## قبول Flow Viewer — Android 13 وOPPO

هذه خطوات يدوية؛ لا تعني أنها نُفذت على هاتف حقيقي.

1. خذ نسخة خاصة من `flows (2)`، ولا تضفه إلى Git أو سجلات الاختبار. في وضع الطيران افتحه من Downloads عبر SAF بلا إعادة تسمية. المتوقع ظهور 4 تدفقات للملف المذكور في الخطة.
2. اختار POST الخاص بتسجيل الدخول: افتح الطلب وتأكد أن `username` و`password` وقيمهما الحقيقية ظاهرة فورًا بجوار بعض، دون Analyze أو تصدير. اختبر نسخ قيمة واحدة ثم `key=value` والمسار والقيم الفارغة والعربية.
3. ابحث بالمفتاح ثم بقيمة فعلية، وراجع تمييز النتائج. فعّل إخفاء البيانات الحساسة؛ القيم الحساسة ومعاينات النص الخام تُحجب ويُعطل نسخها. ألغِ الإخفاء وتأكد أن القيم الأصلية رجعت.
4. افتح الاستجابة: راجع الحالة وHeaders، وتكرار `set-cookie`، ومعاينة HTML كنص فقط بلا صور أو تنفيذ. HTTP 200 وحده ليس إثبات نجاح تسجيل الدخول.
5. راجع المستخرج ومصادر الإيميلات والهواتف والروابط والعدد. جرّب تحميل المزيد، التبديل السريع بين التدفقات واللغة، قائمة التدفقات، ثم الرئيسية والرجوع بأندرويد.
6. صدّر التدفق المحدد إلى JSON **جديد**. التصدير يحتوي القيم الحقيقية حتى مع إخفاء العرض، ويقتصر على الصفوف والمعاينات المحدودة؛ ليس تفريغ mitmproxy كاملًا. افتح JSON في المحرر وتحقق من العربية والقيم. قارن hash الأصل قبل وبعد الفتح والإغلاق والتصدير خارجيًا.
7. لا يظهر حفظ فوق الأصل داخل Flow Viewer. افتح من مزود قراءة فقط، وجرّب الإلغاء في منتقي التصدير. راجع grants المنتهية وأخطاء المزود والمساحة؛ لم تُحاكَ كل المزودات الحقيقية آليًا.
8. جرّب ملفًا ناقصًا وامتداد `.mitm` غير صالح؛ يجب ظهور خطأ عربي دون محارف بديلة أو crash. جرّب TCP/UDP وغياب Response وجسمًا ثنائيًا وجسمًا أكبر من 1 MiB وضغطًا غير مدعوم؛ تبقى الترويسات متاحة أو يظهر حد واضح.
9. بعد الخروج افتح TXT وJSON وJSONL وMD وSQL وHTML وGZ وأكمل خطوات حفظ المسودات والنسخ الاحتياطية السابقة. جرّب اللمس والتحديد ولوحة المفاتيح وRTL على OPPO؛ اختبارات المتصفح والمحاكي لا تثبت ذلك.

## قبول AI والامتدادات الجديدة — يحتاج تجربة على الهاتف

- شغل Ollama المثبت مسبقًا على نفس الهاتف؛ اضبط أسماء النماذج الفعلية من `ollama list`. اختبر الوضع بلا إنترنت مع بقاء خدمة loopback شغالة.
- افتح TypeScript وKotlin وTOML وSVG وNDJSON وملفات عربية BOM/CRLF ونظائرها GZIP. تحقق من الترميز ونهايات السطور والتلوين، واحفظ نسخة جديدة وافتحها مرة أخرى. جرّب مزودًا للقراءة فقط وملفًا تالفًا وحد gzip الآمن.
- حدد نطاق سطور من شاشة الهاتف واطلب تعديله. تحقق من النص والوجهة في نافذة الإرسال، وراجع الإجابة قبل تطبيقها، ثم تراجع وأعد التغيير. الأصل لا يتغير حتى تأكيد الحفظ المعتاد.
- ضع اسمًا خاطئًا للنموذج الأول: يجب أن ينجح البديل ويعرض اسم النموذج المتعطل. عطّل المحليين: بدون سماح السحابة لا يخرج النص إلى Gemini. مع السماح ومفتاح صالح يُجرب Gemini وتظهر النتيجة أو رسالة فشل واضحة.
- اختبر مفتاحًا خاطئًا و429 وخدمة متوقفة وردًا غير مكتمل. لا تُطبق نتيجة فارغة أو جزئية. أغلق نافذة AI أثناء الطلب وتأكد أن الإجابة المتأخرة لا تغيّر الملف.
- غيّر الملف أثناء الانتظار أو افتح مستندًا آخر ثم حاول تطبيق النتيجة القديمة؛ يجب رفضها. جرّب معاينة للقراءة فقط؛ زر التطبيق معطل.
- تأكد من حذف مفتاح Gemini من الإعدادات ومن خلو exports وrecents وGit من المفتاح. اختبر تدوير الشاشة والخروج وإعادة فتح التطبيق واسترجاع المسودة.
- اختار Gemini المباشر، واضبط نموذجًا متاحًا مثل `gemini-3.1-flash-lite` واختبر الترجمة من إعداد AI. تأكد أنه لا ينتظر فشل Ollama، وأن غياب المفتاح يظهر رسالة إعداد قبل أي إرسال.
- اختبر نموذج Gemini غير متاح ومفتاحًا مرفوضًا وحصة منتهية؛ يجب أن يظهر السبب بدون رسائل الخادم الخام. تحقق أن `ollama list` وحده لا يخفي فشل تشغيل النموذج؛ اختبر خدمة برَنر مفقود وراجع رسالة إصلاح التثبيت.
- حدد فقرة، اختار لغة الترجمة واضغط تجهيز الطلب ثم إرسال. راجع الترجمة قبل استبدال النطاق؛ اختبر التراجع وإلغاء نافذة التأكيد قبل الإرسال، ولا تحفظ فوق الأصل تلقائيًا.

هذه خطوات قبول مطلوبة، وليست نتائج اختبارات منفذة على هاتف فعلي.


## FileKit 1.4 physical-phone checks (pending)

- Open PHP containing Arabic, emoji, BOM and CRLF. Edit, undo and Save As; reopen and verify exact encoding/newlines. Try a read-only provider and a gzip PHP file.
- Open a standalone SQLite database from Downloads, including an Arabic filename. Switch tables and pages, inspect NULL, a large integer, long text and BLOB previews. Confirm source bytes stay unchanged. Try malformed and encrypted DB files and a file over 40 MiB.
- Hold A− and A+; release and drag away to stop. Hold line numbers and recent/flow/database lists to show the size slider. Confirm ordinary text long-press still selects text.
- Collapse the top tools using the filename chevron. Confirm save, menu and expand remain reachable in portrait, landscape and with the Android keyboard open. Restart and verify saved size and toolbar visibility.
- Check TalkBack labels, contrast and comfortable touch targets. Verify the dark and light themes in both Arabic and English.
- Verify closing a database removes its temporary snapshot. Verify old share cache is cleaned on the next launch while recent shares, recovery drafts and backups remain.

Do not report these checks as passed until performed on a physical phone.

## FileKit 1.5 physical-phone checks (pending)

- Open, edit and Save As a text file named `backup.gz` or `config.json.xz`. Verify the copy with `gzip -t` or `xz -t` and reopen it in FileKit.
- Edit one text entry inside `.tar`, `.tgz` and `.txz`. Use **Archive entries** to verify the other files. Repeat with a read-only source and verify that Save As creates a complete archive.
- Open a DEB with Zstandard control and data archives. Save an edited text entry to a new package. Check the copy with `dpkg-deb --contents` and `dpkg-deb --info` without installing it.
- Edit `.pem`, `.lock` and `.dist` files with Arabic text and CRLF. Open a DER `.crt`, save its displayed certificate as a new file, and compare the DER bytes.
