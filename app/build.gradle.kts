plugins { id("com.android.application") }

android {
    namespace = "local.skyctl.mobile"
    compileSdk { version = release(37) { minorApiLevel = 0 } }
    defaultConfig { applicationId = "local.skyctl.mobile"; minSdk = 33; targetSdk = 37; versionCode = 1; versionName = "0.1.0"; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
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
