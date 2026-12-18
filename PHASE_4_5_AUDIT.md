# StoryMotion Phase 4–5 Audit & Remediation Status

**Scope:** Stage 1 remediation and verification gate for Android (`com.storymotion.app`) and Studio/Schema/Rules (`Mina990/StoryMotionCode`), prior to Stage 2 (Phase 6 2D Reader, playback, ratings UI, and ads).  
**Production Boundary:** Zero production Firebase Rules, composite indexes, Studio uploads, CDN bundles, or user records were modified during this audit.

---

## 1. Reconciled Investigation Findings

| ID | Finding / Surface | Classification | Evidence & Action Taken |
|---|---|---|---|
| **A1** | Missing `app/google-services.json` silently producing broken APKs under `MissingGoogleServicesStrategy.WARN` & CI secret provisioning | **Verified Fix** | Replaced `MissingGoogleServicesStrategy.WARN` / `googleServices.missing.passthrough=true` with `MissingGoogleServicesStrategy.ERROR` + `ValidateFirebaseConfigTask` (`project_id = storymotion-1d8cb`, `package_name = com.storymotion.app`) for all runnable APKs/bundles, separating optional `-Pstorymotion.allowMissingGoogleServicesForUnitTests=true` strictly for unit-test-only runs. Added secret-safe CI provisioning (`scripts/validate-firebase-config.mjs`, `GOOGLE_SERVICES_JSON` / `GOOGLE_SERVICES_JSON_BASE64`, `if: always()` cleanup) while keeping dynamic `resolveWebClientId` in `AuthRepository.kt`. |
| **A2** | Catalog story-loading & pagination lifecycle (unindexed queries, uncancelled jobs, duplicate concurrent `loadMore`, destructive refresh, no request telemetry) | **Verified Fix** | `StoryRepository.fetchPublishedCatalogPage` queries `isPublished == true` ordered by `FieldPath.documentId()` (single-field index only, zero custom composite indexes). `LibraryViewModel` tracks `initialOrRefreshJob`, `loadMoreJob`, `progressJob` with explicit cancellation, `pagingMutex` deduplication, non-destructive `refreshCatalog()`, and privacy-safe `telemetrySnapshot`. |
| **A3** | Progress & Favorites data correctness across >200 records and read-error vs empty differentiation | **Verified Fix** | `UserDataRepository` provides `fetchProgressSnapshotResult`, `fetchStoryProgressResult` (`StoryProgressResult.Found` / `NotFound` / `LoadError`), `BoundedProgressSessionCache` (`isComplete = rawCount < 200`, `evictStoryIfUserCached`), and single-doc `observeStoryFavorite`. `StoryDetailsViewModel` & `StoryDetailsScreen` surface `Loading`, `NotStarted`, `Loaded`, and `Error` with `retryProgress()`. `LibraryViewModel` & `LibraryScreen` surface `progressSnapshotFailed`, `favoritesLoadFailed`, `refreshError`, `isProgressCapped`, and `isFavoritesCapped`. |
| **A4** | SharedFlow replay sticking on `Result.failure` after transient listener errors | **Verified Fix** | Updated `getOrCreateSharedProfileFlow` and `getOrCreateSharedFavoritesFlow` in `UserDataRepository.kt` so `.catch` removes `userId` from `sharedProfileResults` / `sharedFavoriteResults` before emitting `Result.failure`. |
| **A5** | PII exposure (emails, raw UIDs, `tenantId`) in `FirestoreErrorHandler` logs | **Verified Fix** | Updated `FirestoreErrorHandler.kt` (`sanitizeDiagnosticsPath`, `sanitizeDiagnosticsMessage`, `buildFirestoreErrorDiagnosticsJson`) to scrub emails and `/users/<uid>` paths and emit `{isSignedIn, emailVerified, hasTenant, providerInfo}` without `email`, `uid`, or `tenantId`. |
| **A6** | `ReaderEntryGateScreen` close & offline drop behavior | **Verified Fix** | `ReaderEntryGateScreen` + `StorySessionManager` clean up active session files/jobs, pop directly to `LIBRARY`, preserve search/category/filters, show non-blocking offline notice (`library_session_offline_notice`), and never auto-reopen on reconnect. |
| **A7** | Admin Studio (`admin.html`) & Rules (`firestore.rules`) Stage 1 parity | **Verified in Emulator** | `firestore.rules` enforces fixed single-publisher gate (configured publisher UID + verified publisher email) and strict named-DB schema rules; `studio/admin-studio.test.mjs` exercises real `admin.html` core logic against Emulator + HTTP GitHub test double. |
| **A8** | Auto-turn default conflict (`UserPreferences.autoTurn = true` in `FirestoreModels.kt:55` vs Phase 6 preference default) | **Preserved / Deferred Decision** | Existing `UserPreferences.autoTurn = true` was NOT silently mutated so existing stored user preferences remain untouched; flagged for explicit product sign-off prior to Phase 6. |
| **A9** | Legacy `admin_01653fc0.html`, `sm_gh_token` reassessment, CI/Gradle 9.9.4 hardening, & external/device boundaries | **Partially Remediated / Boundaries Recorded** | `admin_01653fc0.html` `sm_gh_token` persistence/read paths removed (`test:ci` FND-07 passing); historical `plan_fa2066f7.md` references verified as prose (zero credential values) and excluded; `.gitignore` ignores exact `plan_<8hex>.md` while keeping the 11 audited historical docs trackable; Gradle Wrapper upgraded to `9.9.4` (build & local tests verified; `lintDebug` passes with `0` errors and `65` warnings). Gitignored `app/google-services.json` and `debug.keystore` exist locally for sandbox verification. **Remaining external/unverified:** post-Stage-B2 GitHub push-run (`50138287179` ran pre-Stage-B2), GitHub `pull_request` (`android-pr-checks`), remote `storymotion-cdn` validation, and physical device / R8 runtime smoke testing. |

---

## 2. Modified & Added Files Summary (Stage 1 + Stage B2 Sync)

- **Android Main Code:** `AuthRepository.kt`, `UserDataRepository.kt`, `FirestoreErrorHandler.kt` *(verified)*, `StoryDetailsViewModel.kt`, `StoryDetailsScreen.kt`, `LibraryModels.kt`, `LibraryViewModel.kt`, `LibraryScreen.kt`
- **Resources & Config:** `res/values/strings.xml`, `res/values-ar/strings.xml`, `res/xml/backup_rules.xml`, `res/xml/data_extraction_rules.xml`, `app/proguard-rules.pro`
- **Tests:** `UserDataRepositoryTest.kt`, `CatalogAndLibraryProcessorTest.kt`, `Phase4And5ComposeUiTest.kt`, `StorySessionManagerTest.kt`, `StoryManifestCompatTest.kt`, `scripts/validate-ci-workflow-security.test.mjs`, `scripts/validate-gradle-firebase-tasks.test.mjs`
- **CI, Wrapper & Docs:** `.github/workflows/ci.yml` (Node 24 pinned SHAs), `.gitignore`, `gradle/wrapper/*` (`9.9.4` + pinned distribution SHA-256), `schema/github-validate-stories.yml`, `PHASE_4_5_AUDIT.md`, `DATABASE_READ_WRITE_STRATEGY.md`, `SCHEMA_COMPATIBILITY.md`, `SECURITY_REVIEW.md`

---

## 3. Deferred to Stage 2 (Phase 6) — Explicitly Excluded from Codebase

No Phase 6 features were added in Stage 1:
- 2D interactive Reader playback (`Media3`/`ExoPlayer`, `SoundPool`, word-level highlighting, auto-turn loop)
- Story completion screen, 1–10 user rating submission UI (repository transaction helpers exist and remain tested in Rules tests)
- 13+ age gate, Google UMP consent, Google Mobile Ads Next-Gen native completion ad integration
- Phase 6 reader settings controls (`Auto Turn`, `Narration Volume`, `SFX`, `Text Scale` remain hidden in `SettingsScreen`)
