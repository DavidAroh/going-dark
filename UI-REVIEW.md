# Going Dark 1.3.0 interface review

## Scope and coverage

- **Scope:** Setup, Home (online, offline, timed offline countdown, partial/recovery, error states), Diagnostics, the confirmation (with auto-restore duration selector) and in-app update bottom sheets, and the Quick Settings `TileService`.
- **Stack and conventions:** Native Android (Kotlin, Jetpack Compose, Material 3, DataStore, Shizuku). Visual and motion conventions come from [README.md](README.md) and the supplied Monochrome Design System specification (strictly monochrome online/offline inversion, Instrument Serif + Manrope, 4–48 dp spacing scale, 16/24/full radii, 1 dp / 2 dp borders, no shadows/gradients/blur/glass, 600 ms circular reveal from switch thumb, 150 ms reduced-motion crossfade).
- **Review boundary:** All screen layouts and rendered states were reviewed in source and across 10 Paparazzi snapshot renders (standard Pixel 5 and 320 dp width at 200% font scale). Modal bottom sheets (`ConfirmSheet`, `UpdateSheet`), keyboard focus traversal, TalkBack announcements, live circular-reveal timing, and Galaxy A17 cellular radio control were reviewed in source only because no physical device or emulator is connected; those runtime checks are marked **Not verified** below.
- Paths below are relative to `app/src/main/java/com/goingdark/app/`.

| Domain | Evidence inspected | Result |
| --- | --- | --- |
| Accessibility | `ui/PlateComponents.kt` (`DarkSwitch`, `MonoBottomSheet`, `ConfirmSheet`, `UpdateSheet`, `SetupStep`, `ConnectionChip`), `ui/GoingDarkApp.kt` (`Masthead`, headings, live regions) | Clear (all findings fixed) |
| Layout | `ui/GoingDarkApp.kt` (`ScreenColumn`, `HomeScreen`, `SetupScreen`, `DebugScreen`), `ui/PlateComponents.kt` (`MonoBottomSheet`, `ConnectionChip`, `DetailLine`), 10 Paparazzi renders (standard + 320 dp / 200% font scale) | Clear (all findings fixed) |
| Writing | `ui/GoingDarkApp.kt`, `ui/PlateComponents.kt`, `ui/GoingDarkViewModel.kt`, `domain/DeviceState.kt`, `domain/OfflineRepository.kt`, `notification/OfflineNotifier.kt` | Clear (all findings fixed) |
| Typography | `ui/theme/Theme.kt`, bundled font assets (`instrument_serif_regular.ttf`, `manrope_*.ttf`), `ui/PlateComponents.kt` (`UpdateSheet` progress), `ui/GoingDarkViewModel.kt` punctuation | Clear (all findings fixed) |
| Colors | `ui/theme/Theme.kt` palettes, `ui/PlateComponents.kt` component surfaces/borders, programmatic WCAG 2.2 contrast calculation across all 10 foreground/background pairs | Clear |
| UI | `ui/PlateComponents.kt`, `ui/MonoIcons.kt`, `ui/GoingDarkApp.kt`, 10 Paparazzi renders | Clear (all findings fixed) |
| Motion | `ui/GoingDarkApp.kt` (circular reveal + reduced-motion fallback), `ui/PlateComponents.kt` (`DarkSwitch` spring, `MonoBottomSheet` enter, `rememberReducedMotion`) | Clear (all findings fixed) |

## Findings addressed

| Severity | Domain | Location | Before | After | Why |
| --- | --- | --- | --- | --- | --- |
| HIGH | Writing | `domain/DeviceState.kt:13-39`, `domain/OfflineRepository.kt:128-196` | An unread or disappearing SIM could be omitted from status derivation, allowing a partial offline state to read as offline. | Require a reading for every enumerated and saved SIM (`withExpectedSims`, `verifiedOfflineFor`) and surface missing SIM IDs in `partialExplanation`. | Prevents misleading offline status when dual-SIM verification is incomplete. |
| HIGH | Layout | `ui/GoingDarkApp.kt:425-428` | A partially failed offline transition left no primary recovery button once the user dismissed the error or reopened the app. | Show full-width `PrimaryButton("Restore saved settings")` above `DarkSwitch` whenever `persisted.recoveryPending` is true. | Guarantees a clear recovery path from partial failure across app restarts. |
| HIGH | Accessibility | `ui/PlateComponents.kt:314-364` | `DarkSwitch` relied on raw tap gestures and manual semantics without keyboard focus treatment. | Use `Modifier.toggleable(role = Role.Switch)` alongside vertical drag, explicit TalkBack action/state descriptions, and a high-contrast inner focus ring. | Ensures keyboard, switch-access, and TalkBack users can focus and toggle the primary control (WCAG 2.1.1, 2.4.7, 2.5.7). |
| HIGH | Layout | `ui/PlateComponents.kt:399-438`, `:806-816` | Single-row connection chips and horizontal key-value rows clipped or cramped at 320 dp / 200% text scale. | Adaptively stack `ConnectionChip` rows above 1.25x font scale or below 360 dp, and stack `DetailLine` label/value pairs vertically. | Prevents text clipping and horizontal overflow at 320 dp / 200% zoom (WCAG 1.4.4, 1.4.10). |
| HIGH | Layout | `ui/PlateComponents.kt:580-600` | `MonoBottomSheet` applied full `WindowInsets.safeDrawing` (including top status-bar height) inside the bottom-anchored sheet surface, and did not consume interior taps over the dismissible backdrop. | Apply top safe-drawing insets outside the sheet surface, keep horizontal + bottom insets inside the surface, and consume taps on the sheet column without adding a clickable role. | Prevents phantom top inset voids inside sheets on edge-to-edge devices and prevents accidental dismissal when tapping sheet copy. |
| MEDIUM | Motion | `ui/GoingDarkApp.kt:166-234` | `MonochromeTheme` switched to the new palette on frame 0 before `LaunchedEffect` enabled `revealActive`, causing a 1-frame inverted flash; cold launch on an already-offline phone also triggered a full-screen reveal. | Guard reveal behind `hasInitialReading` so initial load snaps without animation, and drive the frame-0 mask via `revealPending` before `LaunchedEffect` starts the 600 ms `SpecEasing` reveal. | Eliminates the 1-frame theme flash and avoids unprompted motion on cold start. |
| MEDIUM | Accessibility | `ui/PlateComponents.kt:619-785` | Headlines in `ConfirmSheet` and `UpdateSheet` lacked heading semantics. | Mark sheet headlines with `Modifier.semantics { heading() }`. | Enables heading navigation inside modal dialogs for TalkBack users. |
| MEDIUM | UI | `ui/PlateComponents.kt:470-501`, `ui/MonoIcons.kt:34-165` | Warning cards used a subtle border, the offline moon rendered as a faint curved line, and `Calls` / `Cross` icons lacked rounded caps/joins. | Use the spec 2 dp text-color border on `WarningCard`, draw a closed crescent moon path, and unify `StrokeCap.Round` / `StrokeJoin.Round` across `MonoIcons`. | Restores clear visual distinction for warnings, legible offline switch state, and uniform icon stroke geometry. |
| MEDIUM | Layout | `ui/GoingDarkApp.kt:632`, `:703`, `:807`, `ui/PlateComponents.kt:217-239` | Flush-left `MonoTextButton` controls (`Back`, `Clear log`, `Dismiss`) indented 12 dp off the shared left edge, and Setup stacked buttons used an 8 dp gap instead of 12 dp. | Add configurable `contentPadding` with 48 dp minimum width/height on `MonoTextButton` for flush-left actions and standardize stacked button gaps to 12 dp. | Restores consistent shared alignment edges and uniform control spacing across screens. |
| LOW | Writing | `ui/GoingDarkApp.kt:690-775`, `:823`, `ui/GoingDarkViewModel.kt:254-371` | Diagnostics mixed `"Unknown"` with lowercase `"no data"` / `"none yet"` / `"none"`, mixed `"Discard saved state"` with `"Discard saved settings?"`, and `GoingDarkViewModel` used straight apostrophes. | Standardize sentence case (`"No data"`, `"None yet"`, `"None"`), align vocabulary (`"Discard saved settings"` / `"Discard settings"`), and use typographic apostrophes (`’`). | Keeps one consistent voice, capitalization policy, and punctuation style. |
| LOW | Typography | `ui/PlateComponents.kt:734` | Update download percentage rendered with proportional numerals. | Apply `fontFeatureSettings = "tnum"` to the download percentage label. | Keeps changing progress digits horizontally stable. |

No actionable interface findings remain open in the inspected scope.

## Verification

### Passed
- **Unit tests (`.\gradlew.bat testDebugUnitTest --no-daemon`):** 20/20 passed (`OfflineLockTest`: 4, `OfflineTimerTest`: 3, `RecoveryTest`: 5, `StatusDerivationTest`: 5, `UpdateManagerTest`: 3).
- **Android lint (`.\gradlew.bat lintDebug --no-daemon`):** 0 errors, 33 warnings (dependency/PrivateApi informational warnings only).
- **Rendered UI previews (`recordPaparazziDebug` against SDK 34/35 preview harness):** All 10 snapshots rendered and visually inspected in `previews/` (`online`, `offline`, `recover`, `setup`, `debug`, each at standard Pixel 5 and 320 dp / 200% font scale). Confirmed legible sun/crescent switch icons, adaptive stacked chips, wrapped buttons/diagnostics, flush left edge on Diagnostics, and no clipping or overlap.
- **WCAG 2.2 contrast (programmatic luminance check on `Theme.kt` tokens):**
  - Online: text on background **21.00:1**, text on surface **19.09:1**, muted on background **6.69:1**, muted on surface **6.08:1**, disabled button muted on border **4.74:1**.
  - Offline: text on background **21.00:1**, text on surface **19.17:1**, muted on background **8.33:1**, muted on surface **7.60:1**, disabled button muted on border **5.69:1**.
  - All active interactive outlines (`DarkSwitch`, `SecondaryButton`, `WarningCard`, off `ConnectionChip`) use `palette.text` at **21.00:1** (exceeds 3:1 non-text contrast).
- **APK packaging & verification (`assembleDebug`, `assembleRelease`, `zipalign`, `apksigner`, `aapt2`):**
  - `Going-Dark-1.3.0.apk` (R8-minified + resource-shrunk, aligned, APK Signature Scheme v3 verified with SHA-256 cert `570830e7...` matching prior debug-signed releases for in-place upgrade).
  - Confirmed `versionCode=4`, `versionName=1.3.0`, `minSdk=30`, `targetSdk=36`, R8-preserved `OfflineService` / `IOfflineService` / `ShizukuProvider` / `GoingDarkTileService` / `AutoRestoreReceiver`, and updated DEX bytecode.

### Not verified
- **Live Android device / Galaxy A17 testing (`adb devices` returned no attached devices):**
  - Cellular radio control (`ITelephony.setRadio*` / `MODIFY_PHONE_STATE` acceptance on Samsung One UI / Galaxy A17).
  - Live hardware rendering of `ConfirmSheet`, `UpdateSheet`, keyboard focus traversal, TalkBack announcements, and 600 ms circular reveal / 150 ms reduced-motion playback on device.

## Verdict

**Approve** (for all source-inspected and Paparazzi-rendered domains; live device runtime interaction, modal sheet rendering, TalkBack/keyboard traversal, and Galaxy A17 cellular radio verification remain **Not verified** until tested on hardware).
