# Releasing the Android app

## What a tag does

Push a tag on a commit that is on `main`:

```sh
git tag v0.1.0-beta.1 && git push origin v0.1.0-beta.1
```

`.github/workflows/release.yml` then runs the unit tests, builds a signed release APK and AAB, checks the
signature, and creates a GitHub release with `skyctl-android-<version>.apk`, `.aab` and `SHA256SUMS.txt`.

| Tag | Release |
|---|---|
| `vX.Y.Z-beta.N` (N 1 to 49) | pre-release |
| `vX.Y.Z-rc.N` (N 1 to 48) | pre-release |
| `vX.Y.Z` | release |

Any other tag name fails. `versionName` is the tag without the `v`. `versionCode` is
`major*1000000 + minor*10000 + patch*100 + p`, where p is the beta number, 50 plus the rc number, or 99 for the
final release, so it always grows from beta to rc to release. If a secret is missing the job fails with its
name and publishes nothing; an unsigned or debug-signed APK is never attached to a release.

Pull requests (also from forks) run `ci.yml` only: unit tests, lint, and a debug APK as an artifact. They never
see the secrets.

## The secrets

Settings, Secrets and variables, Actions, repository secrets:

| Secret | What it is |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | the upload keystore (`.jks`) as one line of base64 |
| `ANDROID_KEYSTORE_PASSWORD` | the keystore's password |
| `ANDROID_KEY_ALIAS` | the key's alias inside it |
| `ANDROID_KEY_PASSWORD` | the key's password |

Create the keystore once, on a trusted computer:

```sh
keytool -genkeypair -v -keystore skyctl-release.jks -alias skyctl -keyalg RSA -keysize 4096 -validity 10000
base64 -i skyctl-release.jks | tr -d '\n' | pbcopy   # paste it as ANDROID_KEYSTORE_BASE64
```

**Keep the keystore and its passwords backed up in two places, outside the repository.** Phones refuse to
update an app signed by a different key; losing it means a new application id (and, on Google Play, a new
listing) unless Play App Signing holds the real key and this one is only the upload key. The keystore is
never committed (`*.jks` and `*.keystore` are ignored). The owners of the organization hold the secrets; the
job decodes the keystore to the runner's temporary folder and deletes it at the end.

## Notes

- The application id is `local.skyctl.mobile`. Changing it later makes a different app.
- Installing the APK needs "install unknown apps" allowed for the browser or file manager used.
- Verify a download: `sha256sum -c SHA256SUMS.txt`.
- Not done yet: Google Play (an internal testing track would be the equivalent of TestFlight).
