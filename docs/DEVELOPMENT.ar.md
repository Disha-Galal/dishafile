## تطوير وبناء من الموبايل

على **Ubuntu داخل Termux PRoot ARM64** تقدر تعدّل السورس وتشغّل اختبارات Java/JS. بناء APK الرسمي في GitHub Actions على Ubuntu x86_64، مش على ARM64. المطلوب للاختبارات المحلية: JDK 17 وNode 22 وPython 3 لسيرفر اختبار المتصفح فقط.

```bash
git clone https://github.com/Disha-Galal/dishafile.git disha-filekit
cd disha-filekit/editor
npm ci
npm run build
npm test
npx playwright install chromium
npm run test:browser
cd ..
./gradlew -PcoreOnly :core:test
```

اختبارات Chromium هنا واجهت مشكلة تشغيل داخل PRoot قبل فتح الصفحة؛ اختبارات المتصفح الكاملة بتشتغل على GitHub Ubuntu. لو نفس المشكلة ظهرت عندك، استخدم Actions بدل ما تعتمد على محاكي جوه الموبايل. `JAVA_HOME` لازم يشاور على JDK 17. مفيش Python أو Node أو سيرفر داخل APK.

أمر البناء على GitHub Ubuntu بعد تثبيت SDK:

```bash
./gradlew :core:test :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest
```

الإصدارات متوافقة ومثبتة: AGP 8.9.2، Kotlin 2.2.10، Gradle 8.11.1، JDK 17، SDK 35، minSdk 26. [مصادر التوافق والتفاصيل](TOOLCHAIN.md).

## هيكل المشروع

```text
app/                  تطبيق Kotlin وSAF وWebView والاختبارات على أندرويد
  src/main/assets/    المحرر المبني محليًا، من غير CDN
core/                 فك/ضغط GZIP والترميز وحماية البيانات + اختبارات JVM
editor/               سورس CodeMirror والاختبارات وpackage-lock.json
samples/              أمثلة عربية وJSON وSQL وMarkdown وGZIP
.github/workflows/    بناء APK واختبار Android 13 في وضع الطيران
scripts/              تشغيل اختبار APK على المحاكي
docs/                 حالة البناء، اختبار القبول، التوافق والتراخيص
gradle/wrapper/       Wrapper أصلي متولد بأداة Gradle الرسمية
```
