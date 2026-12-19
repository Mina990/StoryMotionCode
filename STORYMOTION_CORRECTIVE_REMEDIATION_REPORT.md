# StoryMotion Corrective Remediation Report

**Report Date:** 2026-12-19  
**Mode:** Strictly local remediation and verification (zero commits, pushes, PRs, merges, remote CDN modifications, GitHub settings changes, or production Firebase deployments).

---

## 1. Locked Product & Security Decisions Implemented

1. **Connectivity Policy (Finding H — Decision 1):**
   - **Gate** (`Created`, `Validating`, `Downloading`, `Verifying`) and **Ready** (not-yet-started) sessions cancel immediately and clean up temporary files when connectivity is lost.
   - Only an already-verified **Active** Reader session may continue offline, displaying a non-blocking banner (`reader_gate_offline_continuation_banner`).
   - Offline mode blocks opening new stories, starting new downloads, toggling favorites, refreshing catalog/progress, and other network-dependent operations.
   - Manual Reader close or sign-out always terminates the session and cleans up files.
   - Reconnection restores online capabilities without automatically restarting cancelled preparation. No `PausedOffline` state exists.
2. **Reader-Entry Integrity Re-Verification (Finding G — Decision 2):**
   - On `Ready -> Active`, `StorySessionManager.activateSession` releases `requestMutex` and runs cancellation-aware `16 KiB` streaming SHA-256 re-verification (`ensureActive()` per chunk) off the main thread for every required asset, checking `expectedSizeBytes`, recorded size/hash, `expectedSha256`, NOFOLLOW regular-file safety, and `MediaFormatSniffer`.
   - Fails closed and cleans up on mismatch, same-size bit-flip, missing/symlinked asset, or format failure.
   - Already-`Active` sessions take a fast presence check path (rotation/offline-safe, no redundant re-hashing).
   - Preserves Schema v1/v2/v3 `IntegrityCoverage` distinctions accurately (`UNHASHED_V1_LEGACY`, `PARTIAL_V2_LEGACY`, `FULL_PER_ASSET_SHA256`).
3. **Deferred Reader Preferences (Finding E — Decision 3):**
   - `UserPreferences.autoTurn` defaults to `false` (`narrationVolume = 1.0`, `sfxEnabled = true`, `textScale = 1.0`).
   - `UserDataRepository.ensureUserProfileInitialized` omits `"preferences"` on initial profile creation; no `updatePreferences()` API was added.
   - `firebase-blueprint.json` removes `"preferences"` from `UserProfile.required`.
   - `firestore.rules` makes `preferences` optional in `isValidUserProfile`, validates it strictly when present, and prevents updates from stripping an existing `preferences` map.
4. **Legacy Studio Copy (Finding I — Decision 4):**
   - `public/assets/aistudio/admin_01653fc0.html` left unmodified and documented as a deprecated historical artifact with zero active `sm_gh_token` persistence/read/Bearer paths. Root `admin.html` is canonical.

---

## 2. Summary of Local Remediations by Stage

### Stage B — Symlink Safety & Cleanup Propagation (Findings A & B)
- **Added:** `app/src/main/java/com/storymotion/app/data/session/SessionFileOperations.kt` (`NOFOLLOW_LINKS` checks, regular-file validation, safe recursive deletion).
- **Updated:** `StorySessionModels.kt`, `StorySessionManager.kt`, `MainActivity.kt` (`StartupCleanupCoordinator`), `SettingsViewModel.kt`, `StorySessionManagerTest.kt`.

### Stage C — Rules, Integrity, Connectivity & UI Wiring (Findings E, F, G, H)
- **Models & Data:** `FirestoreModels.kt`, `UserDataRepository.kt` (`validateProgressInputs`, `storyPageCount`, omitted `"preferences"`), `firestore.rules` (optional non-strippable `preferences`, `isValidProgressForStory` on create/update — `+1` story doc read per progress create/update), `firebase-blueprint.json`.
- **Session & UI:** `StorySessionManager.kt` (`onBeforeAssetReVerify` test seam, `_offlineBlockedEvents`, cancellable `activateSession`, offline `startOrAttachPreparation` & `handleConnectivityChange`), `ReaderEntryGateScreen.kt`, `StoryDetailsViewModel.kt`, `StoryDetailsScreen.kt`, `LibraryViewModel.kt`, `LibraryScreen.kt`, localized `res/values/strings.xml` and `res/values-ar/strings.xml`.
- **Tests:** `StorySessionManagerTest.kt` (`finding G1–G5`, `finding H1–H3`), `Phase4And5ComposeUiTest.kt` (preparation-gate cancel, Active offline continuation banner, Settings cache error banner), `CatalogAndLibraryProcessorTest.kt`, `UserDataRepositoryTest.kt`, `firestore.test.js`.

### Stage D — Documentation Reconciliation
- **Created:** `/README.md` (clean repository documentation with local/CI test commands and zero sensitive literals).
- **Updated:** `/DATABASE_READ_WRITE_STRATEGY.md`, `/SECURITY_REVIEW.md` (preserving all Point C R8 assertions), `/PHASE_4_5_AUDIT.md`, `/SCHEMA_COMPATIBILITY.md`, and `/public/assets/aistudio/StoryMotion-Technical-Specification_7fc01d07.md` (added Change Log `2.4.0`).

### Stage E — Rebuilt & Verified Stage C CDN Installation Package
- **Directory:** `out/stage-c/storymotion-cdn-install-package/` (**13 files**; `schema/README.md` excluded to keep internal IDs out of the public CDN package).
- **ZIP Artifact:** `out/stage-c/storymotion-cdn-install-package.zip`
  - **Size:** `36,951` bytes
  - **SHA-256:** `8947d23e044795bee6aeb520a868da6231152faf3a1cc7e7415844a9a6dcaadd`
  - **Integrity:** `zipfile.testzip() == None` (13 entries, deterministic metadata)
- **Clean-room extracted verification:** `npm test` -> `20/20` schema + `19/19` immutability = **`39/39` passed**; privacy/secret scan -> **`0` violations** across all 13 files.
- **Read-only live CDN check (`Mina990/storymotion-cdn` @ `982f4e99b2b8a9068a36d36c333fbbc93b088d7a`):**
  - Positive snapshot: `checked=3, passed=3, failed=0` (`exit 0`).
  - Negative test (`stories/lighthouse_signal/versions/README.md` in temporary copy): `checked=4, passed=3, failed=1` (`exit 1`).

---

## 3. Full Verification Scorecard (Stage F)

| Check | Result | Notes |
|---|---|---|
| `npm run test:schema` | **20 / 20 passed** | Exit `0` |
| `npm run test:immutability` | **19 / 19 passed** | Exit `0` |
| `npm run test:ci` | **33 / 33 passed** | Exit `0` (includes public Markdown UID/email/digest/secret scan & FND-07) |
| `npm run test:gradle-guard` | **2 / 2 passed** | Exit `0` (~219s with warm Gradle 9.9.4 daemon) |
| `npm run test:rules` (Emulators) | **11 / 11 passed** | Exit `0` (`auth,firestore`, project `storymotion-1d8cb`) |
| `npm run test:studio` (Emulators) | **18 / 18 passed** | Exit `0` (`auth,firestore`, project `storymotion-1d8cb`) |
| `./gradlew :app:testDebugUnitTest --console=plain` | **84 / 84 passed** | Post-residual local run (`0` fail, `0` skip); prior Run #25 (`308af98`) was `77/77` |
| `./gradlew :app:lintDebug --console=plain` | **0 errors, 63 warnings** | Post-residual local run (`CredentialManagerMisuse: 0`, `StaticFieldLeak: 0`); prior Run #25 CI XML was `64` warnings |
| Release R8 pre-check (`processReleaseGoogleServices`, `compileReleaseKotlin`, `compileReleaseJavaWithJavac`, `minifyReleaseWithR8`, `bundleReleaseResources`, `lintVitalRelease`) | **BUILD SUCCESSFUL** | Post-residual local run; no signing secrets used; `app/build/intermediates/mapping/release/minifyReleaseWithR8/mapping.txt` (`64M`, `544,066` lines) and `app/build/outputs/mapping/release/mapping.prt` (`7.5M`) verified |

---

## 4. Protected Assets, Run #25 & Residual Follow-Up

- **Run #25 (`308af98d5a0f59696310e5b1fd7a67753ef580c1`, Run ID `50487329626`):** Owner-pushed commit passed **180/180** CI tests (`lintDebug`: `64` warnings, `0` errors; PR & dispatch guard jobs skipped on `push` to `main`; `MetadataLookupWarning` `404 ENOTFOUND` observed in Emulator job).
- **Post-push residual fixes (Findings K–N + safe Lint fixes):** Documented in full in [`STORYMOTION_RESIDUAL_REMEDIATION_REPORT.md`](STORYMOTION_RESIDUAL_REMEDIATION_REPORT.md). Currently uncommitted/unpushed locally; `/app/applet` contains no `.git` directory.
- `public/assets/aistudio/admin_01653fc0.html`: unmodified.
- `debug.keystore` / `debug.keystore.base64` and `app/build.gradle.kts` `signingConfigs`: unmodified.
- `app/google-services.json`: remains gitignored and untracked; never echoed in reports.
- Final `npm run test:ci` pass executed after all documentation updates confirms zero leaked UIDs, emails, SHA-256 digests, or secret patterns across public Markdown files.
