# StoryMotion — Final Engineering Closure Report

**Date:** 2026-12-19  
**Verdict:** **CONDITIONALLY READY FOR OWNER REVIEW** (all local code remediation, residual `.part` scanner fail-closed fix, 8 focused regression tests, security hardening, actionable Lint fixes, Stage C archive verification, and 201/201 local tests pass; authoritative remote `main` `e364b238` passed Run #27 with 193/193 tests and 41 warnings / 0 errors; external/runtime items below remain explicitly blocked or deferred pending owner action).

---

## 1. Evidence Separation (Historical Runs, Run #27, and Local Residual Pass)

| Snapshot | Reference | Test Summary | Lint Summary | Notes |
|---|---|---|---|---|
| Historical Push | Commit `308af98d5a0f59696310e5b1fd7a67753ef580c1` / Run #25 (`50487329626`) | 180/180 (remote CI) | 64 warnings, 0 errors | Prior historical baseline |
| Historical Push | Commit `8964b4f2f1710a7e8fe1a71fdf2df4a2be0ac1e6` / Run #26 (`50492183681`) | 187/187 (remote CI: 84 Android, 20 schema, 19 immutability, 33 CI, 2 Gradle guard, 11 Rules, 18 Studio) | 62 warnings, 0 errors (`GradleDependency: 23`) | Prior historical baseline before Finding K / closure push |
| Authoritative Remote Baseline | Commit `e364b238c48e48187aaa3ea2b55549485bf61986` / Run #27 (`50498122782`, `push`, `main`, `success`) | 193/193 (remote CI: 90 Android, 20 schema, 19 immutability, 33 CI, 2 Gradle guard, 11 Rules, 18 Studio) | **41 warnings, 0 errors** (`GradleDependency: 23`, `NewerVersionAvailable: 9`, `IconLauncherShape: 5`, `IconLocation: 2`, `OldTargetApi: 1`, `AndroidGradlePluginVersion: 1`) | Pushed closure commit; `Android PR Checks (Secret-Free)` & `Guard Non-Main workflow_dispatch` skipped on `push` (expected); build-only Release R8 pre-check passed; non-fatal `MetadataLookupWarning` in Emulator job; Gradle 9.9.4 deprecations |
| **Current Local Workspace (Uncommitted Residual Pass)** | `/app/applet` (no `.git` directory) | **201/201** (+8 `.part` scanner regression tests in `StorySessionManagerTest`: **98/98** Android) | **42 warnings, 0 errors** (`GradleDependency: 24`, **0 actionable**) | Adds `findLeftoverPartFilesNoFollow` fail-closed fix for `SymbolicLink` / `OtherNonRegularEntry` `.part` entries, 8 focused regression tests, publisher-allowlist wording fix, and doc reconciliation |

> **Environment Constraints:** `/app/applet` has no `.git` directory, so local Git HEAD could not be queried directly. No Android Emulator or connected physical device exists in this container (`adb` binary exists without an emulator runtime), so API 26 runtime and minified R8 runtime smoke tests were **not** executed.

---

## 2. Changes Completed in This Closure Pass

1. **Finding K — Typed NOFOLLOW Filesystem Inspection (`SessionFileOperations.kt`, `StorySessionModels.kt`, `StorySessionManager.kt`):**
   - Replaced ambiguous Boolean hooks (`existsNoFollow`, `isSymbolicLinkPath`, `isSymbolicLinkSafe`) with sealed `FilesystemEntryInspection` (`Missing`, `RegularFile`, `Directory`, `SymbolicLink`, `OtherNonRegularEntry`, `InspectionFailed`) and `RegularFileVerificationResult` (`Valid`, `Missing`, `Rejected`, `InspectionFailed`).
   - Enforced `Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)` as the single authoritative check where **only** `NoSuchFileException` maps to `Missing`.
   - Eliminated silent `runCatching { ... }.getOrNull()` / `getOrDefault(false)` swallowing inside `SessionFileOperations.kt`.
   - Enforced explicit `FilesystemEntryInspection.Missing` both pre- and post-delete, plus ancestor-segment and canonical boundary validation (`validateBoundary` / `inspectAncestorSegments`).
   - Eliminated direct `Files.isSymbolicLink(cursor)`, `partFile.exists()/delete()`, and `finalFile.exists()/isFile` checks in `StorySessionManager.kt`, and replaced the deprecated Kotlin Coroutines `cont.resume` overload.
2. **Sign-Out & Startup Resilience (`SettingsViewModel.kt`, `MainActivity.kt`, `StoryDetailsViewModel.kt`, `SettingsScreen.kt`):**
   - Wrapped `SettingsViewModel.signOutConfirmed()` with `try / finally { isSigningOut.value = false }` and independent error guards per step (session cleanup → preference clearing → `authRepository.signOut`) while rethrowing `CancellationException`. Unexpected cleanup exceptions call `storySessionManager.markCleanupPendingRetry()`.
   - Updated `StartupCleanupCoordinator.runIfNeeded()` to rethrow `CancellationException` and call `manager.markCleanupPendingRetry()` on non-cancellation exceptions rather than swallowing them silently.
   - Switched `StoryDetailsViewModel.toggleFavorite()` from hardcoded `Dispatchers.IO` to injected `ioDispatcher`.
   - Removed duplicate `LaunchedEffect(Unit) { viewModel.refreshCacheStats() }` from `SettingsScreen.kt` (`SettingsViewModel.init` already refreshes stats).
3. **Actionable Lint & Kotlin Warning Fixes (0 suppressions, 0 blind upgrades):**
   - Added `bundle { language { enableSplit = false } }` in `app/build.gradle.kts` (`AppBundleLocaleChanges`: fixes Play App Bundle dynamic EN/AR language switching).
   - Replaced deprecated `Locale(language.tag)` with `Locale.forLanguageTag(language.tag)` and used `androidx.core.content.edit` in `LocaleHelper.kt` (`UseKtx` + Kotlin deprecation fixed).
   - Removed redundant `android:label="@string/app_name"` from `.MainActivity` in `AndroidManifest.xml` (`RedundantLabel`).
   - Moved adaptive icons from `res/mipmap-anydpi-v26/` to `res/mipmap-anydpi/` (`ObsoleteSdkInt` for `minSdk = 26`).
   - Removed 7 unused colors in `res/values/colors.xml` and 2 unused strings (`library_sort_label`, `details_favorite_error`) in `values/strings.xml` and `values-ar/strings.xml` (`UnusedResources`: 9 → 0).
   - Converted all 8 `PluralsCandidate` strings into proper `<plurals>` (English `one`/`other`, Arabic full 6-category CLDR `zero`/`one`/`two`/`few`/`many`/`other`) and updated callers in `StoryDetailsScreen.kt`, `StoryCard.kt`, `LibraryScreen.kt`, and `SettingsScreen.kt` (`PluralsCandidate`: 8 → 0, `MissingQuantity`: 0).
   - Guarded nullable `name != null` before `deletedNames.contains(name)` in `StorySessionManagerTest.kt` (eliminating the last Kotlin compiler warning).
4. **Regression Tests Added:**
   - Updated `HookableNioFileOps` in `StorySessionManagerTest.kt` and added `finding K8`, `finding K9`, and `finding K10` covering typed inspection failure non-coercion, post-delete inspection failure, ancestor/boundary canonical failures, other-user active session protection, retry flag propagation, and recovery.
   - Created `SignOutAndStartupResilienceTest.kt` (3 Robolectric SDK 36 tests) verifying independent sign-out steps, guaranteed `isSigningOut` reset, and `StartupCleanupCoordinator` unexpected-exception retry flagging.
5. **Residual `.part` Scanner Fix & Regression Tests (Uncommitted Local Pass After `e364b238` / Run #27):**
   - Updated `findLeftoverPartFilesNoFollow(sessionDir)` in `SessionFileOperations.kt` so child `SymbolicLink` and `OtherNonRegularEntry` entries whose file name ends in `.part` record a redacted relative path in `PartScanResult.Failed` without following, opening, sizing, or deleting the target. Unrelated non-`.part` entries and `.part` directories intentionally keep their existing behavior.
   - Added 8 focused regression tests (`partScanner 1`–`8`) in `StorySessionManagerTest.kt` (`33 -> 41` tests) covering regular `.part`, clean directory, symlink `.part` escaping session dir, injected `OtherNonRegularEntry` `.part`, `InspectionFailed` `.part`, mixed regular + special `.part`, mid-traversal `DirectoryStream` failure, and `ReadyStorySession.verifyRequiredFilesPresent` fail-closed behavior without absolute-path leaks.
   - Reconciled all 6 project documents with pushed `e364b238` / Run #27 (`50498122782`) and corrected single-publisher allowlist wording (fixed matching identity literals, not credentials or placeholders; public exposure/visibility pending owner decision).

---

## 3. Verification Matrix (Current Local Residual Run)

| Suite / Check | Command | Result |
|---|---|---|
| Android Unit & Compose/Robolectric | `./gradlew :app:testDebugUnitTest` | **98/98 PASS** (0 fail, 0 err, 0 skip; `StorySessionManagerTest`: 41/41) |
| Schema & Manifest Validator | `npm run test:schema` | **20/20 PASS** |
| Published-Version Immutability | `npm run test:immutability` | **19/19 PASS** |
| CI Security, Config & Docs Guard | `npm run test:ci` | **33/33 PASS** (re-run after final doc updates) |
| Gradle Firebase Guard | `timeout 600 npm run test:gradle-guard` | **2/2 PASS** |
| Firestore Rules Emulator | `firebase emulators:exec ... "npm run test:rules"` | **11/11 PASS** |
| StoryMotion Studio Emulator | `firebase emulators:exec ... "npm run test:studio"` | **18/18 PASS** |
| **Total Automated Tests (Local)** | — | **201/201 PASS** (vs. **193/193** in Run #27 CI) |
| Android Lint (Debug) | `./gradlew :app:lintDebug` | **0 errors, 42 warnings** local (0 actionable; **41** warnings / **0** errors in Run #27 CI) |
| Kotlin Compiler Warnings | `:app:compileDebugKotlin` / `:app:compileDebugUnitTestKotlin` | **0 warnings** |
| Release R8 Pre-Check (build-only) | `processReleaseGoogleServices`, `compileReleaseKotlin`, `compileReleaseJavaWithJavac`, `minifyReleaseWithR8`, `bundleReleaseResources`, `lintVitalRelease` | **BUILD SUCCESSFUL** |
| Stage C Binary ZIP Audit | Clean-room extract + `npm test` + read-only CDN clone | **PASS** (13 entries, 39/39 tests, CDN 3/3 pos + neg mutation caught) |

---

## 4. Residual Blockers & Required Owner Actions

1. **Review, Commit & Push Local Residual Pass:** Prior closure edits are pushed as `e364b238` (Run #27). Commit/push of this residual `.part` scanner pass (2 code/test files + 6 reconciled docs) is intentionally excluded from local agent scope. After pushing, observe fresh GitHub Actions runs for `push`, `pull_request` (`android-pr-checks`), `schema`, `firestore-emulator`, and Release R8 pre-check jobs.
2. **Physical Device / Emulator Runtime Verification (Blocked in Container):**
   - **API 26 runtime smoke test** (`minSdk = 26`, `java.nio.file` `NOFOLLOW_LINKS` behavior on Android 8.0).
   - **Minified Release R8 runtime smoke test** (Credential Manager Google Sign-In, Firestore `@Keep` POJO serialization, Moshi KSP adapters, session download/re-verify, Active-only offline continuation, EN/AR dynamic switching & RTL layout).
3. **External Stage C CDN Installation (Not Performed):** Extract `out/stage-c/storymotion-cdn-install-package.zip` onto a branch of `Mina990/storymotion-cdn`, open a PR, verify the workflow check passes, and enable branch/ruleset protections.
4. **Production `firestore.rules` Deployment (Not Performed):** Deploy updated rules to `storymotion-1d8cb` (named DB `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3`) when approved.
5. **Known Non-Blocking Code/Maintenance Items:**
   - `StorySessionManager.verifyActiveSessionIntegrityOrFail` (`StorySessionManager.kt:708`) currently has zero callers (reserved for Phase 6 Reader or later cleanup).
   - `ReaderEntryGateScreen` keeps an `Active` branch solely to preserve existing manager-boundary offline-continuation tests (`Phase4And5ComposeUiTest`); it never promotes `Ready -> Active`. Real `Active` entry belongs to deferred Phase 6 Reader.
   - `public/assets/aistudio/admin_01653fc0.html` remains unmodified (SHA-256 `df48fc49243dfafa1afd8cbf2fcac041031751ca14c2a304ea9bec367e278dad`).
   - `npm ls --depth=0` reports unmet devDependency `@firebase/rules-unit-testing@^5.0.1` (zero imports exist in tests/scripts) and `npm audit --package-lock-only` reports 6 high dev-only transitive advisories (not bundled in the Android APK).

---

## 5. Exact Changed/Generated Artifact List

- **Modified in Prior Closure Pass (Pushed as `e364b238` / Run #27):** `SessionFileOperations.kt`, `StorySessionModels.kt`, `StorySessionManager.kt`, `SettingsViewModel.kt`, `SettingsScreen.kt`, `StoryDetailsViewModel.kt`, `StoryDetailsScreen.kt`, `StoryCard.kt`, `LibraryScreen.kt`, `MainActivity.kt`, `LocaleHelper.kt`, `app/build.gradle.kts`, `AndroidManifest.xml`, `colors.xml`, `strings.xml`, `values-ar/strings.xml`, moved `mipmap-anydpi/ic_launcher*.xml` (removed `-v26` dir), `StorySessionManagerTest.kt`, `SignOutAndStartupResilienceTest.kt`, plus the 4 closure reports.
- **Modified in Current Local Residual Pass (Uncommitted):** `app/src/main/java/com/storymotion/app/data/session/SessionFileOperations.kt`, `app/src/test/java/com/storymotion/app/StorySessionManagerTest.kt`, `README.md`, `STORYMOTION_ROADMAP_AND_PHASE_STATUS.md`, `STORYMOTION_FINAL_ENGINEERING_CLOSURE_REPORT.md`, `STORYMOTION_FINAL_SECURITY_REVIEW.md`, `STORYMOTION_FINAL_QUALITY_PERFORMANCE_REPORT.md`, `SECURITY_REVIEW.md`.
- **Verified Existing Archive (Unmodified):** `out/stage-c/storymotion-cdn-install-package.zip` (no secrets or credentials included).
