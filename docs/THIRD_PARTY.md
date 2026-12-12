# Third-party components

Bundled editor libraries: CodeMirror 6 and Lezer (MIT), jsonc-parser (MIT). Exact versions and full supplied license texts are generated into `app/src/main/assets/editor/THIRD_PARTY_NOTICES.txt` by `editor/build.mjs`.

Native libraries: AndroidX Activity, Core, WebKit and AndroidX Test (Apache-2.0); Kotlin standard library (Apache-2.0). Build tools: Gradle and Android Gradle Plugin (Apache-2.0), esbuild (MIT), Playwright (Apache-2.0), JUnit (EPL-1.0). See [third-party notices](../THIRD_PARTY_NOTICES.md) and the [original code license](../LICENSE).

The `ai` JVM module compiles and tests against JSON-Java (`org.json:json:20250517`). This dependency is compile-only for production: Android supplies `org.json` at runtime; the external JAR is not bundled in the APK.

Archive handling bundles [Apache Commons Compress 1.28.0](https://commons.apache.org/proper/commons-compress/) and its Commons IO, Lang, and Codec dependencies (Apache-2.0), [XZ for Java 1.12](https://tukaani.org/xz/java.html) (0BSD), and [Zstd JNI 1.6.0-1](https://github.com/luben/zstd-jni) (BSD-2-Clause). The Android build packages the Java classes and native libraries from the published Zstd JNI AAR. JVM tests use the matching desktop JAR. The APK bundles the archive library license texts and notices in `assets/ARCHIVE_LICENSES.txt`.
