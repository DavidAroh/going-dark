# Going Dark

One switch turns the phone dark. Online is white paper; offline is black
paper. **Go offline** turns off Wi-Fi, mobile data and the cellular radio
— directly, with no root, no VPN and no airplane mode — so callers cannot
reach the phone, and a fixed notification stays in the shade for as long
as you are offline. **Go online** (the switch, or the notification's
action) restores the settings exactly as they were before. The phone
stays offline until you switch it back.

Built with Kotlin, Jetpack Compose + Material 3, DataStore and coroutines.
All device changes run through a [Shizuku](https://github.com/RikkaApps/Shizuku)
UserService (shell identity). Minimum Android 11 (API 30).

## How it works

```
┌──────────────────────────── app process ────────────────────────────┐
│ MainActivity → Compose UI (Setup / Home / Debug)                    │
│ GoingDarkViewModel → OfflineRepository                              │
│   • reads persisted snapshot + log from DataStore                   │
│   • ShizukuManager: binder/permission state, binds the UserService  │
└──────────────────────────────────┬──────────────────────────────────┘
                                   │ IOfflineService.aidl (Binder)
┌──────────────────── Shizuku UserService (shell, uid 2000) ──────────┐
│ OfflineService                                                      │
│   • svc wifi enable|disable, svc data enable|disable   (shell)      │
│   • settings get global wifi_on / mobile_data          (read back)  │
│   • ITelephony.setRadio* via runtime reflection        (radio)       │
│   • ISub / ISubscriptionManager enumeration                   (both SIMs)  │
└─────────────────────────────────────────────────────────────────────┘
```

### Commands

| Target | Change | Verified by reading back |
|---|---|---|
| Wi-Fi | `svc wifi enable\|disable` | `settings get global wifi_on` |
| Mobile data | `svc data enable\|disable` | `settings get global mobile_data` |
| Cellular radio | hidden `ITelephony.setRadio*` (see below) | hidden `ITelephony.isRadioOn*` |

**Radio signatures are detected at runtime.** The service enumerates every
`setRadio*` method that actually exists on the device (per-subscription
variants first: `setRadioForSubscriber(int, boolean)` on current AOSP,
`setRadioPower(boolean)`, `setRadio(boolean)`, plus any OEM variants),
invokes a candidate, then reads the radio back. Only a candidate whose
effect is *verified* counts, and its signature is logged. Arguments are
built from the declared parameter types (boolean → desired power,
int → subscription id, first String → calling package, later Strings →
null), which covers the `callingPackage`/`featureId` parameters newer
Android versions added. The service asks Android for the active subscription list and falls back to
slot queries. Before an offline transition it must read every listed SIM.
An empty list, a missing radio reading, or a global reading alone cannot
confirm offline status. If a SIM disappears while switching, the saved
snapshot keeps that SIM in the Home verification checks.

> Whether the radio command is *allowed* depends on the manufacturer:
> `ITelephony.setRadio*` checks `MODIFY_PHONE_STATE`, which the shell
> user may or may not satisfy on a given build (Samsung One UI is the
> question mark for the Galaxy A17). If it is refused, Going Dark says so
> plainly — it never claims "Offline" while the radio is still on. The
> exact exception is shown on Home and in the debug log.

### Save / restore rules

- Before the first offline transition, the current Wi-Fi, mobile-data and
  per-SIM radio states are saved to DataStore.
- A saved snapshot is **never overwritten while it is pending** — in
  particular never while already offline, and never after a partial
  failure (e.g. Wi-Fi off but radio still on) when you retry.
- **Go Online restores exactly those values**, including turning *off*
  anything that was off before (e.g. mobile data stays off if it was off).
  SIMs that were not in the snapshot default to radio-on.
- Verification **polls** the actual state for up to 12 seconds after a
  change, because radio power transitions are asynchronous on the modem
  side. (Reading once, immediately, used to make the first tap report
  failure and only a second tap complete — fixed.) The Shizuku service
  may also take a moment to bind after the permission grant, so
  operations wait briefly for it, and the switch stays disabled until the
  service is connected.
- The snapshot is cleared only after a restore is fully verified.
  If the switch fails partway through going offline, **Restore saved
  settings** appears above the switch. This also works after relaunch.
  You can retry offline mode with the switch.
- If there is no snapshot (e.g. state was discarded in Diagnostics),
  Go Online turns Wi-Fi, mobile data and all radios **on** as a recovery
  fallback, and logs that it did so.
- The debug screen has a "Discard saved settings" escape hatch for a
  snapshot that has become stale (e.g. you changed settings by hand in
  system Settings and then went offline again without ever tapping
  Go Online).

### Status is always the truth

The Home headline (Online / Offline / Partially offline / Unknown) is
derived from the *actual* device state, re-read through the service on
resume, after every operation, when the service reconnects, and every
10 seconds while the app lives. Home reflects manual changes on the next read. The switch offers a return online when the phone is verified offline or
when an earlier offline session is still pending.

### Failure behaviour

- **Radio command fails** → the app does **not** show "Offline". It shows
  "Not offline — the cellular radio is still on, so callers can still
  reach you", lists the exact error, and keeps the saved snapshot so
  Go Online can still restore Wi-Fi/data.
- **Emergency calls** → a confirmation dialog warns before going offline,
  and a persistent warning card shows while the radio is off.
- **Reboot / force-close / Shizuku stopped while offline** → the offline
  intent and the snapshot live in DataStore, so nothing is forgotten.
  On launch, if Shizuku is down the app lands on the Setup screen with a
  recovery card: *"This phone was left offline by Going Dark … start
  Shizuku again (steps below), then tap Go Online."* (Note: Android
  itself brings Wi-Fi/radio back at boot; the saved settings are still
  there to restore exactly once Shizuku is back.)
- **Service dies mid-operation** → the error is shown, state is re-read,
  and the snapshot rules above still hold.

### Screens

1. **Setup** — checks Shizuku installed / running / permission granted /
   service connected, with buttons to install or open Shizuku, request
   permission, and numbered wireless-debugging instructions. Reached
   automatically whenever Shizuku is not ready.
2. **Home** — the verified status headline over a 120 × 232 capsule
   switch (tap or drag; the 104 dp thumb springs into place; a progress
   ring shows while the phone is working), Wi-Fi/Data/Calls chips, and
   warnings/errors when they apply. Nothing else.
3. **Fixed offline notification** — an ongoing, non-dismissible notice
   (“Going Dark · Offline mode”, with what will be restored) posted after a
   verified Go Offline and removed after a verified Go Online. Its
   **Go Online** action returns you to the app and restores immediately.
   On Android 13+ the app asks for the notifications permission the
   first time you go offline; if denied, Home shows an "Offline notice
   is hidden" warning with an Allow button. (Android 14+ lets users
   swipe away even ongoing notifications; Going Dark re-posts the notice
   whenever the app next comes to the foreground while offline.)
4. **Diagnostics** — tap the sliders or long-press the “Going Dark” title
   on Home or Setup. Separate **Radio Off** / **Radio On** buttons, full device
   readback, the last working radio signature, saved-state management,
   app updates, and the persistent error log (last 400 lines, survives
   reboot).

### Design system

Strictly monochrome. State is shown by inversion, text and icons, never by
color alone.

| Token | Online | Offline |
|---|---|---|
| background | `#FFFFFF` | `#000000` |
| surface | `#F4F4F4` | `#0F0F0F` |
| border | `#D9D9D9` | `#2A2A2A` |
| text | `#000000` | `#FFFFFF` |
| text-muted | `#5C5C5C` | `#A3A3A3` |
| inverse | `#FFFFFF` | `#000000` |

Type is Instrument Serif 400 for display and titles (48/52 and 36/40) and
Manrope for body 15/22, labels 12 uppercase with 2 sp tracking, and
buttons 16/700. Cards use 24 dp radii, chips 16 dp, the switch and
buttons are full capsules. There are no shadows, gradients, blur or
glass. The screen inverts with a 600 ms circular reveal from the switch
thumb only after the device confirms the state; reduced motion uses a
150 ms color crossfade. Both fonts are under the SIL Open Font License.

## Project layout

```
app/src/main/java/com/goingdark/app/
  GoingDarkApplication.kt      app entry; owns StateStore + ShizukuManager
  MainActivity.kt              Compose host
  data/StateStore.kt           DataStore: snapshot, offline intent, log
  domain/DeviceState.kt        ActualState + status derivation
  domain/OfflineRepository.kt  goOffline / goOnline / debug radio, verification
  shizuku/ShizukuManager.kt    Shizuku binder, permission, UserService binding
  shizuku/OfflineService.kt    UserService (shell proc): svc, settings, ITelephony
  notification/OfflineNotifier.kt  fixed ongoing offline notice + Go Online action
  ui/GoingDarkApp.kt           Setup / Home / Debug screens
  ui/GoingDarkViewModel.kt     UI state, polling, one-shot operations
  ui/theme/Theme.kt            Material 3 light/dark schemes
app/src/main/aidl/.../IOfflineService.aidl
```

The app requests notification access for the offline reminder and uses
internet and package installation permissions for updates. The Shizuku
service handles settings, radio changes and subscription enumeration.
The app process does not request `READ_PHONE_STATE`.

## Build

Requirements: JDK 17, Android SDK platform 36 + build-tools 36
(Android Studio Ladybug+ / any recent setup works).

```powershell
# Windows (PowerShell). On macOS/Linux use ./gradlew equivalents.
.\gradlew.bat assembleDebug        # → app\build\outputs\apk\debug\app-debug.apk
.\gradlew.bat testDebugUnitTest    # unit tests for status, recovery and updates
.\gradlew.bat assembleRelease      # minified release APK (unsigned unless you add a signingConfig)
```

```bash
# macOS/Linux
./gradlew assembleDebug testDebugUnitTest
```

Versions are pinned in `gradle/libs.versions.toml`
(AGP 8.9.3, Kotlin 2.1.21, Compose BOM 2025.06.01, Shizuku 13.1.5,
DataStore 1.1.7). The Shizuku UserService class is kept by name in
`proguard-rules.pro` for release builds — Shizuku loads it by class name.

## Install & first run

```powershell
adb install -r app\build\outputs\apk\debug\app-debug.apk
adb shell am start -n com.goingdark.app/.MainActivity
```

1. Install **Shizuku** (Play Store:
   `moe.shizuku.privileged.api`, or GitHub releases from RikkaApps).
2. Phone Settings → System → Developer options → **Wireless debugging**
   on (enable Developer options first via About phone → tap Build number
   7× if needed).
3. Open Shizuku → wireless-debugging **Start** → pair with the pairing
   code shown in the system dialog. (Once per device; after a reboot you
   normally only tap Start again.)
4. Open Going Dark → **Request permission** → Allow. The app moves to
   Home automatically.
5. **Step-0 radio test first** (per the plan): long-press the title →
   Diagnostics → **Radio Off** → have someone call you → **Radio On** →
   confirm the radio really came back. Only then use the big switch.

## Test checklist

Do these on the Galaxy A17 (Android 17) before trusting the switch daily.
Tick each row; the Diagnostics log should confirm every step.

- [ ] **Setup gate** — uninstall/stop Shizuku → Going Dark shows Setup
      with the failing checks; start Shizuku via wireless debugging +
      grant permission → Home appears without restarting the app.
- [ ] **Step-0 radio test** — Diagnostics → Radio Off (verified in
      readback) → call the phone: caller hears unreachable/not-available
      (carrier-dependent) → Radio On → radio verified back, signal
      returns. *This decides whether the whole feature works on this
      device; if the log shows a `MODIFY_PHONE_STATE` SecurityException,
      radio-off is blocked by Samsung and the app will (correctly) refuse
      to claim Offline.*
- [ ] **Incoming call while offline** — Go Offline via the switch →
      status Offline, emergency-calls warning visible → call from
      another phone → unreachable; SMS/data also dead on Wi-Fi-off LAN.
- [ ] **Restore** — Go Online → Wi-Fi/data/radio back *exactly* as before
      (test with a mixed starting point: Wi-Fi on + data off, and
      Wi-Fi off + data on; the "off" one must stay off).
- [ ] **Reboot while offline** — Go Offline → reboot → Shizuku is down →
      Going Dark shows the recovery card with your saved settings →
      restart Shizuku → Home → Go Online restores. (Expect Android to
      have re-enabled radio/Wi-Fi itself at boot; Going Dark's saved
      state is what guarantees the exact restore and the instructions.)
- [ ] **Shizuku stopped while offline** — Go Offline → stop Shizuku
      (force-stop/clear from recents per your setup) → app shows
      not-connected guidance and keeps the snapshot → restart Shizuku →
      Go Online works.
- [ ] **Force-close while offline** — Go Offline → Settings → force-stop
      Going Dark → reopen (Shizuku still running) → status reflects
      reality; Go Online restores.
- [ ] **Single SIM** — one SIM: full cycle, call test both directions.
- [ ] **Dual SIM** — two SIMs: Diagnostics readback lists both
      subscriptions; Go Offline turns **both** radios off (verify by
      calling each number); Go Online restores each radio per the
      snapshot (test with one SIM's radio pre-off in the snapshot).
- [ ] **Manual override** — while "offline", turn Wi-Fi back on in
      system Settings → Home changes to Partially offline within ~10 s
      / on resume, naming what is still on. Restore still available.
- [ ] **Partial-failure honesty** — if you can provoke one (e.g. radio
      blocked build): approve Go Offline → app must show
      "Not offline — the cellular radio is still on…callers can still
      reach you" plus the raw error, with Wi-Fi/data restored-or-not
      clearly listed. It must never show a plain "Offline".
- [ ] **Emergency warning** — the confirm dialog appears before every
      Go Offline from the Online side; the persistent warning card shows
      whenever the radio is off.

## In-app updates

Going Dark checks for a newer release on launch (at most once every
24 hours, silently) and when you tap **Check for updates** in
Diagnostics (long-press the masthead). If a newer version exists, a
sheet shows the notes, downloads the APK with progress, verifies it
(SHA-256 when the manifest provides one), and hands off to the system
installer. Tapping **Later** snoozes that exact version; manual checks
ignore the snooze. A manifest can mark an update `mandatory` to remove
the Later option.

**One-line configuration:** set `UPDATE_MANIFEST_URL` in
`app/build.gradle.kts` (`defaultConfig.buildConfigField`). Two source
shapes are supported:

1. **GitHub latest release** (default value): point it at
   `https://api.github.com/repos/<owner>/<repo>/releases/latest`,
   create a release with the APK attached as an asset (name it
   `going-dark-v<version>.apk`). The tag (e.g. `v1.2.0`) becomes the
   version and the release body becomes the notes. Tags are compared
   numerically against the installed version name. An explicit Android
   version code takes precedence if supplied.
2. **Static JSON** anywhere HTTPS:
   `{"versionCode":3,"versionName":"1.2.0","apkUrl":"https://…/going-dark.apk","notes":"…","mandatory":false,"sha256":"…"}` (`sha256` optional but recommended).

**To ship an update:** bump `versionCode`/`versionName` in
`app/build.gradle.kts`, build with the **same signing key** as the
build users already have (the debug key from the machine that built
their copy, or configure a release keystore once and reuse it), upload
the APK as the new release asset. First install needs Android's
"install unknown apps" allowance for Going Dark — the update sheet
sends the user straight to that Settings screen.

## Known limitations

- **OEM radio lockdown.** If Samsung's telephony service refuses
  `setRadio*` for the shell user, no Shizuku app can turn the radio off
  on that build. Going Dark surfaces the exact refusal instead of
  pretending. (Fallbacks from the plan — carrier call-forwarding codes —
  are carrier-dependent and deliberately not in v1.)
- **Shizuku must be restarted after every reboot** (wireless-debugging
  start). Pairing persists, so it is a few taps; the Setup screen walks
  through it and shows your saved settings in the meantime.
- **Stale-snapshot edge:** if you go back online *manually* in system
  Settings, change defaults, then go offline again without tapping
  Go Online in between, the older snapshot is kept (by design — it is
  never overwritten while pending). Diagnostics shows the saved values
  and offers **Discard saved settings** for exactly this case.
- Emergency calling while the radio is off may be unavailable, varies by
  carrier/device, and is warned about in the UI. Use with care.
