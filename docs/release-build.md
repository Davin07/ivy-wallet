# Building a signed release

The fork is renamed and self-signed so it installs **alongside** the official Ivy Wallet.

| | Official | This fork |
|---|---|---|
| Package | `com.ivy.wallet` | `com.davin.ivy` (`com.davin.ivy.debug` for debug) |
| Display name | Ivy Wallet | Ivy Cards |
| Signing | Ivy's release key | our `keystore/ivy-release.jks` |
| Play Store | yes | no — sideload only (`RECEIVE_SMS` is a restricted permission) |

## One-time setup

The keystore is generated once and must be kept forever: updates to the installed app are only
accepted when signed with the same key.

```bash
mkdir -p keystore
keytool -genkeypair -v -keystore keystore/ivy-release.jks -alias ivy \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -storepass '<password>' -keypass '<password>' \
  -dname "CN=Ivy Cards, OU=Personal, O=Your Name, L=City, ST=State, C=IN"
```

Then `keystore.properties` in the repo root (gitignored):

```properties
storeFile=keystore/ivy-release.jks
storePassword=<password>
keyAlias=ivy
keyPassword=<password>
```

Back both files up somewhere safe (password manager + offline copy). Without them a new build cannot
update the installed app.

## Build

```bash
./gradlew :app:assembleRelease
# app/build/outputs/apk/release/app-release.apk
adb install app/build/outputs/apk/release/app-release.apk
```

## What the fork changed for this

- `applicationId = "com.davin.ivy"` — without it, a release build with a different key cannot install
  over the official app (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`).
- The `google-services` and `firebase-crashlytics` plugins are **removed**: the release package is not
  registered in Ivy's Firebase project, and crash reports should not go to a third party. The library
  dependencies stay so `feature:poll` still compiles; its Firestore screen will not load in this fork,
  and `sendToCrashlytics` degrades to a no-op log.
- `resValue("string", "app_name", "Ivy Cards")`.
- Release signing reads `keystore.properties`, falling back to the old `SIGNING_*` environment
  variables if the file is absent.

## Data

The release build starts empty. Restore your official app's backup with
**Onboarding → Import backup file**, then enable SMS access in Settings → SMS capture.
Backups are plain files, so both apps can export/import without touching each other's data.
