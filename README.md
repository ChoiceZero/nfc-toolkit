<img src="assets/icon.svg" width="64" height="64" alt="">

# NFC Toolkit

Read, write and manage NFC tags on **Android and iOS** from one Kotlin codebase
(Kotlin Multiplatform + Compose Multiplatform, with native NFC layers on each platform).

## Features

| | |
|---|---|
| **Read** | UID, manufacturer, chip (NTAG210/212/213/215/216, Ultralight EV1, NTAG I2C…), technologies, ATQA/SAK, NDEF capacity & usage, every NDEF record decoded, password status, NFC counter, originality signature, raw memory |
| **Write** | Links, text, Wi-Fi (WSC), contacts (vCard), phone, email, SMS, location, Android app launch (AAR), MIME data, raw records, plus ready-made search, social profile, navigation, address, nearby search, Street View, Bitcoin, Bluetooth pairing and emergency info records. Several records per message, reordering, live byte count, optional lock-after-write |
| **Manage** | Erase, format blank tags, make read-only, set/remove NTAG21x & Ultralight EV1 passwords (write or read+write protection), read/write password-protected tags, clone a tag to others, hex memory inspector |
| **Advanced** | Tag emulation (Android: other phones read this phone as a tag holding the draft or a copied tag), copy or write to many tags in a row, import a tag's records into the editor, template export/import as text, raw NFC-A / ISO-DEP command console |
| **Library** | Scan history with full details, reusable templates, draft is kept between launches |

## Screenshots

<table>
  <tr>
    <td><img src="docs/screenshots/read.png" width="240" alt="Read tab"></td>
    <td><img src="docs/screenshots/write-start.png" width="240" alt="Write tab: record types"></td>
    <td><img src="docs/screenshots/write-draft.png" width="240" alt="Write tab: a draft with two records"></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/add-record.png" width="240" alt="Add record picker"></td>
    <td><img src="docs/screenshots/tools.png" width="240" alt="Tools tab"></td>
    <td><img src="docs/screenshots/advanced.png" width="240" alt="Advanced tab"></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/commands.png" width="240" alt="Advanced NFC commands"></td>
    <td><img src="docs/screenshots/about.png" width="240" alt="About & help screen"></td>
    <td><img src="docs/screenshots/dark-write.png" width="240" alt="Write tab in dark mode"></td>
  </tr>
</table>

<sub>Taken on the Android emulator, which has no NFC hardware, hence the warning banner.</sub>

## Layout

```
shared/                       Kotlin Multiplatform module (all logic + UI)
  commonMain/ndef/            NDEF codec, record builders/parsers (URI, Text, Wi-Fi, vCard, Smart Poster…)
  commonMain/nfc/             Platform-neutral tag API, Type 2 (NTAG/Ultralight) raw commands, high-level operations
  commonMain/ui/              Compose Multiplatform screens
  androidMain/                NfcAdapter reader mode, Ndef/NfcA/NdefFormatable, SharedPreferences
  iosMain/                    CoreNFC NFCTagReaderSession, NFCNDEFTag/NFCMiFareTag, NSUserDefaults
  commonTest/                 Codec + Type 2 tests against a simulated NTAG213
androidApp/                   Android application shell
iosApp/                       Xcode project (SwiftUI shell hosting the shared UI)
```

NTAG/Ultralight password, formatting, memory and protected read/write go through raw Type 2 commands in
`commonMain`, so the same code runs on both platforms (NfcA on Android, `sendMiFareCommand` on iOS).

## Build

Requirements: JDK 17+ and the Android SDK (compile SDK 37). iOS needs a Mac with Xcode 16+.

```bash
./gradlew :shared:testAndroidHostTest      # unit tests
./gradlew :androidApp:installDebug         # build & install on a connected Android phone
```

**iOS**

1. Set `TEAM_ID` in `iosApp/Configuration/Config.xcconfig` (or a git-ignored `Local.xcconfig` next to it).
   NFC tag reading needs a team that can use the *NFC Tag Reading* capability; change `BUNDLE_ID` to one you own.
2. Open `iosApp/iosApp.xcodeproj` and run on an iPhone 7 or newer (the simulator has no NFC).
   Xcode's build phase runs `./gradlew :shared:embedAndSignAppleFrameworkForXcode`; make sure `JAVA_HOME`
   is visible to Xcode (e.g. `launchctl setenv JAVA_HOME "$(/usr/libexec/java_home -v 21)"`).

## Releases

Two manual workflows (Actions → *Run workflow*) build Android and iOS and publish a GitHub release whose
notes list the pull requests merged since the previous release (grouped by label, see `.github/release.yml`).

| Workflow | Version | Release |
|---|---|---|
| `build-publish` | `x.x.y` — bumps the third number, ignoring preview points (`0.0.3.2` → `0.0.4`). First: `0.0.1` | Latest release; changelog since the previous stable |
| `build-publish-preview` | `x.x.x.y` — adds a point to the current version (`0.0.3` → `0.0.3.1` → `0.0.3.2`) | Pre-release titled `… [Beta]`; changelog since the previous release of any kind |

Each run produces `NFC-Toolkit-<version>-android.apk`, `-android.aab` and `-ios-unsigned.ipa`. Checkboxes let you
skip a platform. Version logic lives in `.github/scripts/next-version.sh`.

Pull requests run the same build (without publishing) through `ci.yml`.

Repository secrets:

| Secret | Purpose |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | **Required.** `base64 -w0 release.jks` — the permanent release key. Every release must use the same key or installed apps can't update, so CI fails without it |
| `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD` | **Required.** Keystore credentials |
| `GRADLE_ENCRYPTION_KEY` | Enables the cached Gradle configuration cache (`openssl rand -base64 16`) |

CI caches the Gradle wrapper, dependencies and build cache, the Android SDK platform, the Kotlin/Native
toolchain (`~/.konan`) and Xcode DerivedData.

## Platform notes

- **iOS** shows its own scanning sheet and needs an action (tap *Scan*) before each scan. It cannot format
  non-Type-2 tags, act on Android app records, or join Wi-Fi from a tag.
- **Android** keeps reader mode on while the app is in front, so tags don't open other apps meanwhile.
- **Tag emulation** is Android only (host card emulation, NFC Forum Type 4, read-only) and needs a phone with HCE.
  It answers only while the app is in front; iOS doesn't let apps emulate tags.
- MIFARE Classic needs an NXP NFC controller on Android and is not supported by iOS.
- Making a tag read-only and setting a read-protection password can lock you out — the app asks for confirmation.
