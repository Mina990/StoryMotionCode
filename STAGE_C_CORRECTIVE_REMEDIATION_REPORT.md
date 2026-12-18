# StoryMotion Stage C — Corrective Remediation Report

## A. Executive Verdict

**READY FOR INDEPENDENT REVIEW**

All three audit findings (Finding A: direct/unexpected entries inside `versions/`, Finding B: restrictive workflow `paths` filters on PR/push events, Finding C: missing `npm run test:immutability` in Android CI) have been corrected locally, backed by regression tests, rebuilt into a self-contained Stage C package and ZIP artifact, and verified via clean ZIP extraction and local test suites. Remote GitHub Actions runs on the corrected workflow edits and remote CDN installation remain unexecuted pending independent review and user authorization.

---

## B. Starting State

- **Local Workspace Environment (`/app/applet`):** No `.git/` directory exists in the execution container filesystem; local workspace state was forensically diffed against a fresh read-only shallow clone of `Mina990/StoryMotionCode`.
- **Remote Android Repository (`Mina990/StoryMotionCode`) Starting State:**
  - Branch: `main`
  - HEAD commit: `f13e6892c819a371c6eda3cd1452deab3d655ad4` (`feat(schema): add story version immutability validation and tests`)
- **Pre-Existing Local vs. Remote Differences Before Corrective Edits:**
  - All tracked repository files present in `/app/applet` matched remote HEAD `f13e6892c819a371c6eda3cd1452deab3d655ad4` byte-for-byte.
  - Pre-existing local-only / `.gitignore`-excluded files preserved untouched:
    - `app/google-services.json` (excluded by `.gitignore`)
    - `debug.keystore`, `debug.keystore.base64` (excluded by `.gitignore`)
    - `public/assets/aistudio/plan_35910c40.md`, `public/assets/aistudio/plan_97f3a4aa.md`, `public/assets/aistudio/plan_bd7e679c.md` (excluded by 8-hex `.gitignore` rule)
    - Local Stage C package files (`out/stage-c/storymotion-cdn-install-package/{.github,schema,scripts}` and prior `out/stage-c/storymotion-cdn-install-package.zip`) alongside `README.md` and `package.json` which were already tracked in `f13e6892c819a371c6eda3cd1452deab3d655ad4`.
- **External CDN Repository (`Mina990/storymotion-cdn`) Starting State:**
  - Branch `main` HEAD verified at `982f4e99b2b8a9068a36d36c333fbbc93b088d7a` (28 blobs, zero `schema/`, `scripts/`, or `.github/workflows/`).
- **Unavailable Remote Evidence:**
  - Anonymous GitHub REST queries to branch-protection endpoints return `HTTP 401 Requires authentication`; live branch protection / ruleset configuration cannot be inspected or asserted here.

---

## C. Finding-by-Finding Remediation

### Finding A — Direct and Unexpected Entries Inside `versions/`

1. **Original Defect:**
   - In `schema/validate-story-bundle.mjs` (`validateCdnRepository`), iterating `versionsDir` used `if (!versionEntry.isDirectory()) continue;`, silently ignoring regular files (such as `stories/example-story/versions/README.md`) and unexpected non-directory entries (e.g., FIFOs/sockets), and also skipped non-canonical subdirectories that lacked `manifest.json` (`if (!looksLikeVersionDir && !hasManifestEntry) continue;`).
   - In `scripts/validate-story-version-immutability.mjs` (`validateStoryVersionImmutability`), the base-tree loop added every entry under `stories/<id>/versions/<name>` (including direct files) into `basePublishedRoots`; the head-tree loop had `if (!parsed || parsed.isDirectChildInVersions) continue;`, silently ignoring untouched pre-existing or new direct entries in `head` (unless caught only via `changes`); and the diff loop rejected deleting a pre-existing invalid direct file under `versions/`.
2. **Root Cause:**
   - Both tools assumed entries directly inside `versions/` were either version directories or harmless non-directory entries, instead of enforcing the strict structural contract that `versions/` may contain only canonical `vNNN` directories and distinguishing canonical published roots from pre-existing invalid base entries.
3. **Corrective Changes:**
   - **`schema/validate-story-bundle.mjs` (`validateCdnRepository`, lines 1015–1061):**
     - Replaced `dirent`-only skipping with `fs.lstatSync(bundleDir)` on every child of `versions/`.
     - Rejects symlinks directly under `versions/` (`kind: "versions-entry"`).
     - Rejects regular files and all other non-directory entries directly under `versions/` (`Invalid regular file directly inside versions/` or `Invalid unexpected non-directory entry directly inside versions/`).
     - Unconditionally rejects every subdirectory under `versions/` whose name does not satisfy `parseCanonicalVersionDirName` (`v001`..`v999`, `v1000+`).
   - **`scripts/validate-story-version-immutability.mjs` (`describeGitEntryType` & `validateStoryVersionImmutability`, lines 116–305):**
     - **Base inventory policy:** Direct entries in `base` (`parsed.isDirectChildInVersions === true`) and non-canonical subdirectories are excluded from `basePublishedRoots` and `maxVersionByStory`, and base direct entries are tracked separately in `baseInvalidDirectEntries`. Only canonical `vNNN` directories become immutable published roots.
     - **Diff & head policy:** Changes to any canonical `basePublishedRoots` directory (all paths at `parts.length >= 5`, distinct from direct entries at `parts.length === 4`) still fail with `Immutable published version violation`.
     - **Head direct-entry rejection & corrective cleanup:** All remaining direct entries in `head` (untouched from `base`, modified in `head`, or newly introduced in `head`—including regular files, symlinks `120000`, and gitlink/submodule entries `160000`) fail explicitly with entry type and base/head context. Pre-existing invalid direct entries in `base` that are **cleanly deleted** and absent from `head` are allowed with an explicit `NOTICE: Corrective cleanup observed...` diagnostic.
4. **Regression Tests:**
   - `schema/validate-story-bundle.test.mjs` — `"Stage C Finding A: validateCdnRepository rejects direct files, symlinks, non-canonical dirs, and unexpected entry types under versions/"` (regular file `versions/README.md`, symlink `versions/v002`, non-canonical subdir `versions/drafts/`, POSIX FIFO via `mkfifo`, and pass after cleanup).
   - `scripts/validate-story-version-immutability.test.mjs` — existing tests `1..10` plus `"Stage C Finding A: rejects newly added, pre-existing, modified, symlinked, or gitlink direct entries under versions/ while allowing corrective deletion of pre-existing invalid direct entries"` covering all 10 mandatory scenarios in real temp Git repos (direct file in base untouched, newly added direct file, modified pre-existing direct file, deleted pre-existing direct file corrective cleanup, direct symlink, unexpected `160000` gitlink entry, valid `v001`, valid `v003`, file added inside `v001`, modify/delete inside `v001`).
5. **Command & Result:**
   - `npm run test:schema`: exit `0`, **20/20** passed (`0` failures).
   - `npm run test:immutability`: exit `0`, **19/19** passed (`0` failures).
6. **Remaining Limitation:**
   - Non-regular POSIX FIFO testing in `validate-story-bundle.test.mjs` is guarded on `process.platform !== "win32"`; on Linux containers `mkfifo` executed and passed. Git repositories represent non-file/non-symlink direct entries via mode `160000` (gitlink), which is tested deterministically.

---

### Finding B — Workflow Path Filters Leaving a Future Required Check Pending

1. **Original Defect:**
   - `schema/github-validate-stories.yml` (`on.push.paths` and `on.pull_request.paths`, lines 3–19) filtered runs to `stories/**`, `schema/**`, `scripts/**`, `package.json`, and `.github/workflows/validate-stories.yml`. Documentation-only PRs (e.g., updating `README.md`) would skip the workflow, leaving any future required status check in a perpetual pending state.
2. **Root Cause:**
   - Path filters were added under the assumption that docs-only changes do not need bundle checks, overlooking GitHub's behavior where skipped required workflows block PR merges.
3. **Corrective Changes:**
   - **`schema/github-validate-stories.yml` (lines 3–14):** Removed `paths` filters from both `pull_request` (`branches: [main]`) and `push` (`branches: [main]`). Preserved `workflow_dispatch` with optional `base_sha`, `permissions: contents: read`, zero secrets/environments, Node 24 SHA-pinned actions, Node.js `22`, `fetch-depth: 0`, explicit PR base/head fetch, and clear notice/summary distinction when `workflow_dispatch` omits `base_sha`.
   - **`out/stage-c/storymotion-cdn-install-package/README.md` (Section 6):** Updated trigger documentation to reflect unfiltered `push`/`pull_request` targeting `main`, manual-dispatch snapshot-only limits, and preventive PR governance vs. detective push checks.
4. **Regression Tests:**
   - `schema/validate-story-bundle.test.mjs` (`FND-08: CDN validation workflow...`): replaced stale `paths` regex assertions with strict assertions forbidding `paths:` and `paths-ignore:`.
   - `scripts/validate-ci-workflow-security.test.mjs` (`Stage C Finding B & C...`): parses `schema/github-validate-stories.yml` via `parseWorkflowYaml` and verifies `on.push.paths === undefined`, `on.pull_request.paths === undefined`, `on.push.branches` / `on.pull_request.branches` = `["main"]`, `workflow_dispatch.inputs.base_sha`, and `permissions: { contents: "read" }`.
5. **Command & Result:**
   - `npm run test:schema`: exit `0`, **20/20** passed.
   - `npm run test:ci`: exit `0`, **33/33** passed.
6. **Remaining Limitation:**
   - `actionlint` and `PyYAML` are not installed in this container; workflow structure was verified statically via Node `parseWorkflowYaml`. Live GitHub Actions `pull_request` / `push` execution on `Mina990/storymotion-cdn` has **not** occurred.

---

### Finding C — Android Repository CI Did Not Run Immutability Tests

1. **Original Defect:**
   - `.github/workflows/ci.yml` (`jobs.schema.steps`, lines 176–198) ran `npm run test:schema` and `npm run test:ci` in the `Manifest Schema v2/v3 & CI Security Validation Tests` job, omitting `npm run test:immutability`. Confirmed in remote Run `50275164237` (steps 5 & 6 only ran `test:schema` and `test:ci`).
2. **Root Cause:**
   - Stage C previously added `test:immutability` to `package.json` without wiring a step into the existing `schema` job in `.github/workflows/ci.yml`.
3. **Corrective Changes:**
   - **`.github/workflows/ci.yml` (lines 195–196):** Added `- name: Run Immutable published-version Git-diff tests` with `run: npm run test:immutability` directly between `npm run test:schema` and `npm run test:ci` inside the existing secret-free `schema` job (reusing existing Node.js 22 setup and `npm ci`).
4. **Regression Tests:**
   - `scripts/validate-ci-workflow-security.test.mjs` (`Stage C Finding B & C...`): verifies `jobs.schema` reuses a single `actions/setup-node` (`node-version: "22"`), remains environment/secret-free, and executes `npm run test:schema` -> `npm run test:immutability` -> `npm run test:ci` in visible order.
5. **Command & Result:**
   - Local workflow-equivalent execution of `npm run test:schema && npm run test:immutability && npm run test:ci`: exit `0` (`20/20` + `19/19` + `33/33` = **72/72** passed).
6. **Remaining Limitation:**
   - Live GitHub Actions CI has **not** yet executed a commit containing this `.github/workflows/ci.yml` update (since committing/pushing is prohibited in this task).

---

## D. Test Evidence

All checks below were executed after final code/package edits (with final `npm run test:all` under Firebase Emulators and post-report `test:ci` re-verified against this saved Markdown report):

| Suite / Command | Exit Code | Result Summary | Environment / Notes |
|---|---:|---|---|
| `npm run test:schema` | `0` | **20 / 20 passed**, `0` failed | Node.js `v22.24.0`, local |
| `npm run test:immutability` | `0` | **19 / 19 passed**, `0` failed | Node.js `v22.24.0`, temp Git repos + local |
| `npm run test:ci` | `0` | **33 / 33 passed**, `0` failed | Node.js `v22.24.0`, local |
| `npm run test:gradle-guard` | `0` | **2 / 2 passed**, `0` failed | Gradle `9.9.4` configuration & allowlist verification |
| `firebase emulators:exec --only auth,firestore --project storymotion-1d8cb "npm run test:all"` | `0` | **103 / 103 Node/Emulator checks passed** (`20` schema + `19` immutability + `33` ci + `2` gradle-guard + `11` Firestore rules + `18` Admin Studio Core) | Firebase CLI `15.38.1`, local Auth & Firestore Emulators |
| `./gradlew :app:testDebugUnitTest --tests 'com.storymotion.app.*' -Pstorymotion.allowMissingGoogleServicesForUnitTests=true --console=plain` | `0` | **59 / 59 passed** across 9 test classes (`0` failures, `0` errors, `0` skipped; includes `StoryManifestCompatTest` 7/7 & `StoryManifestV2Test` 7/7) | Local Gradle `9.9.4`, Temurin JDK `21.0.13.1` |
| `./gradlew :app:lintDebug --console=plain` | `0` | `BUILD SUCCESSFUL`, **`0` errors**, `65` warnings | Verified via `app/build/reports/lint-results-debug.xml` |
| Clean ZIP extraction + `(cd "$TMP_ZIP_DIR" && npm test)` | `0` | **39 / 39 passed** (`20/20` schema + `19/19` immutability) | Fresh temp dir extracted strictly from final ZIP; zero external Android source dependencies |
| Extracted ZIP `npm run validate:stories -- "$TMP_CDN_SNAP"` | `0` | **`checked=3, passed=3, failed=0`** (`story.json`, `v001/manifest.json`, `v002/manifest.json`) | Read-only clone of `Mina990/storymotion-cdn` (`982f4e99b2b8a9068a36d36c333fbbc93b088d7a`) |
| Extracted ZIP negative + cleanup test in temp CDN clone | `1` (add) / `0` (clean) | Adding `stories/lighthouse_signal/versions/README.md` exited `1` (`Invalid regular file directly inside versions/`); corrective `git rm` exited `0` (`validate:stories` `3/3` passed) | Isolated temp Git clone only; real CDN untouched |
| Extracted ZIP privacy/secrets `grep` scan | `0` (no matches) | Zero occurrences of Firebase project ID, Firestore DB ID, emails, secrets, Android app ID, or `StoryMotionCode` refs | Verified on all 13 extracted files |
| `actionlint` / external YAML linter | N/A | **Not executed** | Neither `actionlint` nor `PyYAML` is installed in container; structural YAML verification ran via `parseWorkflowYaml` |

---

## E. Artifact Inventory

- **Final Distributable ZIP:** `out/stage-c/storymotion-cdn-install-package.zip`
  - **ZIP Size:** `36,777` bytes
  - **ZIP SHA-256:** `195837ad2fdb01c38d53739e900c2977706bb91c1403e9b6f7c1c88fc9635728`
  - **Integrity Check (`zipfile.ZipFile.testzip()`):** `None` (0 corrupt members)
- **Final Package Directory:** `out/stage-c/storymotion-cdn-install-package/`
  - **Total File Count:** **13 files**
  - **Total Uncompressed Size:** **`154,087` bytes**

| # | Relative Package Path | Size (Bytes) | Purpose |
|---:|---|---:|---|
| 1 | `.github/workflows/validate-stories.yml` | 3,898 | Least-privilege GitHub Actions workflow (unfiltered PR/push on `main`, `workflow_dispatch`, immutability + repo validation) |
| 2 | `README.md` | 9,943 | Public CDN documentation (layout, v1/v2/v3 schemas, strict `versions/` directory rules, corrective cleanup, local & CI usage, limitations; zero internal secrets/UIDs) |
| 3 | `package.json` | 584 | Self-contained Node 20+ scripts (`test`, `test:schema`, `test:immutability`, `validate:stories`) with zero third-party npm dependencies |
| 4 | `schema/fixtures/invalid_overlap_v2.json` | 1,033 | Negative timing-overlap & unbounded `swapAtMs` v2 test fixture |
| 5 | `schema/fixtures/valid_ar_story_v2.json` | 1,021 | Valid Arabic RTL Schema v2 test fixture |
| 6 | `schema/fixtures/valid_en_story_v2.json` | 1,985 | Valid English Schema v2 test fixture |
| 7 | `schema/fixtures/valid_en_story_v3.json` | 2,883 | Valid English Schema v3 test fixture |
| 8 | `schema/story-manifest-v2.schema.json` | 8,520 | JSON Schema definition for Schema v2 story manifests |
| 9 | `schema/story-manifest-v3.schema.json` | 9,114 | Self-contained JSON Schema definition for Schema v3 manifests |
| 10 | `schema/validate-story-bundle.mjs` | 50,133 | Legacy v1 / v2 / v3 validator & CDN repository checker enforcing strict canonical `vNNN` directories and rejecting direct/unexpected entries under `versions/` |
| 11 | `schema/validate-story-bundle.test.mjs` | 28,427 | Schema, bundle, workflow, and Finding A `versions/` regression tests (20 tests) |
| 12 | `scripts/validate-story-version-immutability.mjs` | 12,924 | Git-tree base/head immutability & monotonicity guard with canonical-root filtering and direct-entry enforcement |
| 13 | `scripts/validate-story-version-immutability.test.mjs` | 23,622 | Isolated temp-Git immutability & Finding A direct-entry/cleanup test suite (19 tests) |

- **Independent Extraction Confirmation:** `out/stage-c/storymotion-cdn-install-package.zip` was extracted into an isolated `/tmp/sm-zip-extract-*` directory; all 13 files extracted identically and passed `npm test` (39/39) and `npm run validate:stories` against the read-only CDN snapshot (`3/3` manifests).

---

## F. Workflow Review (`schema/github-validate-stories.yml` -> `.github/workflows/validate-stories.yml`)

- **Triggers:**
  - `push` (`branches: [main]`, **no `paths` filters**).
  - `pull_request` (`branches: [main]`, **no `paths` filters**, preventing pending required-check deadlocks on documentation-only PRs).
  - `workflow_dispatch` with optional string input `base_sha`.
- **Permissions & Security:** `permissions: contents: read` at workflow level, zero `pull_request_target`, zero `environment:` declarations, zero `${{ secrets.* }}` references, and no write tokens.
- **Action Pinning & Runtimes:**
  - `actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1` (`v7.0.1`, Node 24 internal action runtime) with `fetch-depth: 0`.
  - `actions/setup-node@8fccf151e3ba8038c300f83b40c8fd1e94f9c5ce` (`v7.2.0`, Node 24 internal action runtime) with `node-version: '22'` (no `cache: npm`, zero npm dependencies).
- **Commit Comparison & Event Behavior:**
  - `pull_request`: verifies/fetches `github.event.pull_request.base.sha` and `github.event.pull_request.head.sha` locally before running `validate-story-version-immutability.mjs`.
  - `push`: runs `validate-story-version-immutability.mjs --base "${{ github.event.before }}" --head "${{ github.sha }}"`, failing closed if `before` is missing or all-zero.
  - `workflow_dispatch` limitation: if `base_sha` is supplied, full immutability range validation runs; if `base_sha` is omitted, the workflow prints a notice and writes to `GITHUB_STEP_SUMMARY` that the immutability range check was not executed while still running `--validate-cdn-repo .` (never `--allow-empty`). Snapshot-only runs are not full immutability verification.

---

## G. GitHub Evidence (Remote vs. Local Separation)

- **Remote Android State (`Mina990/StoryMotionCode`):**
  - Verified `main` HEAD: **`f13e6892c819a371c6eda3cd1452deab3d655ad4`**.
  - Verified CI Run **`50275164237`** (`event: push`, `head_sha: f13e6892c819a371c6eda3cd1452deab3d655ad4`, `status: completed`, `conclusion: success`):
    - `Manifest Schema v2/v3 & CI Security Validation Tests`: `success` (API step inspection confirms it ran `Run Schema v2/v3 validator tests` and `Run CI Firebase, keystore, and workflow security tests` only—confirming Finding C existed on remote HEAD).
    - `Firestore Rules & Admin Studio Core Emulator Tests`: `success`
    - `Android Build, Release Pre-Checks, Unit Tests, and Lint`: `success`
    - `Guard Non-Main workflow_dispatch`: `skipped`
    - `Android PR Checks (Secret-Free)`: `skipped`
- **Remote CDN State (`Mina990/storymotion-cdn`):**
  - Verified `main` HEAD remains untouched at **`982f4e99b2b8a9068a36d36c333fbbc93b088d7a`** with zero workflow installed and zero GitHub Actions runs executed.
- **Explicit Distinction:** Local passing runs (`npm run test:immutability`, `npm run test:ci`, `npm run test:schema`, clean ZIP extraction) prove correctness of the **uncommitted local fixes**; they are **not** remote GitHub Actions CI runs for `.github/workflows/ci.yml` or `.github/workflows/validate-stories.yml`.

---

## H. Remaining Risks & Decisions Requiring Maintainer Action

1. **Unverified Live CI Execution on Modified Workflows:** Neither the updated `.github/workflows/ci.yml` (`npm run test:immutability`) nor the Stage C CDN workflow `.github/workflows/validate-stories.yml` has executed on GitHub Actions runners yet.
2. **Container Tooling Limitation:** `actionlint` and `PyYAML` are unavailable locally, so YAML validation relied on structural parsing in `parseWorkflowYaml` and regex/AST assertions.
3. **Preventive vs. Detective Governance:** A `push` workflow only detects violations after commits reach `main`; preventing direct modification of published versions requires GitHub rulesets/branch protection enforcing Pull Requests before merge (kept compatible with single-maintainer operations via `Required approvals = 0`) and requiring the CDN workflow check **only after observing its exact check name from a real PR run**.
4. **Inaccessible Remote Protection Settings:** GitHub API returned `401` anonymously; existing rulesets/branch protection on both repositories remain unverified.
5. **Known Legacy v1 SFX Behavioral Difference:** Maintained unchanged per project boundaries (`Node` validator rejects invalid non-empty legacy v1 `sfx` strings whereas Android `StoryManifestCompatParser` ignores unrecognized non-empty `sfx` strings).

---

## I. Final Change Inventory

**Modified / Added Files Relative to Remote `Mina990/StoryMotionCode` HEAD (`f13e6892c819a371c6eda3cd1452deab3d655ad4`):**

- **Modified Source & CI Files:**
  - `.github/workflows/ci.yml` — added `npm run test:immutability` step in `schema` job.
  - `schema/github-validate-stories.yml` — removed restrictive `paths` filters from `push` and `pull_request`.
  - `schema/validate-story-bundle.mjs` — strict `lstatSync` direct-entry and non-canonical subdirectory rejection inside `versions/`.
  - `schema/validate-story-bundle.test.mjs` — Finding A direct/non-canonical/FIFO tests + Finding B workflow assertions.
  - `scripts/validate-story-version-immutability.mjs` — canonical base-root filtering, head direct-entry enforcement, gitlink/symlink detection, and corrective cleanup diagnostics.
  - `scripts/validate-story-version-immutability.test.mjs` — Finding A tests covering all 10 base/head/cleanup/gitlink/symlink scenarios.
  - `scripts/validate-ci-workflow-security.test.mjs` — Finding B & Finding C parsed-YAML workflow tests.
- **Added / Updated Local Stage C Deliverables:**
  - `STAGE_C_CORRECTIVE_REMEDIATION_REPORT.md` *(new)*
  - `out/stage-c/storymotion-cdn-install-package/README.md` *(updated)*
  - `out/stage-c/storymotion-cdn-install-package/` *(13-file self-contained package synced from corrected sources)*
  - `out/stage-c/storymotion-cdn-install-package.zip` *(36,777-byte ZIP rebuilt and independently verified)*
- **Deleted Files:** None (`0` files deleted).
- **Whitespace / `git diff --check` Result:** Verified via temporary Git diff clone against `f13e6892c819a371c6eda3cd1452deab3d655ad4` (`git diff --check` passed with zero whitespace errors).

### Boundary Compliance Confirmation

- No Git commit, amend, rebase, cherry-pick, or history rewrite was performed.
- No push, branch creation, pull request creation, or merge occurred.
- No files were installed into or modified in `Mina990/storymotion-cdn`.
- No Firebase configuration, database, rules, secrets, or production resources were modified.
- No GitHub repository settings, branch protection rules, rulesets, secrets, variables, or environments were changed.
- No deployment occurred.
