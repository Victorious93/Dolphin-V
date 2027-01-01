# CLAUDE.md — Dolphin-V

Dolphin-V is the Victorious fork of [dolphin-emu/dolphin](https://github.com/dolphin-emu/dolphin), a GameCube and Wii emulator. The fork adds one feature on Android: per-game **Auto-Tune**, which by default tunes each game by itself the first time it runs on a phone. Everything else is upstream Dolphin.

It belongs to the **Victorious Arcade**, the gaming group (with Dolphin-V, Shipwright-Ports-V, Vita3K-Android-V, VictorLink64, victorops-zombies, BOZ, VictorBreach and VictorQuest), which is separate from the Victorious Fleet: do not add fleet integration (DroidCommand bridges, fleet signing key, fleet index) here.

## Read first

- [AGENTS.md](AGENTS.md) and [Contributing.md](Contributing.md) are upstream's rules and they bind work here too.
- Put 🤖 in **every commit message and PR title**. Every Victorious PR so far (#1 to #4) does.
- Never open a pull request against dolphin-emu/dolphin. Upstream does not accept agent PRs.
- Never change how the emulated console behaves (CPU core, MMU, clocks, EFB access, shader mode, per-game compatibility settings). Victorious work stays host-side.

## The Victorious feature

[docs/Victorious-AutoTune-Guide.md](docs/Victorious-AutoTune-Guide.md) is the living guide: status, architecture, algorithm, the policy boundary, remaining work. Update it in the same PR as any Auto-Tune change.

- Code: `Source/Android/app/src/main/java/org/dolphinemu/dolphinemu/features/autotune/`.
- Hooks outside that folder: `NativeLibrary.GetEmulationSpeed()` and its JNI function in `Source/Android/jni/MainAndroid.cpp`, `EmulationActivity` (`EXTRA_AUTOTUNE`), `GamePropertiesDialog` (two menu items, Share Log button), `SettingsFragmentPresenter.addEnhanceSettings` (the automatic switch), `strings.xml` (`autotune_*`, `properties_autotune*`), and the JUnit test dependency in `app/build.gradle.kts`.
- The tuner may only touch internal resolution, MSAA and anisotropic filtering. Adding anything else to the ladder needs a human decision first (guide section 4).
- Tuned values go to the runtime config layer only, so they never leak into the global config. Keep it that way.

## Build and test

`.github/workflows/android-build.yml` runs on every PR and push to `master`:

```sh
cd Source/Android
./gradlew :app:testDebugUnitTest --console=plain   # JVM unit tests, no device
git submodule update --init --recursive             # needed before assemble
./gradlew :app:assembleDebug --console=plain        # full app with native code
```

The debug APK is uploaded as `victorious-dolphin-debug-apk`. C++ formatting is not checked in CI; upstream wants clang-format 19.1.

## Where it stands

- Finished: tuner logic with 17 unit tests, CI, speed-limit and rotation fixes, result viewer and reset, automatic first-launch mode with 8 policy tests, thermal pause with 5 tests, backend- and driver-aware fingerprint with 5 tests, in-app Share Log with 5 tests.
- Next: on-device testing. CPU-bound detection through `GetMaxSpeed()` was ruled out (guide section 7).
- Open: on-device testing. Nothing has run the controller, store, activity hook or JNI getter on a real phone (guide section 6 has the checklist).
- Upstream sync: last merged in #12 (upstream `eb282819b2`, Dec 30, 2026). Sync with a plain `git merge` of upstream master in its own PR, no Victorious changes mixed in, and merge that PR with a merge commit, not a squash, so history stays shared with upstream.

*Victorious Framework*
