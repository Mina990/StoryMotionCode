# StoryMotion — Final Security Review

**Date:** 2026-12-19  
**Scope:** Local Android workspace (`/app/applet`), Firestore Rules, Studio tooling, CI/CD workflow isolation, Stage C CDN archive, and devDependency supply chain.  
**Posture Summary:** All confirmed security gaps in local scope (including Finding K typed NOFOLLOW inspection, sign-out exception resilience, and Play App Bundle locale integrity) are remediated and verified locally. This review does **not** claim the codebase is vulnerability-free; residual platform, runtime, and supply-chain limits are stated explicitly below.

---

## 1. Confirmed Remediations Verified Locally

1. **Typed NOFOLLOW Filesystem Inspection (Finding K — Closed Locally):**
   - `SessionFileOperations.kt` removes ambiguous Boolean hooks (`existsNoFollow`, `isSymbolicLinkPath`, `isSymbolicLinkSafe`) and `runCatching { ... }.getOrNull()` swallowing.
   - Every decision routes through `inspectEntryPath(path)` backed strictly by `Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)`. Only `NoSuchFileException` maps to `FilesystemEntryInspection.Missing`; `IOException`, `SecurityException`, and `RuntimeException` map to `InspectionFailed`.
   - `deleteSingleFileSafely` and `deleteTreeSafely` require explicit `Missing` pre- and post-delete, validate ancestor segments (`inspectAncestorSegments`) and canonical boundaries (`validateBoundary`), and fail closed with `securityBlocked = true` on indeterminate ancestors or `toRealPath()` failures.
   - `findLeftoverPartFilesNoFollow(sessionDir)` (residual local pass after `e364b238`) now fails closed (`PartScanResult.Failed` with redacted relative path) for any child `SymbolicLink` or `OtherNonRegularEntry` ending in `.part`, without following, opening, sizing, or deleting the target; unrelated non-`.part` entries and `.part` directories intentionally keep existing behavior.
   - `StorySessionManager.kt` no longer invokes raw `Files.isSymbolicLink(cursor)`, `partFile.exists()/delete()`, or `finalFile.exists()/isFile`.
   - **Residual Platform Limitation:** On Android API 26 (`minSdk = 26`), `java.nio.file` does not expose POSIX `openat(O_NOFOLLOW)` directory-descriptor handles to Kotlin, leaving a narrow theoretical TOCTOU window between attribute inspection and open/unlink inside app-private `cacheDir`.
2. **Sign-Out & Cleanup Failure Guarantees:**
   - `SettingsViewModel.signOutConfirmed()` guarantees `isSigningOut` resets to `false` in `finally`, isolates cleanup / `clearPreferences` / `authRepository.signOut` with independent `try/catch` guards, rethrows `CancellationException`, and flags `markCleanupPendingRetry()` if cleanup throws unexpectedly.
   - `StartupCleanupCoordinator.runIfNeeded()` no longer swallows thrown exceptions via `runCatching`; non-cancellation errors flag `cleanupNeedsRetry = true` and clear `completedCleanly`.
   - Multi-user isolation verified: `onSignOutCleanup("uid_other")` preserves `uid_owner`'s active session directory and `Active` state (`finding K10`).
3. **Network, Cache, Backup & Privacy Hygiene:**
   - Strict CDN allowlist (`https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/...`), redirect blocking (`followRedirects(false)`, `followSslRedirects(false)`), and loopback HTTP disabled in production (`allowLocalHttpForTests = false`).
   - `CoilImageLoaderProvider` enforces `.cache(null)`, `CachePolicy.DISABLED`, `respectCacheHeaders(false)`, and no redirects.
   - `backup_rules.xml` and `data_extraction_rules.xml` allowlist **only** benign EN/AR language prefs (`storymotion_locale_sync.xml` and `storymotion_client_prefs.preferences_pb`) with `disableIfNoEncryptionCapabilities="true"`; Auth tokens, Firestore caches, databases, and story media are excluded.
   - `FirestoreErrorHandler` redacts raw UIDs and email addresses from diagnostics; `LibraryViewModel` telemetry holds only aggregate counters and latencies.
4. **Access Control & Secrets Isolation:**
   - `firestore.rules` enforces default deny, owner-isolated `/users/{uid}/**`, strict field allowlists, non-strippable validated `preferences`, story-bound progress checks (`isValidProgressForStory`), atomic rating transactions (`getAfter`), and a single-publisher allowlist enforced via **fixed matching identity literals** present in both `firestore.rules` and `firestore.test.js` (UID + verified email claim). These are identity identifiers — **not** secret credentials and **not** placeholders — and were left unmodified; raw literal values are intentionally omitted from this summary. Whether to keep those literals visible in a public repository remains a **pending owner decision**. Verified locally against the named database (`11/11` emulator tests).
   - `app/google-services.json`, `.env`, and signing keystores remain gitignored; `validateFirebaseConfig` enforces `storymotion-1d8cb`, single client for `com.storymotion.app`, non-empty API key, and Web OAuth `client_type == 3`, rejecting variant overrides.
   - Legacy `public/assets/aistudio/admin_01653fc0.html` remains unmodified (SHA-256 `df48fc49243dfafa1afd8cbf2fcac041031751ca14c2a304ea9bec367e278dad`) with zero active `sm_gh_token` persistence/read paths.
   - `ci.yml` keeps `permissions: contents: read`, zero `pull_request_target`, SHA-pinned actions, secret-free PR checks (`android-pr-checks`), and `ci-firebase-config` restricted to `main` `push`/`workflow_dispatch`.
5. **Release R8 Configuration (Build-Only Evidence):**
   - `app/build.gradle.kts` enables `isMinifyEnabled = true` on `release` (the sole Release variant; zero product flavors). Build-only R8 pre-check (`:app:minifyReleaseWithR8`) succeeded; **runtime behavior under R8 optimization has not been tested on a device/emulator.**

---

## 2. Residual Risks & Supply-Chain Findings

| Area | Severity | Detail & Mitigation |
|---|---|---|
| Dev-only npm supply chain | Low for APK / Moderate for CI dev env | `npm audit --package-lock-only --json` reported **6 high, 0 critical** advisories strictly inside devDependencies (`@firebase/rules-unit-testing`, `@firebase/firestore`, `@firebase/firestore-compat`, `firebase`, `@grpc/grpc-js <=1.13.5`, `websocket-driver <=0.8.2`). None ship inside the Android APK. `@firebase/rules-unit-testing` is not installed locally (`npm ls --depth=0` exits 1) and has **zero imports** in `firestore.test.js`, `scripts/`, `schema/`, or `studio/`. Do **not** run `npm audit fix --force` (suggests semver-major downgrade to `2.0.7`); owner may remove the unused devDependency cleanly in a follow-up PR. |
| CI Emulator `MetadataLookupWarning` | Informational | During `firebase emulators:exec` on headless runners without GCP ADC credentials, `google-auth-library` probes the GCE metadata server (`401/404 ENOTFOUND`). Non-fatal; test suites strictly enforce loopback emulator hosts and reject redirects and `(default)` DB access. |
| API 26 `java.nio.file` TOCTOU | Low (app-private dir) | Kotlin cannot invoke `openat(O_NOFOLLOW)` directly on API 26; mitigated by authoritative NOFOLLOW inspection, ancestor/canonical validation, and post-delete verification. |
| Publisher identity literal visibility | Pending owner decision | `firestore.rules` and `firestore.test.js` contain fixed matching single-publisher identity literals (identity identifiers, not secret credentials or placeholders). Public exposure/visibility was not changed locally and requires an explicit owner decision. |
| Unexecuted external gates | Pending owner action | Pushed commit `e364b238` passed Run #27 (`50498122782`: `193/193`, `41` CI warnings / `0` errors; PR-only & non-main `workflow_dispatch` guards skipped on `push`). Production `firestore.rules` deploy, external `Mina990/storymotion-cdn` Stage C install + ruleset activation, API 26 & minified Release R8 device runtime smoke tests, and post-residual-pass GitHub Actions PR/push verification remain pending. |
