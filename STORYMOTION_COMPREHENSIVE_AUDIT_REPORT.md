# StoryMotion Comprehensive Audit Report

**Audit Date:** 2026-12-19  
**Scope:** End-to-end engineering, security, schema, CI, and documentation audit of **StoryMotion** (local-only verification; zero commits, pushes, PRs, remote CDN edits, production Firebase deployments, or GitHub settings changes).

---

## 1. Repository & Backend Identities

| Component | Identifier / Baseline |
|---|---|
| Android repository | `Mina990/StoryMotionCode` |
| Android package / namespace | `com.storymotion.app` (`minSdk = 26`, `targetSdk = 36`, `isMinifyEnabled = true` on `release`) |
| External CDN repository (read-only) | `Mina990/storymotion-cdn` (`HEAD 982f4e99b2b8a9068a36d36c333fbbc93b088d7a`) |
| Firebase project | `storymotion-1d8cb` |
| Named Firestore database | `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3` (distinct from `(default)`) |
| Publisher allowlist | Single configured publisher (`<CONFIGURED_PUBLISHER_UID>` + verified `<CONFIGURED_PUBLISHER_EMAIL>`) enforced in `firestore.rules` |
| Toolchain verified locally | Gradle `9.9.4`, AGP `9.1.0`, KSP `2.3.6`, Temurin OpenJDK `21.0.13.1`, Node.js `v22.24.0`, `firebase-tools@15.38.1` |

---

## 2. Executive Finding Summary (Findings A–J)

| ID | Area | Classification | Severity | Final Status |
|---|---|---|---|---|
| **A** | Session filesystem symlink safety (`cacheDir/story_sessions/`) | Confirmed defect | High (P1) | **Remediated & locally verified** (`SessionFileOperations.kt` with `NOFOLLOW_LINKS`) |
| **B** | Cleanup failure propagation & error visibility (startup / Settings cache clear) | Confirmed defect | High (P1) | **Remediated & locally verified** (`SessionClearResult`, retry, sanitized user banner) |
| **C** | Stage C CDN package & ZIP missing/incomplete after environment interruption | Reproducibility gap | Medium | **Rebuilt & clean-room verified** (13 files, deterministic ZIP, `39/39` tests, live CDN `3/3`) |
| **D** | Documentation drift across root Markdown docs & Technical Spec | Confirmed inconsistency | Low–Medium | **Reconciled** (root `README.md` added; 5 docs updated; `test:ci` PII/secret scan passed) |
| **E** | `UserPreferences.autoTurn` default & deferred `"preferences"` write on sign-in | Product / schema decision | Medium | **Resolved (Locked Decision 3)** (`autoTurn = false`, `"preferences"` omitted on init, optional/non-strippable in rules) |
| **F** | Server-side progress bounds not tied to target story metadata | Confirmed security/data gap | Medium | **Remediated & emulator-verified** (`isValidProgressForStory` + client `validateProgressInputs`) |
| **G** | Lack of SHA-256 re-verification when promoting `Ready -> Active` session | Product / integrity decision | High | **Resolved (Locked Decision 2)** (cancellation-aware `16 KiB` streaming SHA-256 + NOFOLLOW + magic-byte check) |
| **H** | Ambiguous offline handling across Gate, Ready, and Active Reader states | Product / UX decision | High | **Resolved (Locked Decision 1)** (Gate/Ready cancel & clean; Active-only offline continuation; no `PausedOffline`) |
| **I** | Legacy `public/assets/aistudio/admin_01653fc0.html` retention vs root `admin.html` | Historical artifact risk | Low | **Documented & preserved unmodified** (zero active `sm_gh_token` persistence/Bearer paths; archival recommended later) |
| **J** | Gradle 9.9.4, `firebase-tools@15.38.1`, and `package.json` deprecation/unused-dep findings | Upstream tooling observation | Low (informational) | **Attributed to upstream** (AGP 9.1.0, KSP 2.3.6, `firebase-tools@15.38.1`; unused `@firebase/rules-unit-testing`) |
| **K** | Filesystem enumeration/traversal/symlink inspection errors masked as empty/zero/clean | Confirmed defect (post-Run #25) | High (P1) | **Remediated & locally verified** (explicit sealed results + fail-closed `SessionFileOperations.kt` & `StorySessionManager.kt`; see `STORYMOTION_RESIDUAL_REMEDIATION_REPORT.md`) |
| **L** | `ReaderEntryGateScreen` prematurely promoted `Ready -> Active` before Phase 6 Reader | Confirmed policy gap (post-Run #25) | High (P1) | **Remediated & locally verified** (Gate stays `Ready`, cancels offline, strings updated to `Session Ready & Verified`) |
| **M** | Synchronous `verifyRequiredFilesPresent()` on Main thread & repeated on recomposition | Confirmed defect (post-Run #25) | Medium–High | **Remediated & locally verified** (`verifySessionFilesOnIo` generation-fenced on `ioDispatcher`, once per session identity) |
| **N** | Discarded cleanup outcomes & disabled retry when `hasMeasurementError` or `0 B` | Confirmed defect (post-Run #25) | High (P1) | **Remediated & locally verified** (`SessionCleanupStatus`, non-blocking Library/Settings banners, explicit retry button, unavailable storage label) |

---

## 3. Finding J — Upstream Deprecation & Tooling Attribution

1. **Gradle 9.9.4 deprecation warnings:**
   - Warnings (`Configuration.setVisible(boolean)` and `Using a Project object as a dependency notation`) originate inside **AGP 9.1.0** (`VariantDependenciesBuilder.kt`, `TaskManager.kt`, `JavaPreCompileTaskCreationConfig.kt`, `JacocoConfigurations.kt`, `UtpTestUtils.kt`) and **KSP 2.3.6** (`KspSubplugin.kt`).
   - Zero deprecation warnings of those types originate from StoryMotion's own Gradle scripts.
   - Pre-existing Kotlin compiler warnings observed during Release compilation:
     - `app/src/main/java/com/storymotion/app/data/session/StorySessionManager.kt:1261` (`cont.resume(response) { ... }` deprecated overload)
     - `app/src/main/java/com/storymotion/app/util/LocaleHelper.kt:28` (`Locale(String)` deprecated constructor)
2. **Global `firebase-tools@15.38.1` warnings:**
   - Deprecation warnings (`glob@10.5.0`, `node-domexception@1.0.0`, `json-ptr@3.1.1`) are transitive dependencies of the global `firebase-tools` CLI (`archiver`/`rimraf`/`exegesis`/`gaxios`/`node-fetch`).
3. **Unused `devDependency` in `package.json`:**
   - `package.json` and `package-lock.json` declare `"@firebase/rules-unit-testing": "^5.0.1"` (locked `5.0.2`), whereas `firestore.test.js` runs direct loopback REST `fetch` requests against local Firebase Emulators. It is harmless today but can be removed in a future maintenance cleanup if desired.

---

## 4. Finding I — Legacy Studio Copy Disposition

- **Canonical Studio:** Root `/admin.html` (verified by `studio/admin-studio.test.mjs`, `18/18` passing). Keeps GitHub PAT in memory only and calls `localStorage.removeItem("sm_gh_token")`.
- **Legacy Artifact:** `/public/assets/aistudio/admin_01653fc0.html` was **left completely unmodified**.
  - Static assertion (`test:ci` FND-07) confirms zero `id="ghToken"`, zero `localStorage.setItem("sm_gh_token")`, zero `localStorage.getItem("sm_gh_token")`, and zero `Authorization: Bearer` headers; only `localStorage.removeItem("sm_gh_token")` remains (cleanup only).
  - References identified across the repository: `scripts/validate-ci-workflow-security.test.mjs:838-840`, `SECURITY_REVIEW.md`, `PHASE_4_5_AUDIT.md`, and historical `public/assets/aistudio/plan_*.md` docs.
  - **Recommendation:** Retain until the repository owner explicitly approves archiving or removing the file together with updating the FND-07 test assertion.

---

## 5. Evidence Boundaries (What Is and Is Not Verified)

| Evidence Layer | Status | Scope / Caveat |
|---|---|---|
| Prior CI Run #25 (`308af98d5a0f59696310e5b1fd7a67753ef580c1`, Run ID `50487329626`) | **Verified (owner-pushed baseline)** | `push` to `main` (`success`), **180/180** tests (Android `77/77`), `lintDebug` **64 warnings / 0 errors**, `MetadataLookupWarning` (`404 ENOTFOUND`) in Emulator job; PR & dispatch guard jobs skipped on `push` |
| Local post-push residual fixes (Findings K–N + safe Lint) | **Verified locally (uncommitted)** | Android unit/UI tests (**84/84**), `lintDebug` (**0 errors, 63 warnings**; `CredentialManagerMisuse` `0`, `StaticFieldLeak` `0`), schema (`20/20`), immutability (`19/19`), CI security (`33/33`), Gradle guard (`2/2`); no `.git` directory exists in `/app/applet` |
| Local Firebase Emulator tests | **Verified** | `firestore.test.js` (`11/11`) and `studio/admin-studio.test.mjs` (`18/18`) against `auth,firestore` emulators for `storymotion-1d8cb` |
| Local Release R8 pre-check | **Build-verified only** | `minifyReleaseWithR8`, `bundleReleaseResources`, `lintVitalRelease` succeeded (`mapping.txt` `64M`, `544,066` lines; `mapping.prt` `7.5M`). No upload signing key used; **not** runtime-tested on a physical device |
| External CDN validation | **Read-only verified** | Validated live `Mina990/storymotion-cdn` snapshot (`3/3` passed) and negative `versions/README.md` copy (`3/4`, exit `1`). Nothing installed or pushed to `storymotion-cdn` |
| Live GitHub Actions for new local edits | **Not executed** | Findings K–N changes are uncommitted/unpushed locally; Run #25 reflects `308af98` only |
| Physical Android device / runtime R8 | **Not executed** | Headless cloud environment has no emulator/ADB or physical device |
| Production Firebase | **Untouched / unverified** | No Rules, indexes, Auth settings, or live documents were deployed or modified |
