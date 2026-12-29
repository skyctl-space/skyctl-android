# SkyCtl for Android

This will be a native shell around the web interface that a [SkyCtl](https://github.com/skyctl-space/skyctl) box serves, for Android 13 and later. The iPhone and iPad app is in [skyctl-ios](https://github.com/skyctl-space/skyctl-ios).

**The app itself is not built yet.** What is here is a small test app: it looks for boxes on the network, opens a box's page, and measures how fast the page's code runs (`app/src/main/assets/probe.js`).

Build it: `./gradlew assembleDebug` (Java 17 and the Android SDK).
