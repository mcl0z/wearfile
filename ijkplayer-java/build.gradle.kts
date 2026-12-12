plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "tv.danmaku.ijk.media.player"
    compileSdk = 36
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}
