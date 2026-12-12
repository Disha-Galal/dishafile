plugins {
    id("com.android.application")
    kotlin("android")
}
val zstdAndroid by configurations.creating {
    isCanBeConsumed = false
}
val unpackZstdAndroid by tasks.registering(Sync::class) {
    // الحزمة الأصلية تبني بـ SDK 37، ومكتبة Java وملفات JNI نفسها تدعم Android 21.
    from({ zipTree(zstdAndroid.singleFile) }) {
        include("classes.jar", "jni/**")
    }
    into(layout.buildDirectory.dir("zstd-android"))
}
tasks.named("preBuild") {
    dependsOn(unpackZstdAndroid)
}

android {
    namespace = "com.disha.filekit"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.disha.filekit"
        minSdk = 26
        targetSdk = 35
        versionCode = 6
        versionName = "1.5.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    sourceSets.getByName("main").jniLibs.srcDir(unpackZstdAndroid.map { it.destinationDir.resolve("jni") })
    sourceSets.getByName("androidTest").assets.srcDir("../core/src/test/resources")
    buildTypes { release { isMinifyEnabled = false } }
    lint { abortOnError = true }
}
dependencies {
    implementation(project(":core"))
    implementation(project(":ai"))
    zstdAndroid("com.github.luben:zstd-jni:1.6.0-1@aar")
    implementation(files(unpackZstdAndroid.map { it.destinationDir.resolve("classes.jar") }).builtBy(unpackZstdAndroid))
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.core:core-ktx:1.15.0")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
