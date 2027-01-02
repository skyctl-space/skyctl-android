plugins { id("com.android.application") }

android {
    namespace = "local.skyctl.mobile"
    compileSdk { version = release(37) { minorApiLevel = 0 } }
    defaultConfig { applicationId = "space.skyctl.app"; minSdk = 33; targetSdk = 37; versionCode = (System.getenv("SKYCTL_VERSION_CODE") ?: "1").toInt(); versionName = System.getenv("SKYCTL_VERSION_NAME") ?: "0.1.0"; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    // The release key comes from the environment only (the release workflow sets it from secrets).
    // Without it the release build stays unsigned: nothing is ever signed with a debug or a made-up key.
    val keystore = System.getenv("SKYCTL_KEYSTORE_FILE")
    if (!keystore.isNullOrEmpty()) {
        signingConfigs.create("release") {
            storeFile = file(keystore)
            storePassword = System.getenv("SKYCTL_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("SKYCTL_KEY_ALIAS")
            keyPassword = System.getenv("SKYCTL_KEY_PASSWORD")
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("release")
    }
}

dependencies {
    // reads QR codes on the phone itself: out in the field there is often no internet
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("androidx.core:core:1.13.1") // the scanner needs it but does not bring it
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
