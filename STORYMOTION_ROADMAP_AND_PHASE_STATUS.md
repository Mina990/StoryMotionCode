# StoryMotion Roadmap & Phase Status

**Updated:** 2026-12-19  
**Current Milestone:** Phases 1–5 implemented and closed locally. Remote `main` commit `308af98` passed Run #25 (`50487329626`, `180/180` tests, `64` warnings), and authoritative remote `main` commit `8964b4f` passed Run #26 (`50492183681`, `187/187` tests, `62` warnings). Current local uncommitted closure edits (Finding K typed NOFOLLOW inspection, sign-out/startup resilience, Kotlin deprecation fixes, and safe actionable Lint fixes) pass **`193/193` tests**, **`42` warnings / `0` errors** (`0` actionable), and **`0` Kotlin compiler warnings**. See `STORYMOTION_FINAL_ENGINEERING_CLOSURE_REPORT.md`.

---

## 1. Phase Status Overview

| Phase | Scope | Status | Verification Basis |
|---|---|---|---|
| **Phase 1–2** | Project scaffold, Firebase named DB wiring, `firestore.rules`, Schema v2/v3 specs, Studio (`admin.html`) | **Complete (Run #26 + Local)** | `test:schema` (`20/20`), `test:rules` (`11/11`), `test:studio` (`18/18`) |
| **Phase 3** | Google Sign-In via Credential Manager, auth gate, profile init, repositories, Schema v2 parser | **Complete (Run #26 + Local)** | Unit tests (`90/90`), Emulator tests; `CredentialManagerMisuse` (`0`), `StaticFieldLeak` (`0`); legacy Room bundle tables removed |
| **Phase 4** | Library cover grid, Top Rated / Recently Added, search/filter/sort, Story Details (single `Start Reading` CTA), Settings (EN/AR + full CLDR plurals + RTL/LTR, Play App Bundle `enableSplit = false`, cache stats & measurement error visibility, retry cleanup banner, resilient sign-out, legal dialogs) | **Complete (Run #26 + Local Closure)** | Compose/Robolectric UI tests (`Phase4And5ComposeUiTest` `17/17`, `SignOutAndStartupResilienceTest` `3/3`), `lintDebug` (`0` errors, `42` warnings / `0` actionable) |
| **Phase 5** | Online manifest fetcher, Schema v1/v2/v3 compatibility, ephemeral `cacheDir/story_sessions/`, typed NOFOLLOW filesystem inspection (`FilesystemEntryInspection`), off-Main-thread IO checks, Gate kept in `Ready` (no premature `Active`), streaming SHA-256 re-verification at future Reader entry, Active-only offline continuation policy, cleanup failure visibility & retry | **Complete (Run #26 + Local Closure)** | `StorySessionManagerTest` (`33/33`), `StoryManifestCompatTest` (`7/7`), `StoryManifestV2Test` (`7/7`), Release R8 pre-check (build-only) |
| **Stage C CDN Package** | Self-contained 13-file validator, immutability guard, and least-privilege GitHub Actions workflow (`validate-stories.yml`) | **Packaged & Independently Verified (Not Installed Remotely)** | Binary ZIP (`36,951` bytes, SHA-256 `8947d23e044795bee6aeb520a868da6231152faf3a1cc7e7415844a9a6dcaadd`), `39/39` extracted tests, read-only `Mina990/storymotion-cdn` snapshot (`3/3` pos + neg `v001` mutation caught) |
| **Phase 6** | 2D interactive Reader playback (`Media3`/`ExoPlayer`, `SoundPool` SFX mixer, word-level LTR/RTL highlighting, secondary image cross-fade, auto-turn loop, `Resume Reading` / `Start from Beginning` split CTAs, Reader preference controls & `updatePreferences()`, progress writes) | **Deferred (Not Started)** | Explicitly excluded from current remediation |
| **Phase 7** | 2D physical book experience & pure-2D page-turn animations (no `rotationY`, `cameraDistance`, or 3D perspective) | **Deferred (Not Started)** | Explicitly excluded from current remediation |
| **Phase 8** | Account deletion orchestrator/flow, 13+ Age Gate, UMP consent, AdMob Next-Gen native completion ad, 1–10 ratings UI, Share/Rate App | **Deferred (Product/Architecture Decisions Pending)** | Explicitly excluded from current remediation |

---

## 2. Pending External Actions (Require Owner Approval)

These actions were **intentionally not performed** during local remediation:

1. **Review & Commit Local Closure Changes:** Inspect `STORYMOTION_FINAL_ENGINEERING_CLOSURE_REPORT.md` before committing/pushing to `Mina990/StoryMotionCode`.
2. **Observe Post-Closure GitHub Actions Runs:** Confirm subsequent `push`, `pull_request` (`android-pr-checks`), `schema`, `firestore-emulator`, and Release R8 pre-check jobs pass on GitHub-hosted runners (Run #25 verified `308af98`; Run #26 verified `8964b4f`).
3. **Install Stage C Package into `Mina990/storymotion-cdn`:** Extract `out/stage-c/storymotion-cdn-install-package.zip` (SHA-256 `8947d23e044795bee6aeb520a868da6231152faf3a1cc7e7415844a9a6dcaadd`) into a branch of `storymotion-cdn`, preserve `stories/`, open a PR, verify the observed check name, and then enable branch/ruleset protections requiring PRs and that check.
4. **Deploy Updated `firestore.rules` (When Approved):** Deploy the updated `preferences` optional/non-strippable and `isValidProgressForStory` rules to production project `storymotion-1d8cb` (named DB `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3`) after confirming live rollback strategy. Note: `isValidProgressForStory` adds `+1` story document read per progress create/update.
5. **Physical Device / Emulator Runtime Smoke Tests (API 26 & Minified R8):** Sign and install a Release APK/AAB on a real Android device or emulator to verify API 26 `java.nio.file` NOFOLLOW behavior, Credential Manager sign-in, Firestore serialization under R8, Moshi KSP adapters, session downloads, Active-only offline continuation, and Arabic/English dynamic locale switching & RTL layout at runtime.
6. **Optional Maintenance Follow-ups:**
   - Remove unused `"@firebase/rules-unit-testing"` from `package.json` (zero imports exist; clears dev-only npm audit advisories without forcing a downgrade).
   - Archive/remove deprecated `public/assets/aistudio/admin_01653fc0.html` (with owner approval) and update the FND-07 test assertion.
   - Wire or deprecate unused `StorySessionManager.verifyActiveSessionIntegrityOrFail` during Phase 6 Reader implementation.
   - Revisit AGP 9.1.1-internal Gradle 9.9.4 deprecations (`setVisible`, `Project` dependency notation) during a future planned AGP upgrade.

---

## 3. Architecture Decisions Required Before Phase 6–8 Implementation

Publishing remains locked to the **fixed single-publisher allowlist** (`<CONFIGURED_PUBLISHER_UID>` + verified `<CONFIGURED_PUBLISHER_EMAIL>`).

| Feature | Open Product / Security / Cost Decision Needed |
|---|---|
| **Account Deletion (Phase 8)** | Client-side resumable sequence (no backend cost, depends on active app/auth) vs. trusted server-side orchestrator (Cloud Functions / Blaze cost, resilient to app interruption). Must cover rating aggregate adjustments, subcollections, profile, DataStore, and Auth user. |
| **Age Gate & Advertising (Phase 8)** | Target audience age policy (13+ gate vs. Families policy), UMP consent jurisdictions, AdMob Next-Gen integration vs. ad-free launch, and updated Privacy Policy disclosures. |
| **Reader Preferences Sync (Phase 6)** | Confirm whether `autoTurn = false` default should remain client-only fallback until first explicit user edit, and whether existing stored `preferences` documents (if any) need migration. |
| **Story Details CTAs (Phase 6)** | Finalize UX copy and behavior for splitting `Start Reading` into `Resume Reading` / `Start from Beginning` once Phase 6 playback writes live progress. |
