# SkyCtl for Android

The SkyCtl app for Android 13 and later. It finds the boxes on your network, remembers them, and shows the box's own web page: every control comes from the box, so the app does not change when SkyCtl does. The iPhone and iPad app is in `skyctl-ios`.

**State:** works on a real phone with Android 13 (Galaxy A71, also over Tailscale) and on the Android 14 and 17 emulators. Not yet tried: a real QR code, a password sign-in, and a real box found by Bonjour. Not in Google Play.

## What it does

- **Finds boxes** that announce `_skyctl._tcp`. SkyCtl on a Mac or Windows computer does not announce itself: add it by address or QR code.
- **Adds a box** by name, IP address, Tailscale name (`….ts.net`), Secure address, or a QR code from SkyCtl, also a pairing code. For Tailscale, the Tailscale app on the phone has to be connected.
- **Remembers every address of a box** and opens the best one that answers: Secure address, local name, local IP, then Tailscale. It offers to remember the Tailscale or Secure address when the box has one.
- **Saves downloads** to the phone's Downloads, also while the app is in the background.

Plain http is refused outside private networks. The list of boxes holds no password and no pairing code. The box id catches mix-ups (another box at an old address); it does not prove who a box is.

Not possible yet: saving a file that the page makes itself (the horizon editor's export). The app says so; use a browser for it.

## Build and test

Needs Java 17 and the Android SDK (platform 37).

```sh
./gradlew assembleDebug            # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest lintDebug
./gradlew connectedDebugAndroidTest   # discovery, on a device or emulator with Wi-Fi
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

A debug build can be opened on an address, and logs how fast the page's JavaScript runs:

```sh
adb shell am start -n space.skyctl.app/local.skyctl.mobile.MainActivity --es open mybox.local
adb logcat -s SkyCtlProbe
```

## CI and releases

`.github/workflows/ci.yml` runs on every push to main and every pull request: unit tests, lint and the debug APK (kept 7 days as a workflow artifact). The job `CI passed` is the one name that says all of it passed.

### Releasing (for the owner)

A pushed tag `vX.Y.Z` (or `vX.Y.Z-betaN`) runs `release.yml`: it builds the release APK signed with the release key, checks it with `apksigner verify --print-certs`, and publishes a GitHub release with `SkyCtl-<version>-Android.apk` and `SHA256SUMS`. `versionName` is the tag without the `v`; `versionCode` is `major*1000000 + minor*1000 + patch` (it only ever grows). If any of the four secrets below is missing, the job fails and publishes nothing: an unsigned or debug-signed APK is never published.

**Make the key once**, outside the repository, and **keep it forever**: Android refuses to update an app signed with a different key, so losing it means everybody has to uninstall and start again. Keep two copies (a password manager and an offline backup).

```sh
keytool -genkeypair -v -keystore ~/skyctl-release.jks -alias skyctl \
  -keyalg RSA -keysize 4096 -validity 36500
base64 -i ~/skyctl-release.jks | pbcopy        # Linux: base64 -w0 skyctl-release.jks
```

**Set the four repository secrets** (Settings > Secrets and variables > Actions, or `gh secret set NAME -R skyctl-space/skyctl-android`):

| Secret | Value |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | the base64 text of the `.jks` file |
| `ANDROID_KEYSTORE_PASSWORD` | the keystore password |
| `ANDROID_KEY_ALIAS` | `skyctl` (the `-alias` above) |
| `ANDROID_KEY_PASSWORD` | the key password (the same as the keystore's if you pressed Enter) |

Locally the same signing is switched on by the environment: `SKYCTL_KEYSTORE_FILE`, `SKYCTL_KEYSTORE_PASSWORD`, `SKYCTL_KEY_ALIAS`, `SKYCTL_KEY_PASSWORD`. Without them `assembleRelease` makes an unsigned APK. No keystore is ever committed (`*.jks` and `*.keystore` are ignored).

Android phones install an APK from outside Google Play once the person allows it for the app that opened the file; no other signature or registration is needed.

## Where things are

In `app/src/main/java/local/skyctl/mobile`:

| File | What |
| --- | --- |
| `BoxAddress.kt` | checks and ranks an address |
| `BoxStore.kt` | the remembered boxes |
| `Connector.kt` | asks all addresses at once and takes the best |
| `BoxFinder.kt` | Bonjour, with the older way for an Android 13 without system updates |
| `DownloadService.kt` | downloads (since Android 17, Android's own DownloadManager cannot reach the local network) |
| `MainActivity.kt`, `BoxActivity.kt`, `Ui.kt` | the two screens |

## Licence

MIT, like the rest of SkyCtl: see [LICENSE](LICENSE).
