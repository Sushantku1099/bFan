<h1 align="center">bFan</h1>

<h3 align="center">A local Android remote for BedFan via BroadLink RM4 Pro</h3>

<p align="center">
  <img alt="Android" src="https://img.shields.io/badge/Android-34A853?style=flat-square&amp;logo=android&amp;logoColor=white">
  <img alt="React Native 0.86" src="https://img.shields.io/badge/React%20Native-0.86-149ECA?style=flat-square&amp;logo=react&amp;logoColor=white">
  <img alt="TypeScript" src="https://img.shields.io/badge/TypeScript-3178C6?style=flat-square&amp;logo=typescript&amp;logoColor=white">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-7F52FF?style=flat-square&amp;logo=kotlin&amp;logoColor=white">
  <a href="LICENSE"><img alt="MIT License" src="https://img.shields.io/badge/License-MIT-64748B?style=flat-square"></a>
</p>

<p align="center">
  <a href="#app-preview">App preview</a> ·
  <a href="#how-it-works">How it works</a> ·
  <a href="#run-on-android">Quick start</a> ·
  <a href="#verification">Verification</a>
</p>

bFan learns commands from a BedFan RF remote and replays them through a BroadLink RM4 Pro. The Android app talks to the RM4 Pro over Wi-Fi and stores device details, remote profiles, and learned commands on the phone.

## App preview

<table>
  <tr>
    <th>BedFan remote</th>
    <th>BroadLink setup</th>
    <th>Remote settings</th>
  </tr>
  <tr>
    <td align="center"><a href="docs/showcase/remote.webp"><img src="docs/showcase/remote.webp" width="244" alt="bFan remote with Power, Speed, Timer, and ESC controls and saved profiles"></a></td>
    <td align="center"><a href="docs/showcase/setup.webp"><img src="docs/showcase/setup.webp" width="244" alt="Initial bFan setup with Wi-Fi provisioning fields and setup steps"></a></td>
    <td align="center"><a href="docs/showcase/settings.webp"><img src="docs/showcase/settings.webp" width="244" alt="bFan settings with saved profiles, sample BroadLink device details, and manual IP entry"></a></td>
  </tr>
</table>

*Screenshots come from the Android app running in an emulator. The remote and settings screens use a sample device record and sample profiles.*

| Discover and pair | Learn and replay | Save multiple remotes |
| --- | --- | --- |
| Set up the RM4 Pro on Wi-Fi or discover an existing device on the LAN. Enter its IP directly if broadcast discovery fails. | Learn Power, Speed +/−, Timer 4H/9H, and ESC at 433.92 MHz. Test each captured command with the fan. | Switch between profiles that share one BroadLink device. Each profile keeps its own button codes and verification state. |

## How it works

```mermaid
flowchart LR
    UI["React Native UI and state"] --> Bridge["Kotlin BroadLink bridge"]
    Bridge <-->|"Local Wi-Fi"| RM["BroadLink RM4 Pro"]
    Bridge --> Store["Android SharedPreferences"]
    RM -->|"433.92 MHz RF"| Fan["BedFan"]
```

React Native renders the setup, remote, and settings screens. The Kotlin module handles local discovery, pairing, RF capture, and replay. The in-tree LAN adapter works without the BroadLink App SDK, a backend, or a cloud account. [Android bridge](android/app/src/main/java/com/bfan/app/broadlink/BroadLinkNativeModule.kt) · [App state](src/state/useBroadLink.ts)

## Run on Android

Use Node.js 22.13+ (22.x) or 24.3+ (24.x), JDK 17, and Android Studio with Android SDK Platform and Build-Tools 36. The Gradle project pins NDK `27.1.12297006`. Start an Android emulator for a UI preview or connect a phone with USB debugging enabled. [React Native Android setup](https://reactnative.dev/docs/0.86/set-up-your-environment?platform=android) · [Android build configuration](android/build.gradle)

On macOS or Linux, run:

```sh
git clone https://github.com/Sushantku1099/bFan.git
cd bFan
npm ci
chmod +x android/gradlew
npm run android
```

For hardware setup, use a physical Android phone, a BroadLink RM4 Pro, and the original BedFan remote. Connect the phone and RM4 Pro to the same local network. The RM4 Pro uses 2.4 GHz Wi-Fi.

1. Use the setup wizard to provision the RM4 Pro or skip provisioning if it is already on the network.
2. Discover and pair the RM4 Pro. Use manual IP discovery if your network blocks broadcasts.
3. Learn and test Power with the original remote and the fan nearby. Open the remote screen to learn the remaining buttons.
4. Restart bFan and check that the selected profile and its learned commands are restored.

<details>
<summary>Remote profiles and RF settings</summary>

**Settings** lets you add or switch profiles, re-learn individual buttons, update the device IP, and change the RF repeat count. Each profile stores its own command set. The normal BedFan remote uses 433.92 MHz and defaults to three repeats. [Button definitions](src/broadlink/buttons.ts) · [Settings screen](src/screens/SettingsScreen.tsx)

</details>

## Verification

| Check | Result |
| --- | --- |
| TypeScript | `tsc --noEmit` passed. |
| Android debug build | The APK built successfully and opened in an Android emulator. |
| Emulator UI | Setup, saved remote, and settings screens rendered. |
| Physical device | Pairing, RF learning, and fan response still need verification on a phone with an RM4 Pro and BedFan. |

The current Jest configuration references `@react-native/jest-preset`, which is missing from the dependency lockfile, so the Jest suite cannot start.

## License

[MIT](LICENSE)
