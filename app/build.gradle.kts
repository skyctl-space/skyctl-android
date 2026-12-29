plugins { id("com.android.application") }
android {
    namespace = "local.skyctl.spike"
    compileSdk { version = release(37) { minorApiLevel = 0 } }
    defaultConfig { applicationId = "local.skyctl.spike"; minSdk = 33; targetSdk = 37; versionCode = 1; versionName = "0.0.1" }
}
