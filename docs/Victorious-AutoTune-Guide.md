# Victorious Framework: Auto-Tune Guide (living document)

Last synchronized with: first implementation commit on branch `ccr-134a09ae-e7ogzi`.
Confidence labels: **[Certain]** verified directly, **[Likely]** strong inference, **[Guessing]** assumption.

## 1. Current status

| Item | Status |
| --- | --- |
| Finished | Pure decision logic (`AutoTuner`, `TuneLadder`, `DeviceTier`) and its 10 unit tests |
| In progress | On-device verification of everything that touches Android or native code |
| Deferred | CPU-side and accuracy tuning (blocked by policy, see section 4); GPU-driver-aware tiers; thermal awareness |
| Abandoned | None |

**[Certain]** The unit tests were compiled with `-Werror` and run on a JVM and passed (10 of 10).

**[Certain]** None of the following has been compiled or run, because the build container has no Android SDK or NDK: `DeviceProfiler`, `AutoTuneStore`, `AutoTuneController`, the `EmulationActivity` and `GamePropertiesDialog` edits, the `NativeLibrary.GetEmulationSpeed` binding, and the C++ JNI function in `MainAndroid.cpp`. Treat all of it as untested until it has been built and run on a phone.

**[Certain]** C++ formatting was not checked with the project's formatter. The repo wants clang-format 19.1; the container has 18.1.3, which rejects the project's `.clang-format`. The JNI addition follows its neighbors by hand and stays under 100 columns.

## 2. What it does

The user opens a disc game's properties and picks **Auto-Tune Performance (Victorious)**. The game launches and the tuner samples emulation speed once per second while the user plays normally. It starts at a rung chosen from the device tier, then moves one rung at a time up or down a fixed quality ladder, measuring each rung, and stops at the highest rung that holds full speed. The result is stored for that game on that device and re-applied at the start of later sessions.

If no rung holds full speed, or lowering quality stops helping, the tuner says so instead of pretending: the game is limited by something these settings do not control, most likely the CPU. **[Likely]** That is the common case for GameCube and Wii emulation on phones, so expect some games to end with that message.

## 3. Architecture

All new code is in `Source/Android/app/src/main/java/org/dolphinemu/dolphinemu/features/autotune/`.

| File | Android deps | Role |
| --- | --- | --- |
| `TuneLevel.kt` | none | `TuneLevel` (resolution, MSAA, anisotropy) and `TuneLadder.LEVELS`, ordered cheapest to costliest |
| `DeviceTier.kt` | none | `LOW`/`MID`/`HIGH`, RAM and core-count classifier, starting rung per tier |
| `AutoTuner.kt` | none | State machine: feed it speed samples and a clock, it returns `Continue`, `Apply(level)` or `Done(result)` |
| `DeviceProfiler.kt` | yes | Reads RAM, cores, SoC model and system build into a `Profile` with a fingerprint |
| `AutoTuneStore.kt` | yes | Saved result per game ID in `SharedPreferences` (`victorious_autotune`) |
| `AutoTuneController.kt` | yes | Main-thread loop: samples speed, applies levels, saves results, shows toasts |

Integration points outside that folder:

- `NativeLibrary.GetEmulationSpeed()` (Kotlin) bound to a JNI function in `jni/MainAndroid.cpp` that returns `PerformanceMetrics::GetSpeed()`. It is a read-only host metric where 1.0 means full speed.
- `EmulationActivity`: new `EXTRA_AUTOTUNE` intent extra, an `autoTune` launch parameter (default false, so existing callers are unchanged), and `startAutoTuneOnce()` called from `onTitleChanged()`, which runs after a successful boot.
- `GamePropertiesDialog`: the new menu item, shown for discs only.
- `strings.xml`: six strings, all prefixed `autotune_` or `properties_autotune`.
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
- **Stale results are not applied.** A saved result stores the device fingerprint, which includes a hash of the Android build fingerprint. After a system update (and therefore possibly a new GPU driver) the saved result is ignored with a toast asking for a re-tune.
- **Ladder and thresholds are guesses.** **[Guessing]** The six rungs, the 0.95 pass speed, the 0.03 plateau gain, the window lengths, and the tier thresholds (below 5000 MB or under 6 cores is LOW; 7000 MB or more with 8 or more cores is HIGH; Android reports less than marketed RAM) were chosen by reasoning, not measurement. Tune them from real devices.
- **Value semantics** were confirmed from `arrays.xml`: resolution 1 to 6 times native, MSAA 1/2/4/8, anisotropy index 0 to 4.

## 5. Maintenance procedures

- **Run the logic tests** with no Android SDK: compile `TuneLevel.kt`, `DeviceTier.kt`, `AutoTuner.kt` and `src/test/.../AutoTunerTest.kt` with a Kotlin compiler and run with JUnit 4. In the Android build, `./gradlew :app:testDebugUnitTest` should pick the test up (**[Likely]**, not run).
- **Change the ladder** by editing `TuneLadder.LEVELS` only. Keep it ordered cheapest to costliest; `ladderIsStrictlyOrderedByCost` and the value-range assertion will catch mistakes. Saved results whose level is no longer on the ladder are discarded by `AutoTuneStore.load`.
- **Change thresholds** in `AutoTuner.Config` and `DeviceTier.classify`, then update the tests that encode them.
- **Reset a game's result** by clearing the app's `victorious_autotune` preferences (there is no per-game reset UI yet).
- **Commits and PR titles** on this repo must contain the robot emoji, per `AGENTS.md`. Upstream Dolphin does not accept AI-authored pull requests, so keep this work on the fork.

## 6. Remaining work

1. Build the app and confirm it compiles (Kotlin and the JNI function).
2. Confirm on a phone that `GetEmulationSpeed()` returns about 1.0 at full speed and that changing the three settings through `LAYER_CURRENT` mid-game actually changes the picture and cost. **[Guessing]** This works live as it does on desktop, but it is unverified.
3. Confirm `isOverridden` is false for a game with no custom settings, since a shipped game config that sets one of the three keys would make tuning skip that game.
4. Confirm the toast and the in-game flow feel acceptable, and that the activity-recreation path (rotation) does not break the controller. After recreation a tuning run is not resumed; it falls back to apply-saved.
5. Calibrate the ladder and thresholds on at least one low-end and one high-end phone.
6. Add a visible result in the game's properties (last level, outcome, date) and a reset action.

## 7. Future improvements

- Tell CPU-bound from GPU-bound directly by comparing `GetSpeed()` with `GetMaxSpeed()` instead of inferring it from the plateau.
- Pause tuning or lower the ladder when the phone throttles (`PowerManager` thermal status).
- Fold the Vulkan driver version into the fingerprint so a driver update triggers a re-tune without an OS update.
- Optional background re-tune prompt when a saved result goes stale.
- Any CPU-side tuning, only if the maintainers' policy is clarified and a human supplies the values.
