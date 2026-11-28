# StoryMotion Schema v2 & Content Repository Contract

## 1. Unified Schema v2

- **Schema File:** `schema/story-manifest-v2.schema.json`
- **Validator CLI:** `node schema/validate-story-bundle.mjs <path/to/manifest.json>`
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

## 2. Admin Allowlist (`storymotion-1d8cb`)

Firestore Security Rules (`firestore.rules`) grant catalog publishing rights to authenticated users whose Firebase Auth UID exists in:

```text
/admins/{uid}
  {
    "email": "<admin-email>",
    "createdAt": <Firestore Timestamp>
  }
```

Client writes to `/admins` are strictly denied. Add your operator UID once via the Firebase Console for project `storymotion-1d8cb` (database `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3`) before publishing from StoryMotion Studio.
