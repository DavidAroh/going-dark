# Going Dark

![Going Dark banner](previews/banner.png)

Flip one switch and your phone goes quiet. The screen is white when you're online and black when you're not.

**Go offline** and your calls, Wi-Fi and mobile data all switch off, and Wi-Fi and mobile data stay locked off if tapped in Quick Settings. Choose an optional auto-restore timer (`30 min`, `1 hr`, `2 hr`, or `8 hr`) or stay dark until you switch back. People who call won't be able to reach you, and a notification stays on your phone to remind you. **Go online** when you're ready, from the switch, the Quick Settings tile, or the notification, and everything returns to how you left it.

**Before you use it:** emergency calls may not work while you're offline. Go online first if you need help.

[**Download latest APK**](https://github.com/DavidAroh/going-dark/releases/latest) · **Android 11+ (API 30)** · **Powered by [Shizuku](https://github.com/RikkaApps/Shizuku)**

## Screens

| Online | Offline | Partial recovery | Setup | Diagnostics |
| :---: | :---: | :---: | :---: | :---: |
| ![Online](previews/online.png) | ![Offline](previews/offline.png) | ![Recovery](previews/recover.png) | ![Setup](previews/setup.png) | ![Diagnostics](previews/debug.png) |

## Install and first run

1. Download **`Going-Dark-v1.3.0.apk`** from [Releases](https://github.com/DavidAroh/going-dark/releases/latest) and install it on your phone.
2. Install **Shizuku** from [Google Play](https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api) or [GitHub Releases](https://github.com/RikkaApps/Shizuku/releases).
3. In system **Settings -> System -> Developer options**, turn on **Wireless debugging** (if Developer options is hidden, open **About phone** and tap **Build number** seven times).
4. Open **Shizuku**, tap **Start** under Wireless debugging, and pair with the code shown in the system notification. Pairing is once per device; after a reboot you only tap **Start** again.
5. Open **Going Dark**, tap **Request access**, and tap **Allow** in the Shizuku prompt. The app moves to Home automatically.
6. Run a quick radio check before relying on the main switch: tap the sliders icon in the top bar to open **Diagnostics**, tap **Radio off**, place a test call from another phone to confirm you are unreachable, then tap **Radio on** and confirm signal returns.

## How it works

Going Dark switches each connection off directly, with no root, no VPN and no airplane mode.

Built with Kotlin, Jetpack Compose, Material 3, DataStore, and coroutines. Every privileged change runs through a Shizuku `UserService` executing under the `shell` identity (`uid 2000`), so the app process itself never requests `READ_PHONE_STATE` or root access.

```text
+---------------------------- app process ----------------------------+
| MainActivity / GoingDarkTileService -> OfflineRepository            |
|   * reads persisted snapshot, timer, and activity log (DataStore)   |
|   * OfflineGuard: watches Wi-Fi / mobile-data toggles while offline |
|   * OfflineTimerScheduler + AlarmManager: optional auto-restore     |
|   * ShizukuManager: tracks binder/permission, binds UserService     |
+----------------------------------+----------------------------------+
                                   | IOfflineService.aidl (Binder)
+---------------- Shizuku UserService daemon (shell, uid 2000) -------+
| OfflineService                                                      |
|   * svc wifi enable|disable, svc data enable|disable   (shell)      |
|   * settings get global wifi_on / mobile_data          (readback)   |
|   * background offline lock for Wi-Fi and mobile data  (guard)      |
|   * ITelephony.setRadio* via runtime reflection        (radio)      |
|   * ISub / ISubscriptionManager enumeration            (all SIMs)   |
+---------------------------------------------------------------------+
```

### Device commands and verification

Nothing is reported as done just because a shell call exited cleanly. Going Dark reads every target back through the service before confirming a transition.

| Target | Command | Readback check |
| --- | --- | --- |
| Wi-Fi | `svc wifi enable\|disable` | `settings get global wifi_on` |
| Mobile data | `svc data enable\|disable` | `settings get global mobile_data` |
| Cellular radio | Hidden `ITelephony.setRadio*` | Hidden `ITelephony.isRadioOnForSubscriber*` / `isRadioOn*` |

Android versions and manufacturers expose different `ITelephony` method signatures. At runtime, `OfflineService` inspects the methods actually present on the device (preferring per-subscription methods such as `setRadioForSubscriber(int, boolean)` before `setRadioPower(boolean)` or `setRadio(boolean)`), builds the argument list from the declared parameter types (`boolean` power target, `int` subscription ID, `String` calling package, `null` feature ID), invokes a candidate, and polls the radio state back. Only a candidate whose effect is verified by readback wins, and its signature is recorded for Diagnostics.

For dual-SIM phones, the service queries the active subscription list and falls back to slot probing (`0..3`). Every listed SIM must report its radio state before an offline transition can start. An empty subscription list, an unreadable SIM, or a global-only reading cannot confirm offline status. If a SIM drops out of enumeration mid-switch, the saved snapshot keeps that SIM in Home verification checks until settings are restored.

> **Manufacturer radio restrictions:** `ITelephony.setRadio*` checks `MODIFY_PHONE_STATE`, which some OEM builds (including certain Samsung One UI releases) block even for `shell`. When a build refuses the call, Going Dark never pretends you are offline. It reports that the cellular radio is still on and shows the exact exception on Home and in the activity log.

### Save and restore rules

- Before going offline, Going Dark writes your current Wi-Fi, mobile data, and per-SIM radio states to DataStore.
- A pending snapshot is never overwritten. Retrying after a partial failure (for example, Wi-Fi turned off while the cellular radio stayed on) preserves your original pre-offline settings.
- **Go online** restores those exact values. Anything that was off beforehand (such as mobile data) stays off. Any SIM that was not present when the snapshot was taken defaults to radio on.
- Verification polls actual device state for up to 12 seconds after a command because modem power transitions complete asynchronously. Operations also wait briefly for the Shizuku `UserService` binder right after permission is granted.
- The snapshot clears only after a restore is verified in full. If an offline switch fails partway through, **Restore saved settings** appears directly above the switch and persists across app restarts.
- If no snapshot exists (for example, after discarding saved settings in Diagnostics), going online turns Wi-Fi, mobile data, and all cellular radios on as a safe fallback.

### Live status and failure handling

The Home headline (**Online**, **Offline**, **Partially offline**, or **Status unknown**) always comes from actual device readback rather than saved intent. Going Dark refreshes the reading on resume, after every operation, when the Shizuku service reconnects, and every 10 seconds while open.

- **Quick Settings tile:** Add **Going Dark** to Android's Quick Settings shade to check reachability (`Online`, `Offline`, `Until <time>`, or `Setup needed`) and toggle Offline and Online in one tap (after unlocking the phone). Long-pressing the tile opens Going Dark directly.
- **Optional auto-restore timer:** Pick `30 min`, `1 hr`, `2 hr`, or `8 hr` in the **Go offline?** confirmation sheet (or keep the default `Until switched`). Backed by a Doze-safe `AlarmManager` wakeup (`setExactAndAllowWhileIdle` with automatic fallback) and an in-process timer, with live countdown and one-tap **Cancel timer** on Home.
- **Quick Settings Wi-Fi and data lock:** While Going Dark holds the phone in verified offline mode, both an in-app observer (`OfflineGuard`, watching `WIFI_STATE_CHANGED` and `Settings.Global`) and the privileged Shizuku daemon (`OfflineService.setOfflineLock`, running under `uid 2000` even if Going Dark is closed from Recents) watch Wi-Fi and mobile data. Turning either toggle back on in Quick Settings or Android Settings switches it straight back off and logs the event until you **Go online**.
- **Confirmation and emergency calls:** Going offline asks for confirmation first and keeps a warning card visible while any cellular radio is off, since emergency calls cannot connect without radio power on many carriers.
- **Ongoing offline notification:** After a verified offline transition, Going Dark posts an ongoing notification (*Going Dark · Offline mode*) listing what will be restored and offering a one-tap **Go Online** action. On Android 13+, the app requests notification permission on first use and shows an **Allow notifications** warning card if blocked. On Android 14+, where users can swipe away ongoing notifications, Going Dark re-posts the notice whenever it returns to the foreground while offline.
- **Reboots and Shizuku restarts:** Snapshot data and offline intent survive reboots and force-stops in DataStore. If Shizuku stops while you have saved settings pending, Setup displays a notice reminding you to start Shizuku and restore your connections. (Android typically powers radios back on at boot on its own, and your saved snapshot remains ready once Shizuku reconnects.)

## Design system

State is communicated through surface inversion, typography, and line icons rather than accent colors. The screen inverts with a 600 ms circular reveal originating from the switch thumb only after the device confirms it is offline. When system animations are disabled, transitions use a 150 ms color crossfade instead.

| Token | Online | Offline |
| --- | --- | --- |
| `background` | `#FFFFFF` | `#000000` |
| `surface` | `#F4F4F4` | `#0F0F0F` |
| `border` | `#D9D9D9` | `#2A2A2A` |
| `text` | `#000000` | `#FFFFFF` |
| `text-muted` | `#5C5C5C` | `#A3A3A3` |
| `inverse` | `#FFFFFF` | `#000000` |

Display headlines and titles use **Instrument Serif** 400 (`48/52` and `36/40`). Body copy, uppercase tracked labels, and buttons use **Manrope** (`15/22` regular, `12` medium uppercase with `2sp` tracking, and `16` bold). Both typefaces are bundled under the SIL Open Font License. Cards use `24dp` corners, connection chips use `16dp` corners, and buttons and the `120 x 232dp` switch are full capsules with `1dp` or `2dp` borders and no shadows, gradients, or blur. Layouts adapt cleanly down to `320dp` width at `200%` font scale.

## Project layout

```text
app/src/main/java/com/goingdark/app/
  GoingDarkApplication.kt          App entry; owns StateStore, ShizukuManager, OfflineRepository, OfflineGuard, OfflineTimerScheduler
  MainActivity.kt                  Edge-to-edge Compose host and notification / tile intent handoff
  data/StateStore.kt               DataStore persistence for snapshots, offline intent, timer, and logs
  domain/DeviceState.kt            ActualState model, status derivation, and offline lock policy
  domain/OfflineGuard.kt           Event-driven Wi-Fi and mobile-data lock watcher while offline
  domain/OfflineRepository.kt      Offline/online transitions, radio probing, lock sync, and verification
  domain/OfflineTimer.kt           Optional auto-restore presets, AlarmManager scheduler, and receiver
  domain/UpdateManager.kt          HTTPS release manifest checks, SHA-256 verification, installer handoff
  notification/OfflineNotifier.kt  Ongoing offline notification and Go Online action
  shizuku/ShizukuManager.kt        Shizuku binder lifecycle, permissions, and UserService binding
  shizuku/OfflineService.kt        Shell-process UserService (svc, settings, ITelephony, ISub, lock guard)
  tile/GoingDarkTileService.kt     Quick Settings tile for shade status and one-tap toggling
  ui/GoingDarkApp.kt               Setup, Home, and Diagnostics screens plus circular reveal
  ui/GoingDarkViewModel.kt         UI state flows, periodic polling, and operation runner
  ui/PlateComponents.kt            Monochrome switch, buttons, chips, cards, and bottom sheets
  ui/MonoIcons.kt                  Single-weight vector icons
  ui/theme/Theme.kt                Monochrome palettes, Material 3 mapping, and typography
app/src/main/aidl/.../IOfflineService.aidl
app/src/test/java/com/goingdark/app/domain/
  OfflineLockTest.kt               Offline Wi-Fi and mobile-data lock policy tests
  OfflineTimerTest.kt              Auto-restore deadline, expiration, and duration formatting tests
  RecoveryTest.kt                  Dual-SIM readback and partial-failure recovery tests
  StatusDerivationTest.kt          Headline status derivation tests
  UpdateManagerTest.kt             Semantic tag and versionCode comparison tests
```

## Build from source

Requirements: JDK 17 and Android SDK Platform 36 with Build-Tools 36.0.0. Dependency versions are pinned in `gradle/libs.versions.toml` (AGP 8.9.3, Kotlin 2.1.21, Compose BOM 2025.06.01, Shizuku 13.1.5, DataStore 1.1.7).

```powershell
# Windows (PowerShell)
.\gradlew.bat assembleDebug        # -> app\build\outputs\apk\debug\app-debug.apk
.\gradlew.bat testDebugUnitTest    # unit tests for status derivation, recovery, and updates
.\gradlew.bat assembleRelease      # R8-minified release APK (kept rules in app/proguard-rules.pro)
```

```bash
# macOS / Linux
./gradlew assembleDebug testDebugUnitTest
```

Install a local debug build over ADB:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.goingdark.app/.MainActivity
```

## In-app updates

Going Dark checks for a newer release in the background at most once every 24 hours and on demand from **Diagnostics -> Check for updates**. When an update is available, a bottom sheet displays the release notes, downloads the APK over HTTPS with progress, verifies its SHA-256 checksum when provided, and launches the Android package installer.

Update checks are configured via `UPDATE_MANIFEST_URL` in `app/build.gradle.kts` (pointing by default to `https://api.github.com/repos/DavidAroh/going-dark/releases/latest`; setting an empty string disables checks). Two manifest formats are supported:

1. **GitHub latest release API:** Attach an `.apk` asset to a GitHub Release tagged `v<version>` (for example, `v1.2.0`). Tags compare numerically against the installed `versionName`, and the release body is shown as the update notes.
2. **Static HTTPS JSON:**
   ```json
   {
     "versionCode": 3,
     "versionName": "1.2.0",
     "apkUrl": "https://example.org/Going-Dark-v1.2.0.apk",
     "notes": "Bug fixes and device compatibility improvements.",
     "mandatory": false,
     "sha256": "<optional-hex-sha256>"
   }
   ```

To publish an update that installs cleanly over existing copies, increment `versionCode` and `versionName` in `app/build.gradle.kts`, sign the APK with the same signing key used for prior releases, and attach it to the new GitHub Release.

## Device verification checklist

Run through this checklist in Diagnostics and Home when testing on a new phone or Android build:

- [ ] **Setup gate:** Stop Shizuku and confirm Going Dark lands on Setup; start Shizuku over Wireless debugging and grant access to confirm Home opens automatically.
- [ ] **Diagnostics radio test:** Tap **Radio off**, verify readback shows off, and call the phone from another line to confirm it is unreachable; tap **Radio on** and verify signal returns.
- [ ] **Full offline cycle:** Switch offline from Home, verify the emergency-calls warning and ongoing notification appear, and test an incoming call and LAN/Wi-Fi traffic.
- [ ] **Exact restore:** Start from a mixed state (Wi-Fi on with mobile data off, then Wi-Fi off with mobile data on), go offline, and switch back online to confirm previously-off toggles remain off.
- [ ] **Dual SIM (if equipped):** Confirm Diagnostics lists both active subscription IDs, going offline powers down both SIM radios, and going online restores each SIM independently.
- [ ] **Quick Settings lock:** While offline, tap Wi-Fi or Mobile data in Android Quick Settings (both with Going Dark open and after swiping Going Dark from Recents) and confirm Going Dark switches it right back off.
- [ ] **Reboot and Shizuku stop:** Reboot while offline, confirm Setup preserves your saved settings notice while Shizuku is stopped, restart Shizuku, and restore online.

## Known limitations

- **OEM `MODIFY_PHONE_STATE` blocks:** If a manufacturer's telephony service rejects `setRadio*` from `uid 2000` (`shell`), no Shizuku-based app can power down the cellular radio on that build. Going Dark surfaces the refusal rather than reporting a false offline state.
- **Shizuku after reboot:** Wireless-debugging Shizuku sessions stop on reboot and take a tap in Shizuku to restart (pairing persists).
- **Manual changes between offline sessions:** Because pending snapshots are never overwritten, manually going back online in Android Settings and changing your baseline without tapping **Go online** keeps the older snapshot until you either restore or tap **Discard saved settings** in Diagnostics.
- **Emergency calling:** Emergency calls generally cannot connect while the cellular radio is powered off. Restore your settings before placing any call.
