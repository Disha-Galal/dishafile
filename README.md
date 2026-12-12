# DISHA FileKit

**DISHA Labs · Real tools. Zero distractions.** · [العربية](README.ar.md)

**19 text extensions + GZIP** · Android 8+ · **2.9 MB** debug APK · Arabic & English

Open a compressed server log, fix a JSON file or edit an Arabic document on your phone. FileKit handles all three offline, including recompressing the log when you save.

**Free to use · No ads · No subscriptions or paid services · No account · No dangerous Android permissions**

[Get the test APK](#get-the-test-apk) · [Try sample files](samples/) · [License](LICENSE)

## What can I open?

| Files | Extensions | What you can do |
| --- | --- | --- |
| Notes and documentation | `.txt` `.md` `.markdown` | Edit Arabic and English, wrap lines and adjust text size |
| Structured data | `.json` `.jsonl` | Locate JSON errors, format or minify JSON, validate JSONL line by line |
| Logs and tables | `.log` `.csv` | Find an entry and replace repeated text |
| Web source | `.html` `.htm` `.css` `.js` | Edit source without rendering pages or running scripts |
| Configuration | `.xml` `.yaml` `.yml` `.ini` `.conf` | Change values and preserve line endings |
| Scripts and queries | `.py` `.sh` `.sql` | Review and edit code as text |
| Compressed text | `.gz` | Open a single supported text file such as `events.jsonl.gz`, edit and recompress |

GZIP support is for a single stream. TAR archives and multi-file bundles are unsupported. JSON formatting preserves large numbers and duplicate keys.

<img src="docs/editor-phone.png" width="300" alt="FileKit editor on an Android phone">

## Your files stay under your control

- **Local editing.** Pick a document with Android’s file picker or share it from another app. FileKit requests neither internet access nor broad storage access. The editor ships inside the APK.
- **Safer saves.** FileKit checks for external changes, keeps a draft and a backup, and asks before replacing the original. Use **Save As** for read-only documents. A storage provider can interrupt a write, so export important backups before uninstalling. Uninstalling removes local drafts and backups.
- **Arabic text.** Open UTF-8, BOM-marked UTF-16 or explicitly select Windows-1256. FileKit preserves LF, CRLF or CR and refuses lossy saves. Choose UTF-8 for characters the original encoding cannot represent.
- **Limits.** Edit up to 8 MiB. Larger files offer a read-only preview of the first 256 KiB. Mixed line endings also open read-only. GZIP limits are 40 MiB compressed and 32 MiB expanded.

## Get the test APK

1. Sign in to GitHub and open the latest successful [Android APK run](https://github.com/Disha-Galal/dishafile/actions/workflows/android-apk.yml).
2. Under **Artifacts**, download **Disha-FileKit-debug-APK**, unzip it and open `app-debug.apk` on Android 8 or later with an up-to-date Android System WebView.
3. Open a [sample](samples/) and use **Save As** to keep the original.

The measured debug APK is 2,884,105 bytes. Build sizes and debug signing keys can change. Export drafts before uninstalling if Android rejects an update.

## Build and verify

Use Node 22, Python 3, JDK 17 and Android SDK 35 on Linux x86_64. See the [toolchain](docs/TOOLCHAIN.md), [contribution guide](AGENTS.md) and [device checks](docs/ACCEPTANCE.md).

```bash
(cd editor && npm ci && npm run build && npm test && npx playwright install chromium && npm run test:browser)
./gradlew :core:test :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest
```

## Rights and credits

© 2026 Moustafa Mohamed Galal · [DISHA Labs](AUTHORS.md) · [DISHA Screen Translator](https://github.com/Disha-Galal/disha.screen.translator-)

The [Source Available License 1.0](LICENSE) permits personal, noncommercial use and private modifications. Share official links. Redistribution and commercial use require written permission. [Copyright](COPYRIGHT.md) · [Third-party notices](THIRD_PARTY_NOTICES.md)

This project By Gogo & Disha ®
