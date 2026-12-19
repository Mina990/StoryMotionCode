# StoryMotion Security & Privacy Review (Stage 1)

**Scope:** Network CDN allowlisting, redirect blocking, temporary session lifecycle, Android backup/R8 configuration, Firestore Rules isolation, and privacy-safe diagnostics.

---

## 1. Strict CDN Origin, Path & Redirect Controls

- **Allowlist (`CatalogValidation.isApprovedCdnUrl` in `CatalogRecord.kt`):**
  - Permits **only** `https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/...` (port unset or `443`).
  - Rejects HTTP downgrades, userinfo (`user:pass@`), query parameters (`?`), fragments (`#`), non-standard ports, `github.com` web/blob URLs, lookalike subdomains (`raw.githubusercontent.com.evil.com`), unapproved owners/repos/branches/commits, directory URLs (trailing `/`), backslashes, `..`, `//`, and `%`-encoded characters.
  - Local HTTP loopback (`127.0.0.1` / `localhost`) is gated behind explicit test-only flag `allowLocalHttpForTests = false` in production (`StorySessionManager.createDefault`).
- **No-Redirect HTTP Clients (`StorySessionManager` & `CoilImageLoaderProvider`):**
  - Both OkHttp clients set `followRedirects(false)` and `followSslRedirects(false)`.
  - Any `301`/`302`/`307`/`308` or non-approved response URL triggers immediate `InvalidManifestUrl` abort before reading the body.
- **No Persistent Disk Image Cache:** `CoilImageLoaderProvider` sets `.cache(null)` and `diskCachePolicy(CachePolicy.DISABLED)` so remote covers/images are not retained in unencrypted HTTP/Coil disk caches.

---

## 2. Session Storage, Integrity & Stream Bounds

- **Staged Atomic Promotion (`StorySessionManager.kt` & `SessionFileOperations.kt`):** Assets download to `.part` files, verify byte count against declared `sizeBytes` / `Content-Length`, compute streaming SHA-256 (`expectedSha256`), sniff file magic bytes (`MediaFormatSniffer`), `fsync`, and promote atomically.
- **Symlink-Safe Regular-File Operations (Finding A):** `SessionFileOperations.kt` uses `NOFOLLOW_LINKS` checks when inspecting, hashing, promoting, and deleting session files and directories so symlinks inside `cacheDir/story_sessions/` cannot escape the sandbox or masquerade as verified assets.
- **Cleanup Propagation & Error Visibility (Finding B):** Failed deletions propagate structured `SessionClearResult` status (without leaking raw internal filesystem paths to users), allowing `StartupCleanupCoordinator` and `SettingsViewModel` to retry cleanup safely and surface actionable user feedback when inactive cache deletion fails.
- **Reader-Entry Streaming SHA-256 Re-Verification (Finding G):** Transitioning `Ready -> Active` in `activateSession` releases `requestMutex` and recomputes SHA-256 off the main thread using cancellation-aware 16 KiB streaming reads (`ensureActive()` per chunk) for every required asset, verifying `expectedSizeBytes`, recorded size/hash, `expectedSha256`, NOFOLLOW regular-file safety, and `MediaFormatSniffer`. Any mismatch, same-size bit-flip, missing/symlinked asset, or format failure fails closed and cleans up the session. Already-`Active` sessions take a fast presence check path (safe for rotation/offline continuation without redundant re-hashing).
- **Hard Resource Limits:** Manifest cap (`5 MiB`), default per-asset cap (`64 MiB`), per-story cap (`256 MiB`), bounded download concurrency (`DEFAULT_CONCURRENCY = 2`), free-space safety check (`StatFs`), and streaming chunk limit checks prevent OOM/disk exhaustion.
- **Strict Lifecycle & Connectivity Policy (Finding H):**
  - Connectivity loss cancels **Gate** (`Created`, `Validating`, `Downloading`, `Verifying`) and **Ready** (not-yet-started) sessions immediately and deletes temporary session files.
  - Only an already-verified **Active** Reader session may continue offline (displaying `reader_gate_offline_continuation_banner`), while opening new stories, starting new downloads, toggling favorites, or refreshing catalog/progress remain blocked offline.
  - Closing the Reader or signing out (`onSignOutCleanup(signedOutUid)`) always terminates the session and triggers cleanup for the owning UID without affecting other UIDs.
  - Reconnection restores online capabilities without automatically restarting cancelled preparation. There is no `PausedOffline` state.
  - Cold startup calls `cleanupStaleAndLegacyStorage()` to remove abandoned `story_sessions`, legacy `files/story_bundles`, and legacy databases.

---

## 3. Android Backup, ProGuard/R8 & Secrets Hygiene

- **Backup Rules (`res/xml/backup_rules.xml`, `res/xml/data_extraction_rules.xml`):**
  - Explicitly `<include>` **only** benign language preference storage (`sharedpref/storymotion_locale_sync.xml` and `file/datastore/storymotion_client_prefs.preferences_pb`), with `disableIfNoEncryptionCapabilities="true"` on `<cloud-backup>`.
  - All Firebase Auth credentials, GMS tokens, local Firestore caches, databases, and any temporary/legacy story directories are excluded by omission from Auto Backup and Device Transfer.
- **Release R8 / ProGuard Configuration (`app/build.gradle.kts`, `app/proguard-rules.pro`):**
  - **Configuration evidence:** `app/build.gradle.kts` defines two `buildTypes` (`release` and `debug`) with zero `productFlavors`, making `release` the sole Release variant (`assembleRelease` / `bundleRelease`). Its `release` block configures `isMinifyEnabled = true`, `isCrunchPngs = false`, and `proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")`, while `debug` remains unminified by default.
  - **Effective ProGuard / KSP rules:** `app/proguard-rules.pro` intentionally does **not** define a broad `com.storymotion.app.model.**` keep rule. Explicit project rules preserve `SourceFile`/`LineNumberTable`, `*Annotation*,Signature,InnerClasses,EnclosingMethod`, and `@androidx.annotation.Keep` classes (`-keep @androidx.annotation.Keep class * { *; }`, covering the 7 annotated Firestore POJO DTOs in `FirestoreModels.kt` while allowing non-`@Keep` model types such as `CatalogRecord` to be shrunk/obfuscated). Moshi serialization retention is supplied via KSP-generated per-DTO consumer ProGuard rules (`ksp(libs.moshi.kotlin.codegen)` emitting `-keepnames class <DTO>` and conditional `-if class <DTO> -keep class <DTO>JsonAdapter` under `META-INF/proguard/moshi-*.pro`) plus library consumer rules merged into R8.
  - **Build evidence:** CI and local Release pre-checks execute `:app:minifyReleaseWithR8` (alongside `:app:processReleaseGoogleServices`, `:app:compileReleaseKotlin`, `:app:compileReleaseJavaWithJavac`, `:app:bundleReleaseResources`, and `:app:lintVitalRelease`) to verify R8 compilation and shrinking without requiring upload signing secrets.
  - **Runtime evidence:** A passing Gradle R8 build does **not** prove runtime behavior after optimization; minified Release APK installation and runtime smoke testing have **not** been performed inside the headless cloud container and remain an external physical-device/emulator verification step.
- **Secrets, Gradle Wrapper, GitIgnore & CI Isolation:**
  - `app/google-services.json` (present locally as a gitignored file in the sandbox, untracked), `.env`, and keystores are gitignored and never committed. No API keys, real GitHub PATs, or service accounts are embedded in Android source, Studio persistence, or audited public documentation. Root `admin.html` is the canonical StoryMotion Studio (keeps GitHub PAT in memory only and calls `localStorage.removeItem("sm_gh_token")`). Legacy `public/assets/aistudio/admin_01653fc0.html` (Finding I) is retained unmodified as a deprecated historical artifact with zero active `sm_gh_token` persistence/read/Bearer paths (`localStorage.removeItem("sm_gh_token")` only); owner-approved archival/removal is recommended later. Historical `plan_fa2066f7.md` references to `sm_gh_token` were verified to be descriptive prose with zero credential values.
  - `.gitignore` excludes generated AI Studio prompt attachments matching `public/assets/aistudio/plan_[0-9a-f]{8}.md` (exact eight hex character classes, no trailing wildcard) while keeping product specifications and the 11 audited historical baseline planning documents (`plan_1d7d9707.md` through `plan_dcec9f61.md`) trackable (`plan_fa2066f7.md` remains excluded).
  - `gradle/wrapper/gradle-wrapper.properties` targets **Gradle 9.9.4** (`distributionUrl=.../gradle-9.9.4-bin.zip`, `validateDistributionUrl=true`, pinned `distributionSha256Sum=b2e9488498a2495d12f499d55c9a16fc48b1961ef051d384e13276e333de9f9b`) with `gradle/wrapper/gradle-wrapper.jar` matching the official Gradle 9.9.4 wrapper SHA-256 (`621008afc4f5d59357fcf06ffa644dd5aade5e091bdc363742710445f73cdaf8`).
  - `app/build.gradle.kts` enforces `MissingGoogleServicesStrategy.ERROR` and `ValidateFirebaseConfigTask` (`validateFirebaseConfig`, restored in `buildSrc` and Configuration-Cache-safe without `Task.project` access at execution time) on all runnable APK, bundle, lint, and Google Services builds. It verifies `project_id == "storymotion-1d8cb"`, a single matching Android client for `com.storymotion.app` (rejecting duplicates), `mobilesdk_app_id`, `api_key`, and Web OAuth `client_type == 3`, while rejecting variant-specific overrides (`app/src/**/google-services.json`) and ignoring `storymotion.googleServicesConfigPath` overrides on build/packaging tasks.
  - Configuration-free unit tests are permitted **only** when `-Pstorymotion.allowMissingGoogleServicesForUnitTests=true` is combined with a single exact CLI invocation of `:app:testDebugUnitTest`, at least one valid paired `--tests <pattern>` argument, zero additional or excluded task tokens, and Configuration-Cache-keyed enforcement at configuration time (reinforced by a supplemental cache-miss `gradle.taskGraph.whenReady` guard). Bare `:app:testDebugUnitTest` without `--tests <pattern>` fails closed.
  - **Protected CI Provisioning (`scripts/validate-firebase-config.mjs` & `scripts/provision-ci-debug-keystore.mjs`):**
    - `validate-firebase-config.mjs --provision-ci --require-expected-sha256` rejects malformed/whitespace/non-canonical Base64, requires byte-identical configs if both `GOOGLE_SERVICES_JSON` and `GOOGLE_SERVICES_JSON_BASE64` are set, and enforces exact match against the configured raw 64-hex `EXPECTED_GOOGLE_SERVICES_SHA256` repository variable (logging only non-secret expected/actual digests).
    - Both provisioners stage into `0600` temp files on the destination filesystem and promote atomically via `fs.linkSync()` (no-replace, failing safely on `EEXIST`, preserving pre-existing files, verifying `(dev, ino)` ownership metadata, rolling back automatically if ownership recording fails, and removing only matching inodes during `if: always()` `--cleanup-ci`).
    - **Concurrency Scope:** Same-filesystem `fs.linkSync()` guarantees atomic no-replace creation even across concurrent processes, whereas `lstatSync` + `unlinkSync` during cleanup is non-atomic as a pair—safe in ephemeral per-job GitHub runners, while shared mutable workspaces require an external exclusive workspace lock.
  - **CI Workflow & Governance Isolation (`.github/workflows/ci.yml`, `schema/github-validate-stories.yml`, `.github/CODEOWNERS`):**
    - Uses top-level `permissions: contents: read` with zero `pull_request_target` triggers and immutable 40-char commit-SHA pinning to verified Node.js 24 releases (`actions/checkout` v7.0.1, `actions/setup-java` v6.3.0, `actions/setup-node` v7.2.0 keeping `node-version: "22"`, `actions/upload-artifact` v7.0.2, `gradle/actions/setup-gradle` v6.5.0 with `cache-provider: basic`).
    - Untrusted `pull_request` workflows (fork and same-repo PRs) run `android-pr-checks` without any GitHub Environment or Firebase secrets (verifying fail-closed `:app:assembleDebug`, Gradle guard tests, and `:app:testDebugUnitTest --tests 'com.storymotion.app.*'`).
    - Protected `android` builds run strictly on `(push || workflow_dispatch) && refs/heads/main`, attach `environment: ci-firebase-config`, verify `GITHUB_REF` / `GITHUB_EVENT_NAME` at runtime (with `workflow-dispatch-ref-guard` failing non-main dispatches), run `:app:assembleDebug`, `:app:testDebugUnitTest`, `:app:lintDebug`, and Release signing-secret-free tasks (`processReleaseGoogleServices`, `compileReleaseKotlin`, `compileReleaseJavaWithJavac`, `minifyReleaseWithR8`, `bundleReleaseResources`, `lintVitalRelease`). Full signed Release APK/AAB packaging remains intentionally excluded from CI so upload keystore secrets stay off CI runners.
    - **Verification Boundaries:** Local Stage B2 changes (`Gradle 9.9.4`, tightened `.gitignore`, Node `test:gradle-guard` fix) are **locally implemented**, **locally tested**, **emulator tested** (via local Node 22 / JDK 21 / `firebase-tools 15.38.1`), and **build verified**. GitHub Actions Run `50138287179` (`workflow_dispatch` on `7a3c786...`) verified the prior Stage B push-dispatch run only; **post-Stage-B2 GitHub push-run**, **`pull_request` (`android-pr-checks`)**, external `storymotion-cdn` Actions, and **device runtime** verification have **not** yet executed.
    - `.github/CODEOWNERS` provides declarative ownership for single maintainer `@Mina990` without enabling mandatory independent-review / Code Owner gates that would deadlock solo maintenance.

---

## 4. Privacy-Safe Diagnostics & Firestore Security Rules

- **PII Redaction (`FirestoreErrorHandler.kt`):**
  - `sanitizeDiagnosticsPath` and `sanitizeDiagnosticsMessage` scrub email addresses (`<redacted-email>`) and user paths/UIDs (`/users/<uid>`, `<uid>`).
  - Diagnostic JSON contains only `{errorCode, error, operationType, path, authInfo: {isSignedIn, emailVerified, hasTenant, providerInfo}}` — zero raw `uid`, `email`, or `tenantId`.
- **Telemetry (`LibraryViewModel.telemetrySnapshot`):** Tracks only aggregate counters and request latency (`Long`) — zero user identifiers or query strings.
- **Firestore Security Rules (`firestore.rules`):**
  - Default deny fallback (`allow read, write: if false`).
  - Strict owner isolation under `/users/{uid}/**`, strict field allowlists (`hasAll`/`hasOnly`), bounded timestamps (`<= request.time`), optional validated `preferences` that cannot be stripped once present (Finding E), story-bound progress checks (`isValidProgressForStory(incoming(), storyId)` on create and update, Finding F), published-story existence checks on favorites/progress/ratings, atomic rating transaction verification (`getAfter`), and single-publisher gate (enforcing the configured publisher UID + verified email claim in `firestore.rules`).
