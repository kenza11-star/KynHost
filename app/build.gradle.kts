plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.kynx.kynhost"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.kynx.kynhost"
        minSdk = 26
        providers.gradleProperty("kynhostAbi").orNull?.let { ndk.abiFilters += it }
        targetSdk = 35
        versionCode = 1
        versionName = "0.2-runtime-checkpoint"
    }
    buildFeatures { compose = true }
    sourceSets.getByName("main").assets.srcDirs(rootProject.file("integrations"), rootProject.file("runtime/licenses"))
    packaging { jniLibs { useLegacyPackaging = true; keepDebugSymbols += "**/*.so" } }
}
dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation(project(":terminal-view"))
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3:1.3.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
