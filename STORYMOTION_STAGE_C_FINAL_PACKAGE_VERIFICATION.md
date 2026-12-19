# StoryMotion — Stage C Final Package Verification

**Date:** 2026-12-19  
**Artifact:** `out/stage-c/storymotion-cdn-install-package.zip`  
**Remote Installation Status:** **Not installed remotely** (read-only verification only; `Mina990/storymotion-cdn` untouched).

---

## 1. Binary Archive Integrity & Metadata

| Property | Verified Value |
|---|---|
| Path | `out/stage-c/storymotion-cdn-install-package.zip` |
| Size | **36,951 bytes** |
| SHA-256 | `8947d23e044795bee6aeb520a868da6231152faf3a1cc7e7415844a9a6dcaadd` |
| `zipfile.testzip()` | `None` (no corrupt CRC/member) |
| Entry Count | **13 files** |
| Symlinks / Unsafe Paths (`/` or `..`) | **0** / **0** |
| Forbidden-Content Scan | **0 hits** (checked project ID, named DB ID/UUID, `expectedDigestHex`, `firebaseapp.com`, `googleapis.com`, API key pattern, private key headers, `google-services.json`, GitHub PAT prefixes, `admin_01653fc0`, emails) |

### Exact 13-Entry Inventory & Workspace Parity

| ZIP Entry | Size (B) | CRC-32 | Workspace Source Parity |
|---|---:|---|---|
| `.github/workflows/validate-stories.yml` | 3,898 | `48551007` | `MATCH` (`schema/github-validate-stories.yml`) |
| `README.md` | 9,943 | `e0c2c343` | Standalone CDN package README |
| `package.json` | 584 | `217ce9b6` | Standalone CDN package manifest |
| `schema/fixtures/invalid_overlap_v2.json` | 1,033 | `6760ee19` | Packaged fixture |
| `schema/fixtures/valid_ar_story_v2.json` | 1,021 | `2e4346a9` | Packaged fixture |
| `schema/fixtures/valid_en_story_v2.json` | 1,985 | `31423c81` | Packaged fixture |
| `schema/fixtures/valid_en_story_v3.json` | 2,883 | `9892332b` | Packaged fixture |
| `schema/story-manifest-v2.schema.json` | 8,520 | `7c84fa14` | `MATCH` |
| `schema/story-manifest-v3.schema.json` | 9,114 | `401356eb` | `MATCH` |
| `schema/validate-story-bundle.mjs` | 50,133 | `c748a032` | `MATCH` |
| `schema/validate-story-bundle.test.mjs` | 28,427 | `93cbb486` | `MATCH` |
| `scripts/validate-story-version-immutability.mjs` | 12,924 | `7570e523` | `MATCH` |
| `scripts/validate-story-version-immutability.test.mjs` | 23,622 | `d6f517b0` | `MATCH` |

---

## 2. Clean-Room Extraction & Read-Only Live CDN Verification

1. **Clean-room extract + `npm test`:**
   - Extracted ZIP into an isolated temporary directory (removed after run).
   - `npm run test:schema`: **20/20 PASS** (`exit 0`).
   - `npm run test:immutability`: **19/19 PASS** (`exit 0`).
   - Combined extracted suite: **39/39 PASS**.
2. **Workflow inspection (`.github/workflows/validate-stories.yml`):**
   - Triggers: `push` (`main`), `pull_request` (`main`), `workflow_dispatch` (optional `base_sha`). Zero restrictive path filters.
   - Permissions: `permissions: contents: read`.
   - Checkout uses `fetch-depth: 0` with full-SHA pinned actions (`actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1`, `actions/setup-node@8fccf151e3ba8038c300f83b40c8fd1e94f9c5ce # v7.2.0`), running `node-version: '22'`. *(Minor naming note: one test subtest label says "Node 24 pinned actions" referring to the action runtime generation while `node-version` is `'22'`.)*
   - Explicit `pr` base/head commit fetch & verification before running `validate-story-version-immutability.mjs`.
3. **Read-only live CDN check (`Mina990/storymotion-cdn` @ `982f4e99b2b8a9068a36d36c333fbbc93b088d7a`):**
   - Positive `--validate-cdn-repo`: **`exit 0`**, `checked=3, passed=3, failed=0` (`legacy-v1` `stories/lighthouse_signal/story.json`, `v001/manifest.json`, `v002/manifest.json`).
   - Negative immutability check (separate temp copy appending 1 byte to `stories/lighthouse_signal/versions/v001/cover.jpg`, committed locally in `/tmp`): **`exit 1`**, rejected with `Immutable published version violation (M)`.
   - Snapshot behavior note: deleting legacy root `story.json` in a separate temp copy still exited `0` (`checked=2, passed=2`) because `v001` and `v002` remained valid versioned bundles; immutability guards `versions/vNNN/` specifically, whereas legacy `story.json` is not inside `versions/`.

---

## 3. Verdict & Installation Hand-Off

**READY FOR OWNER REVIEW / EXTERNAL INSTALLATION.** No external changes were made to `Mina990/storymotion-cdn` or GitHub settings. When ready, extract the verified ZIP onto a branch of `Mina990/storymotion-cdn`, preserve `stories/`, open a PR, confirm the workflow check executes and passes, and configure branch/ruleset protections requiring PRs and that check.
