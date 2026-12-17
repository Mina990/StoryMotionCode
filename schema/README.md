# StoryMotion Schema v2 / v3 & Content Repository Contract

## 1. Versioned Manifest Contracts (Schema v2 & Schema v3)

- **Schema v3 File (Recommended for new publishes):** `schema/story-manifest-v3.schema.json` (self-contained, requires `file`, `sha256`, `sizeBytes`, `mimeType`, and `role` on every required asset)
- **Schema v2 File (Existing bundle compatibility):** `schema/story-manifest-v2.schema.json`
- **Validator CLI:** `node schema/validate-story-bundle.mjs <path/to/manifest.json>` (dispatches strictly on `schemaVersion` 2 or 3) and `node schema/validate-story-bundle.mjs --validate-cdn-repo <cdn-root>` (validates all versioned `stories/*/versions/vNNN/manifest.json` bundles and legacy Schema v1 `stories/*/story.json` files)
- **Automated Tests:**
  - Schema v2/v3 & legacy v1 validator tests: `npm run test:schema`
  - Firestore Rules emulator tests: `npm run test:rules` (requires Firestore Emulator on `127.0.0.1:8085`)
  - Combined Node suite: `npm run test:all`
- **GitHub Actions Template:** `schema/github-validate-stories.yml` (place at `.github/workflows/validate-stories.yml` in `Mina990/storymotion-cdn` alongside `schema/`)

### Canonical Versioned Layout (`Mina990/storymotion-cdn`)

```text
stories/
  <storyId>/
    story.json                  # Optional legacy Schema v1 manifest (preserved for backward compatibility)
    versions/
      v001/
        manifest.json
        cover.webp
        narration.mp3
        images/
          page_001_a.webp
          page_001_b.webp
        sfx/
          <sound_id>.mp3
```

## 2. Single Authorized Publisher Allowlist (`storymotion-1d8cb`)

Firestore Security Rules (`firestore.rules`) grant catalog and global-config write rights in named database `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3` **only** when `isAdmin()` evaluates to `true`, which requires **all** of the following:

1. The caller is authenticated with Firebase Auth (`request.auth != null`).
2. `request.auth.uid == "PHA14vbeWyQHeUWPArrnNoDTBYq1"`.
3. `request.auth.token.email == "dr.developer.90@gmail.com"`.
4. `request.auth.token.email_verified == true`.

- **Application authorization:** `/admins/{uid}` is **not** consulted by `isAdmin()` as an authorization gate, and creating `/admins/{uid}` is **not** a prerequisite for publishing. Omitting or deleting an `/admins/{uid}` document does not revoke publisher authorization under the current rules.
- **Optional diagnostic read:** An `/admins/{adminUid}` document is optional and may be read for Studio operational diagnostics (`allow get` is permitted only when **all three** conditions hold: `isAdmin()`, `isValidId(adminUid)`, and `request.auth.uid == adminUid`).
- **Client-side write restrictions vs. server-side operations:** Client reads via `list` and all direct client writes (`create`, `update`, `delete`) to `/admins/{adminUid}` are denied (`allow list, create, update, delete: if false`). These client-side Firestore rule restrictions prevent untrusted client writes under the current rules and do not prohibit a future, separately designed and appropriately authorized trusted server-side mechanism (such as a controlled backend using Firebase Admin SDK) from creating or updating administrator records without enabling untrusted client writes.
