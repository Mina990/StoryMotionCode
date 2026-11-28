# StoryMotion Schema v2 & Content Repository Contract

## 1. Unified Schema v2

- **Schema File:** `schema/story-manifest-v2.schema.json`
- **Validator CLI:** `node schema/validate-story-bundle.mjs <path/to/manifest.json>`
- **Automated Tests:**
  - Schema v2 validator tests: `npm run test:schema`
  - Firestore Rules emulator tests: `npm run test:rules` (requires Firestore Emulator on `127.0.0.1:8085`)
  - Combined Node suite: `npm run test:all`
- **GitHub Actions Template:** `schema/github-validate-stories.yml` (place at `.github/workflows/validate-stories.yml` in `Mina990/storymotion-cdn`)

### Canonical Versioned Layout (`Mina990/storymotion-cdn`)

```text
stories/
  <storyId>/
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

Firestore Security Rules (`firestore.rules`) grant catalog and global-config write rights **only** when **all** of the following hold:

1. The caller is authenticated with Firebase Auth.
2. `request.auth.token.email == "dr.developer.90@gmail.com"` and `request.auth.token.email_verified == true`.
3. `/admins/{uid}` exists in named database `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3` with `"email": "dr.developer.90@gmail.com"`:

```text
/admins/{uid}
  {
    "email": "dr.developer.90@gmail.com",
    "createdAt": <Firestore Timestamp>
  }
```

Client writes to `/admins` are strictly denied (`allow list, create, update, delete: if false`). Provision the `/admins/{uid}` document once via the Firebase Console for project `storymotion-1d8cb` before publishing from StoryMotion Studio.
