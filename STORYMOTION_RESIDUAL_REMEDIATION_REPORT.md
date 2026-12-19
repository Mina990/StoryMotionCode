# StoryMotion Post-Push Residual Remediation Report

**Report Date:** 2026-12-19  
**Mode:** Strictly local targeted residual remediation and verification (zero commits, pushes, branches, PRs, merges, remote CDN installs/edits, GitHub settings changes, signing changes, or production Firebase deployments).  
**Workspace Git Caveat:** No `.git` directory is present in `/app/applet` (`ls: cannot access '.git': No such file or directory`), so local git `HEAD` cannot be checked via `git rev-parse`.

---

## 1. Timeline & Authoritative Baseline

1. **Prior local corrective work (Stages A–G):** Remediated Findings A–J and rebuilt `out/stage-c/storymotion-cdn-install-package.zip` (`36,951` bytes).
2. **Owner-pushed commit:** `308af98d5a0f59696310e5b1fd7a67753ef580c1` on `Mina990/StoryMotionCode` `main`.
3. **Completed GitHub Actions Run #25:** `https://github.com/Mina990/StoryMotionCode/actions/runs/50487329626` (event `push`, branch `main`, conclusion `success`).
   - Reported tests: **180 / 180 passed** (Schema `20/20`, Immutability `19/19`, CI security `33/33`, Firestore Rules `11/11`, Admin Studio `18/18`, Android JVM/Robolectric `77/77`, Gradle guard `2/2`).
   - Skipped jobs (expected for `push` to `main`): `android-pr-checks` (PR-only) and `workflow-dispatch-ref-guard` (dispatch-only).
   - Uploaded CI `lint-results-debug.xml`: **64 warnings, 0 errors** (`GradleDependency: 23`, `NewerVersionAvailable: 9`, `UnusedResources: 9`, `PluralsCandidate: 7`, `IconLauncherShape: 5`, `CredentialManagerMisuse: 2`, `IconLocation: 2`, `OldTargetApi: 1`, `AppBundleLocaleChanges: 1`, `RedundantLabel: 1`, `AndroidGradlePluginVersion: 1`, `ObsoleteSdkInt: 1`, `StaticFieldLeak: 1`, `UseKtx: 1`).
   - Observed CI notice: `MetadataLookupWarning` (`404 ENOTFOUND`) inside the Emulator job; non-fatal.
   - **Not rerun:** Run #25 was not rerun; this report adds separate local verification for the uncommitted residual fixes below.
4. **Current local residual remediation (Findings K–N + safe Lint fixes):** Applied locally on top of the `308af98` baseline without committing or pushing.

---

## 2. Locked Policy Decisions Preserved

All four previously approved policy decisions remain intact and unchanged:

1. **Connectivity (Decision 1):** Cancel **Gate** and **Ready** sessions and clean temp files on connectivity loss; allow offline continuation **only** for a genuine **Active** Reader session (Phase 6); no `PausedOffline`; no auto-restart on reconnect; block new stories, downloads, and network actions offline; close/sign-out always cleans.
2. **SHA-256 at Reader Entry (Decision 2):** Re-verify stored SHA-256 hashes off the Main thread with cancellation-aware `16 KiB` streaming reads at real Reader entry (`Ready -> Active`); fast-path presence check when already `Active`; preserve Schema v1/v2/v3 `IntegrityCoverage` distinctions.
3. **User Profile Preferences (Decision 3):** Omit unused `"preferences"` on initial profile create; `autoTurn = false` default; validate strictly when present; do not strip existing map on update; no `updatePreferences()` API.
4. **Legacy Studio Copy (Decision 4):** Retain `public/assets/aistudio/admin_01653fc0.html` unmodified as deprecated historical copy (`SHA-256: df48fc49243dfafa1afd8cbf2fcac041031751ca14c2a304ea9bec367e278dad`). Root `admin.html` is canonical.

**Fixed Publisher Policy:** Single-publisher allowlist (`<CONFIGURED_PUBLISHER_UID>` + verified `<CONFIGURED_PUBLISHER_EMAIL>`) remains fixed; Multi-Admin has been removed from open decisions.

---

## 3. Residual Findings Remediated (Findings K–N)

### Finding K — Explicit Filesystem Outcome Semantics & Fail-Closed Handling
- **Root Cause:** Lower-level filesystem helpers previously collapsed unreadable directories, `DirectoryStream` errors, and symlink inspection errors into empty lists, `0L` sizes, or non-symlink/missing assumptions.
- **Files Changed:**
  - `app/src/main/java/com/storymotion/app/data/session/SessionFileOperations.kt`
  - `app/src/main/java/com/storymotion/app/data/session/StorySessionModels.kt`
  - `app/src/main/java/com/storymotion/app/data/session/StorySessionManager.kt`
- **Fix Summary:**
  - Introduced `SymlinkInspectionResult` (`NOT_SYMLINK`, `SYMBOLIC_LINK`, `MISSING`, `INSPECTION_FAILED`), `DirectoryListingResult` (`Missing`, `Empty`, `Entries`, `NotADirectory`, `Failure`), `DirectorySizeResult` (`Missing`, `Complete`, `Incomplete`), and `PartScanResult` (`Clean`, `Found`, `Failed`).
  - Added `protected open` test hooks on `NioSessionFileOperations` (`existsNoFollow`, `readAttributesNoFollow`, `openDirectoryStream`, `isSymbolicLinkPath`) and explicitly documented the API 26 `java.nio.file` TOCTOU limitation (no Kotlin `openat(O_NOFOLLOW)` descriptor handles).
  - Hardened `deleteSingleFileSafely` / `deleteTreeSafely` / `deleteRec` to catch exceptions from `isSymbolicLinkPath(...)` and fail closed instead of treating unreadable entries as absent.
  - Updated `ReadyStorySession.findLeftoverPartFiles()` and `verifyRequiredFilesPresent()` to return `PartScanResult` and fail closed with `"part_scan_failed:<reason>"` on scan errors.
  - Added `hasMeasurementError: Boolean = false` to `SessionCacheStats` and updated `refreshCacheStatsInternal()` / `cleanUnreferencedSessionChildrenLocked()` so enumeration errors never masquerade as `0 B` or `allCleaned = true`.
- **Tests:** `StorySessionManagerTest`: `finding K1 to K6` and `finding K7` (missing vs truly empty vs unreadable, mid-traversal failure, child attrs error, symlink inspection failure, external sentinel untouched, `part_scan_failed` blocking activation, `hasMeasurementError = true`, recovery on retry).

### Finding L — `ReaderEntryGateScreen` Must Not Promote `Ready -> Active`
- **Root Cause:** `ReaderEntryGateScreen.kt` called `sessionManager.activateSession(sessionId, owner)` during composition, prematurely activating sessions and engaging the offline-continuation exception before the Phase 6 Reader exists. UI strings also read `"Session Active & Verified"`.
- **Files Changed:**
  - `app/src/main/java/com/storymotion/app/ui/readergate/ReaderEntryGateScreen.kt`
  - `app/src/main/res/values/strings.xml`, `app/src/main/res/values-ar/strings.xml`
- **Fix Summary:**
  - Removed the `LaunchedEffect` calling `activateSession(...)`. The Gate now keeps a prepared session in **`Ready`**, cancels and cleans up on connectivity loss, and never auto-restarts on reconnect.
  - Offline continuation banner and protection remain reserved exclusively for a genuine `Active` session matching `sessionId`.
  - Updated `reader_gate_title` to `"Session Ready & Verified"` / `"الجلسة جاهزة وموثّقة"`.
- **Tests:** `Phase4And5ComposeUiTest`: `finding L` (verifies Gate stays `Ready`, cancels & cleans offline, does not auto-restart on reconnect) and updated `connectivity loss after Active Reader entry...` test (explicitly activates via `manager.activateSession(...)` to simulate future Phase 6 Reader).

### Finding M — Off-Main-Thread Verification Without Recomposition Re-Scans
- **Root Cause:** `ReaderEntryGateScreen.kt` called `activeSession?.verifyRequiredFilesPresent()` synchronously during composition (re-running on every recomposition), and `StoryDetailsViewModel.startReading()` called `verifyRequiredFilesPresent()` synchronously on the Main thread.
- **Files Changed:**
  - `app/src/main/java/com/storymotion/app/data/session/StorySessionManager.kt` (`verifySessionFilesOnIo`)
  - `app/src/main/java/com/storymotion/app/data/session/StorySessionModels.kt` (`SessionVerificationState`)
  - `app/src/main/java/com/storymotion/app/ui/readergate/ReaderEntryGateScreen.kt`
  - `app/src/main/java/com/storymotion/app/ui/details/StoryDetailsViewModel.kt`
- **Fix Summary:**
  - Added generation-fenced, cancellation-aware `verifySessionFilesOnIo(sessionId, expectedOwnerUid): SessionVerificationState` running strictly on `ioDispatcher` without promoting `Ready -> Active` or re-hashing SHA-256.
  - `ReaderEntryGateScreen` runs `verifySessionFilesOnIo` once inside `LaunchedEffect(sessionId, currentUserId, activeSessionId)` with explicit `Checking` / `Verified` / `Invalid` UI states (`reader_gate_checking_card`, `reader_gate_ready_card`, `reader_gate_blocked_card`).
  - `StoryDetailsViewModel.startReading()` now guards against duplicate taps (`entryVerificationJob`), verifies off the Main thread, and re-checks ownership/state/connectivity before emitting `_enterReaderGateEvents`.
- **Tests:** `StorySessionManagerTest` (`finding M1`) and `Phase4And5ComposeUiTest` (`finding M`, asserting 4 forced recompositions execute `findLeftoverPartFilesNoFollow` exactly once).

### Finding N — Visible Cleanup Failure Status & Retry Without Blocking Sign-Out/Close
- **Root Cause:** `ReaderEntryGateScreen` ignored `closeSession(...)` return values, `MainActivity.runStartupCleanupOnce` discarded `SessionClearResult?`, and `SettingsScreen` disabled `clear_inactive_cache_button` when `inactiveBytes == 0 && inactiveSessionCount == 0`—blocking retry when measurement/cleanup failed.
- **Files Changed:**
  - `app/src/main/java/com/storymotion/app/data/session/StorySessionModels.kt` (`SessionCleanupStatus`)
  - `app/src/main/java/com/storymotion/app/data/session/StorySessionManager.kt` (`cleanupStatus`, `retryPendingCleanup()`)
  - `app/src/main/java/com/storymotion/app/ui/readergate/ReaderEntryGateScreen.kt` (`onCleanupPending`)
  - `app/src/main/java/com/storymotion/app/ui/library/LibraryModels.kt`, `LibraryViewModel.kt`, `LibraryScreen.kt` (`library_cleanup_pending_banner`)
  - `app/src/main/java/com/storymotion/app/ui/settings/SettingsViewModel.kt`, `SettingsScreen.kt` (`settings_cleanup_pending_banner`, `settings_retry_cleanup_button`, `settings_storage_measurement_error`)
  - `app/src/main/java/com/storymotion/app/MainActivity.kt` (returns `SessionClearResult?`, wires `sessionManager.cleanupNeedsRetry` and `onCleanupPending`)
  - `app/src/main/res/values/strings.xml`, `app/src/main/res/values-ar/strings.xml`
- **Fix Summary:**
  - Incomplete Gate close always navigates back, revokes the session immediately, sets `cleanupNeedsRetry = true` / `cleanupStatus.pendingRetry = true`, and surfaces `library_cleanup_pending_banner` (linking to Settings, zero raw paths).
  - Settings displays `settings_cleanup_pending_banner` with `settings_retry_cleanup_button`, shows an explicit unavailable/incomplete notice when `hasMeasurementError == true` (never falsely reporting `0 B`), and keeps `clear_inactive_cache_button` enabled when `cleanupPendingRetry` or `hasMeasurementError` is true.
  - Sign-out remains non-blocking even when cleanup fails.
- **Tests:** `Phase4And5ComposeUiTest` (`finding N`, `finding N2`, updated `settingsScreen shows cache error feedback banner...`).

---

## 4. Safe Android Lint Fixes

- **`CredentialManagerMisuse` (`2 -> 0`):** Added explicit `catch (_: NoCredentialException)` blocks in `AuthRepository.kt` (`attemptAutoSignIn` and `signInWithGoogle`).
- **`StaticFieldLeak` (`1 -> 0`):** Replaced `private val context: Context` in `UserPreferencesDataStore.kt` with `private val dataStore: DataStore<Preferences> = context.applicationContext.storyMotionPrefs` so no `Context` reference is retained (no `@SuppressLint`).
- **Resulting `lintDebug` count:** **63 warnings, 0 errors** (down from 64 CI Run #25 / 65 prior local): `GradleDependency: 24`, `NewerVersionAvailable: 9`, `UnusedResources: 9`, `PluralsCandidate: 8`, `IconLauncherShape: 5`, `IconLocation: 2`, `OldTargetApi: 1`, `AppBundleLocaleChanges: 1`, `RedundantLabel: 1`, `AndroidGradlePluginVersion: 1`, `ObsoleteSdkInt: 1`, `UseKtx: 1`. (Note: `PluralsCandidate` rose `7 -> 8` due to `settings_cleanup_pending` using `%1$d item(s)`; `GradleDependency: 24` vs `23` in CI reflects local vs runner metadata resolution.)

---

## 5. Independent Stage C Binary ZIP Verification

Verified directly against `out/stage-c/storymotion-cdn-install-package.zip` (not copied from prior text):

- **Size:** `36,951` bytes
- **SHA-256:** `8947d23e044795bee6aeb520a868da6231152faf3a1cc7e7415844a9a6dcaadd`
- **Archive Integrity:** `zipfile.testzip() == None` (`13` entries; `schema/README.md` excluded)
- **Forbidden Content Scan:** `0` hits for `storymotion-1d8cb`, `ai-studio-android-storymot`, `google-services.json`, `expectedDigestHex`, `gmail.com`, `AIza*`, `ghp_*`
- **Extracted Clean-Room Test Run (`/tmp/sm-stage-c-verify-*`):** `npm test` -> **39 / 39 passed** (`20/20` schema + `19/19` immutability, `0` failed, `0` skipped)
- **Read-Only Live CDN Check (`Mina990/storymotion-cdn` @ `982f4e99b2b8a9068a36d36c333fbbc93b088d7a`):**
  - Positive: `checked=3, passed=3, failed=0` (`exit 0`)
  - Negative (`stories/lighthouse_signal/versions/README.md` in temporary copy): `checked=4, passed=3, failed=1` (`exit 1`)
- **Disposition:** Packaged and locally verified only; **not** installed into `Mina990/storymotion-cdn`.

---

## 6. Local Verification Results (Post-Residual Fixes)

| Command / Suite | Result | Notes |
|---|---|---|
| `npm run test:schema` | **20 / 20 passed** | Executed after final docs/edits (see run log below) |
| `npm run test:immutability` | **19 / 19 passed** | Executed after final docs/edits |
| `npm run test:ci` | **33 / 33 passed** | Public Markdown PII/secret scan + FND-07 |
| `timeout 600 npm run test:gradle-guard` | **2 / 2 passed** | Gradle 9.9.4 wrapper guard |
| `firebase emulators:exec --only auth,firestore --project storymotion-1d8cb "npm run test:rules && npm run test:studio"` | **11 / 11 + 18 / 18 passed** | `firebase-tools@15.38.1` |
| `./gradlew :app:testDebugUnitTest --console=plain` | **84 / 84 passed** | `0` fail, `0` skip (`StorySessionManagerTest: 30`, `Phase4And5ComposeUiTest: 17`, `CatalogAndLibraryProcessorTest: 13`, `StoryManifestCompatTest: 7`, `StoryManifestV2Test: 7`, `UserDataRepositoryTest: 5`, `FirebaseConfigVerificationTest: 3`, `ExampleRobolectricTest: 1`, `ExampleUnitTest: 1`) |
| `./gradlew :app:lintDebug --console=plain` | **0 errors, 63 warnings** | `CredentialManagerMisuse` (`0`), `StaticFieldLeak` (`0`) |
| Release R8 pre-check (`:app:processReleaseGoogleServices :app:compileReleaseKotlin :app:compileReleaseJavaWithJavac :app:minifyReleaseWithR8 :app:bundleReleaseResources :app:lintVitalRelease`) | **BUILD SUCCESSFUL** | No signing secrets; `mapping.txt` (`64M`, `544,066` lines) and `mapping.prt` (`7.5M`) verified |

**Total local verified tests:** **187 / 187 passed** (`0` failed, `0` skipped; `test:gradle-guard` `154.1s`, `firebase-tools@15.38.1`).

---

## 7. Remaining Limitations & Protected Assets

- **Not verified here:** Post-residual GitHub Actions run (`push` / `pull_request` / `storymotion-cdn`), physical Android device / R8 runtime smoke testing, and production Firebase Rules deployment (`firestore.rules` remains local/unverified in prod pending owner approval).
- **Platform limitation:** Android API 26 `java.nio.file` lacks `openat(O_NOFOLLOW)` descriptor handles, leaving a narrow TOCTOU window between attribute inspection and open.
- **Deferred scope:** Phase 6 Reader Engine, Phase 7 2D book animation, and Phase 8 Account Deletion / Age Gate / AdMob remain deferred.
- **Protected assets untouched:** `public/assets/aistudio/admin_01653fc0.html`, `debug.keystore*`, and `app/build.gradle.kts` `signingConfigs`.
- **Git / remote confirmation:** Zero commits, pushes, branches, PRs, merges, remote CDN changes, GitHub settings changes, or production Firebase deployments were performed.
