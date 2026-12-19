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
| **A6** | `ReaderEntryGateScreen` close, Reader-entry integrity & offline drop behavior (Findings G & H) | **Verified Fix** | Gate (`Created`/`Validating`/`Downloading`/`Verifying`) and `Ready` sessions cancel immediately and clean temp files on connectivity loss; only already-verified `Active` sessions may continue offline with a non-blocking banner (`reader_gate_offline_continuation_banner`), while new stories, downloads, favorites, and refreshes stay blocked offline. `Ready -> Active` performs cancellation-aware streaming SHA-256 re-verification (`16 KiB` chunks, NOFOLLOW safety, `MediaFormatSniffer`). Closing Reader or signing out always cleans up; reconnection never auto-restarts cancelled preparation. |
| **A7** | Admin Studio (`admin.html`) & Rules (`firestore.rules`) Stage 1 parity | **Verified in Emulator** | `firestore.rules` enforces fixed single-publisher gate (configured publisher UID + verified publisher email), optional non-strippable `preferences`, story-bound `isValidProgressForStory` (Finding F), and strict named-DB schema rules; `studio/admin-studio.test.mjs` exercises real `admin.html` core logic against Emulator + HTTP GitHub test double. |
| **A8** | Auto-turn default & deferred `preferences` (Finding E) | **Verified Fix (Locked Decision)** | `UserPreferences.autoTurn` now defaults to `false` (`FirestoreModels.kt:55`). `UserDataRepository.ensureUserProfileInitialized` omits `"preferences"` until Phase 6 reader controls launch; `firebase-blueprint.json` removes it from `required`; `firestore.rules` validates `preferences` strictly when present and forbids stripping an existing map on update. |
| **A9** | Legacy `admin_01653fc0.html` (Finding I), upstream warnings (Finding J), Gradle 9.9.4, & external/device boundaries | **Partially Remediated / Boundaries Recorded** | Root `admin.html` is canonical Studio; `public/assets/aistudio/admin_01653fc0.html` is left unmodified as a deprecated historical artifact with zero active `sm_gh_token` persistence/Bearer paths (`test:ci` FND-07 passing; owner archival/removal recommended later). Upstream Gradle 9.9.4 deprecation notices originate in AGP 9.1.0 & KSP 2.3.6; `firebase-tools@15.38.1` warnings are transitive; `@firebase/rules-unit-testing` in `devDependencies` is currently unused by `firestore.test.js`. Local Stage C verification confirms `77/77` Android unit tests and `11/11` Emulator Rules tests passing. **Remaining external/unverified:** post-Stage-B2 GitHub push-run, GitHub `pull_request` (`android-pr-checks`), remote `storymotion-cdn` installation/PR validation, and physical device / R8 runtime smoke testing. |

---

## 2. Modified & Added Files Summary (Stage 1 + Stage B2 Sync)

- **Android Main Code:** `AuthRepository.kt`, `UserDataRepository.kt`, `FirestoreModels.kt`, `FirestoreErrorHandler.kt`, `SessionFileOperations.kt`, `StorySessionModels.kt`, `StorySessionManager.kt`, `MainActivity.kt`, `ReaderEntryGateScreen.kt`, `StoryDetailsViewModel.kt`, `StoryDetailsScreen.kt`, `LibraryModels.kt`, `LibraryViewModel.kt`, `LibraryScreen.kt`, `SettingsViewModel.kt`
- **Resources & Config:** `res/values/strings.xml`, `res/values-ar/strings.xml`, `res/xml/backup_rules.xml`, `res/xml/data_extraction_rules.xml`, `app/proguard-rules.pro`, `firestore.rules`, `firebase-blueprint.json`
- **Tests:** `UserDataRepositoryTest.kt`, `CatalogAndLibraryProcessorTest.kt`, `Phase4And5ComposeUiTest.kt`, `StorySessionManagerTest.kt`, `StoryManifestCompatTest.kt`, `firestore.test.js`, `scripts/validate-ci-workflow-security.test.mjs`, `scripts/validate-gradle-firebase-tasks.test.mjs`
- **CI, Wrapper & Docs:** `.github/workflows/ci.yml` (Node 24 pinned SHAs), `.gitignore`, `gradle/wrapper/*` (`9.9.4` + pinned distribution SHA-256), `schema/github-validate-stories.yml`, `README.md`, `PHASE_4_5_AUDIT.md`, `DATABASE_READ_WRITE_STRATEGY.md`, `SCHEMA_COMPATIBILITY.md`, `SECURITY_REVIEW.md`

---

## 3. Deferred to Stage 2 (Phase 6) — Explicitly Excluded from Codebase

No Phase 6 features were added in Stage 1:
- 2D interactive Reader playback (`Media3`/`ExoPlayer`, `SoundPool`, word-level highlighting, auto-turn loop)
- Story completion screen, 1–10 user rating submission UI (repository transaction helpers exist and remain tested in Rules tests)
- 13+ age gate, Google UMP consent, Google Mobile Ads Next-Gen native completion ad integration
- Phase 6 reader settings controls (`Auto Turn`, `Narration Volume`, `SFX`, `Text Scale` remain hidden in `SettingsScreen`)
