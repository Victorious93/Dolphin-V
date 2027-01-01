# Victorious Framework: Auto-Tune Guide (living document)

Last synchronized with: the upstream sync in #12 (upstream `eb282819b2`), on `master`.
Confidence labels: **[Certain]** verified directly, **[Likely]** strong inference, **[Guessing]** assumption.

| Item | Status |
| --- | --- |
| Finished | Tuner logic (`AutoTuner`, `TuneLadder`, `DeviceTier`, `SpeedNormalizer`) with 17 unit tests, including a randomized invariant test; CI workflow; speed-limit and interruption fixes; result viewer and reset in game properties; automatic mode, which tunes each game by itself the first time it runs on a phone (`AutoTuneLaunchPolicy`, 8 unit tests); thermal pause (`ThermalGate`, `AutoTuner.restartWindow`, 5 unit tests); fingerprint that includes the video backend and custom GPU driver (`DeviceFingerprint`, 5 unit tests); in-app log sharing (`AutoTuneLog`, 5 unit tests) |
| In progress | On-device bug testing (see section 6) |
| Next | On-device testing (section 6); nothing else can be built responsibly before its results |
| Deferred | CPU-side and accuracy tuning (blocked by policy, see section 4) |
| Abandoned | None |

**[Certain]** Verified by GitHub Actions on the first merge: the JVM unit tests pass, and `:app:assembleDebug` builds the full app, native code included, and produces a debug APK. Everything the first version did compile.

**[Certain]** Not verified by anything: how the tuner behaves on a real phone. No test has run the controller, the store, the activity hook or the JNI getter. Compiling proves none of it works.

**[Certain]** C++ formatting is unchecked against the project's formatter (it wants clang-format 19.1; the sandbox had 18.1.3). The one JNI function follows its neighbors by hand.

**Bugs found by re-reading against the native config code, and their fixes:**

1. **Speed limit confused the tuner.** `GetSpeed()` is a ratio, and the app has its own speed-limit setting. At a 50% limit full speed reads 0.5 and looked like lag. Fixed: `SpeedNormalizer` divides by the configured limit, and samples are skipped (with one log line) when the limit is unlimited or invalid. A test shows the unnormalized failure and the normalized fit.
2. **Rotating the phone left a half-finished run.** `EmulationActivity` declares no `configChanges`, so rotation recreates it and the controller was lost mid-run with no result saved. Fixed: when a run is interrupted while the game keeps running, the settings from before the run are restored and the user is told. **[Likely]** This works; it is Android-only code that no test exercises.
3. **A run could never end.** If no usable speed sample ever arrived (for example with the speed limit set to unlimited), the tuner waited forever behind a "keep playing" toast. Fixed: the controller gives up after 15 minutes, restores the earlier settings and says why. A test documents that the tuner alone cannot give up.
4. **The skip message was misleading.** 8 of the 1,887 shipped game-config files set MSAA or anisotropy, so those games always count as overridden and tuning skips them; "Clear Game Settings" cannot remove a built-in config. The message now says the settings may come from a built-in config and that clearing removes only the user's own.
5. **The "different system build" toast repeated on every launch.** It now shows once per game per app process.
6. **Per-window logging** was missing. Every finished window now logs its level, median, low-decile speed, sample count and verdict, so calibration data comes straight from `adb logcat -s Dolphin:I | grep AutoTune`.

**Verified without a phone (bug-testing pass):**

- **[Certain]** `Log.info` always calls `android.util.Log.i("Dolphin", ...)`, so `adb logcat -s Dolphin:I | grep AutoTune` shows the tuner's lines.
- **[Certain]** 3,000 random devices (non-monotonic per-rung speeds, noise, dropped samples, random config) satisfy the tuner's invariants: every rung visited at most once and by single steps, a bounded run, FITTED picks the highest passing rung, NOT_ACHIEVABLE only when nothing passed. The test was mutation-checked: it fails when the tuner is deliberately broken in four different ways.
- **[Likely]** The properties dialog and the running game use the same game ID, because both come from the disc's `GetGameID()`. Confirm on the phone.

**Checked and found not to be a problem:** tuned values go to the runtime config layer, which `BootManager` clears when emulation ends, and the app's save-on-stop writes only the base layer. **[Certain]** from the source: the tuned values cannot leak into the global config.

## 2. What it does

The user opens a disc game's properties and picks **Auto-Tune Performance (Victorious)**. The game launches and the tuner samples emulation speed once per second while the user plays normally. It starts at a rung chosen from the device tier, then moves one rung at a time up or down a fixed quality ladder, measuring each rung, and stops at the highest rung that holds full speed. The result is stored for that game on that device and re-applied at the start of later sessions.

If no rung holds full speed, or lowering quality stops helping, the tuner says so instead of pretending: the game is limited by something these settings do not control, most likely the CPU. **[Likely]** That is the common case for GameCube and Wii emulation on phones, so expect some games to end with that message.

### Automatic mode

**Auto-Tune Games Automatically (Victorious)**, in Settings, Graphics, Enhancements (global settings only), is on by default. When a game finishes booting, `AutoTuneLaunchPolicy.decide` picks one action:

| Situation | Action |
| --- | --- |
| Started with **Auto-Tune Performance** from the game's properties | Tune (never limited) |
| A result is saved for this phone and system build | Apply it |
| Automatic mode on, nothing current saved, fewer than 2 automatic runs on this fingerprint | Tune automatically, with its own toast saying how to turn it off |
| A stale result, and automatic mode off or out of tries | Say once that it is stale (as before) |
| Otherwise | Nothing |

- An automatic run that ends early (rotation, closing the game, the 15-minute timeout) still counts, so a game that never finishes is not retuned on every launch. The interrupted toast says whether it will try again.
- The count is stored per game with the device fingerprint, so a system update starts it over. **Clear Result** also resets it, so the next launch tunes again.
- When the game already sets one of the three settings (the user, a game INI or a shipped config), an automatic run is skipped with a log line only, not the toast, because it would repeat on every launch.
- The switch and the counts live in a separate preferences file (`victorious_autotune_settings`), not in the results file whose keys are game IDs, and not in Dolphin's native config.
- **[Guessing]** Two attempts and default-on were chosen by reasoning; change `MAX_AUTOMATIC_ATTEMPTS` or `AutoTuneStore.AUTOMATIC_DEFAULT` and the tests that encode them.

### Thermal pause

Each sample first checks `PowerManager.getCurrentThermalStatus()` (Android 10 and later; older phones report unknown and never pause).

- **Light and moderate** throttling are measured through: they are what a phone does in a long session, so a result measured through them holds in real play.
- **Severe and above** pause measurement, with one toast per run. When the phone cools, `AutoTuner.restartWindow` throws away the samples of the window in progress and waits the 5 s settle time before measuring the same rung again, so no window mixes speeds from before and after the pause. Paused time still counts toward the 15-minute limit.
- Every window log line ends with `thermal=<status>`.
- **[Guessing]** Pausing at severe rather than moderate was chosen by reasoning; it is `ThermalGate.PAUSE_AT`.

### Sharing the log

Every Auto-Tune log line also goes, with a timestamp, into a bounded log (newest 400 lines, all games). It is saved when a run ends or is abandoned and when the game closes. **Auto-Tune Result (Victorious)** in a game's properties has **Share Log**, which opens Android's share sheet with the text, so a test needs no computer or adb. Each run's log starts with the device fingerprint, RAM and core count; it holds no account or personal data. Nothing is sent anywhere unless the user shares it.

## 3. Architecture

All new code is in `Source/Android/app/src/main/java/org/dolphinemu/dolphinemu/features/autotune/`.

| File | Android deps | Role |
| --- | --- | --- |
| `TuneLevel.kt` | none | `TuneLevel` (resolution, MSAA, anisotropy) and `TuneLadder.LEVELS`, ordered cheapest to costliest |
| `DeviceTier.kt` | none | `LOW`/`MID`/`HIGH`, RAM and core-count classifier, starting rung per tier |
| `AutoTuner.kt` | none | State machine: feed it speed samples and a clock, it returns `Continue`, `Apply(level)` or `Done(result)`; steps carry the finished window's report |
| `ThermalGate.kt` | none | Which Android thermal statuses pause measurement |
| `SpeedNormalizer.kt` | none | Converts measured speed to a ratio of the configured speed limit; null when it cannot be judged |
| `DeviceProfiler.kt` | yes | Reads RAM, cores, SoC model, system build, video backend and custom driver into a `Profile` with a fingerprint |
| `DeviceFingerprint.kt` | none | Builds the fingerprint string |
| `AutoTuneLog.kt` | none | Bounded list of the newest 400 log lines, saved by `AutoTuneStore` under `log` in `victorious_autotune_settings` when a run ends |
| `AutoTuneStore.kt` | yes | Saved result per game ID in `SharedPreferences` (`victorious_autotune`); automatic switch and per-game automatic-run counts in `victorious_autotune_settings` |
| `AutoTuneLaunchPolicy.kt` | none | What to do when a game boots: requested run, automatic run, apply saved, report stale, or nothing |
| `AutoTuneAutomaticSetting.kt` | yes | The automatic switch as an `AbstractBooleanSetting`, backed by `AutoTuneStore` |
| `AutoTuneController.kt` | yes | Main-thread loop: samples speed, applies levels, saves results, shows toasts |

Integration points outside that folder:

- `NativeLibrary.GetEmulationSpeed()` (Kotlin) bound to a JNI function in `jni/MainAndroid.cpp` that returns `PerformanceMetrics::GetSpeed()`. It is a read-only host metric where 1.0 means full speed.
- `EmulationActivity`: new `EXTRA_AUTOTUNE` intent extra, an `autoTune` launch parameter (default false, so existing callers are unchanged), and `startAutoTuneOnce()` called from `onTitleChanged()`, which runs after a successful boot and hands the decision to `AutoTuneController.onGameStarted`.
- `SettingsFragmentPresenter.addEnhanceSettings`: the automatic switch at the top, global settings only.
- `GamePropertiesDialog`: two menu items, shown for discs only: **Auto-Tune Performance (Victorious)** starts a tuning run, and **Auto-Tune Result (Victorious)** shows the saved level, outcome and date, says when the result is stale and will not be applied, and offers **Clear Result**.
- `strings.xml`: strings all prefixed `autotune_` or `properties_autotune`.
- `app/build.gradle.kts`: `testImplementation("junit:junit:4.13.2")`.

### Tuner algorithm

Each rung is measured over a window of 15 s after a settle period (20 s after boot, 5 s after each change). A window passes when its 10th-percentile speed is at least 0.95, so a rung with regular stutter does not pass on a good average alone.

- Pass: move up one rung unless that rung was already tested or the ladder is exhausted; otherwise finish with the highest passing rung.
- Fail after a pass at a lower rung: finish with that lower rung.
- Fail with nothing passing yet: move down one rung. If the median gained less than 0.03 from the rung above, stop early as **not achievable** (lowering quality is not helping). The kept rung is the highest quality whose median is within 0.03 of the best median seen, so the picture is not degraded for nothing.
- Fail at the lowest rung: finish as not achievable, same rung choice.
- Zero-speed samples are discarded; a window needs at least 10 real samples.
- Every step moves to an untested rung, so it ends in at most six windows. The tests assert this bound.

## 4. Implementation decisions and the policy boundary

**[Certain]** `AGENTS.md` and `Contributing.md` forbid AI-made changes related to the behavior of the emulated console and forbid using an LLM to obtain console information. Therefore the tuner controls only three host-side rendering settings: internal resolution (`GFX_EFB_SCALE`), MSAA (`GFX_MSAA`) and anisotropic filtering (`GFX_ENHANCE_MAX_ANISOTROPY`).

**[Likely]** These sit outside the restriction because they change how the phone draws the image, not what the console does. The policy does not define the boundary, so this is an interpretation. Do not add CPU core, MMU, CPU clock, EFB access, shader-mode or per-game compatibility settings to the ladder without a human deciding that they are in bounds and choosing the values.

Other decisions:

- **Measure, do not look up.** No table of phone models or games exists, because it would go stale and could not be verified. Measured speed on the user's phone is the evidence.
- **Runtime layer only.** Values are written to `NativeConfig.LAYER_CURRENT`. The game's INI is never edited, so nothing the user set by hand can be overwritten.
- **Refuse to override the user.** Before the first write, `isOverridden` is checked on all three settings. If any layer above Base sets one (a per-game INI, a shipped game config), tuning and apply-saved both skip, and tuning tells the user why.
- **Results in preferences, not INI.** This keeps "Clear Game Settings" from silently deleting a measurement.
- **Stale results are not applied.** A saved result stores the device fingerprint (`DeviceFingerprint.compose`): manufacturer, model, SoC, SDK level, a hash of the Android build fingerprint, the active video backend, and the GPU driver (`system`, or the custom driver's library name and package driver version). After a system update, a backend switch or a driver change the saved result is not applied; automatic mode re-tunes, otherwise a toast asks for a re-tune. Changing the format made results saved by earlier builds stale once.
- **[Certain]** The system driver's exact Vulkan version is not in the fingerprint: reading it (`GpuDriverHelper.getSystemDriverInfo`) loads and unloads the Vulkan library, which must not happen while a game uses it. It changes with the system build, which is covered.
- **[Likely]** The result viewer computes the fingerprint with no game running, so it sees the global video backend. For a game with its own backend in its settings, the viewer can call a result stale that the game itself still applies, or the reverse.
- **Ladder and thresholds are guesses.** **[Guessing]** The six rungs, the 0.95 pass speed, the 0.03 plateau gain, the window lengths, and the tier thresholds (below 5000 MB or under 6 cores is LOW; 7000 MB or more with 8 or more cores is HIGH; Android reports less than marketed RAM) were chosen by reasoning, not measurement. Tune them from real devices.
- **Value semantics** were confirmed from `arrays.xml`: resolution 1 to 6 times native, MSAA 1/2/4/8, anisotropy index 0 to 4.

## 5. Maintenance procedures

- **Run the logic tests** with no Android SDK: compile `TuneLevel.kt`, `DeviceTier.kt`, `AutoTuner.kt`, `SpeedNormalizer.kt` and `src/test/.../AutoTunerTest.kt` with a Kotlin compiler and run with JUnit 4. In the Android build, `./gradlew :app:testDebugUnitTest` runs them; CI does exactly that on every push and pull request (**[Certain]**, `.github/workflows/android-build.yml`).
- **CI** also assembles the debug APK and uploads it as the `victorious-dolphin-debug-apk` artifact. The APK job validates the Gradle wrapper before fetching submodules, because the validator rejects a sample wrapper inside `Externals/SDL`; do not reorder those steps.
- **Change the ladder** by editing `TuneLadder.LEVELS` only. Keep it ordered cheapest to costliest; `ladderIsStrictlyOrderedByCost` and the value-range assertion will catch mistakes. Saved results whose level is no longer on the ladder are discarded by `AutoTuneStore.load`.
- **Change thresholds** in `AutoTuner.Config` and `DeviceTier.classify`, then update the tests that encode them.
- **Get the log** from any game's properties: **Auto-Tune Result (Victorious)**, then **Share Log**.
- **Reset a game's result** from the game's properties: **Auto-Tune Result (Victorious)**, then **Clear Result**.
- **Sync with upstream** with a plain `git merge` of dolphin-emu/dolphin master in its own PR, and merge that PR with a merge commit, not a squash. The last sync (#12, upstream `eb282819b2`) had no conflicts; upstream changed some Android files but no Auto-Tune file or hook, and `strings.xml` merged automatically. Upstream now fetches mGBA, SDL, libusb, zlib-ng, lz4, glslang and Qt with CMake FetchContent instead of submodules.
- **Commits and PR titles** on this repo must contain the robot emoji, per `AGENTS.md`. Upstream Dolphin does not accept AI-authored pull requests, so keep this work on the fork.

## 6. Remaining work

Bug testing on a real phone is the main item. Install the debug APK from the latest CI run, then:

1. **Regression:** with automatic mode **off**, launch games normally with no saved result; behavior and settings screens must be unchanged.
2. **Automatic mode:** with it on (the default), the first launch of an untuned game must show the automatic toast and finish a run; the next launch must apply the result with no toast. Close the game mid-run twice: the first time the toast says it will try again, the second time it does not, and the third launch must not tune. The switch must appear in Settings, Graphics, Enhancements and not in a game's own settings.
3. **Menu:** the Auto-Tune item appears for disc games and not for WiiWare.
4. **Tuning runs:** one GPU-bound game (expect a fitted result) and one CPU-bound game (expect the "limited by the CPU" message after about two windows).
5. **Custom settings:** a game with its own resolution, MSAA or filtering set must skip tuning and show the toast. Shipped configs for a handful of titles do the same.
6. **Saved result:** relaunch a tuned game; the saved level must apply.
7. **Speed limit:** run a tune with the emulation speed set to 50%; it must judge against 50%, not 100%.
8. **Interruption:** pause mid-tune, and rotate the phone mid-tune; rotation must restore the earlier settings and show the toast.
9. **Result viewer:** after a tune, open **Auto-Tune Result (Victorious)** in the game's properties; it must show the level, outcome and date, and **Clear Result** must make the next launch skip apply-saved. **[Likely]** The game ID the dialog uses and the one the controller saves under are the same string (both are the disc's game ID); check that the viewer finds the result right after a tune.
10. **Timeout:** set the emulation speed limit to unlimited and start a tune; after 15 minutes it must give up, restore the old settings and show the toast.
11. **Thermal pause:** on a phone that heats up, play a demanding game until `thermal=severe` shows in the log; the pause toast must show once, and after cooling the log must say it measures the level again.
12. **Driver and backend change:** tune a game, then switch the video backend (or pick a custom GPU driver); the next launch must re-tune with automatic mode on.
13. **Share Log:** after a run, open **Auto-Tune Result (Victorious)** and tap **Share Log**; the share sheet must open with recent lines, and after closing and reopening the app the lines must still be there. With no run yet it must say there is no log.
14. **Capture** the toast text, the phone model and the log for every run (**Share Log** in a game's Auto-Tune result, or `adb logcat -s Dolphin:I | grep AutoTune`).

Open questions that only a phone can answer:

- **[Guessing]** Changing the three settings mid-game takes effect live as on desktop.
- **[Guessing]** The 5 s settle time is enough after a resolution or MSAA change; if pipeline and texture rebuilds stutter longer, good rungs will be marked as failing and the tuner will undershoot. The per-window log shows this.
- **[Likely]** The in-game settings screen shows the three tuned settings as overridden for that session.
- After an interrupted run, a previously saved result is not re-applied in the recreated activity, because the restored values already count as an override. Re-run Auto-Tune, or relaunch the game.
- Calibrate the ladder and thresholds on at least one low-end and one high-end phone.

## 7. Future improvements

- ~~Tell CPU-bound from GPU-bound directly by comparing `GetSpeed()` with `GetMaxSpeed()`.~~ Ruled out. **[Certain]** from `PerformanceMetrics::CountPerformanceMarker`: max speed divides emulated time by wall time minus throttle sleep only (`CountThrottleSleep`, called from `CoreTiming`). Time the CPU thread spends waiting on the GPU counts as work, and a game that is not reaching full speed does not throttle-sleep at all, so max speed equals speed whether the CPU or the GPU is the limit. The plateau test stays the way to tell. A real split would need per-thread busy time from the native side, which is new native instrumentation and should wait for phone data showing the plateau test gets it wrong.
- Optional background re-tune prompt when a saved result goes stale.
- Any CPU-side tuning, only if the maintainers' policy is clarified and a human supplies the values.
