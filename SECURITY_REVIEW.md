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

- **Staged Atomic Promotion (`StorySessionManager.kt`):** Assets download to `.part` files, verify byte count against declared `sizeBytes` / `Content-Length`, compute streaming SHA-256 (`expectedSha256`), sniff file magic bytes (`MediaFormatSniffer`), `fsync`, and promote atomically.
- **Hard Resource Limits:** Manifest cap (`5 MiB`), default per-asset cap (`64 MiB`), per-story cap (`256 MiB`), free-space safety check (`StatFs`), and streaming chunk limit checks prevent OOM/disk exhaustion.
- **Strict Lifecycle & Connectivity Policy:**
  - Closing `ReaderEntryGateScreen`, losing connectivity at the gate, failing integrity, or signing out (`onSignOutCleanup(signedOutUid)`) deletes the owning temporary session directory (`cacheDir/story_sessions/<sessionId>`) cleanly without affecting sessions owned by other UIDs.
  - Cold startup calls `cleanupStaleAndLegacyStorage()` to remove abandoned `story_sessions`, legacy `files/story_bundles`, and legacy databases.

---

## 3. Android Backup, ProGuard/R8 & Secrets Hygiene

- **Backup Rules (`res/xml/backup_rules.xml`, `res/xml/data_extraction_rules.xml`):**
  - Explicitly `<include>` **only** benign language preference storage (`sharedpref/storymotion_locale_sync.xml` and `file/datastore/storymotion_client_prefs.preferences_pb`), with `disableIfNoEncryptionCapabilities="true"` on `<cloud-backup>`.
  - All Firebase Auth credentials, GMS tokens, local Firestore caches, databases, and any temporary/legacy story directories are excluded by omission from Auto Backup and Device Transfer.
- **Release R8 / ProGuard (`app/proguard-rules.pro`):**
  - Retains `@Keep` / `com.storymotion.app.model.**` Firestore DTOs and Moshi adapters + `SourceFile`/`LineNumberTable`.
  - **Honest Disclosure:** `isMinifyEnabled = false` is currently configured in `app/build.gradle.kts:46`; ProGuard rules prepare safe release shrinking when enabled and do **not** claim anti-tamper or APK obfuscation protection in debug/current builds.
- **Secrets, Gradle & CI Firebase Config Hygiene:**
  - `app/google-services.json`, `.env`, and keystores are gitignored and never committed. No API keys, GitHub PATs, or service accounts are embedded in Android code or Studio persistence (`admin.html` keeps GitHub PAT in memory only).
  - `app/build.gradle.kts` enforces `MissingGoogleServicesStrategy.ERROR` and `ValidateFirebaseConfigTask` (`validateFirebaseConfig`) on all runnable APK/bundle builds, verifying `project_id == "storymotion-1d8cb"`, `package_name == "com.storymotion.app"`, `mobilesdk_app_id`, `api_key`, and Web OAuth `client_type == 3` without printing secrets. Configuration-free unit tests are only permitted when `-Pstorymotion.allowMissingGoogleServicesForUnitTests=true` is passed to unit-test-only invocations with zero packaging tasks.
  - `.github/workflows/ci.yml` provisions `app/google-services.json` ephemerally from protected GitHub Actions secret `GOOGLE_SERVICES_JSON` (or `GOOGLE_SERVICES_JSON_BASE64`) via `scripts/validate-firebase-config.mjs --provision-ci`, fails clearly if absent or mismatched, generates an ephemeral CI-only `debug.keystore` (`androiddebugkey` / `android`) strictly in the runner workspace without touching or uploading local/release keystores, and deletes both temporary files in `if: always()`.

---

## 4. Privacy-Safe Diagnostics & Firestore Security Rules

- **PII Redaction (`FirestoreErrorHandler.kt`):**
  - `sanitizeDiagnosticsPath` and `sanitizeDiagnosticsMessage` scrub email addresses (`<redacted-email>`) and user paths/UIDs (`/users/<uid>`, `<uid>`).
  - Diagnostic JSON contains only `{errorCode, error, operationType, path, authInfo: {isSignedIn, emailVerified, hasTenant, providerInfo}}` — zero raw `uid`, `email`, or `tenantId`.
- **Telemetry (`LibraryViewModel.telemetrySnapshot`):** Tracks only aggregate counters and request latency (`Long`) — zero user identifiers or query strings.
- **Firestore Security Rules (`firestore.rules`):**
  - Default deny fallback (`allow read, write: if false`).
  - Strict owner isolation under `/users/{uid}/**`, strict field allowlists (`hasAll`/`hasOnly`), bounded timestamps (`<= request.time`), published-story existence checks on favorites/progress/ratings, atomic rating transaction verification (`getAfter`), and single-publisher gate (`PHA14vbeWyQHeUWPArrnNoDTBYq1` + verified `dr.developer.90@gmail.com`).
