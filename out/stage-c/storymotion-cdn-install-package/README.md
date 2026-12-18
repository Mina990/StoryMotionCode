# StoryMotion CDN Validation & Immutability Package

This self-contained package provides schema validation, asset/checksum verification, published-version immutability enforcement, and a least-privilege GitHub Actions workflow for the StoryMotion story content repository (`Mina990/storymotion-cdn`).

Requires **Node.js 20+** (CI runs **Node.js 22**) and **Git** with zero third-party npm dependencies.

---

## 1. Story Folder Layout

```text
README.md
package.json
.github/
  workflows/
    validate-stories.yml
schema/
  story-manifest-v2.schema.json
  story-manifest-v3.schema.json
  validate-story-bundle.mjs
  validate-story-bundle.test.mjs
  fixtures/
scripts/
  validate-story-version-immutability.mjs
  validate-story-version-immutability.test.mjs
stories/
  <story_id>/
    story.json                  # Optional legacy Schema v1 manifest
    <legacy media files...>
    versions/
      v001/                     # Immutable once merged to main
        manifest.json           # Schema v2 or v3
        cover.<jpg|jpeg|png|webp>
        narration.<mp3|m4a|ogg|aac>
        images/
          page_001_a.<jpg|jpeg|png|webp>
        sfx/
          <sound_id>.<mp3|ogg|wav|m4a>
      v002/                     # Immutable once merged to main
        ...
```

### Canonical Version Directory Naming

- Versions `1` through `999` use zero-padded three digits: `v001`, `v002`, ..., `v999`.
- Versions `1000` and above use unpadded digits: `v1000`, `v1001`, ...
- Non-canonical names such as `v1`, `v01`, `v000`, or `v01000` are rejected.
- Inside every versioned `manifest.json`:
  - `storyId` must match the parent `<story_id>` directory name.
  - `version` must equal the integer parsed from its `vNNN` directory.

---

## 2. Supported Schema Versions

| Schema | Location | Integrity & Contract Notes |
|---|---|---|
| **Schema v1 (Legacy)** | `stories/<story_id>/story.json` | Snake_case fields (`page_number`, `start_ms`, `end_ms`, `audio_clip`, `primary_image`, optional `secondary_image` / `swap_at_ms`, word `sfx` string ID or relative audio file path). `schemaVersion` may be omitted or `1`. No per-asset SHA-256 or byte size metadata. Existing legacy bundles remain valid without forced migration. |
| **Schema v2 (Versioned Legacy/Partial)** | `stories/<story_id>/versions/vNNN/manifest.json` | `schemaVersion: 2`. Covers `cover` and `narration` with `sha256` + `sizeBytes`, and word/timeline SFX with `sha256`; `primaryImage` / `secondaryImage` are relative path strings without per-image SHA-256 or `sizeBytes`. Preserved for existing bundles (`v001`, `v002`). |
| **Schema v3 (Recommended for New Content)** | `stories/<story_id>/versions/vNNN/manifest.json` | `schemaVersion: 3`. Self-contained contract requiring `file`, 64-hex `sha256`, positive `sizeBytes`, matching `mimeType`, and explicit `role` across `cover`, `narration`, `primaryImage`, `secondaryImage`, word `sfx`, and `sfxEvents`. Rejects conflicting repeated asset metadata. |

---

## 3. Adding a New Story

1. Choose a lowercase `snake_case` `storyId` (2–64 chars, e.g. `moonlight_harbor`).
2. Create `stories/<story_id>/versions/v001/`.
3. Place `cover.*`, `narration.*`, `images/...`, optional `sfx/...`, and `manifest.json` using **Schema v3** (`schemaVersion: 3`, `storyId: "<story_id>"`, `version: 1`).
4. Ensure every asset's `sha256` (lowercase 64-char hex) and `sizeBytes` (exact byte count) match the files in `v001/`.
5. Do not use symbolic links or `..` path traversal segments anywhere inside `stories/`.

---

## 4. Creating a New Immutable Version

Published version directories present on `main` are **permanently immutable**.

To publish an update to an existing story:

1. Never edit, rename, delete, or add files inside an existing `stories/<story_id>/versions/vNNN/` directory once it exists in `main`.
2. Create a brand-new canonical directory `vNNN` whose numeric version is strictly greater than the highest published version for that story (e.g., if `v002` is highest on `main`, create `v003`). Version number reuse and downgrades are rejected.
3. Author a new `manifest.json` (`version` matching the new directory) and place all referenced media inside the new version directory. Schema v3 is recommended for all new versions.
4. Multiple edits to an **unpublished** new version directory inside the same open Pull Request are allowed before merge; once merged to `main`, it becomes immutable for all future PRs and pushes.

---

## 5. Running Validation Locally

Run all checks from the repository root:

```bash
# Run both schema/manifest tests and Git immutability unit tests
npm test

# Run only schema/manifest validator unit tests
npm run test:schema

# Run only immutable published-version Git-diff unit tests
npm run test:immutability

# Validate every story bundle, media file, size, and SHA-256 in the repo
npm run validate:stories
```

To validate an external snapshot directory locally:

```bash
node schema/validate-story-bundle.mjs --validate-cdn-repo /path/to/cdn-snapshot
```

To test the immutability check locally between two Git commits:

```bash
node scripts/validate-story-version-immutability.mjs --repo . --base <base-commit-sha> --head <head-commit-sha>
```

> **Note:** Repository validation fails closed if `stories/` is missing or contains zero story bundles. `--allow-empty` is strictly for isolated bootstrap checks and is never enabled in CI.

---

## 6. How GitHub Actions Validation Works

`.github/workflows/validate-stories.yml` runs automatically on:

- **`push`** to `main` touching `stories/**`, `schema/**`, `scripts/**`, `package.json`, or `.github/workflows/validate-stories.yml`.
- **`pull_request`** targeting `main` touching those same paths.
- **`workflow_dispatch`** (manual trigger with an optional `base_sha` input for immutability range checks).

Security and execution properties:

- Runs with **`permissions: contents: read`** only, zero secrets, zero deployment environments, and without `pull_request_target`.
- Checks out full Git history (`fetch-depth: 0`) and ensures both PR base and head commits are available before comparing trees.
- Uses Node 24-compatible SHA-pinned actions and **Node.js 22** for scripts.
- Executes in order: `npm run test:schema` -> `npm run test:immutability` -> published-version Git immutability guard -> full `--validate-cdn-repo .` bundle and checksum validation.
- If `workflow_dispatch` is run without `base_sha`, repository validation still runs and the job summary explicitly states that no base/head immutability diff range was checked. If a `push` event has an unusable/all-zero base commit, the guard fails closed rather than bypassing immutability checks.

---

## 7. Interpreting Failures

- **`Immutable published version violation`**: A file inside an already-published `stories/<story>/versions/vNNN/` directory on the base branch was modified, deleted, renamed, added, or replaced by a symlink. Revert changes to the published directory and create a new `vNNN` instead.
- **`Version rollback/reuse violation`**: A new version directory uses a version number `<=` the highest published version on `main`. Use a strictly higher version number.
- **`does not match parent story directory` / `does not match version directory`**: Fix `manifest.storyId` or `manifest.version` to match its folder path.
- **`Missing referenced asset` / `Size mismatch` / `SHA-256 mismatch`**: Recompute exact byte sizes and SHA-256 digests (`sha256sum <file>`) and ensure every asset path exists as a regular file inside the bundle folder.
- **`Missing required 'stories/' directory`**: The repository contains no `stories/` root (fails closed by default).

---

## 8. Manual Installation into `storymotion-cdn`

This package does **not** alter existing `stories/` content. To install manually in a local checkout of `Mina990/storymotion-cdn`:

1. Copy `README.md`, `package.json`, `schema/`, `scripts/`, and `.github/workflows/validate-stories.yml` from this package into the root of `Mina990/storymotion-cdn`.
2. Preserve all existing `stories/` files (such as `story.json`, `versions/v001/`, and `versions/v002/`) unmodified.
3. Run locally in the CDN checkout:
   ```bash
   npm test
   npm run validate:stories
   ```
4. Review `git status` and commit/open a Pull Request on a branch so the workflow can be verified on a real PR before adding any branch protection status checks.
