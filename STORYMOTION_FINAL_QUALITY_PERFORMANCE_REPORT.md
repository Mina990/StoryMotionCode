# StoryMotion — Final Quality & Performance Report

**Date:** 2026-12-19  
**Scope:** Android Lint, Kotlin compiler diagnostics, Gradle 9.9.4 deprecations, Compose/IO/main-thread performance, localization/RTL quality, and Stage C/Release verification.

---

## 1. Lint & Compiler Diagnostics Trajectory

| Metric | Run #25 (`308af98`) | Run #26 (`8964b4f`, CI) | Local Pre-Closure | Run #27 (`e364b238`, CI) | Local Residual Pass (Current) |
|---|---:|---:|---:|---:|---:|
| Lint Errors | 0 | 0 | 0 | **0** | **0** |
| Lint Warnings (Total) | 64 | 62 (`GradleDependency: 23`) | 63 (`GradleDependency: 24`) | **41** (`GradleDependency: 23`) | **42** (`GradleDependency: 24`) |
| `CredentialManagerMisuse` | 2 | 0 | 0 | **0** | **0** |
| `StaticFieldLeak` | 1 | 0 | 0 | **0** | **0** |
| `AppBundleLocaleChanges` | 1 | 1 | 1 | **0** | **0** (`bundle.language.enableSplit = false`) |
| `UseKtx` | 1 | 1 | 1 | **0** | **0** (`androidx.core.content.edit`) |
| `RedundantLabel` | 1 | 1 | 1 | **0** | **0** |
| `ObsoleteSdkInt` | 1 | 1 | 1 | **0** | **0** (`mipmap-anydpi/`) |
| `UnusedResources` | 9 | 9 | 9 | **0** | **0** (7 colors + 2 strings removed) |
| `PluralsCandidate` | 8 | 8 | 8 | **0** | **0** (EN `one`/`other`, AR 6-form CLDR) |
| `MissingQuantity` | 0 | 0 | 0 | **0** | **0** |
| Kotlin Compiler Warnings | — | — | 2 | **0** | **0** (`Locale.forLanguageTag`, null-guard in test) |

### Remaining 42 Non-Actionable Lint Warnings (Intentionally Retained)
- `GradleDependency`: 24 (local) / 23 (CI) — pinned version catalog compatibility group.
- `NewerVersionAvailable`: 9 — intentionally deferred to avoid unverified major/minor bumps.
- `IconLauncherShape`: 5 — existing launcher bitmap assets.
- `IconLocation`: 2 — existing drawable asset placement.
- `OldTargetApi`: 1 (`targetSdk = 36`).
- `AndroidGradlePluginVersion`: 1 (AGP 9.1.1 pinned with built-in Kotlin support).

Zero Lint suppressions (`@SuppressLint` / `tools:ignore` / `lint.disable`) were added.

---

## 2. Gradle 9.9.4 Deprecation Diagnosis

Running `./gradlew :app:validateFirebaseConfig --warning-mode all --console=plain` and inspecting `build/reports/problems/problems-report.html` confirmed **2** deprecation warnings, **both** originating strictly inside **`pluginId: "com.android.internal.application"`** (AGP 9.1.1) — **zero** originate in project build scripts (`buildSrc/`, `settings.gradle.kts`, `build.gradle.kts`, `app/build.gradle.kts`):

1. `Configuration.setVisible(boolean)` deprecated (removed in Gradle 11).
2. `Using a Project object as a dependency notation` deprecated (fails in Gradle 10).

Action: Retained AGP 9.1.1 as pinned; revisit when upgrading AGP in a future planned toolchain cycle.

---

## 3. Performance, Threading & Lifecycle Checks

- **Main-Thread Safety:** All filesystem verification, directory sizing, SHA-256 re-verification (`activateSession`), and cleanup run on `ioDispatcher` (`Dispatchers.IO`). `StoryDetailsViewModel.toggleFavorite()` now uses the injected `ioDispatcher` rather than hardcoded `Dispatchers.IO`.
- **Duplicate Work Eliminated:** Removed redundant `LaunchedEffect(Unit) { viewModel.refreshCacheStats() }` from `SettingsScreen.kt` since `SettingsViewModel.init` already triggers one refresh.
- **No Recomposition Re-Scans:** `ReaderEntryGateScreen` runs `verifySessionFilesOnIo` once per session identity rather than on recomposition.
- **Bundle & Locale Quality:** Setting `bundle { language { enableSplit = false } }` prevents Play App Bundle dynamic language splits from stripping Arabic or English strings during runtime in-app language switching. All 8 countable strings use full EN and 6-category Arabic CLDR `<plurals>`.
- **Unused Public Helper Noted:** `StorySessionManager.verifyActiveSessionIntegrityOrFail` (`StorySessionManager.kt:708`) currently has zero callers; leave in place until Phase 6 Reader either invokes it or deprecates it.
- **Deprecated Coroutines API Removed:** Replaced deprecated `cont.resume(response) { ... }` overload in `StorySessionManager.kt` with the 3-parameter cancellation callback overload.

---

## 4. Test Execution Quality Summary

- **Android Unit & Robolectric/Compose (`:app:testDebugUnitTest`):** **98/98 PASS** locally (**90/90** in Run #27 CI `e364b238`) — (`CatalogAndLibraryProcessorTest`: 13, `ExampleRobolectricTest`: 1, `ExampleUnitTest`: 1, `FirebaseConfigVerificationTest`: 3, `Phase4And5ComposeUiTest`: 17, `SignOutAndStartupResilienceTest`: 3, `StoryManifestCompatTest`: 7, `StoryManifestV2Test`: 7, `StorySessionManagerTest`: **41** [+8 residual `.part` scanner tests], `UserDataRepositoryTest`: 5).
- **Release R8 Build Pre-Check:** `validateFirebaseConfig`, `processReleaseGoogleServices`, `compileReleaseKotlin`, `compileReleaseJavaWithJavac`, `minifyReleaseWithR8`, `bundleReleaseResources`, `lintVitalRelease` — **BUILD SUCCESSFUL** (build-only; runtime R8 & API 26 device tests remain blocked in container).
