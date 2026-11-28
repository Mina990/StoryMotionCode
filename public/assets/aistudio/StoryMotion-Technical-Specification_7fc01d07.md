# StoryMotion — Technical Product Specification

**Document:** `StoryMotion-Technical-Specification.md`  
**Specification version:** 1.0.0  
**Status:** Baseline for implementation planning  
**Prepared:** 28 November 2026  
**Product:** StoryMotion — Interactive Illustrated Audio Stories  
**Android application ID:** `com.storymotion.app`  
**Content repository:** [`Mina990/storymotion-cdn`](https://github.com/Mina990/storymotion-cdn)

---

## 0. Document Purpose and Normative Language

This document is the single product and engineering baseline for StoryMotion. It consolidates the accepted product decisions, the original product prompt, the existing `admin.html` authoring prototype, and the current content repository structure.

It is intended to guide implementation work, code-generation prompts, technical reviews, testing, and future changes. It is not a claim that every feature has already been implemented.

The terms **MUST**, **MUST NOT**, **SHOULD**, **SHOULD NOT**, and **MAY** are used as follows:

- **MUST / MUST NOT:** mandatory requirement or prohibition.
- **SHOULD / SHOULD NOT:** recommended default; deviations require a documented reason.
- **MAY:** optional capability.

When a later implementation prompt conflicts with this document, this document takes precedence unless the product owner explicitly approves a change and the specification is updated.

### 0.1 Decision Status

- **Accepted:** explicitly chosen for the product baseline.
- **Recommended:** selected as the engineering default, subject to implementation tests.
- **Deferred:** intentionally excluded from the first release.
- **Unverified configuration:** a value supplied in an earlier concept document that must be checked in the relevant console before use.

---

# 1. Product Vision and Scope

## 1.1 Product Identity

- **Name:** StoryMotion
- **Application ID:** `com.storymotion.app`
- **Platform:** Android phones and tablets
- **Minimum Android version:** Android 8.0 / API 26
- **Target Android version:** Android 16 / API 36 for Google Play submissions as of this specification date. Re-check Play policy before each release.
- **Language:** Kotlin
- **UI:** Jetpack Compose and Material 3
- **Primary product experience:** an illustrated audio story presented as a physical book, with synchronized word highlighting.

Google Play's current requirement for new apps and app updates is API 36 or higher from 31 August 2026. This is a release-policy requirement, not a reason to raise `minSdk`.

## 1.2 Product Concept

StoryMotion combines:

1. A browsable library of illustrated book covers.
2. A cinematic transition in which a selected book is pulled from a wooden bookshelf and opened.
3. An illustrated page-reading experience.
4. Narration from one continuous audio track per story.
5. Word-level highlighting synchronized to the narration timeline.
6. Optional mid-page illustration transitions.
7. Contextual sound effects synchronized to selected words.
8. Reading progress, favorites, and community ratings synchronized through Firebase.
9. Complete local story bundles so a downloaded story can be read offline.

The physical-book illusion is a defining part of the product, but it must not compromise reading clarity, audio synchronization, accessibility, or performance.

## 1.3 Experience Flow

```text
APP LAUNCH
   |
   v
AUTH SESSION CHECK
   |
   +---- No valid session ----> WELCOME / GOOGLE SIGN-IN
   |                                  |
   |                                  v
   +----------------------------> LIBRARY
                                      |
                               Select a book
                                      |
                                      v
                              PRELOAD / VERIFY BUNDLE
                                      |
                                      v
                              BOOKSHELF TRANSITION
                                      |
                              Pull selected book
                                      |
                              Open hardcover 90°
                                      |
                                      v
                                   READER
                                      |
                         End of narration / completion
                                      |
                                      v
                              COMPLETION STATE
                                      |
                           Close book and return
                                      |
                                      v
                                  LIBRARY
```

The main Library is a book-cover discovery interface. The wooden bookshelf is a distinct transition/selection scene used after a story has been selected; it does not replace the main Library grid.

## 1.4 First-Release Scope

### Included

- Mandatory Google sign-in.
- Library catalog, search, categories, sorting, favorites filter.
- Top Rated and Recently Added sections.
- Book extraction/opening/closing choreography.
- Portrait single-page reader.
- Responsive landscape layout; two-page landscape spread is deferred until the single-page reader is stable.
- Single continuous narration track per story.
- Word-level synchronized highlighting.
- Primary/secondary image cross-fade.
- Optional local SFX playback.
- Auto-turn and manual page navigation.
- Local story bundle download, validation, and offline playback.
- Cloud-synced favorites, per-story reading progress, completion status, and ratings.
- Rating input from 1 to 10, displayed as a five-star visual plus the numeric score out of 10.
- Account sign-out and in-app account deletion flow.
- Local StoryMotion Studio authoring/publishing tool.
- Automated story-bundle validation in GitHub Actions.

### Explicitly Excluded from the First Release

- Daily reading quota or three-books-per-day limit.
- Rewarded, banner, or interstitial advertising.
- Paid subscription or in-app purchases.
- SFXMint or any paid sound-effect API.
- Cloud Functions or a custom paid backend.
- Full mesh-based physical paper deformation.
- Background audiobook playback after leaving the Reader. The first release pauses playback when the app is no longer in the active reading experience.
- Mandatory two-page landscape spread and center-hinge physical page simulation.

These features may be reconsidered later, but they are not implicit requirements.

## 1.5 Free-Service Constraint

The project SHOULD use free tiers and locally executed tools wherever practical:

- Firebase Authentication for Google sign-in.
- Cloud Firestore on the Spark plan, within its current quotas.
- A public GitHub repository for static story bundles.
- Local processing for image conversion, audio inspection, and word alignment.
- No paid third-party APIs in the first release.

**Important limitation:** free-tier services are quota-limited and are not equivalent to unlimited hosting, unlimited bandwidth, or a content-delivery SLA. GitHub Raw URLs are public file delivery, not a guaranteed high-volume media CDN. The project MUST monitor repository size, file sizes, request volume, and availability. If the app grows substantially, hosting architecture must be reviewed without assuming a paid migration is already approved.

---

# 2. Technology and Architecture Baseline

## 2.1 Android Technology

| Area | Baseline |
|---|---|
| Language | Kotlin |
| UI | Jetpack Compose + Material 3 |
| Minimum SDK | 26 |
| Target SDK | 36 at the date of this specification |
| Authentication | Firebase Authentication + Android Credential Manager |
| Catalog and user state | Cloud Firestore |
| Main narration | AndroidX Media3 ExoPlayer |
| Short sound effects | SoundPool or an equivalent bounded short-sound engine |
| Image loading | Coil or equivalent Compose-compatible image loader |
| HTTP downloads | OkHttp or another maintained HTTP client |
| Local bundle index | Room recommended |
| Small app preferences | DataStore recommended |
| Large media files | App-private filesystem under `filesDir` |
| Background/persistent download | Not required for first release; evaluate WorkManager if downloads must survive process death |

Library versions MUST be selected and pinned together during project bootstrap. Do not invent or independently upgrade Kotlin, Compose, AGP, Gradle, Media3, or Firebase versions in separate implementation prompts. Use the official compatibility guidance when establishing the version catalog.

## 2.2 Recommended Code Boundaries

The internal package and file layout is implementation-flexible. The code SHOULD nevertheless preserve clear responsibilities:

- **Presentation:** Compose screens, components, UI state, and user interactions.
- **Domain:** story models, playback rules, rating rules, navigation decisions, and use cases.
- **Data:** Firebase repositories, local repositories, HTTP clients, bundle storage, and serialization.
- **Playback:** narration controller, audio clock, SFX controller, synchronization coordinator.
- **Animation:** bookshelf choreography and page-turn interaction/rendering.
- **Authoring:** separate local web application; it is not embedded inside Android.

UI composables MUST NOT contain direct Firebase database logic, GitHub publishing logic, or large file I/O operations.

## 2.3 Single Sources of Truth

- **Authentication identity:** Firebase Authentication.
- **Published story catalog metadata:** Firestore `stories` documents.
- **Story content and media:** immutable versioned bundle files in GitHub.
- **Word/page timing:** story manifest JSON.
- **Current narration position:** Media3 playback position while playing.
- **User's last saved position:** Firestore progress document, with an optional local pending copy.
- **Local download validity:** bundle manifest plus hash verification and local bundle index.
- **Rating aggregate:** fields on the story document, updated only through a validated transaction.

No duplicate source of truth should be created without a documented synchronization rule.

---

# 3. Authentication and Session Lifecycle

## 3.1 Mandatory Authentication Gate

The app MUST NOT display the Library or allow story access before Firebase Authentication confirms a signed-in user.

On cold launch:

1. Show a neutral Splash/loading state while Firebase restores the session.
2. If a valid Firebase user exists, load the user's profile and enter Library.
3. If no user exists, show Welcome / Google Sign-In.
4. If the auth state cannot be determined because initialization fails, show a recoverable error; do not treat an initialization failure as a successful sign-in.

## 3.2 Google Sign-In

- Use Android Credential Manager with the supported Google ID option.
- Exchange the returned Google ID token for a Firebase credential.
- Disable repeated sign-in taps while the operation is running.
- Display understandable cancellation, network, configuration, and account errors.
- Do not store Google ID tokens or Firebase ID tokens in application preferences.
- Register the Android package name and the required signing certificate fingerprints in Firebase.
- Keep `google-services.json` out of public source control if repository policy requires it; inject it securely in local builds/CI.

## 3.3 Session Persistence and Sign-Out

Firebase Authentication owns session persistence. On sign-out:

1. Stop playback and active SFX.
2. Cancel user-specific listeners and pending user data operations.
3. Sign out of Firebase Authentication.
4. Clear Credential Manager state where supported/appropriate.
5. Return to Welcome / Sign-In.

Public story media already downloaded to the device is not itself a private account record. However, the account-deletion flow SHOULD clear local user-specific state and may clear all story bundles to provide a predictable privacy outcome.

## 3.4 User Profile Initialization

After the first successful sign-in, create `users/{uid}` if it does not exist. Store only profile and small preference fields there. Favorites, progress, and ratings MUST use subcollections as defined in Section 6.

---

# 4. Library and Discovery Experience

## 4.1 Catalog Loading

- Fetch published story metadata from `stories` where `isPublished == true`.
- Show skeleton/loading UI on first fetch.
- Provide retry and offline states.
- Firestore's offline persistence may retain catalog documents previously fetched, but a first-time user with no cached catalog still needs network access.
- Do not assume Firestore offline persistence caches GitHub media files.

## 4.2 Main Library Layout

The Library displays illustrated book covers side by side in a responsive grid. Each book card includes:

- Cover image with exact 0.70 width-to-height ratio.
- Subtle left spine crease/shadow.
- Title with a maximum of two lines.
- Category and page count.
- Average rating and rating count, or `New` if unrated.
- Favorite indicator.
- Completion indicator.
- Reading-progress indicator when progress exists.

The card MUST remain readable at accessibility font/display settings and at narrow widths. Do not enforce a fixed number of columns if doing so makes cards unusably small.

## 4.3 Responsive Grid

Recommended starting layout:

- Phone portrait: 3 columns where minimum card width permits.
- Phone landscape: 6 columns only on sufficiently wide viewports; otherwise use adaptive sizing.
- Tablets and foldables: adaptive grid based on minimum readable card width.

Orientation changes MUST preserve search text, selected filter, sort mode, scroll position, active story identity, playback position, and user state.

## 4.4 Discovery Sections

When search is empty, category is `All`, and Favorites filter is disabled, show:

- **Top Rated:** up to 10 stories sorted by `averageRating` descending, then `ratingCount` descending. Consider a minimum rating-count threshold only if approved later; do not silently hide new stories.
- **Recently Added:** up to 10 stories sorted by `createdAt` descending.

When searching, selecting a category, or selecting Favorites, hide the curated carousels and place filtered results at the top.

## 4.5 Search, Filters, and Sorting

- Search title and category case-insensitively.
- Build categories dynamically from the loaded catalog.
- Filters: `All`, `Favorites`, then available categories.
- Sort criteria: newest/oldest, highest/lowest rating, page count ascending/descending, title A–Z/Z–A.
- Search may run locally against the loaded catalog for the first release. This is appropriate for a modest catalog; large catalogs may require a dedicated search strategy.
- Provide an empty state and a reset-filters action.

---

# 5. Story Selection and Physical-Book Animation

## 5.1 Selection Sequence

When a user taps a book:

1. Resolve the selected story's current published version.
2. Verify whether a complete local bundle for that exact version exists.
3. If no valid bundle exists, show the preload overlay and download/verify required assets.
4. Enter the bookshelf transition scene.
5. Place the selected book in a visible slot on the wooden shelf.
6. Pull the selected book forward and scale it to reading size.
7. Rotate the hardcover around its left spine hinge to reveal the parchment title/first page.
8. Transition into Reader.

The bookshelf transition MUST use the selected book's actual source position and identity. The book must not simply appear in the center without a connected extraction motion.

## 5.2 Opening Motion

Suggested initial tuning values:

| Phase | Duration | Behavior |
|---|---:|---|
| Shelf extraction | 420 ms | Translate and scale selected book toward viewport center |
| Hardcover opening | 520 ms | Rotate around left vertical spine toward -90 degrees |
| Reader settle | 250–350 ms | Reveal page content and reader controls |

These timings are starting targets, not rigid constants. Easing, shadows, clipping, and scale must be tested on real devices.

Use Compose graphics transformations (`graphicsLayer`, `rotationY`, `TransformOrigin`, camera distance) where suitable. Prefer procedural gradients/shadows for shelf materials. Do not require paid 3D/rendering libraries.

## 5.3 Closing Motion

Closing is the reverse choreography:

1. Stop narration and active SFX cleanly.
2. Close the hardcover.
3. Translate/scale the closed book toward its original shelf slot.
4. Complete navigation back to Library only after the return animation finishes.

All exit paths must use the same close coordinator: Reader back button, Android Back gesture/button, completion action, and other explicit exit actions.

## 5.4 Bookshelf Construction

The shelf is drawn procedurally where practical:

- Dark mahogany backboard gradient.
- Side pillars with vertical shading.
- Three horizontal shelf planks with bevel highlight, front-face gradient, and cast shadow.
- Decorative neighboring book spines in muted leather/cloth colors.
- A clear slot for the selected book.

The visual treatment must support different screen ratios and insets. Shelf positions expressed as normalized fractions are initial composition guides, not fixed pixel values.

---

# 6. Firestore Data Model

All collection and field names use `camelCase` consistently. Use Firestore `Timestamp` values for dates, not Unix milliseconds, unless a specific external interface requires milliseconds.

## 6.1 `app_config/global`

Optional remote configuration for non-sensitive display or behavior values. The first release does not use daily quota or advertising configuration.

Example:

```json
{
  "maintenanceMode": false,
  "maintenanceMessage": "",
  "minimumSupportedVersionCode": 1,
  "updatedAt": "Firestore Timestamp"
}
```

Only trusted administration may write this document. Authenticated clients may read it.

## 6.2 `stories/{storyId}`

Published catalog metadata and public aggregate rating fields:

```json
{
  "title": "The Signal at Blackrock",
  "category": "Mystery",
  "language": "en",
  "coverUrl": "https://raw.githubusercontent.com/.../cover.webp",
  "manifestUrl": "https://raw.githubusercontent.com/.../manifest.json",
  "version": 1,
  "pageCount": 3,
  "durationMs": 28839,
  "createdAt": "Firestore Timestamp",
  "updatedAt": "Firestore Timestamp",
  "isPublished": true,
  "ratingSum": 120,
  "ratingCount": 15,
  "averageRating": 8.0
}
```

Rules:

- `ratingSum` is the sum of all current individual ratings on the 1–10 scale.
- `ratingCount` is the number of current ratings.
- `averageRating = ratingSum / ratingCount`, or `0.0` when count is zero.
- `averageRating` is stored as a convenience for sorting/display but must be validated against sum/count during rating transactions.
- Ordinary users cannot edit story metadata, publication state, or asset URLs.
- Only an admin claim may create, update story content metadata, or delete a story.
- A rating transaction may update only the aggregate fields and must prove the corresponding individual-rating change in the same atomic operation.

## 6.3 `users/{uid}`

Profile and small preferences only:

```json
{
  "displayName": "Reader Name",
  "email": "reader@example.com",
  "photoUrl": "https://...",
  "createdAt": "Firestore Timestamp",
  "updatedAt": "Firestore Timestamp",
  "preferences": {
    "autoTurn": true,
    "narrationVolume": 1.0,
    "sfxEnabled": true,
    "textScale": 1.0
  }
}
```

The authenticated user may read/update only their own profile. Rules must restrict writable fields and types. Account deletion is explicit; deleting this document alone does not recursively delete subcollections.

## 6.4 `users/{uid}/favorites/{storyId}`

One document per favorite:

```json
{
  "createdAt": "Firestore Timestamp"
}
```

The owner may create, read, and delete their own favorite documents. A duplicate favorite should be idempotent.

## 6.5 `users/{uid}/progress/{storyId}`

One document per story read by this user:

```json
{
  "currentPage": 2,
  "positionMs": 14320,
  "durationMs": 28839,
  "completed": false,
  "updatedAt": "Firestore Timestamp"
}
```

- `currentPage` is 1-based.
- `positionMs` is absolute position in the full narration track.
- Progress writes occur on page change, pause, completion, and a throttled interval while actively reading.
- Do not write to Firestore every 50 ms.
- On startup, validate saved page and position against the currently published manifest version. If the story changed, map to a safe page/time or offer restart.

Completed state is stored here; a separate redundant `completedStoryIds` array is not required.

## 6.6 `users/{uid}/ratings/{storyId}`

One private document per user's rating of a story:

```json
{
  "rating": 8,
  "updatedAt": "Firestore Timestamp"
}
```

- Rating must be an integer from 1 through 10.
- One user has at most one rating per story.
- Updating a rating replaces the old value; it does not increase count.
- Users can read only their own rating documents.
- Other users see only aggregate fields on `stories/{storyId}`.

This placement makes it easier to enumerate a user's ratings during account deletion. Story aggregate updates must still be atomic with the private rating document change.

## 6.7 Rating Display

The product rating scale is 1–10. The star graphic is a visual conversion to a 5-star scale:

`displayedStars = averageRating / 2`

Examples:

- 10.0/10 → 5.0/5 stars
- 8.0/10 → 4.0/5 stars
- 7.5/10 → 3.75/5 stars

The numeric score remains visible and must not be rounded to hide meaningful differences. The star graphic may use fractional fill. When `ratingCount == 0`, show `New` or `No ratings yet`; never show `NaN` or divide by zero.

---

# 7. Firestore Security and Transaction Requirements

## 7.1 Authentication and Authorization Matrix

| Resource/action | Signed-out | Signed-in user | Admin |
|---|---:|---:|---:|
| Read app config | Deny | Allow | Allow |
| Read published stories | Deny | Allow | Allow |
| Create/update/delete story metadata | Deny | Deny | Allow |
| Read own profile | Deny | Allow | Allow |
| Read another user's profile | Deny | Deny | Deny unless explicitly public fields are separated |
| Manage own favorites/progress | Deny | Allow | Allow only as the account owner |
| Read own rating | Deny | Allow | Allow only as the account owner |
| Read another user's individual rating | Deny | Deny | Deny by default |
| Submit/update own rating | Deny | Allow via validated transaction | Allow via validated transaction if rating as a user |
| Modify rating aggregate directly | Deny | Deny | Admin publishing must preserve aggregates; any correction must be controlled and audited |

Admin authorization MUST use Firebase custom claims, for example `request.auth.token.admin == true`. A client-editable `isAdmin` field in a user document is not an authorization mechanism.

## 7.2 Rating Transaction Invariant

A rating operation MUST update both documents in a single Firestore transaction:

- `users/{uid}/ratings/{storyId}`
- `stories/{storyId}`

Let `oldRating = 0` when no previous rating exists, and `newRating` be the requested rating. Then:

```text
newRatingCount = oldRatingCount
                + (new rating created ? 1 : 0)
                - (rating deleted ? 1 : 0)

newRatingSum = oldRatingSum + newRating - oldRating
newAverage = newRatingCount == 0
              ? 0.0
              : newRatingSum / newRatingCount
```

The operation must read all required documents before issuing writes, as required by Firestore transaction semantics.

Security Rules must use `getAfter()` (and the relevant before-state reads) to verify that the aggregate change corresponds to the same authenticated user's rating document change. Merely allowing `ratingSum`, `ratingCount`, and `averageRating` to be changed by any authenticated user is unsafe.

The exact production rules must be implemented and tested in Firebase Emulator Suite before deployment. Test create, update, delete, duplicate submission, forged aggregate, wrong owner, missing story, negative totals, and concurrent updates.

## 7.3 Transaction Contention

The first release may use one aggregate document per story. This is simple and consistent for a small/medium catalog. If a very popular story receives heavy simultaneous rating writes, the story document may become a contention point. Sharded counters are a future scalability option, not a first-release requirement.

## 7.4 Rules Testing

At minimum, automated emulator tests MUST verify:

- Signed-out users cannot read catalog or user data.
- Signed-in users can read published catalog documents.
- Non-admin users cannot create, update, publish, or delete stories.
- Admin claim can manage story metadata.
- Users cannot access another user's profile, progress, favorites, or rating.
- Users cannot write a rating outside 1–10.
- Users cannot update aggregate fields without the matching rating operation.
- A user cannot change another user's rating.
- A story's `ratingCount` and `ratingSum` cannot become negative or inconsistent.

---

# 8. Story Content Bundle and Manifest Schema

## 8.1 Core Principles

- One continuous narration audio file per story.
- All page and word times are absolute offsets from the start of that full narration file.
- Story manifest is versioned and immutable within a published version.
- Media paths inside the manifest are relative to the version directory.
- No independent page audio clips are required for Android playback.
- Optional SFX are separate local files referenced by relative paths.
- No word timing may be generated from word length and presented as verified alignment.

## 8.2 Canonical Versioned Repository Layout

The existing content repository is:

`Mina990/storymotion-cdn`

Recommended target structure:

```text
storymotion-cdn/
├── catalog_index.json                  # Optional generated index for diagnostics/tools
├── stories/
│   └── lighthouse_signal/
│       └── versions/
│           ├── v001/
│           │   ├── manifest.json
│           │   ├── cover.webp
│           │   ├── narration.mp3
│           │   ├── images/
│           │   │   ├── page_001_a.webp
│           │   │   └── page_001_b.webp
│           │   └── sfx/
│           │       └── wind.mp3
│           └── v002/
└── .github/
    └── workflows/
        └── validate-stories.yml
```

The Firestore story document points to the manifest of the currently published version. Older versions remain immutable while active clients may still be using or downloading them.

## 8.3 Manifest Example — Schema Version 2

The following example is illustrative. A formal JSON Schema file should be added to the content repository during Phase 1.

```json
{
  "schemaVersion": 2,
  "storyId": "lighthouse_signal",
  "version": 1,
  "title": "The Signal at Blackrock",
  "language": "en",
  "totalDurationMs": 28839,
  "narration": {
    "file": "narration.mp3",
    "sha256": "<sha256-hex>",
    "sizeBytes": 123456
  },
  "cover": {
    "file": "cover.webp",
    "sha256": "<sha256-hex>",
    "sizeBytes": 123456,
    "width": 700,
    "height": 1000
  },
  "pages": [
    {
      "pageNumber": 1,
      "startTimeMs": 0,
      "endTimeMs": 8855,
      "primaryImage": "images/page_001_a.webp",
      "secondaryImage": "images/page_001_b.webp",
      "swapAtMs": 4400,
      "words": [
        {
          "text": "The",
          "startMs": 0,
          "endMs": 296
        },
        {
          "text": "wind",
          "startMs": 296,
          "endMs": 692,
          "sfx": {
            "id": "wind",
            "file": "sfx/wind.mp3",
            "sha256": "<sha256-hex>"
          }
        }
      ]
    }
  ]
}
```

## 8.4 Timing Rules

All timestamps are milliseconds relative to the start of the complete narration track:

- `page.startTimeMs` and `page.endTimeMs` are global narration offsets.
- `word.startMs` and `word.endMs` are global narration offsets.
- `swapAtMs` is a global narration offset.
- `totalDurationMs` must be consistent with the decoded audio duration within a documented tolerance.

Validation requirements:

- Page numbers are sequential and 1-based.
- `startTimeMs >= 0`.
- `endTimeMs > startTimeMs`.
- Page ranges are ordered and must not overlap.
- Page boundaries should cover the intended narration without accidental gaps. Intentional silence may exist but must be documented.
- Every word has `endMs > startMs` and lies within its page range, allowing a small explicitly documented tolerance if needed.
- Word timings are ordered. Overlapping timings are rejected unless a specific overlapping speech use case is supported later.
- `swapAtMs` must be within its page range and requires `secondaryImage`.
- Every referenced image and SFX file must exist.
- Audio duration, JSON duration, and final page end must agree within the configured tolerance.

## 8.5 Word Timing Quality

The word timing values must represent actual narration timing as closely as practical.

Preferred authoring workflow:

1. Prepare the final text.
2. Record or import the complete narration.
3. Run local/offline forced alignment where a suitable language model is available.
4. Import word timestamps into Studio.
5. Inspect waveform and word timeline.
6. Correct misaligned words manually.
7. Preview the complete story.
8. Publish only after validation.

Text-length weighting may be used only as a rough placeholder for an early preview. It MUST be labeled estimated and MUST NOT pass final-publication validation as verified word alignment.

Arabic and English must both be supported. Tokenization, reading order, punctuation, combining marks/diacritics, bidirectional text, and mixed-direction phrases require explicit tests.

## 8.6 Sound Effect Rules

- SFX are optional and local to the story bundle.
- A word can reference an SFX event.
- SFX must not pause or replace the primary narration.
- Limit simultaneous SFX voices to avoid overwhelming narration or exhausting audio resources.
- Track which `(pageNumber, wordIndex, playbackPass)` events have fired.
- Seeking forward must not replay every skipped SFX.
- Seeking backward and playing through a word again may trigger that word's SFX again.
- Re-entering a page and replaying it must produce predictable SFX behavior.
- Provide a global SFX mute control independently from narration volume.

---

# 9. StoryMotion Studio — Local Authoring and Publishing Tool

## 9.1 Purpose

`admin.html` is a local content-production tool, not a public-facing application. It must transform source text, narration, illustrations, and SFX into a validated versioned StoryMotion bundle and publish catalog metadata.

It should behave as a small **story production studio**, not merely a file uploader.

## 9.2 Authoring Workflow

1. Create/select a story ID, title, category, and language.
2. Import the complete story text.
3. Import the full narration file.
4. Import cover and page illustrations.
5. Automatically propose text pagination using sentence/paragraph and scene boundaries.
6. Allow manual page split/merge and text editing.
7. Analyze audio and generate word-level alignment locally or import alignment output.
8. Display master waveform and word timeline.
9. Allow manual word-boundary correction.
10. Add optional second illustration and global `swapAtMs`.
11. Add optional SFX references.
12. Generate manifest and validate every required field and asset.
13. Run live preview using the same timing engine as Android where practical.
14. Publish a new immutable version.
15. Update Firestore story metadata only after the full GitHub bundle commit succeeds.

## 9.3 Required Studio Features

- Story list: load, edit, create, archive/delete metadata with clear confirmation.
- Draft state and local recovery.
- Cover and illustration drag/drop selection.
- Audio player and master waveform.
- Page boundary editing.
- Automatic silence detection as a suggestion, not an unquestioned truth.
- Word-level timeline and manual timing correction.
- Image cross-fade preview.
- SFX insertion/preview.
- Live phone-like preview.
- Manifest/JSON preview and schema validation.
- Publish progress and detailed logs.
- Retry-safe publishing.
- Version selection and rollback by repointing Firestore metadata to a previous immutable version.

## 9.4 Existing `admin.html` Prototype — Mandatory Audit Fixes

The current prototype is a useful starting point, but it must not be treated as production-ready. Before publishing real content, address at least the following:

1. **GitHub PAT storage:** remove PAT persistence in `localStorage`. Keep the token in memory for the current admin session and clear it on logout/close. Prefer a narrow fine-grained token scoped to this repository and required contents permissions only.
2. **XSS:** do not inject Firestore/user-authored text into `innerHTML` without safe DOM handling. Use `textContent`, safe element creation, and validated identifiers. Story text, titles, categories, file names, and URLs are untrusted input.
3. **Partial publish:** current per-file Contents API calls create multiple commits and can leave incomplete bundles. Use Git Data API to create blobs/tree/commit and update the branch ref once for a complete version bundle.
4. **Publication order:** commit the complete bundle first; update Firestore metadata last. Do not advertise a manifest before all its assets exist.
5. **Approximate timing:** replace text-weighted timestamps as final timing with local alignment/import plus manual review.
6. **Pagination:** the current `autoDistributeAndSlice()` distributes audio across already-created page boxes; it does not fully paginate the complete story text. Implement text pagination explicitly.
7. **Audio duration changes:** clear/recompute invalid page boundaries when a different master audio file is selected.
8. **Object URL lifecycle:** revoke old `URL.createObjectURL()` URLs when replacing files, deleting pages, refreshing custom clips, and closing preview; avoid memory leaks.
9. **Index-based clip mapping:** deleting/reordering pages must not associate old audio/image assets with the wrong page. Use stable page IDs rather than array index as internal identity.
10. **Firebase initialization:** prevent duplicate initialization and handle malformed/partial Firebase configuration safely.
11. **Path and file validation:** validate slug format, extension, content type, file size, image dimensions, and all manifest-relative paths.
12. **Story deletion:** deleting Firestore metadata must not silently leave the operator believing GitHub assets were removed. Provide separate archive/delete-content workflow with confirmation and orphan cleanup report.
13. **Version pinning:** manifest URLs must point to immutable version paths, not a mutable `main/stories/{id}/...` path.
14. **Arabic support:** remove English-only assumptions in regex/tokenization and test RTL text, punctuation, and mixed language.
15. **Publishing consistency:** update `ratingSum`, `ratingCount`, and `averageRating` must be preserved when editing an existing story.

## 9.5 GitHub Token and Firebase Admin Security

- Never place a GitHub token in the Android app.
- Never commit a GitHub PAT or Firebase service-account private key.
- Never put Firebase Admin SDK credentials in browser JavaScript.
- Do not use `localStorage` for privileged credentials.
- Firebase custom claims for `admin` must be set from a trusted environment using Firebase Admin SDK; a client must not be able to self-assign admin.
- The browser Studio can use Firebase Web Auth/Firestore for operations permitted by Firestore Rules, but story publishing authorization must be securely tied to the admin identity.
- Because browser-only GitHub publishing requires a GitHub PAT, the PAT must be narrowly scoped, held only in memory, and used only in the local trusted operator session. A small local publishing helper may be considered if browser credential exposure remains unacceptable.

## 9.6 GitHub Publishing Protocol

For complete bundle publication:

1. Validate all local files and manifest references.
2. Compute sizes and SHA-256 hashes.
3. Create Git blobs for each file.
4. Create a tree for the immutable version directory.
5. Create a single commit based on the latest target branch head.
6. Fast-forward the branch ref only if its expected old SHA still matches; handle concurrent updates safely.
7. Verify the committed manifest and required paths.
8. Update Firestore metadata to the new `manifestUrl`, version, page count, duration, and updated timestamp.
9. If Firestore update fails, the new GitHub version remains unpublished and may be retried or rolled back without breaking the previous version.

The GitHub Contents API is acceptable for small single-file changes; Git Data API is preferred for atomic multi-file bundles.

---

# 10. Preload, Local Storage, and Offline Playback

## 10.1 Bundle Completeness

A story may enter Reader only if all required assets are available and verified locally:

- Manifest JSON.
- Cover image.
- Narration audio.
- Every required primary page illustration.
- Every referenced secondary illustration.
- Every referenced SFX file required by the story.

Optional assets may be omitted only when the manifest explicitly marks them optional and the Reader has a safe fallback.

## 10.2 Directory Structure

Use persistent app-private storage for downloaded books, not an evictable cache directory:

```text
filesDir/
└── story_bundles/
    ├── lighthouse_signal/
    │   ├── v001/
    │   │   ├── manifest.json
    │   │   ├── cover.webp
    │   │   ├── narration.mp3
    │   │   ├── images/
    │   │   └── sfx/
    │   └── v002/
    └── another_story/
```

Download into a temporary directory first:

```text
filesDir/story_bundles/.tmp_lighthouse_signal_v002/
```

After all checks pass, move/rename the temporary directory into the final version directory. The app must never treat a partial directory as a ready bundle.

## 10.3 Download Procedure

1. Fetch the story document and resolve exact version/manifest URL.
2. Download and parse manifest.
3. Validate schema version and path safety.
4. Compute total required bytes where known.
5. Download required assets with bounded concurrency.
6. Write to `.part` temporary files, not final names.
7. Verify byte size and SHA-256 when supplied.
8. Validate image/audio decodability.
9. Rename completed files.
10. Mark bundle ready in local bundle index.
11. Open bookshelf transition.

Progress UI must report actual bytes transferred/total bytes where total sizes are available. Stage labels may accompany the numeric progress but must not imply inaccurate fixed percentages.

## 10.4 Cancellation and Recovery

- Cancel must cancel all active requests/coroutines.
- Remove incomplete temporary files on cancellation or failure.
- Retry must skip already verified files where safe.
- A corrupt manifest or media file invalidates the affected bundle version.
- If local verification fails, delete only the invalid version and re-download it.
- If an older valid version exists, keep it until the new version is fully verified.

## 10.5 Cache and Storage Management

Settings must show local story storage usage and provide `Clear Local Story Downloads`.

The app MAY support a configurable storage cap and least-recently-used cleanup, but it MUST NOT silently delete a story currently being read or a bundle explicitly pinned by the user.

Room is recommended for local bundle metadata such as story ID, version, path, size, verification status, last access, and pin status. Large media stays in files, not Room blobs.

## 10.6 Offline Behavior

- Previously downloaded stories must play offline.
- Firestore catalog metadata may be available offline only if it was previously cached.
- First-time catalog discovery requires connectivity unless a bundled initial catalog exists.
- Progress changes may be stored locally and synchronized when connectivity returns.
- Local progress must not be overwritten by older cloud progress; use timestamps/version-aware merge rules.
- A user with a valid cached story can continue reading it offline after having signed in previously. Re-authentication may be needed if the session expires or is revoked.

---

# 11. Reader and Audio Synchronization Engine

## 11.1 Reader Layout

### Portrait

- One book page centered on screen.
- Cover/page ratio target: width / height = 0.70.
- Upper portion: page illustration, optionally transitioning to secondary image.
- Lower portion: synchronized text and page footer.
- Use warm parchment gradient (`#FDFBF7` to `#F9F5EA`).
- Text ink: dark warm charcoal.
- Active word: warm gold background/highlight.

### Landscape — First Release

- Keep content readable and responsive.
- A centered single page or a wider reading composition may be used, while preserving the page's intended aspect ratio.
- Two-page center-hinge spread is deferred until page model, audio synchronization, and single-page turn behavior are stable.

A cover/page ratio of 0.70 applies to a single portrait page, not to a two-page open spread. A spread's total width-to-height ratio is approximately double the single-page ratio.

## 11.2 Audio Clock

Media3 ExoPlayer is the source of truth for narration position.

- Do not run a separate wall-clock timer to estimate playback position.
- Poll/sample player position at a bounded cadence while playing (for example, 50–100 ms initially), and respond to player state/discontinuity callbacks.
- UI state should update only when the active word/page/image state changes where practical.
- The implementation must not promise exact frame accuracy on every Android device; alignment quality depends on source timestamps, decoder behavior, and UI scheduling.

## 11.3 Word Highlighting

For the current narration position `positionMs`, find the word whose interval contains the position:

`word.startMs <= positionMs < word.endMs`

Rendering states:

- Past words: full ink color.
- Active word: gold highlight with subtle emphasis.
- Upcoming words: muted but readable ink.

Highlighting must not change font metrics, font size, weight, padding, or other layout properties in a way that causes text reflow/jitter. Prefer background/foreground color changes and stable inline layout.

Arabic requirements:

- Respect RTL and Arabic shaping.
- Preserve diacritics/combining marks.
- Support Arabic punctuation and mixed Arabic/Latin segments.
- Use locale-appropriate line breaking and punctuation behavior.
- Verify word-to-span mapping after BiDi layout; visual order is not necessarily the same as logical token order.

## 11.4 Image Transition

- Primary image displays before `swapAtMs`.
- If a secondary image exists, cross-fade to it when the global narration position reaches `swapAtMs`.
- Seeking backward before `swapAtMs` returns to primary image.
- Cross-fade duration begins around 450 ms and may be tuned.
- Do not decode large images on the main thread. Preload both images locally before Reader entry.

## 11.5 SFX Playback

- Use a separate SFX engine from the narration player.
- SFX must not pause or replace narration.
- Trigger once when continuous playback crosses the associated word's `startMs`.
- Maintain a triggered-event set for the current playback pass.
- On seek, rebuild/reset the set according to the new playback position so only future crossings trigger.
- Limit concurrent SFX and release resources when Reader closes.
- SFX mute must not mute the narration track.

## 11.6 Auto-Turn and Manual Navigation

**Auto-Turn ON:**

- When playback reaches the displayed page's `endTimeMs`, animate to the next page.
- The page transition must not introduce an audio gap.
- At the final page, trigger completion once.

**Auto-Turn OFF:**

- When audio reaches the end of the displayed page, pause at that page boundary rather than continuing narration while a different page is not displayed.
- The user can turn manually to the next page; manual turn seeks to the new page's `startTimeMs` and resumes only according to the user's play/pause state.

**Manual page turn:**

- Turning to a new page seeks the master narration to the target page's global `startTimeMs`.
- If audio was paused, remain paused after seek.
- If audio was playing, continue after seek.
- Prevent multiple overlapping page-turn animations or conflicting seek requests.

## 11.7 Playback Controls

Reader HUD should provide:

- Play/Pause.
- Rewind 10 seconds.
- Forward 10 seconds.
- Narration seek/progress control.
- Auto-Turn ON/OFF.
- SFX mute/unmute.
- Favorite toggle.
- Rate Story.
- Back to Shelf.

Tapping a safe central page region toggles HUD visibility. Gesture hit zones must not conflict with corner/page-turn interactions.

## 11.8 Lifecycle and Audio Focus

- Pause or correctly handle playback on audio-focus loss, phone calls, and app lifecycle changes.
- In the first release, pause narration when the user leaves the active Reader/app enters the background, save position, and release playback resources when the Reader is permanently closed.
- Configuration changes such as orientation rotation must not restart narration or lose position.
- Background playback/foreground service is not part of the first release.

---

# 12. Page-Turn Interaction and Animation Strategy

## 12.1 Implementation Stages

### Stage A — Reliable Page Transition (First Reader Milestone)

- Drag or tap to turn forward/backward.
- Current/next page layered with controlled translation, rotation, shadow, and clipping.
- Commit/cancel thresholds based on drag distance and velocity.
- Correct narration seeking and state transitions.

### Stage B — Simulated Diagonal Corner Curl

- Draw a triangular/curved fold using Compose Canvas `Path` and clipping.
- Reveal the underlying next page.
- Draw a curled flap with parchment gradient.
- Draw a soft shadow along the fold edge.
- Use spring/snap animation after release.
- Ensure touch gestures remain accessible and do not block the text area unnecessarily.

### Stage C — Two-Page Landscape Spread (Deferred)

- Define an explicit page-pairing model.
- Define recto/verso content mapping and cover/title-page behavior.
- Define center-hinge turning and content swap at 90 degrees.
- Ensure narration auto-turn behavior remains unambiguous.

### Stage D — Physical Mesh Simulation (Optional Future Work)

Only consider if Stage B is performant and user testing demonstrates meaningful value. This may require custom rendering or a dedicated graphics pipeline. It is not a release blocker.

## 12.2 Interaction Physics

Initial tuning values may use:

- Portrait commit threshold: approximately 35% of normalized drag progress, or a velocity threshold.
- Portrait snap-to-complete: around 240 ms.
- Portrait snap-back: around 200 ms.
- Landscape turn threshold: to be evaluated after two-page mode is implemented.

All thresholds must be tuned from touch testing on real devices. Do not hard-code thresholds without accounting for screen density and gesture direction.

---

# 13. Visual Design System

## 13.1 Two Visual Worlds

**Application shell:** Midnight Navy, dark surfaces, royal gold accents.  
**Book world:** warm mahogany wood, antique parchment, dark sepia ink.

## 13.2 Core Color Tokens

| Token | Value | Usage |
|---|---|---|
| Midnight Top | `#0D1117` | App background gradient |
| Midnight Bottom | `#090C10` | App background gradient |
| Card Surface | `#161B22` | Cards/dialogs/chips |
| Border | `#30363D` | Subtle outlines |
| Royal Gold | `#FFD54F` | Primary accent/highlight |
| Primary Text | `#F0F6FC` | Main text on dark surfaces |
| Muted Text | `#8B949E` | Secondary metadata |
| Error Red | `#F85149` | Destructive/error states |
| Wood Top | `#1A110B` | Shelf backboard |
| Wood Bottom | `#100A06` | Shelf backboard |
| Shelf Highlight | `#8D5B38` | Wood bevel |
| Shelf Face Top | `#6D4427` | Shelf front |
| Shelf Face Bottom | `#3B2212` | Shelf front shadow |
| Paper Light | `#FDFBF7` | Page surface |
| Paper Warm | `#F9F5EA` | Page gradient/fold |
| Fold Shadow | `#EBE2CE` | Curled edge |
| Paper Ink | `#1F1A14` | Story text |
| Word Highlight | `#4DFFCA28` | Active word background |

Colors may be tuned for contrast/accessibility, but the two-world identity should remain consistent.

## 13.3 Typography

- App headings: clear system/rounded sans-serif.
- Story text: readable serif or book-style typeface where Arabic shaping and glyph coverage are strong; otherwise use a highly legible system font.
- Portrait story text starting range: 18–22 sp.
- Landscape story text starting range: 16–20 sp, adjusted to available space.
- Line height target: approximately 1.5x.
- Support system font scaling.
- Active highlighting must not cause line reflow.

---

# 14. Settings, User State, and Account Deletion

## 14.1 Settings Screen/Dialog

Show:

- Google profile image, display name, and email.
- Clear Local Story Downloads, including current storage usage.
- Share StoryMotion using Android Sharesheet.
- Rate App on Play Store once the app is published.
- Privacy Policy URL (configured only after a real page is deployed).
- Contact Support using a configured support address.
- Sign Out.
- Delete Account Permanently.

Do not include quota status or advertising consent controls in the first release because quotas and ads are excluded.

## 14.2 Account Deletion Requirements

Account deletion must cover:

- User profile document.
- Favorites subcollection.
- Reading progress subcollection.
- User ratings subcollection.
- Rating aggregate adjustments for every deleted rating.
- Local user-specific state and preferences.
- Firebase Authentication identity.

Important Firestore behavior: deleting a parent document does not automatically delete its subcollections.

Recommended client-side no-backend sequence:

1. Explain the permanent deletion consequences and require explicit confirmation.
2. Reauthenticate with Google before starting destructive cleanup if needed.
3. Read the user's ratings subcollection in pages/batches.
4. For each rating, run a transaction that deletes the user's rating and updates the associated story aggregate.
5. Delete favorites and progress documents in bounded batches.
6. Delete any remaining user subcollection documents and then the user profile document.
7. Clear local user preferences and optionally all downloaded story bundles.
8. Delete the Firebase Authentication user last.
9. Clear Credential Manager state and return to sign-in.

The operation must be resumable when possible. Do not delete the user profile before the rating cleanup has completed if that profile is needed to track deletion progress.

**No-backend limitation:** this client-driven process depends on the app remaining installed, authenticated, and able to finish cleanup. A robust server-side deletion orchestrator would require a trusted backend or administrative process. The first release must clearly handle partial failure and provide a support route; do not falsely report complete deletion if any step failed.

Published public story assets are product content and must not be deleted when an ordinary reader deletes their account. Admin/content-owner deletion is a separate workflow.

## 14.3 Privacy Policy

Before public release, publish a real privacy policy page that accurately describes:

- Google account identity fields used by authentication.
- Favorites, reading progress, completion state, and ratings.
- Firebase Authentication and Firestore use.
- Publicly hosted story media and local download behavior.
- Retention/deletion behavior.
- Support contact and deletion instructions.

Do not copy the sample privacy claims from an earlier prompt without checking that they match the implemented app. No AdMob identifiers or ad tracking should be declared if ads are not integrated.

---

# 15. Local Processing and Content Production Tools

No paid cloud AI/API is required for first-release content processing.

Possible local workflow:

- Image resize/compression to WebP.
- Audio inspection/transcoding to a consistent supported format/bitrate.
- Waveform generation.
- Local word alignment where a suitable language model exists.
- Manual word-timing correction.
- JSON Schema validation.
- File hashing and bundle assembly.

A local forced-alignment tool may be evaluated for English and Arabic separately. Arabic support must be tested with the actual narration accent and content. No tool should be assumed accurate merely because it outputs timestamps.

The author must be able to correct alignment manually when automated alignment fails.

---

# 16. GitHub Repository and CI

## 16.1 Content Repository

Use the existing public repository `Mina990/storymotion-cdn` for static story bundles. Keep the Android source repository separate.

The Android app consumes raw HTTPS links only. It must never require a GitHub token.

## 16.2 URL Rules

- Firestore `manifestUrl` points to an immutable version path.
- Manifest assets use relative paths resolved against the version directory.
- URL path segments must be validated and encoded correctly.
- Do not construct paths from untrusted strings without validation.
- Do not point a published manifest at a mutable path that can change underneath a user's local cache.

## 16.3 Asset Optimization

- Use WebP for illustrations where suitable.
- Keep the portrait cover/page composition at 0.70 width-to-height ratio.
- Compress images before publishing; the existing prototype repository contains page images around 3 MB each, which is unnecessarily heavy for repeated mobile downloads.
- Use a consistent narration format and bitrate appropriate for voice clarity and file size.
- Avoid uploading redundant per-page WAV clips when the Android player uses one narration file.
- Validate file sizes and formats before commit.

## 16.4 GitHub Actions

Content validation workflow SHOULD:

- Parse all manifests.
- Validate schema version and required fields.
- Check asset path references.
- Check image dimensions/format and file sizes.
- Verify audio duration against manifest duration.
- Validate page and word time ordering.
- Verify SHA-256 values.
- Fail the workflow if a bundle is invalid.

The first release does not require GitHub Actions to hold a Firebase service-account key or to publish Firestore metadata. StoryMotion Studio can update Firestore after successful Git commit using an authenticated admin session and restrictive rules.

An Android CI workflow SHOULD run compile, unit tests, lint, and relevant instrumented/emulator tests. Secrets must be stored in GitHub Actions secrets or injected through a secure build environment, not committed to the repository.

---

# 17. Error Handling and Resilience

Mandatory cases:

1. Sign-in canceled by user.
2. Firebase unavailable during launch.
3. Catalog unavailable on first launch.
4. Cached catalog with no network.
5. Story manifest missing or malformed.
6. Required asset missing.
7. Download interrupted.
8. Insufficient local storage.
9. Hash mismatch/corrupt file.
10. Audio decoder failure.
11. Image decoder failure.
12. Rotation during preload/opening/reading.
13. Android Back during a running animation.
14. Audio focus loss/interruption.
15. Seeking while a word/SFX is active.
16. Two overlapping page-turn gestures.
17. Firestore write failure during progress sync.
18. Concurrent rating transactions.
19. Story updated while an older version is cached.
20. Account deletion interrupted partway through.

Errors must be recoverable where possible and presented in plain language. Avoid silent failure and avoid leaving invisible players, coroutines, or modal overlays alive after navigation.

---

# 18. Performance and Accessibility

## 18.1 Performance

- Aim for smooth 60 FPS on capable devices; do not guarantee it on every supported device.
- Decode and resize images off the main thread.
- Do not perform network I/O, file hashing, JSON parsing of large manifests, or audio processing on the main thread.
- Keep page images preloaded before page transitions.
- Avoid unnecessary recomposition from a 50 ms playback clock; update only state that changed.
- Limit SFX concurrency.
- Measure actual performance using Android Studio Profiler and frame rendering metrics.
- Test at least one lower-end API 26-compatible device/emulator and a modern device.

## 18.2 Accessibility

- Content descriptions for controls and meaningful illustrations.
- Semantic labels for rating selector, playback, favorite, and page navigation.
- Minimum practical touch targets.
- Support font scaling and display scaling.
- Provide readable contrast on parchment and dark surfaces.
- Ensure page-curl gestures have visible next/previous controls as an alternative.
- Do not encode state using color alone.

---

# 19. Implementation Phases and Deliverables

Each phase must be reviewed and accepted before the next phase expands the scope.

## Phase 1 — Architecture and Data Foundation

**Deliverables:**

- Final Story Schema v2 JSON Schema.
- Firestore collection/field contract.
- Firestore Security Rules draft plus Emulator tests.
- Admin custom-claim setup procedure.
- GitHub versioned content layout.
- Migration plan for `lighthouse_signal`.
- Sample valid and invalid story fixtures.

**Exit criteria:** Android and Studio can parse the same sample manifest; rules tests prove rating and admin boundaries.

## Phase 2 — StoryMotion Studio

**Deliverables:**

- Local admin UI.
- Text pagination and page editing.
- Master audio waveform.
- Word timeline and alignment import/manual edit.
- Image and SFX management.
- Preview player.
- Manifest generation and validation.
- Immutable GitHub bundle publishing.
- Firestore metadata publication after Git commit.

**Exit criteria:** a complete story can be created, previewed, validated, published, and reopened for revision without losing the previous published version.

## Phase 3 — Android Foundation

**Deliverables:**

- New Android project with pinned compatible toolchain.
- Firebase configuration.
- Google sign-in.
- Auth gate.
- Profile initialization.
- Data repositories and navigation state.

**Exit criteria:** signed-out users cannot enter Library; signed-in users can enter and sign out cleanly.

## Phase 4 — Library and Discovery

**Deliverables:**

- Catalog loading and states.
- Responsive cover grid.
- Top Rated and Recently Added.
- Search, categories, favorites filter, sorting.
- Settings entry point.

**Exit criteria:** library state survives rotation and recovers from catalog/network errors.

## Phase 5 — Offline Story Bundle Engine

**Deliverables:**

- Manifest download/parser.
- Asset downloader with bounded concurrency.
- SHA-256 verification.
- Temporary/atomic bundle install.
- Local bundle index.
- Cancel/retry/repair/clear-storage flows.

**Exit criteria:** a downloaded story opens without network; partial/corrupt downloads never appear as ready.

## Phase 6 — Audio and Reader Engine

**Deliverables:**

- Media3 narration controller.
- Global audio clock.
- Word highlighting.
- Image cross-fade.
- SFX trigger engine.
- Auto-turn/manual navigation.
- Progress persistence.

**Exit criteria:** playback, seek, pause, page turn, SFX, and resume produce deterministic synchronization.

## Phase 7 — Physical Book Experience

**Deliverables:**

- Procedural shelf.
- Book extraction animation.
- 90-degree hardcover opening.
- Reader parchment page.
- Closing/return animation.
- Reliable Stage A page transition.
- Stage B diagonal curl if performance permits.

**Exit criteria:** every exit path returns the book to the shelf and leaves no active playback resources.

## Phase 8 — User Features and Release Hardening

**Deliverables:**

- Favorites.
- Rating transaction and star display.
- Completion card.
- Settings.
- Account deletion and privacy page.
- Accessibility pass.
- CI checks.
- Regression/performance testing.

**Exit criteria:** all release acceptance criteria below pass on supported test devices.

---

# 20. Release Acceptance Criteria

## Authentication

- [ ] Splash checks Firebase auth state.
- [ ] Library is inaccessible when signed out.
- [ ] Google sign-in success, cancellation, and error paths work.
- [ ] Session survives app restart.
- [ ] Sign-out clears Firebase and Credential Manager state and returns to sign-in.

## Library

- [ ] Catalog loads from Firestore.
- [ ] Loading, empty, offline, and retry states are implemented.
- [ ] Book covers preserve the 0.70 width-to-height ratio.
- [ ] Top Rated/Recently Added display correct data.
- [ ] Search, categories, favorites, and sorting work together.
- [ ] Rotation preserves library UI state.

## Story Bundle

- [ ] Manifest validates against Schema v2.
- [ ] All required assets are downloaded before opening.
- [ ] Bundle checksum validation works.
- [ ] Cancel removes incomplete temporary assets.
- [ ] Retry reuses verified files.
- [ ] A complete local bundle plays offline.
- [ ] An older valid version remains available if a new download fails.

## Reader and Audio

- [ ] Narration uses one master audio track.
- [ ] Word highlights follow global word timestamps.
- [ ] Arabic and English text layout and timing are tested.
- [ ] Secondary image cross-fade follows `swapAtMs`.
- [ ] SFX trigger once per pass and do not pause narration.
- [ ] Auto-turn and manual page-turn semantics are consistent.
- [ ] Seek, rewind, forward, pause, and resume update the active word correctly.
- [ ] Reader lifecycle does not leak audio resources.
- [ ] Rotation does not restart narration.

## Book Experience

- [ ] Selected book is visibly extracted from a shelf slot.
- [ ] Hardcover opens around its left spine.
- [ ] Reader appears only after bundle readiness.
- [ ] Manual and automatic exit paths close the book and return to Library.
- [ ] Page transition has a non-gesture alternative.

## User State and Ratings

- [ ] Favorites are private to their owner.
- [ ] Progress is saved at defined checkpoints and restored.
- [ ] Completion state is stored once and is idempotent.
- [ ] User rating is one integer from 1 to 10 per story.
- [ ] Aggregate sum/count/average match individual ratings.
- [ ] Rating changes are transactional and security-rule validated.
- [ ] Unrated stories show `New` rather than an invalid numeric average.

## Security and Privacy

- [ ] No PAT or service-account key is embedded in Android or committed to Git.
- [ ] Only admin custom claim can publish/update/delete story metadata.
- [ ] Ordinary users cannot modify aggregate ratings directly.
- [ ] Firestore Emulator tests pass.
- [ ] Account deletion handles user subcollections and rating aggregates.
- [ ] Privacy policy reflects actual collected/processed data.
- [ ] Partial account deletion is reported honestly and can be resumed or supported.

## Performance

- [ ] Main-thread file/network/audio processing is absent.
- [ ] Page images are ready before page turn.
- [ ] Playback clock does not cause excessive recomposition.
- [ ] Performance is measured on low-end and modern devices.
- [ ] No claim of universal 60 FPS is made without test evidence.

---

# 21. Open Decisions and Explicit Deferrals

The following are deliberately not locked beyond the current baseline:

1. **Exact dependency versions:** select together at project bootstrap and pin in version catalog.
2. **Exact forced-alignment engine:** evaluate locally for English and Arabic with representative recordings; never assume equal accuracy across languages.
3. **Landscape two-page reading:** deferred until portrait/single-page reader is stable.
4. **Full physical mesh page curl:** optional future enhancement.
5. **Support email and privacy-policy domain:** must be supplied/verified before public release.
6. **Firebase project ID:** `gen-lang-client-0773125542` was supplied in the earlier concept prompt, but must be verified against the actual Firebase Console before configuration is committed.
7. **GitHub raw hosting scale:** validate real bundle sizes and download behavior; no high-scale SLA is assumed.
8. **Future monetization:** ads/quotas are not part of the first release and require a separate product, privacy, and cost decision.

---

# 22. Reference Links

Official documentation to consult during implementation:

- [Google Play target API level requirements](https://support.google.com/googleplay/android-developer/answer/11926878)
- [Android Credential Manager](https://developer.android.com/identity/sign-in/credential-manager)
- [Firebase Authentication for Android](https://firebase.google.com/docs/auth/android/start)
- [Cloud Firestore transactions](https://firebase.google.com/docs/firestore/manage-data/transactions)
- [Firestore Security Rules conditions and document access](https://firebase.google.com/docs/firestore/security/rules-conditions)
- [Firestore offline persistence](https://firebase.google.com/docs/firestore/manage-data/enable-offline)
- [AndroidX Media3 ExoPlayer](https://developer.android.com/media/media3/exoplayer)
- [Jetpack Compose graphics](https://developer.android.com/develop/ui/compose/graphics/draw/overview)
- [Firebase pricing and plan limits](https://firebase.google.com/pricing)
- [GitHub REST API — Git database](https://docs.github.com/en/rest/git)
- [GitHub REST API — repository contents](https://docs.github.com/en/rest/repos/contents)

---

# 23. Change Log

| Version | Date | Changes |
|---|---|---|
| 1.0.0 | 2026-11-28 | Initial consolidated baseline. Confirmed mandatory Google sign-in, rating scale 1–10 with 5-star display, user subcollections, no quota/ads, GitHub versioned content, local bundles, synchronized Reader, and phased implementation. |

