# StoryMotion

StoryMotion is an Android interactive storybook application built with Kotlin, Jetpack Compose, Material 3, Firebase Authentication (Google Sign-In via Credential Manager), and Cloud Firestore, paired with a standalone Story Content Studio (`admin.html`), manifest schema validators (`v1`/`v2`/`v3`), and an immutable versioned CDN layout (`Mina990/storymotion-cdn`).

## Architecture & Scope

- **Android client (`app/`):** Package `com.storymotion.app` (`minSdk = 26`, `targetSdk = 36`). Uses MVVM with `ViewModel` + `StateFlow`, Navigation Compose, OkHttp (`cache(null)`, no redirects), Coil (memory-only, persistent disk cache disabled), and DataStore for local language/client preferences.
- **Firebase backend:** Project `storymotion-1d8cb`, named Firestore database `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3`. All Firestore reads and writes require authenticated Google Sign-In; anonymous auth is not used.
- **Ephemeral session storage:** Story bundles download strictly into temporary `cacheDir/story_sessions/<sessionId>/` storage with typed NOFOLLOW filesystem inspection (`FilesystemEntryInspection`), strict ancestor/canonical boundary checks, bounded concurrency (`DEFAULT_CONCURRENCY = 2`), streaming SHA-256 verification, and magic-byte sniffing. Off-Main-thread IO checks run once per session identity without promoting the Entry Gate past `Ready`. Gate and `Ready` sessions are cancelled on connectivity loss; only already-verified **Active** Reader sessions (Phase 6) may continue offline (new stories, downloads, and network actions remain blocked offline). Incomplete cleanup remains visibly flagged for retry in Library and Settings without blocking close or sign-out.
- **Content Studio & Schemas:** `admin.html` at the repository root is the canonical publishing Studio (GitHub PAT kept in memory only). Schema specs and CLI validators live in `schema/` and `scripts/`.
- **Current Phase Status:** Phases 1–5 are implemented and verified (`308af98` passed Run #25 `50487329626` / `180/180` and `8964b4f` passed Run #26 `50492183681` / `187/187` as historical runs; authoritative remote `main` `e364b238` passed Run #27 `50498122782` / `193/193`, `0` Lint errors / `41` warnings). Current uncommitted local residual pass closes a leftover `.part` symlink/special-entry false-clean bug and adds 8 focused regression tests (`201/201` total local, `98/98` Android, `0` Lint errors / `42` warnings / `0` actionable, `0` Kotlin warnings). Reader playback (Phase 6), 2D physical book experience (Phase 7), and Account Deletion / Age Gate / Ads (Phase 8) remain deferred pending product decisions.

## Key Documentation

- [`STORYMOTION_FINAL_ENGINEERING_CLOSURE_REPORT.md`](STORYMOTION_FINAL_ENGINEERING_CLOSURE_REPORT.md) — Final engineering closure summary, evidence separation (Run #25 / Run #26 / Run #27 / local residual pass), verification matrix, and blockers
- [`STORYMOTION_FINAL_SECURITY_REVIEW.md`](STORYMOTION_FINAL_SECURITY_REVIEW.md) — Typed NOFOLLOW inspection, sign-out resilience, rules/backup/R8 posture, and dev-only supply-chain audit
- [`STORYMOTION_FINAL_QUALITY_PERFORMANCE_REPORT.md`](STORYMOTION_FINAL_QUALITY_PERFORMANCE_REPORT.md) — Lint `63 -> 42` (`0` actionable), `0` Kotlin warnings, Gradle 9.9.4 plugin deprecations, and localization/IO checks
- [`STORYMOTION_STAGE_C_FINAL_PACKAGE_VERIFICATION.md`](STORYMOTION_STAGE_C_FINAL_PACKAGE_VERIFICATION.md) — Independent binary Stage C ZIP audit (`36,951` B, 13 entries, `39/39` extracted tests, read-only CDN check)
- [`STORYMOTION_ROADMAP_AND_PHASE_STATUS.md`](STORYMOTION_ROADMAP_AND_PHASE_STATUS.md) — Phase status, pending owner actions, and open Phase 6–8 decisions
- [`DATABASE_READ_WRITE_STRATEGY.md`](DATABASE_READ_WRITE_STRATEGY.md) — Firestore access patterns, caps, error classification, and read-cost notes
- [`SECURITY_REVIEW.md`](SECURITY_REVIEW.md) — CDN allowlisting, session storage safety, R8/ProGuard, CI isolation, and Firestore rules summary
- [`SCHEMA_COMPATIBILITY.md`](SCHEMA_COMPATIBILITY.md) — Manifest Schema v1/v2/v3 compatibility and integrity coverage matrix
- [`PHASE_4_5_AUDIT.md`](PHASE_4_5_AUDIT.md) — Phase 4–5 audit trail and finding dispositions
- [`public/assets/aistudio/StoryMotion-Technical-Specification_7fc01d07.md`](public/assets/aistudio/StoryMotion-Technical-Specification_7fc01d07.md) — Full technical specification

## Prerequisites & Local Configuration

- **JDK 21** (Android build/tests) and **JDK 25** (CI Firestore Emulator job) / local Firebase CLI
- **Node.js 22** (engines `>=20.0.0`)
- **Firebase client config:** Place your non-committed `app/google-services.json` locally (gitignored). CI provisions it securely from repository secrets with SHA-256 pinning (`scripts/validate-firebase-config.mjs`). Do not commit `app/google-services.json`, `.env`, or keystore files.
- **Unit tests without `google-services.json`:** Only targeted unit test runs may pass `-Pstorymotion.allowMissingGoogleServicesForUnitTests=true` together with `:app:testDebugUnitTest --tests '<pattern>'`.

## Verification Commands

```bash
# Node-based schema, immutability, CI workflow, and Gradle guard tests
npm run test:schema
npm run test:immutability
npm run test:ci
npm run test:gradle-guard

# Firestore Security Rules and Admin Studio Emulator tests (requires Firebase CLI)
firebase emulators:exec --only auth,firestore --project storymotion-1d8cb "npm run test:rules"
firebase emulators:exec --only auth,firestore --project storymotion-1d8cb "npm run test:studio"

# Android unit tests and static analysis
./gradlew :app:testDebugUnitTest --console=plain
./gradlew :app:lintDebug --console=plain

# Release R8 / shrinking pre-check (no signing secrets required)
./gradlew :app:processReleaseGoogleServices :app:compileReleaseKotlin :app:compileReleaseJavaWithJavac :app:minifyReleaseWithR8 :app:bundleReleaseResources :app:lintVitalRelease --console=plain
```

## Security & Governance Notes

- `firestore.rules` enforces strict owner isolation under `/users/{uid}/**`, story-bound progress validation, optional validated reader `preferences` (which cannot be stripped on update), and a single-publisher allowlist backed by fixed matching identity literals in `firestore.rules` and `firestore.test.js` (identity identifiers, not secret credentials or placeholders; public exposure/visibility remains a pending owner decision).
- Published `stories/<story_id>/versions/vNNN/` directories in `Mina990/storymotion-cdn` are permanently immutable once merged to `main`.
- Never store API keys, GitHub PATs, private keys, or secret credentials in source code or public documentation.
