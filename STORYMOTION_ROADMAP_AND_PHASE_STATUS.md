# StoryMotion Roadmap & Phase Status

**Updated:** 2026-12-19  
**Current Milestone:** Phases 1–5 implemented and audited. Commit `308af98` passed GitHub Actions Run #25 (`50487329626`, `180/180` tests). Targeted local post-push residual fixes (Findings K–N + safe Lint fixes) are verified locally (`84/84` Android tests, `63` warnings / `0` errors) and await owner review before committing/pushing.

---

## 1. Phase Status Overview

| Phase | Scope | Status | Verification Basis |
|---|---|---|---|
| **Phase 1–2** | Project scaffold, Firebase named DB wiring, `firestore.rules`, Schema v2/v3 specs, Studio (`admin.html`) | **Complete (Run #25 + Local)** | `test:schema` (`20/20`), `test:rules` (`11/11`), `test:studio` (`18/18`) |
| **Phase 3** | Google Sign-In via Credential Manager, auth gate, profile init, repositories, Schema v2 parser | **Complete (Run #25 + Local)** | Unit tests (`84/84`), Emulator tests; `CredentialManagerMisuse` (`0`), `StaticFieldLeak` (`0`); legacy Room bundle tables removed |
| **Phase 4** | Library cover grid, Top Rated / Recently Added, search/filter/sort, Story Details (single `Start Reading` CTA), Settings (EN/AR + RTL/LTR, cache stats & measurement error visibility, retry cleanup banner, sign-out, legal dialogs) | **Complete (Run #25 + Local Residual Fixes)** | Compose/Robolectric UI tests (`Phase4And5ComposeUiTest`, `17/17`), `lintDebug` (`0` errors, `63` warnings) |
| **Phase 5** | Online manifest fetcher, Schema v1/v2/v3 compatibility, ephemeral `cacheDir/story_sessions/`, NOFOLLOW symlink safety & explicit FS outcome types, off-Main-thread IO checks, Gate kept in `Ready` (no premature `Active`), streaming SHA-256 re-verification at future Reader entry, Active-only offline continuation policy, cleanup failure visibility & retry | **Complete (Run #25 + Local Residual Fixes)** | `StorySessionManagerTest` (`30/30`), `StoryManifestCompatTest` (`7/7`), `StoryManifestV2Test` (`7/7`), Release R8 pre-check (build-only) |
| **Stage C CDN Package** | Self-contained 13-file validator, immutability guard, and least-privilege GitHub Actions workflow (`validate-stories.yml`) | **Packaged & Independently Verified (Not Installed Remotely)** | Binary ZIP (`36,951` bytes, SHA-256 `8947d23e044795bee6aeb520a868da6231152faf3a1cc7e7415844a9a6dcaadd`), `39/39` extracted tests, read-only `Mina990/storymotion-cdn` snapshot (`3/3`) |
| **Phase 6** | 2D interactive Reader playback (`Media3`/`ExoPlayer`, `SoundPool` SFX mixer, word-level LTR/RTL highlighting, secondary image cross-fade, auto-turn loop, `Resume Reading` / `Start from Beginning` split CTAs, Reader preference controls & `updatePreferences()`, progress writes) | **Deferred (Not Started)** | Explicitly excluded from current remediation |
| **Phase 7** | 2D physical book experience & pure-2D page-turn animations (no `rotationY`, `cameraDistance`, or 3D perspective) | **Deferred (Not Started)** | Explicitly excluded from current remediation |
| **Phase 8** | Account deletion orchestrator/flow, 13+ Age Gate, UMP consent, AdMob Next-Gen native completion ad, 1–10 ratings UI, Share/Rate App | **Deferred (Product/Architecture Decisions Pending)** | Explicitly excluded from current remediation |

---

## 2. Pending External Actions (Require Owner Approval)

These actions were **intentionally not performed** during local remediation:

1. **Review & Commit Local Residual Changes:** Inspect Findings K–N and safe Lint fixes (`STORYMOTION_RESIDUAL_REMEDIATION_REPORT.md`) before committing/pushing to `Mina990/StoryMotionCode`.
2. **Observe Post-Residual GitHub Actions Runs:** Confirm subsequent `push`, `pull_request` (`android-pr-checks`), `schema`, `firestore-emulator`, and Release R8 pre-check jobs pass on GitHub-hosted runners (Run #25 verified `308af98` only).
3. **Install Stage C Package into `Mina990/storymotion-cdn`:** Extract `out/stage-c/storymotion-cdn-install-package.zip` (SHA-256 `8947d23e044795bee6aeb520a868da6231152faf3a1cc7e7415844a9a6dcaadd`) into a branch of `storymotion-cdn`, preserve `stories/`, open a PR, verify the observed check name, and then enable branch/ruleset protections requiring PRs and that check.
4. **Deploy Updated `firestore.rules` (When Approved):** Deploy the updated `preferences` optional/non-strippable and `isValidProgressForStory` rules to production project `storymotion-1d8cb` (named DB `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3`) after confirming live rollback strategy. Note: `isValidProgressForStory` adds `+1` story document read per progress create/update.
5. **Physical Device & Minified Release Smoke Test:** Sign and install a Release APK/AAB on a real Android device or emulator to verify Credential Manager sign-in, Firestore serialization under R8, session downloads, Active-only offline continuation, and Arabic RTL layout at runtime.
6. **Optional Maintenance Follow-ups:**
   - Remove unused `"@firebase/rules-unit-testing"` from `package.json` if direct REST emulator tests remain the standard.
   - Archive/remove deprecated `public/assets/aistudio/admin_01653fc0.html` (with owner approval) and update the FND-07 test assertion.
   - Address minor pre-existing Kotlin compiler deprecations (`StorySessionManager.kt:1360`, `LocaleHelper.kt:28`) and review remaining `lintDebug` warnings (`63` total, `0` errors) during Phase 6 prep.

---

## 3. Architecture Decisions Required Before Phase 6–8 Implementation

Publishing remains locked to the **fixed single-publisher allowlist** (`<CONFIGURED_PUBLISHER_UID>` + verified `<CONFIGURED_PUBLISHER_EMAIL>`).

| Feature | Open Product / Security / Cost Decision Needed |
|---|---|
| **Account Deletion (Phase 8)** | Client-side resumable sequence (no backend cost, depends on active app/auth) vs. trusted server-side orchestrator (Cloud Functions / Blaze cost, resilient to app interruption). Must cover rating aggregate adjustments, subcollections, profile, DataStore, and Auth user. |
| **Age Gate & Advertising (Phase 8)** | Target audience age policy (13+ gate vs. Families policy), UMP consent jurisdictions, AdMob Next-Gen integration vs. ad-free launch, and updated Privacy Policy disclosures. |
| **Reader Preferences Sync (Phase 6)** | Confirm whether `autoTurn = false` default should remain client-only fallback until first explicit user edit, and whether existing stored `preferences` documents (if any) need migration. |
| **Story Details CTAs (Phase 6)** | Finalize UX copy and behavior for splitting `Start Reading` into `Resume Reading` / `Start from Beginning` once Phase 6 playback writes live progress. |
