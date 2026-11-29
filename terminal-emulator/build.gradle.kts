plugins { id("com.android.library")  }

android {
    namespace = "com.termux.emulator"
    compileSdk = 35
    ndkVersion = "28.2.13676358"
    defaultConfig {
        minSdk = 26
        providers.gradleProperty("kynhostAbi").orNull?.let { ndk.abiFilters += it }
    }
    externalNativeBuild { ndkBuild { path = file("src/main/jni/Android.mk") } }
}

dependencies { implementation("androidx.annotation:annotation:1.9.0") }
