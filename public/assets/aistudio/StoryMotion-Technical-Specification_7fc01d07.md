# StoryMotion — Technical Product Specification

**Document:** `StoryMotion-Technical-Specification.md`  
**Specification version:** 2.3.0  
**Status:** Amended authoritative baseline (Online-only temporary `cacheDir` session bundles, Schema v1/v2/v3 compatibility, 2D-only animations, Fixed-UID publisher auth)  
**Prepared:** 28 November 2026 | **Amended:** 30 November 2026  
**Product:** StoryMotion — Interactive Illustrated Audio Stories  
**Android application ID:** `com.storymotion.app`  
**Firebase Project / Named Database:** `storymotion-1d8cb` / `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3`  
**Content repository:** [`Mina990/storymotion-cdn`](https://github.com/Mina990/storymotion-cdn)

---

## 0. Document Purpose and Normative Language

This document is the single product and engineering baseline for StoryMotion. Version `2.0.0` explicitly supersedes version `1.0.0` wherever prior text referenced offline playback, persistent local story bundle downloads (`filesDir/story_bundles/`, Room bundle tables, disk caches), 3D/perspective/`rotationY` book animations, custom-claim `token.admin` authorization, or unverified `gen-lang-client-0773125542` project configuration.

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
- **Unverified configuration:** a value that must be checked against the live Firebase Console or production deployment before release.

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

1. A browsable library of illustrated book covers (`coverUrl`, 0.70 aspect ratio) and a dedicated Story Details view.
2. A clean 2D transition in which a selected book is pulled from a wooden bookshelf and opened flat in 2D (no 3D perspective or `rotationY`).
3. An illustrated page-reading experience.
4. Narration streamed online from one continuous audio track per story.
5. Word-level highlighting synchronized to the narration timeline.
6. Optional mid-page illustration 2D cross-fade transitions.
7. Contextual sound effects synchronized to selected words.
8. Reading progress, favorites, and community ratings synchronized through Firebase.
9. Online-only authenticated access using immutable versioned CDN URLs and ephemeral temporary session storage under `cacheDir/story_sessions/{sessionId}/` (deleted on closure, cancellation, failure, sign-out, and startup recovery; never stored in `filesDir`, external storage, Room, or permanent Coil disk caches).

The physical-book visual metaphor is a defining part of the product, realized strictly with smooth 2D Compose graphics so it never compromises reading clarity, audio synchronization, accessibility, or performance.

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
                               Tap a book card
                                      |
                                      v
                                STORY DETAILS
                                      |
                              Tap Start Reading
                                      |
                                      v
                     ONLINE CHECK & SESSION STREAM PREP
                  (Verify connectivity, manifest v2 & stream readiness;
                   never store story files persistently on device)
                                      |
                                      v
                            BOOKSHELF TRANSITION (2D)
                                      |
                        Pull selected book & open flat (2D)
                                      |
                                      v
                                   READER
                                      |
                         End of narration / completion
                                      |
                                      v
                              COMPLETION STATE
                                      |
                  Close book (2D) & release session memory buffers
                                      |
                                      v
                                  LIBRARY
```

The main Library is an interactive book-cover discovery interface leading to a dedicated Story Details screen. The wooden bookshelf is a distinct 2D transition scene used after tapping `Start Reading`; it does not replace the main Library grid.

## 1.4 First-Release Scope

### Included

- Mandatory Google sign-in.
- Library catalog, real cover rendering (`coverUrl`), search, categories, sorting, favorites filter.
- Top Rated and Recently Added sections (`Unrated` strictly for unrated stories where `ratingCount <= 0`).
- Dedicated Story Details screen with `Start Reading` online-validation flow.
- 2D book extraction, flat 2D opening/closing choreography, and 2D page transitions.
- Portrait single-page reader.
- Responsive landscape layout; two-page landscape spread is deferred until the single-page reader is stable.
- Single continuous online-streamed narration track per story.
- Word-level synchronized highlighting.
- Primary/secondary image 2D cross-fade.
- Optional session-buffered SFX playback.
- Auto-turn and manual page navigation.
- Online-only manifest validation (Schema v1/v2 legacy compatibility plus Schema v3 per-asset SHA-256) and ephemeral `cacheDir/story_sessions/{sessionId}/` temporary session verification.
- Cloud-synced favorites, per-story reading progress, completion status, and ratings.
- Settings screen with Google account info, confirmed sign-out, EN/AR bilingual + RTL/LTR switcher, Firestore-synced reader defaults, inactive session cache inspection/clearing, and in-app legal/about notices (account deletion deferred).
- Local StoryMotion Studio authoring/publishing tool (`admin.html`) with fixed-UID publisher verification, `PERMISSION_DENIED`-only read-only fallback, and 3-tier catalog record classification.
- Automated Schema v2/v3, Firestore Rules, and Studio integration tests plus GitHub Actions bundle validation.

### Explicitly Excluded from the First Release

- **Offline story playback and persistent local story storage:** no offline reading, no `filesDir/story_bundles/`, no Room story bundle database, no `SimpleCache`, no OkHttp/Coil disk story media caches, no background story downloads (`WorkManager`), and no permanent `Clear Local Story Downloads` library manager.
- **3D transforms and mesh deformation:** no `rotationY`, no `cameraDistance`, no 3D perspective projections, no 90-degree 3D hinge swings, and no physical paper mesh deformation.
- Daily reading quota or three-books-per-day limit.
- Rewarded, banner, or interstitial advertising.
- Paid subscription or in-app purchases.
- SFXMint or any paid sound-effect API.
- Cloud Functions or a custom paid backend.
- Background audiobook playback after leaving the Reader. The first release pauses playback when the app is no longer in the active reading experience.
- Mandatory two-page landscape spread.

These features may be reconsidered later, but they are not implicit requirements and prohibited items above MUST NOT be implemented.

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
| Catalog and user state | Cloud Firestore (Named Database `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3` in project `storymotion-1d8cb`) |
| Main narration | Ephemeral verified local session file in `cacheDir/story_sessions/{sessionId}/` prepared before Reader entry for disk-backed Media3 ExoPlayer readiness (no `filesDir`, no `SimpleCache`, no full-file narration RAM buffering) |
| Short sound effects | Verified temporary session files in `cacheDir/story_sessions/{sessionId}/` prepared in Phase 5; bounded short-sound engine selected in Phase 6 (`gain 0.0..2.0`, `offsetMs`, `onsetTrimMs` preserved unmodified) |
| Image loading | Coil with `diskCachePolicy(CachePolicy.DISABLED)` and `OkHttpClient.cache(null)` for network covers; local verified `cacheDir` files during active Reader session |
| HTTP client | OkHttp with no persistent HTTP cache (`cache(null)`) for story manifests and temporary session downloads |
| Local bundle storage / Room | **Prohibited / Removed** (legacy Phase 3 `filesDir/story_bundles/` + Room bundle database removed in Phase 5) |
| Small app preferences | DataStore (`storymotion_client_prefs`) for non-story UI preferences (`AppLanguage` EN/AR/System and local preference mirror) |
| Session media files | Ephemeral `cacheDir/story_sessions/{sessionId}/` only; staged via `.part`, verified (`sizeBytes`, `SHA-256` when present, magic bytes), atomically promoted, and wiped on close/cancel/failure/sign-out/startup |
| Background downloads | **Prohibited / Excluded** (`WorkManager` bundle downloads must not be implemented) |

Library versions MUST be selected and pinned together during project bootstrap. Do not invent or independently upgrade Kotlin, Compose, AGP, Gradle, Media3, or Firebase versions in separate implementation prompts. Use the official compatibility guidance when establishing the version catalog.

## 2.2 Recommended Code Boundaries

The internal package and file layout is implementation-flexible. The code SHOULD nevertheless preserve clear responsibilities:

- **Presentation:** Compose screens, components, UI state, and user interactions (including Library, Story Details, Reader, Settings).
- **Domain:** story models, playback rules, rating rules, online-readiness rules, navigation decisions, and use cases.
- **Data:** Firebase repositories, online manifest fetcher, OkHttp/Coil memory-only media clients, transient session memory buffer coordinator, and serialization.
- **Playback:** narration streaming controller, audio clock, SFX controller, synchronization coordinator.
- **Animation:** 2D bookshelf choreography and 2D page-turn interaction/rendering (no 3D transforms).
- **Authoring:** separate local web application (`admin.html`); it is not embedded inside Android.

UI composables MUST NOT contain direct Firebase database logic, GitHub publishing logic, or raw HTTP/file I/O operations.

## 2.3 Single Sources of Truth

- **Authentication identity:** Firebase Authentication.
- **Published story catalog metadata:** Firestore `stories` documents in named database `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3`.
- **Story content and media:** immutable versioned bundle files in GitHub (`Mina990/storymotion-cdn`), streamed online.
- **Word/page timing:** online Schema v2 story manifest JSON.
- **Current narration position:** Media3 ExoPlayer playback position while streaming/playing.
- **User's last saved position:** Firestore `users/{uid}/progress/{storyId}` document.
- **Active story session validity:** live online manifest validation (Schema v1/v2/v3 compatibility) plus ephemeral verified `cacheDir/story_sessions/{sessionId}/` state and active `ConnectivityManager` state (never permanent offline storage).
- **Rating aggregate:** fields on `stories/{storyId}`, updated only through a validated atomic transaction.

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

1. Stop streaming narration playback and active SFX.
2. Release all bounded session-scoped in-memory story buffers (manifest, page bitmaps, SFX samples).
3. Cancel user-specific listeners and pending user data operations.
4. Sign out of Firebase Authentication.
5. Clear Credential Manager state where supported/appropriate.
6. Return to Welcome / Sign-In.

Because StoryMotion MUST NOT store persistent story manifests, audio, or illustrations on disk, sign-out and account deletion leave zero story media files behind and clear transient session buffers plus DataStore user preferences cleanly.

## 3.4 User Profile Initialization

After the first successful sign-in, create `users/{uid}` if it does not exist. Store only profile and small preference fields there. Favorites, progress, and ratings MUST use subcollections as defined in Section 6.

---

# 4. Library, Discovery, and Story Details Experience

## 4.1 Catalog Loading

- Fetch published story metadata from `stories` where `isPublished == true` in Named Database `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3`.
- Show skeleton/loading UI on first fetch.
- Provide clear retry and network-unavailable states.
- StoryMotion is strictly **online-only**: even if Firestore metadata is temporarily retained by SDK memory/cache, opening or playing any story MUST require live internet connectivity and MUST NOT attempt offline playback.
- Media files (covers, narration, page illustrations, SFX) MUST NOT be cached persistently on disk.

## 4.2 Main Library Layout

The Library displays interactive, tappable book cards side by side in a responsive grid. Each book card includes:

- Real cover illustration loaded from `coverUrl` via Coil memory cache only (`diskCachePolicy(CachePolicy.DISABLED)`) with exact `0.70` width-to-height ratio (fallback visual only if network image fails to load, never replacing valid covers with generic icons).
- Subtle left spine crease/shadow.
- Title with a maximum of two lines.
- Category and page count.
- Average rating and rating count (`displayedStars = averageRating / 2` plus numeric `/10`), or **`Unrated`** strictly when `ratingCount <= 0`. Never show `0.0/10` or `NaN` for unrated stories.
- Favorite indicator.
- Completion indicator.
- Reading-progress indicator when progress exists.
- Full card tap action opening the dedicated **Story Details** screen.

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

## 4.6 Story Details Screen

Tapping any valid published story card in the Library MUST navigate to a dedicated **Story Details** screen before starting playback. The Story Details screen MUST display:

- High-resolution cover image (`coverUrl`, 0.70 aspect ratio, memory-only cache).
- Story title, category, language (`en` / `ar`), page count, and formatted total duration (`durationMs`).
- Rating summary (`displayedStars` + `averageRating/10 (ratingCount)` or **`Unrated`** when `ratingCount <= 0`), displayed read-only in Phase 4 (interactive rating submission/editing/deletion is deferred to Phase 8).
- Favorite toggle synced with `users/{uid}/favorites/{storyId}`.
- Saved reading-progress summary (e.g., `Page X of Y`, percentage, or `Completed`) when `users/{uid}/progress/{storyId}` exists.
- Primary **`Start Reading`** (or **`Resume Reading`**) CTA plus optional **`Start from Beginning`** when resumable progress exists.
- Clear inline error/retry banner if offline or if online manifest validation fails—never silently failing or pretending offline readiness exists.

---

# 5. Story Selection and 2D Physical-Book Animation

## 5.1 Selection Sequence

When a user taps **`Start Reading`** on the Story Details screen:

1. Verify active internet connectivity and resolve the selected story's current published `manifestUrl` and `version`.
2. Fetch and validate the online Schema v2 manifest into transient session memory and prime the Media3 streaming source + initial page illustration in memory (no disk write).
3. If offline or validation/stream initialization fails, stay out of Reader and show a recoverable plain-language error on Story Details.
4. Enter the 2D bookshelf transition scene.
5. Place the selected book in a visible slot on the wooden shelf.
6. Pull the selected book forward using pure **2D translation and 2D uniform/non-perspective scale** toward reading size.
7. Open the book using a **flat 2D transition** (horizontal cover slide/reveal, 2D width/clipping expansion, and smooth cross-fade into the parchment first page—**NO 3D perspective, NO `rotationY`, NO `cameraDistance`**).
8. Transition into Reader.

The bookshelf transition MUST use the selected book's actual cover identity and shelf slot origin rather than abruptly cutting to Reader.

## 5.2 2D Opening Motion

Suggested initial tuning values:

| Phase | Duration | Behavior |
|---|---:|---|
| Shelf extraction | 420 ms | 2D `translationX/Y` and `scaleX/Y` of selected book toward viewport center |
| Flat 2D cover reveal | 480–520 ms | Pure 2D slide/clip/cross-fade cover reveal into parchment first page (no `rotationY`, no `cameraDistance`) |
| Reader settle | 250–350 ms | Reveal page content and reader controls |

These timings are starting targets, not rigid constants. Easing, shadows, clipping, and scale must be tested on real devices.

**Strict 2D Transformation Rule:** Implementations MUST use pure 2D Compose graphics transformations (`translationX`, `translationY`, `scaleX`, `scaleY`, `alpha`, `clip`, 2D `Path` drawing, and gradients). **`rotationY`, `rotationX`, `cameraDistance`, 3D perspective projections, and paid/custom 3D rendering libraries are strictly prohibited.**

## 5.3 2D Closing Motion

Closing is the reverse 2D choreography:

1. Stop streaming narration and active SFX cleanly, and release bounded session memory buffers.
2. Perform a flat 2D cover close (cross-fade / 2D clip back to the book cover without `rotationY` or 3D perspective).
3. Translate and scale the closed book in 2D toward its original shelf slot.
4. Complete navigation back to Story Details / Library only after the return animation finishes.

All exit paths must use the same close coordinator: Reader back button, Android Back gesture/button, completion action, and other explicit exit actions.

## 5.4 Bookshelf Construction

The shelf is drawn procedurally in 2D where practical:

- Dark mahogany backboard gradient.
- Side pillars with vertical shading.
- Three horizontal shelf planks with bevel highlight, front-face gradient, and cast shadow.
- Decorative neighboring book spines in muted leather/cloth colors.
- A clear slot for the selected book.

The visual treatment must support different screen ratios and insets. Shelf positions expressed as normalized fractions are initial composition guides, not fixed pixel values.

---

# 6. Firestore Data Model

All collection and field names use `camelCase` consistently. All operations target the named Firestore database **`ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3`** in Firebase project **`storymotion-1d8cb`**. Use Firestore `Timestamp` values for dates, not Unix milliseconds, unless a specific external interface requires milliseconds.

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

Only the single authorized publisher (`isAdmin()`) may write this document. Authenticated clients may `get` it (`allow list: if false`).

## 6.2 `stories/{storyId}`

Published catalog metadata and public aggregate rating fields:

```json
{
  "title": "The Signal at Blackrock",
  "category": "Mystery",
  "language": "en",
  "coverUrl": "https://raw.githubusercontent.com/.../cover.jpg",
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
- Ordinary signed-in users can read **only** stories where `resource.data.get('isPublished', false) == true` and CANNOT create, edit, publish, or delete story metadata.
- Only the explicitly authorized publisher (`isAdmin()` enforcing fixed UID + verified email) may create, update story content metadata, read unpublished drafts/incomplete records, or delete a story.
- A rating transaction may update only the aggregate fields (`ratingSum`, `ratingCount`, `averageRating`) on a published story and must prove the corresponding individual-rating change in `users/{uid}/ratings/{storyId}` in the same atomic operation.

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

The numeric score remains visible and must not be rounded to hide meaningful differences. The star graphic may use fractional fill. When `ratingCount == 0`, show `Unrated` or `No ratings yet`; never show `NaN` or divide by zero.

---

# 7. Firestore Security and Transaction Requirements

## 7.1 Authoritative Publisher Policy and Permission Matrix

**Single-Publisher Authorization Rule (`isAdmin()`):**

Story publishing and catalog management are restricted to the single project owner identity in Firestore Security Rules:

```javascript
function isAdmin() {
  return isSignedIn() &&
         request.auth.uid == '<CONFIGURED_PUBLISHER_UID>' &&
         request.auth.token.email_verified == true &&
         request.auth.token.email == '<CONFIGURED_PUBLISHER_EMAIL>';
}
```

- The immutable Firebase Auth UID (`<CONFIGURED_PUBLISHER_UID>`), verified email (`email_verified == true`), and exact email (`<CONFIGURED_PUBLISHER_EMAIL>`) are **authoritative**.
- `/admins/{adminUid}` MAY exist for optional Studio operational diagnostics (`allow get: if isAdmin() && isValidId(adminUid) && request.auth.uid == adminUid; allow list, create, update, delete: if false;`), restricting client reads strictly to the verified `isAdmin()` publisher UID. `/admins/{uid}` MUST NOT independently grant or block an otherwise authorized publisher.
- A client-editable `isAdmin` flag inside `users/{uid}` is strictly rejected by `isValidUserProfile()`.

**Explicit Permission Matrix (Readers vs Authorized Publisher):**

| Resource / Action | Signed-out | Ordinary Signed-in Reader | Authorized Publisher (`isAdmin()`) |
|---|---:|---:|---:|
| Read `app_config/{id}` (`get` / `list`) | Deny / Deny | Allow / Deny | Allow / Deny |
| Write `app_config/{id}` | Deny | Deny | Allow (validated schema) |
| Read `stories/{id}` (`isPublished == true`) | Deny | Allow (`get` & aligned `isPublished == true` query) | Allow |
| Read unpublished/incomplete `stories/{id}` or unfiltered query | Deny | **Deny** | Allow |
| Create / update metadata / delete `stories/{id}` | Deny | **Deny** | Allow (aggregates & `createdAt` preserved on update) |
| Read own `admins/{uid}` (`get`) | Deny | **Deny** | Allow own UID only (diagnostic) |
| List / create / update / delete `admins/{uid}` | Deny | Deny | Deny (Admin SDK / Console only) |
| Read / create / update / delete own `users/{uid}` | Deny | Allow own UID only (strict `hasOnly`) | Allow own UID only |
| Read / write another user's `users/{otherUid}` | Deny | **Deny** | **Deny** |
| Read / create / delete own `users/{uid}/favorites/{storyId}` | Deny | Allow (create requires existing published story) | Allow own UID only |
| Read / write another user's `favorites` | Deny | **Deny** | **Deny** |
| Read / create / update / delete own `users/{uid}/progress/{storyId}` | Deny | Allow (create requires existing published story; bounds enforced) | Allow own UID only |
| Read / write another user's `progress` | Deny | **Deny** | **Deny** |
| Read / create / update / delete own `users/{uid}/ratings/{storyId}` | Deny | Allow **only inside atomic rating transaction** with `getAfter()` aggregate check on published story | Allow own UID only via same validated transaction |
| Read / modify another user's `ratings/{storyId}` | Deny | **Deny** | **Deny** |
| Modify `stories/{id}` `ratingSum`/`ratingCount`/`averageRating` directly | Deny | **Deny** | **Deny** (even admin metadata updates MUST keep aggregates unchanged) |

## 7.2 Rating Transaction Invariant

A rating operation MUST update both documents in a single Firestore transaction:

- `users/{uid}/ratings/{storyId}`
- `stories/{storyId}`

Let `oldRating = 0` when no previous rating exists, and `newRating` be the requested rating (`1..10` integer). Then:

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

Security Rules MUST check `exists(storyPath(storyId)) && get(storyPath(storyId)).data.get('isPublished', false) == true`, verify `isAverageConsistent(...)`, and use `getAfter()` (plus before-state `get()`/`exists()`) to prove the aggregate change corresponds to the same authenticated user's rating document change.

The exact production rules MUST be implemented and tested in Firebase Emulator Suite before deployment. Test create, update, delete, duplicate submission, forged aggregate, wrong owner, missing/unpublished story, negative totals, and concurrent updates.

## 7.3 Transaction Contention

The first release uses one aggregate document per story (`stories/{storyId}`). This is simple and consistent for a small/medium catalog, with bounded retry on optimistic transaction contention. Sharded counters are a future scalability option, not a first-release requirement.

## 7.4 Rules Testing

At minimum, automated emulator tests MUST verify:

- Signed-out users cannot read or write catalog, config, `/admins`, or user data.
- Ordinary signed-in readers can `get` and `list` ONLY published catalog documents (`where("isPublished", "==", true)`).
- Ordinary signed-in readers cannot run unfiltered `stories` queries, read drafts/incomplete probe records, or create/update/publish/delete stories.
- Only `<CONFIGURED_PUBLISHER_UID>` + verified `<CONFIGURED_PUBLISHER_EMAIL>` passes `isAdmin()`, EVEN WITHOUT an `/admins/{uid}` document; same email with a different UID, or same UID with a different or unverified email, MUST fail.
- Ordinary signed-in readers cannot `get` `/admins/{uid}`, and nobody (including `isAdmin()`) can list, create, update, or delete `/admins/{uid}` from client SDK/REST.
- Users cannot read or write another user's profile, progress, favorites, or rating.
- Users cannot write a rating outside 1–10 or update aggregate fields without the matching atomic rating operation (including parallel concurrent contention tests).
- A story's `ratingCount`, `ratingSum`, and `averageRating` cannot become negative, inconsistent, or be overwritten by admin metadata updates.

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
            "sha256": "<sha256-hex>",
            "offsetMs": -120,
            "onsetTrimMs": 35,
            "gain": 0.85
          }
        }
      ]
    }
  ],
  "sfxEvents": [
    {
      "eventId": "evt_1_thunder",
      "id": "thunder_bed",
      "file": "sfx/thunder.mp3",
      "sha256": "<sha256-hex>",
      "startMs": 4200,
      "onsetTrimMs": 0,
      "gain": 0.9,
      "pageNumber": 1
    }
  ],
  "timingProvenance": {
    "schemaVersion": 1,
    "algorithmVersion": "sm-provenance-v1",
    "narrationSha256": "<narration-sha256-hex>",
    "pages": [
      {
        "pageNumber": 1,
        "status": "APPROVED",
        "method": "manual_word_editor",
        "algorithmVersion": "sm-provenance-v1",
        "sourceFingerprint": "<page-sha256-hex>",
        "approvedAt": "2026-11-29T15:00:00Z"
      }
    ]
  }
}
```

Additive Schema v2 compatibility notes:

- `word.sfx` optional `offsetMs` (`-60000..60000`, default `0`), `onsetTrimMs` (`0..30000`, default `0`), and `gain` (`0.0..2.0`, default `1.0`) remain backward compatible with `v001`/`v002` manifests that omit them. In Studio authoring, inline `[sfx:<id>@<±offsetMs>*<gain>]<word>` tags preserve `offsetMs` and `gain` cleanly through `editStory()` reopen, edit, and rebuild round-trips.
- Optional root `sfxEvents[]` supports independent ambient/multi-word/page-spanning SFX (`startMs >= 0` within `[0, totalDurationMs]`, `onsetTrimMs`, `gain`, optional `pageNumber`). Both `word.sfx` (generated `eventId = w_p<pageNumber>_w<wordIndex>_<sfxId>`) and `sfxEvents[]` share a **single unified `eventId` namespace**: Studio (`validateManifestV2`, `normalizeManifestSfxEvents`), Schema CLI (`validate-story-bundle.mjs`), and Android (`StoryManifestValidator`) reject any collision or duplicate ID instead of silently overwriting.
- Optional root `timingProvenance` binds verified page alignments (`status` in `IMPORTED`/`APPROVED`) to an allowlisted `algorithmVersion` (`sm-provenance-v1`), an allowlisted verified `method` (`imported_json`, `manual_word_editor`, `interactive_tapper` — rejecting `weighted_estimate`/`legacy_unverified`), `narrationSha256`, and a per-page SHA-256 `sourceFingerprint` computed over `(algorithmVersion, narrationSha256, pageNumber, pageStartMs, pageEndMs, normalizedWords)`. Note component responsibility: JSON Schema (`story-manifest-v2.schema.json`) validates structural format and allowlisted enums, whereas Studio (`evaluateLoadedPageProvenance` + `verifyManifestTimingProvenance`), Schema CLI (`validate-story-bundle.mjs`), and Android (`StoryManifestValidator.kt`) all cryptographically recompute and verify every page's `sourceFingerprint` (failing closed on mismatch or page swap).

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

- SFX are optional assets inside the story's versioned CDN directory. Phase 5 fetches SFX assets over HTTPS, verifies their complete SHA-256 digest before accepting them, and stores verified encoded SFX bytes in bounded, session-scoped RAM only while preserving `gain` (`0.0..2.0`), `onsetTrimMs`, `offsetMs`, and event metadata unmodified (never persisted to disk and never silently clamped above `1.0`). Phase 6 selects and implements the concrete playback/mixing engine (`AudioTrack` PCM mixer vs `SoundPool` + amplification / clipping protection). In Studio, SFX decode into Web Audio `AudioBuffer`s after SHA-256 verification.
- Hybrid authoring model: an effect MAY be word-anchored (`word.sfx` with optional signed `offsetMs` and `gain`) OR placed on the independent `sfxEvents[]` timeline; internally both normalize into one ordered runtime event list under a unified `eventId` namespace without duplicate emission.
- Optional non-destructive `onsetTrimMs` seeks past leading silence in the decoded SFX buffer at playback time without altering the file's SHA-256 hash; optional `gain` (`0.0..2.0`) scales playback loudness without modifying narration volume.
- SFX must not pause or replace the primary narration.
- Limit simultaneous SFX voices to avoid overwhelming narration or exhausting audio resources.
- Schedule SFX ahead of crossing using a bounded look-ahead window (`120 ms` recommended against the master narration clock, targeting `<= 50 ms` synchronization error under steady playback) and track which normalized event key + `playbackPass` has fired. Unit tests against `createPreviewScheduler()` verify deterministic scheduler state-machine logic with mocked clocks; verifying the `<= 50 ms` audio synchronization target requires live HTML `<audio>` + Web Audio / Android `ExoPlayer` + `SoundPool` telemetry measurements.
- Seeking forward must not replay every skipped SFX; active SFX voices and queued triggers must cancel and reconcile cleanly on seek, pause, resume, replay, or visibility loss.
- Seeking backward and playing through an event's `triggerMs` again may trigger that SFX again.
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

## 9.5 GitHub Token, Publisher Verification, and Catalog Safeguards

- Never place a GitHub token in the Android app.
- Never commit a GitHub PAT or Firebase service-account private key.
- Never put Firebase Admin SDK credentials in browser JavaScript.
- Do not use `localStorage` for privileged credentials (in-memory session PAT only; actively scrub legacy `sm_gh_token`, plus full session/runtime scrub `scrubAuthSessionData()` on sign-out, auth loss, and failed verification).
- Reject Firebase configs whose `projectId` is not `storymotion-1d8cb` cleanly during manual entry, `bootFirebase`, and saved config reload.
- Publisher authorization in Firestore Rules enforces the fixed UID (`<CONFIGURED_PUBLISHER_UID>`), `email_verified == true`, and exact email (`<CONFIGURED_PUBLISHER_EMAIL>`). Studio `verifyAdminAccessCore()` MUST validate `user.uid`, `user.email`, `user.emailVerified`, and refreshed ID token claims (`getIdTokenResult(user, true)`, strictly rejecting missing `sub`/`user_id` claims without UID fallback); `/admins/{uid}` is checked strictly as a non-blocking operational diagnostic (`allowlistStatus`) and MUST NOT grant or block publishing access.
- Word timing provenance (`computePageTimingFingerprint`) binds `IMPORTED`/`APPROVED` status to canonical SHA-256 of `(algorithmVersion, narrationSha256, pageNumber, pageStartMs, pageEndMs, normalizedWords)` and fails closed to `ESTIMATED` when missing, reopened from un-provenanced `v001`/`v002` manifests, or invalidated by audio/text/boundary/page-identity edits.
- All Studio Firestore REST calls MUST target Named Database `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3` (`:runQuery`, `:commit`, `/stories/{id}`).
- Because browser-only GitHub publishing requires a GitHub PAT, the PAT must be narrowly scoped, held only in memory, and used only in the local trusted operator session.

## 9.6 Catalog Querying, Read-Only Fallback, and 3-Tier Record Classification

- **Primary Admin Catalog Load:** Studio queries `stories` using paginated unfiltered `POST :runQuery` ordered by `__name__` so both published (`isPublished == true`) and draft (`isPublished == false`) stories are returned deterministically across pages, flagging `truncated: true` with an explicit operator warning if `maxPages` is reached.
- **Confirmed `PERMISSION_DENIED`-Only Fallback & Fail-Closed Lock:** Only when the primary unfiltered `runQuery` fails specifically with `PERMISSION_DENIED` (never on network errors, 5xx, 4xx `INVALID_ARGUMENT`, or missing database errors), Studio runs a `POST :runQuery` filtered to `isPublished == true`, displays a prominent **`Read-only — Published Stories Only`** banner preserving the primary `PERMISSION_DENIED` diagnostic, excludes any unpublished records, and **locks all catalog mutations** (Edit, Delete, Publish, Retry Firestore, Incomplete Cleanup). Non-`PERMISSION_DENIED` catalog load errors and unauthenticated/unauthorized states MUST likewise engage `setCatalogMutationLock(true)` (fail closed). Fallback mode MUST NEVER be misreported as full admin catalog access.
- **3-Tier Story Record Classification (`classifyStoryCatalogDoc`):**
  1. **Valid Schema v2 (`valid_v2`):** Complete camelCase Schema v2 catalog document; editable and republishable into `vNNN`.
  2. **Legacy v1 (`legacy_v1`):** `snake_case` prototype document (`cover_url`, `json_url`, `audio_url`, etc.); flagged for explicit migration (`migrated_legacy_to_v2`), blocking automatic deletion if `ratingCount > 0` or `ratingSum > 0`, and re-reading live state on every retry so already-deleted docs never repeat `DELETE`.
  3. **Incomplete / Test Probe (`incomplete`):** Partial or diagnostic records (e.g., `admin_rules_probe` missing required Schema v2/v1 fields); MUST NOT be treated as valid V2 stories, MUST NOT be silently overwritten or silently deleted during publish, and require explicit maintenance authorization (`allowMaintenanceDelete: true` + `confirmed: true` in `deleteIncompleteRecordCore()`, with inline delete disabled in the main Studio UI).

## 9.7 GitHub Publishing Protocol

For complete bundle publication:

1. Validate all local files and manifest references, and ensure Studio is NOT in `Read-only — Published Stories Only` mode.
2. Compute sizes and SHA-256 hashes.
3. Create Git blobs for each file (reusing unchanged Git blobs across immutable `vNNN` directories).
4. Create a tree for the immutable version directory (never overwriting an existing `vNNN` directory).
5. Create a single commit based on the latest target branch head.
6. Fast-forward the branch ref only if its expected old SHA still matches; handle concurrent updates safely.
7. Verify the committed manifest and required paths.
8. Update Firestore metadata in Named Database `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3` to the new `manifestUrl`, version, page count, duration, and updated timestamp (preserving `createdAt` and rating aggregates).
9. If Firestore update fails, the new GitHub version remains unpublished and `retryFirestoreOnlyCore()` re-reads live Firestore state before reconciling safely.

The GitHub Contents API is acceptable for small single-file changes; Git Data API is preferred for atomic multi-file bundles.

---

# 10. Online Story Manifest and Ephemeral Session Bundle Access (v2.3.0)

## 10.1 Online-Only Contract and Prohibition on Persistent Story Storage

StoryMotion is an **online-only** reading and listening experience:

- Active internet connectivity is **mandatory** for browsing live catalog updates, starting `Start Reading`, preparing a story session, and entering the Reader. Mid-session connectivity loss is monitored via `ConnectivityManager`: **Gate** (`Created`, `Validating`, `Downloading`, `Verifying`) and **Ready** (not-yet-started) sessions cancel immediately and clean temporary files, while an already-verified **Active** Reader session may continue reading offline (no `PausedOffline` state).
- **Offline starting of new stories and permanent downloads are NOT supported.** Attempting to start a new story, trigger downloads, toggle favorites, or refresh catalog/progress while offline is blocked cleanly; reconnection restores online capabilities without automatically restarting cancelled preparation.
- The Android client **MUST NOT** persist story manifests, story text, narration audio, cover images, page illustrations, or sound-effect files in `filesDir`, external storage, Room databases, Media3 `SimpleCache`, or OkHttp/Coil persistent disk caches.
- Legacy Phase 3 local bundle scaffolding (`StoryBundleEntity`, `StoryBundleDao`, `LocalBundleRepository`, `StoryMotionDatabase`, `filesDir/story_bundles/`) is removed in Phase 5, and startup recovery deletes any residual legacy folders or Room DBs.

## 10.2 Ephemeral `cacheDir` Story Sessions and Schema v1/v2/v3 Compatibility

*(v2.3.0 supersedes the earlier v2.2.0 RAM-only `ByteArrayDataSource` model to support large illustrated bundles safely without OOM while keeping all files strictly temporary and non-persistent.)*

- All prepared assets for an active reading session are stored exclusively under `cacheDir/story_sessions/{sessionId}/`.
- **Atomic Staging & Verification:** Every asset downloads over HTTPS (with explicit `perAssetLimit` and `perStoryLimit` byte ceilings plus `StatFs` storage headroom check) into a `.part` temporary file, verifies exact byte length (`sizeBytes` / `Content-Length`), verifies magic bytes (`JPEG`/`PNG`/`WebP`/`MP3`/`WAV`/`OGG`/`M4A`), computes SHA-256 on the fly whenever expected digest metadata exists, and promotes atomically via `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`.
- **Honest Schema Compatibility Matrix:**
  - **Schema v1 (`story.json` `snake_case`, per-page `audio_clip`):** Supported for legacy compatibility as `IntegrityCoverage.UNHASHED_V1_LEGACY` (no whole-bundle SHA-256 in legacy manifests; byte/HTTP/magic-byte verification enforced).
  - **Schema v2 (live CDN `v001`/`v002`):** Supported as `IntegrityCoverage.PARTIAL_V2_LEGACY` — `cover` and `narration` enforce `sha256` + `sizeBytes`, `sfx` enforces `sha256`, and page images without hashes enforce HTTPS + HTTP length + magic-byte checks (never falsely claiming full per-asset SHA-256 when unhashed).
  - **Schema v3 (`schema/story-manifest-v3.schema.json`):** Enforces `IntegrityCoverage.FULL_PER_ASSET_SHA256` requiring `sha256`, `sizeBytes`, and `mimeType` on every `cover`, `narration`, page illustration (`primaryImage`, optional `secondaryImage`), and `sfx` asset.

## 10.3 Online Validation and Reader Entry Gate Procedure

When the user taps **`Start Reading`** on Story Details:

1. Verify live network connectivity (`NetworkConnectivityChecker`) and validate published Firestore `CatalogRecord` (`isPublished == true`, valid HTTPS `manifestUrl`).
2. Fetch the manifest over HTTPS via OkHttp (`cache(null)`), reject unsafe `..` path traversal, validate pages/words/timings/unified SFX events, and classify `IntegrityCoverage`.
3. Check `StatFs` available space and enforce per-asset / per-story caps (`maxPerAssetBytes`, `maxPerStoryBytes`).
4. Download all required bundle files in bounded concurrency (`DEFAULT_CONCURRENCY = 2`) into `.part` files inside `cacheDir/story_sessions/{sessionId}/`, emitting real byte progress (`bytesDownloaded / totalExpectedBytes`), verifying integrity & magic bytes, and promoting atomically with NOFOLLOW symlink safety.
5. Transition to **`READY`** only after all required files verify and exist cleanly on disk (`verifyRequiredFilesPresent()`). On `Ready -> Active` Reader entry, `StorySessionManager` performs cancellation-aware `16 KiB` streaming SHA-256 re-verification of required assets (checking `expectedSha256`, `expectedSizeBytes`, recorded hash/size, NOFOLLOW safety, and `MediaFormatSniffer`). If connectivity drops during Gate or `Ready`, the session cancels and cleans up; only an already-verified `Active` session continues offline.

## 10.4 Cancellation, Cleanup, and Recovery Lifecycle

- Pressing Cancel or Android Back during download aborts all active downloads immediately and recursively wipes `cacheDir/story_sessions/{sessionId}/` and `.part` files.
- Closing Reader / exiting Reader Entry Gate deletes that session directory (`closeSession`).
- Signing out cancels any running preparation and deletes the entire `cacheDir/story_sessions/` root.
- Cold process startup runs `cleanupStaleAndLegacyStorage()` once on `Dispatchers.IO` to sweep orphaned session directories (never touching an active session during recomposition, rotation, or navigation) and remove legacy `filesDir/story_bundles/` and `storymotion_bundles.db`.
- **Verified CDN HTTP Characteristics (`Mina990/storymotion-cdn`):** Direct inspection confirms `HTTP/2 200`, `Accept-Ranges: bytes`, `Access-Control-Allow-Origin: *`, live `story.json` (v1), and `versions/v001` & `versions/v002` (Schema v2).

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
- If a secondary image exists, cross-fade in 2D to it when the global narration position reaches `swapAtMs`.
- Seeking backward before `swapAtMs` returns to primary image.
- Cross-fade duration begins around 450 ms and may be tuned.
- Do not decode large images on the main thread. Preload active/adjacent page images into transient session memory only (`diskCachePolicy(CachePolicy.DISABLED)`) before transition.

## 11.5 SFX Playback

- Use a separate SFX engine from the narration player (`SoundPool` in Android; preloaded `AudioBuffer` + Web Audio `GainNode` look-ahead scheduler in Studio).
- Preload/decode session SFX buffers before starting synced playback after verifying downloaded byte digests (`sha256`) against the manifest, and release decoded buffers cleanly when the Reader/Preview closes.
- Normalize both word-anchored `word.sfx` (including `offsetMs`, `onsetTrimMs`, `gain`) and independent `sfxEvents[]` into one ordered runtime event timeline using unique `eventId`s, respecting active narration `playbackRate`.
- SFX must not pause or replace narration.
- Trigger once per `playbackPass` using a look-ahead window (`120 ms` recommended; `<= 50 ms` live playback sync target) as continuous narration crosses `triggerMs = word.startMs + (offsetMs ?? 0)` or `event.startMs`.
- Maintain active voices and a triggered-event set for the current playback pass.
- On pause, seek (forward or backward), replay, or visibility change, cancel active/queued SFX voices cleanly and rebuild the triggered-event set at the new narration position so skipped events do not fire and rewound events re-arm cleanly.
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
- In the first release, pause streaming narration when the user leaves the active Reader/app enters the background, sync progress to Firestore, and release all streaming and session-memory resources when the Reader is permanently closed.
- Configuration changes such as orientation rotation must not restart narration or lose position.
- Background playback/foreground service is not part of the first release.

---

# 12. 2D Page-Turn Interaction and Animation Strategy

## 12.1 Implementation Stages (Strictly 2D — No 3D Transforms)

### Stage A — Reliable 2D Page Transition (First Reader Milestone)

- Drag or tap to turn forward/backward.
- Current/next page layered strictly in **2D** using `translationX`, `alpha`, `clip`, and soft 2D edge shadows (**no `rotationY`, no `cameraDistance`, no 3D perspective**).
- Commit/cancel thresholds based on drag distance and velocity.
- Correct narration seeking and state transitions.

### Stage B — Simulated 2D Diagonal Corner Fold (Optional 2D Polish)

- Draw a flat 2D triangular/curved fold using Compose Canvas `Path`, 2D clipping, and parchment gradient.
- Reveal the underlying next page without 3D perspective transforms.
- Draw a soft 2D shadow along the fold edge.
- Use spring/snap animation after release.
- Ensure touch gestures remain accessible and do not block the text area unnecessarily.

### Stage C — Two-Page Landscape Spread (Deferred)

- Define an explicit page-pairing model.
- Define recto/verso content mapping and cover/title-page behavior.
- Define flat 2D center-spine transition / cross-reveal (**no 3D hinge or `rotationY`**).
- Ensure narration auto-turn behavior remains unambiguous.

### Stage D — Physical Mesh Deformation (Excluded)

Full 3D/physical mesh deformation is explicitly excluded from the product baseline.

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

## 14.1 Settings Screen/Dialog (v2.3.0)

Show:

- Google profile image, display name, and email.
- Confirmed Sign Out (cancels active preparation, clears `cacheDir/story_sessions/`, clears local client prefs, signs out Firebase/Credential Manager).
- Local bilingual language selector (**System Default / English / Arabic**) updating `values-ar` strings and RTL/LTR `LayoutDirection` locally without writing non-schema fields to Firestore.
- Firestore-synced Reader & Audio defaults (`autoTurn = false` default, `sfxEnabled = true`, `narrationVolume = 1.0`, `textScale = 1.0`): **deferred to Phase 6** (`ensureUserProfileInitialized` omits `"preferences"` until Reader controls ship; `firestore.rules` accepts optional `preferences`, validates strictly when present, and prevents stripping existing `preferences` on update; no `updatePreferences()` API exists yet).
- Ephemeral session cache diagnostics showing **active session bytes** vs **inactive leftover bytes**, plus a **`Clear Inactive Session Cache`** action (which deletes only inactive directories and never interrupts an active Reader session).
- In-app Privacy Policy, Terms of Use, and About dialogs alongside app version.

Account deletion, Share StoryMotion, and Rate App remain deferred to Phase 8.

## 14.2 Account Deletion Requirements

Account deletion must cover:

- User profile document.
- Favorites subcollection.
- Reading progress subcollection.
- User ratings subcollection.
- Rating aggregate adjustments for every deleted rating.
- DataStore user preferences and any transient session-memory buffers.
- Firebase Authentication identity.

Important Firestore behavior: deleting a parent document does not automatically delete its subcollections.

Recommended client-side no-backend sequence:

1. Explain the permanent deletion consequences and require explicit confirmation.
2. Reauthenticate with Google before starting destructive cleanup if needed.
3. Read the user's ratings subcollection in pages/batches.
4. For each rating, run a transaction that deletes the user's rating and updates the associated story aggregate.
5. Delete favorites and progress documents in bounded batches.
6. Delete any remaining user subcollection documents and then the user profile document.
7. Clear DataStore user preferences and release any transient in-memory playback/image buffers.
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
- Publicly hosted story media and online-only streaming access (with zero persistent local story storage on device).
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
- Do not point a published manifest at a mutable path that can change underneath an active reading session.

## 16.3 Asset Optimization

- Use WebP (or compressed JPEG/PNG) for illustrations where suitable.
- Keep the portrait cover/page composition at 0.70 width-to-height ratio.
- Compress images before publishing; the existing prototype repository contains page images around 2.9–3.1 MB each, which is unnecessarily heavy for repeated mobile streaming.
- Use a consistent narration format (`mp3`, `m4a`, `ogg`, or `aac`) and bitrate appropriate for voice clarity and streaming size.
- Avoid uploading redundant per-page WAV clips when the Android player streams one narration file.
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

The first release does not require GitHub Actions to hold a Firebase service-account key or to publish Firestore metadata. StoryMotion Studio updates Firestore after successful Git commit using the fixed authorized publisher session (`<CONFIGURED_PUBLISHER_UID>` + verified `<CONFIGURED_PUBLISHER_EMAIL>`) and restrictive rules.

An Android CI workflow SHOULD run compile, unit tests, lint, and relevant automated tests. Secrets must be stored in GitHub Actions secrets or injected through a secure build environment, not committed to the repository.

---

# 17. Error Handling and Resilience

Mandatory cases:

1. Sign-in canceled by user.
2. Firebase unavailable during launch.
3. Catalog unavailable on launch or network loss.
4. Attempting to open any story while offline (MUST block playback cleanly and show Retry).
5. Story manifest missing, unreachable, or malformed.
6. Required asset missing or HTTP 404/5xx during stream/load.
7. Streaming or manifest fetch interrupted mid-session.
8. Bounded memory constraint / transient decode retry.
9. Manifest/URL validation mismatch or invalid Schema v2 contract.
10. Audio decoder / Media3 streaming error.
11. Image decoder failure.
12. Rotation during online prep, 2D opening, or reading.
13. Android Back during a running 2D animation.
14. Audio focus loss/interruption.
15. Seeking while a word/SFX is active.
16. Two overlapping 2D page-turn gestures.
17. Firestore write failure during progress sync.
18. Concurrent rating transactions.
19. Story updated to a new version between sessions (resolve latest `manifestUrl` on next open).
20. Account deletion interrupted partway through.

Errors must be recoverable where possible and presented in plain language. Avoid silent failure and avoid leaving invisible players, coroutines, or modal overlays alive after navigation.

---

# 18. Performance and Accessibility

## 18.1 Performance

- Aim for smooth 60 FPS on capable devices; do not guarantee it on every supported device.
- Decode and resize images off the main thread into bounded session memory only (`diskCachePolicy(CachePolicy.DISABLED)`).
- Do not perform network I/O, JSON parsing of large manifests, or audio processing on the main thread.
- Keep current and adjacent page images pre-warmed in session memory before 2D page transitions.
- Avoid unnecessary recomposition from a 50 ms playback clock; update only state that changed.
- Limit SFX concurrency and release bounded session buffers cleanly on exit.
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

- Final Story Schema v2 JSON Schema and validator (`schema/story-v2.schema.json`, `schema/validate-story-bundle.mjs`).
- Firestore collection/field contract (`firebase-blueprint.json`, Named Database `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3`).
- Firestore Security Rules enforcing fixed-UID + verified-email single-publisher authorization, published-only reader reads, strict owner isolation, and atomic rating transactions, plus Emulator test suite (`firestore.test.js`).
- GitHub versioned content layout (`Mina990/storymotion-cdn`).
- Sample valid and invalid story fixtures.

**Exit criteria:** Android and Studio share the Schema v2 contract; emulator rules tests prove reader, rating, and fixed-UID publisher boundaries.

## Phase 2 — StoryMotion Studio

**Deliverables:**

- Local admin UI (`admin.html`).
- Fixed-UID + verified-email + ID-token-claim preflight (`verifyAdminAccessCore`) with `/admins/{uid}` treated strictly as non-blocking diagnostic metadata.
- Paginated unfiltered `POST :runQuery` admin catalog loading, `PERMISSION_DENIED`-only **`Read-only — Published Stories Only`** fallback with full mutation lock, and 3-tier catalog record classification (`valid_v2`, `legacy_v1`, `incomplete`).
- Text pagination, master audio waveform, word timeline & alignment import/manual edit, image and SFX management, live preview player.
- Manifest generation, Schema v2 validation, atomic Git Data API bundle publishing, and retry-safe Named DB Firestore metadata updates.

**Exit criteria:** a complete story can be created, previewed, validated, published, reopened for revision without overwriting previous immutable versions, and verified across all Studio tests.

## Phase 3 — Android Foundation

**Deliverables:**

- Android project (`com.storymotion.app`) with pinned compatible toolchain (`minSdk = 26`, `targetSdk = 36`).
- Firebase configuration (`storymotion-1d8cb` + `firebase_applet_config.xml` Named Database ID).
- Google sign-in via Credential Manager, auth gate, profile initialization, core repositories, Schema v2 manifest parser/validator (`StoryManifestV2.kt` covering hybrid `word.sfx` + `sfxEvents[]` + cryptographic `timingProvenance`), and navigation state. *(Note: Android runtime HTTPS fetching, SHA-256 verification, and `SoundPool` SFX playback belong to Phase 5 & Phase 6 and are not yet implemented.)*
- *(Note: Phase 3 initially scaffolded Room local bundle classes that were later superseded by v2.0.0's online-only decision; those Room bundle tables/entities MUST be removed in Phase 5.)*

**Exit criteria:** signed-out users cannot enter Library; signed-in users can authenticate, load published catalog metadata from Named DB, and sign out cleanly; Android Schema v2 manifest parser/validator tests pass.

## Phase 4 — Library, Discovery, and Story Details

**Deliverables:**

- Online catalog loading with loading/empty/filtered-empty/network/permission-denied/retry/pagination states (`Load More`) and strict `CatalogValidation` quarantine for malformed records.
- Interactive responsive portrait/landscape/tablet cover grid rendering real `coverUrl` artwork (`0.70` ratio, Coil memory cache only, `diskCachePolicy(CachePolicy.DISABLED)`).
- Top Rated (strictly excluding `ratingCount <= 0`) and Recently Added sections (`Unrated` badge strictly when `ratingCount <= 0`, zero `"New"` badge).
- Debounced search (200ms), dynamic category chips, favorites filter, and 5 deterministic sort modes (`NEWEST`, `OLDEST`, `HIGHEST_RATED`, `PAGE_COUNT`, `TITLE`).
- Dedicated **Story Details** screen with cover, real Firestore metadata (cleanly omitting unavailable `author`/`synopsis`), read-only rating display, interactive favorite toggle (disabled offline), progress status, and a single **`Start Reading`** Phase 5 preparation trigger (split `Resume Reading` / `Start from Beginning` CTAs deferred to Phase 6).
- Complete **Settings** screen with EN/AR + RTL/LTR switcher, active/inactive `cacheDir` stats + Clear Inactive Cache button, confirmed sign-out, and in-app legal/about dialogs (Firestore-synced reader defaults deferred to Phase 6).

**Exit criteria:** every valid published story card opens Story Details; library scroll/filter state survives navigation and rotation; bilingual EN/AR switching and Settings actions operate cleanly.

## Phase 5 — Online Story Manifest and Ephemeral Session Bundle Gate

**Deliverables:**

- Online HTTPS manifest fetcher (`OkHttpClient` with `cache(null)`) and `StoryManifestCompatParser` supporting Legacy v1, Schema v2 (`PARTIAL_V2_LEGACY`), and Schema v3 (`FULL_PER_ASSET_SHA256`, `schema/story-manifest-v3.schema.json`).
- `StorySessionManager` managing temporary `cacheDir/story_sessions/{sessionId}/` preparation: duplicate-request deduplication, `StatFs` disk-space & size ceiling enforcement, bounded concurrent downloads (`DEFAULT_CONCURRENCY = 2`), `.part` staging, NOFOLLOW symlink checks, streaming SHA-256 + `sizeBytes` + `MediaFormatSniffer` magic-byte validation, atomic file promotion, and cancellation-aware `16 KiB` Reader-entry SHA-256 re-verification (`Ready -> Active`).
- Active-session `NetworkConnectivityChecker` monitoring: cancels Gate and `Ready` sessions with cleanup on connectivity loss, permits offline continuation **only** for already-verified `Active` sessions (blocking new stories/downloads/network ops), cleans up on manual close/sign-out, and never auto-restarts cancelled preparation on reconnect (no `PausedOffline` state).
- **Reader Entry Gate** screen blocking entry unless a verified `READY` session is present on disk and cleaning up on closure/back.
- Complete removal of legacy Phase 3 Room bundle database, `StoryBundleEntity`, `StoryBundleDao`, and `LocalBundleRepository`, plus cold-start sweep of leftover stale sessions and `filesDir/story_bundles/`.

**Exit criteria:** valid published bundles download into temporary `cacheDir/story_sessions/{sessionId}/`, verify integrity before Reader entry gate, reject offline/corrupted/mismatched/oversized payloads cleanly, and leave zero persistent story bundles in `filesDir` or Room.

## Phase 6 — Audio and Reader Engine

**Deliverables:**

- Media3 streaming narration controller.
- Global audio clock.
- Synchronized word highlighting (English LTR + Arabic RTL).
- Secondary image 2D cross-fade.
- Session-buffered SFX trigger engine.
- Auto-turn/manual navigation.
- Cloud Firestore progress persistence.

**Exit criteria:** streaming playback, seek, pause, page turn, SFX, and cloud resume produce deterministic synchronization.

## Phase 7 — 2D Physical Book Experience

**Deliverables:**

- Procedural 2D wooden bookshelf.
- 2D book extraction animation (translation + scale only).
- Flat 2D book opening/closing transition (**strictly NO `rotationY`, NO `cameraDistance`, NO 3D perspective**).
- Reader parchment page.
- Stage A reliable 2D page transition (plus optional 2D Stage B diagonal fold if smooth).

**Exit criteria:** every exit path returns the book to the shelf in 2D and releases all active playback and session-memory resources.

## Phase 8 — User Features and Release Hardening

**Deliverables:**

- Favorites.
- Rating transaction and star display (`1..10` integer + `averageRating / 2`).
- Completion card.
- Settings (explicitly excluding `Clear Local Story Downloads`).
- Account deletion and accurate online-only privacy page.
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
- [ ] Sign-out clears Firebase, Credential Manager state, and session story memory buffers, returning to sign-in.

## Library and Story Details

- [ ] Catalog loads published stories from Firestore Named Database `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3`.
- [ ] Loading, empty, offline, and retry states are implemented.
- [ ] Book cards display real `coverUrl` art preserving the 0.70 width-to-height ratio (memory cache only).
- [ ] Tapping any valid published story opens the dedicated Story Details screen.
- [ ] Top Rated/Recently Added display correct data; unrated stories (`ratingCount <= 0`) show `Unrated`.
- [ ] Search, categories, favorites, and sorting work together.
- [ ] Rotation preserves library UI state.

## Online Access and Streaming

- [ ] Active connectivity is verified before opening any story; offline attempts fail cleanly without entering Reader.
- [ ] Manifest fetches online and validates against Schema v2.
- [ ] Zero story manifests, text, audio, covers, page images, or SFX are written persistently to disk (`filesDir/story_bundles/`, Room, `SimpleCache`, or disk image/HTTP caches).
- [ ] Narration streams cleanly over HTTPS (supporting byte-range seek) via Media3 ExoPlayer.
- [ ] Cancel aborts in-flight requests and releases session-scoped in-memory buffers.
- [ ] Exiting Reader/closing book clears transient session buffers cleanly.

## Reader and Audio

- [ ] Narration uses one master streamed audio track.
- [ ] Word highlights follow global word timestamps.
- [ ] Arabic and English text layout and timing are tested.
- [ ] Secondary image 2D cross-fade follows `swapAtMs`.
- [ ] SFX trigger once per pass and do not pause narration.
- [ ] Auto-turn and manual page-turn semantics are consistent.
- [ ] Seek, rewind, forward, pause, and resume update the active word correctly.
- [ ] Reader lifecycle does not leak audio or memory resources.
- [ ] Rotation does not restart narration.

## 2D Book Experience

- [ ] Selected book is visibly extracted from a shelf slot using 2D transforms only.
- [ ] Book opens via flat 2D transition (zero `rotationY`, zero `cameraDistance`, zero 3D perspective).
- [ ] Reader appears only after online manifest & initial stream readiness succeed.
- [ ] Manual and automatic exit paths close the book in 2D and return cleanly.
- [ ] Page transition has a non-gesture alternative.

## User State and Ratings

- [ ] Favorites are private to their owner.
- [ ] Progress is saved at defined checkpoints to Firestore and restored.
- [ ] Completion state is stored once and is idempotent.
- [ ] User rating is one integer from 1 to 10 per story.
- [ ] Aggregate sum/count/average match individual ratings.
- [ ] Rating changes are transactional and security-rule validated.
- [ ] Unrated stories show `Unrated` rather than an invalid numeric average.

## Security and Privacy

- [ ] No PAT or service-account key is embedded in Android or committed to Git.
- [ ] Only the fixed verified publisher (`<CONFIGURED_PUBLISHER_UID>` / `<CONFIGURED_PUBLISHER_EMAIL>`) can publish/update/delete story metadata or list drafts.
- [ ] Ordinary users cannot read drafts/incomplete records or modify story metadata or aggregate ratings directly.
- [ ] Firestore Emulator tests pass across all reader and publisher permission matrix rows.
- [ ] Account deletion handles user subcollections, rating aggregates, DataStore preferences, and session buffers.
- [ ] Privacy policy accurately reflects online-only streaming and absence of local story storage.
- [ ] Partial account deletion is reported honestly and can be resumed or supported.

## Performance

- [ ] Main-thread file/network/audio processing is absent.
- [ ] Active/adjacent page images are pre-warmed in session memory before page turn.
- [ ] Playback clock does not cause excessive recomposition.
- [ ] Performance is measured on low-end and modern devices.
- [ ] No claim of universal 60 FPS is made without test evidence.

---

# 21. Open Decisions and Explicit Deferrals

The following are deliberately not locked beyond the current baseline:

1. **Exact dependency versions:** pinned in Android Gradle version catalog (`gradle/libs.versions.toml`); verify alignment before major upgrades.
2. **Exact forced-alignment engine:** evaluate locally for English and Arabic with representative recordings; never assume equal accuracy across languages.
3. **Landscape two-page reading:** deferred until portrait/single-page reader is stable.
4. **Support email and privacy-policy domain:** must be supplied/verified before public release.
5. **Firebase configuration & live deployment:** the active verified workspace configuration uses Firebase Project **`storymotion-1d8cb`**, Named Database **`ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3`**, Package **`com.storymotion.app`**, and Authoritative Publisher UID **`<CONFIGURED_PUBLISHER_UID>`** (`<CONFIGURED_PUBLISHER_EMAIL>`), replacing the unverified concept placeholder `gen-lang-client-0773125542`. Live Firebase Console deployed rules MUST still be reconciled and deployed explicitly by the owner.
6. **GitHub raw hosting scale:** HTTP `200`/`206` byte-range streaming is verified on `Mina990/storymotion-cdn`, but existing ~2.9–3.1 MB prototype JPEGs should be compressed and no high-volume commercial CDN SLA is assumed.
7. **Future monetization:** ads/quotas are not part of the first release and require a separate product, privacy, and cost decision.

---

# 22. Reference Links

Official documentation to consult during implementation:

- [Google Play target API level requirements](https://support.google.com/googleplay/android-developer/answer/11926878)
- [Android Credential Manager](https://developer.android.com/identity/sign-in/credential-manager)
- [Firebase Authentication for Android](https://firebase.google.com/docs/auth/android/start)
- [Cloud Firestore transactions](https://firebase.google.com/docs/firestore/manage-data/transactions)
- [Firestore Security Rules conditions and document access](https://firebase.google.com/docs/firestore/security/rules-conditions)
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
| 2.0.0 | 2026-11-29 | Superseding amendment: switched StoryMotion to strictly online-only streaming (prohibiting offline playback, persistent local story storage, `filesDir/story_bundles/`, Room bundles, `SimpleCache`, disk media caches, and `Clear Local Story Downloads`); mandated pure 2D book & page-turn animations (prohibiting `rotationY`, `cameraDistance`, 3D perspective, and mesh deformation); added interactive cover Library + dedicated Story Details (`Start Reading`) + `New` strictly for `ratingCount <= 0`; documented fixed-UID (`<CONFIGURED_PUBLISHER_UID>`) + verified-email publisher policy, explicit reader permission matrix, Studio `PERMISSION_DENIED`-only read-only fallback, 3-tier record classification, verified project `storymotion-1d8cb` / Named DB, and verified GitHub Raw HTTP `206` byte-range support. |
| 2.1.0 | 2026-11-29 | Stage 1A/1B stabilization amendment: renamed zero-rating badge from `New` to `Unrated`; restricted `/admins/{uid}` `get` rule to `isAdmin()` only; documented additive Schema v2 hybrid SFX fields (`word.sfx.offsetMs`/`onsetTrimMs`/`gain`, `sfxEvents[]`) and `timingProvenance` (`narrationSha256` + `algorithmVersion` fingerprint binding); documented preloaded `AudioBuffer`/`SoundPool` look-ahead SFX scheduling (`<= 50 ms` sync target); documented Studio security hardening (strict `projectId`, `sub`/`user_id` JWT check, session scrub, fail-closed catalog error lock, `maxPages` truncation banner, disabled inline incomplete deletion). |
| 2.1.1 | 2026-11-29 | Stage 1A/1B final review hardening: standardized `[sfx:id@offsetMs*gain]` tag round-trip preservation; enforced unified `eventId` namespace uniqueness across `word.sfx` (`w_p*_w*_*`) and `sfxEvents[]`; enforced allowlisted `algorithmVersion` (`sm-provenance-v1`), verified `method` allowlist, `pageNumber`-bound SHA-256 `sourceFingerprint` recomputation across Studio, Schema CLI, and Android `StoryManifestValidator`; mandated SHA-256 verification before `decodeAudioData()`/`SoundPool` loading; explicitly separated mocked unit scheduler tests from live browser audio telemetry and clarified Android Phase 5/6 SFX playback scope. |
| 2.2.0 | 2026-11-29 | Stage 1A/1B spec closeout & Phase 4/5 architectural alignment: fixed remaining `computePageTimingFingerprint` summary in Section 9.5 to include `pageNumber`; locked Phase 5 narration integrity policy to bounded session-memory download + full `sizeBytes`/`SHA-256` verification before Media3 `ByteArrayDataSource` playback (with Schema v3 chunked-hash proposal); locked Phase 5 SFX buffering to audio-engine-neutral SHA-256-verified encoded bytes preserving `gain 0.0..2.0` for Phase 6 mixer selection; clarified Phase 4 read-only ratings (submission deferred to Phase 8). |
| 2.3.0 | 2026-11-30 | Approved Phase 4 & Phase 5 architectural amendment (`plan_361abb9a.md`): replaced full-file RAM narration buffering with ephemeral `cacheDir/story_sessions/{sessionId}/` temporary session bundles (`.part` staging, `StatFs` + ceiling checks, byte-count/SHA-256/magic-byte verification, atomic promotion, active-session `ConnectivityManager` pause/resume, Reader Entry Gate, and cleanup on close/cancel/fail/sign-out/startup); added Schema v1/v2/v3 compatibility + `schema/story-manifest-v3.schema.json` + honest `IntegrityCoverage` reporting; removed Room & `filesDir/story_bundles/` legacy classes; aligned Settings scope (EN/AR + RTL/LTR, Firestore reader defaults, inactive cache inspection/clear, confirmed sign-out, deferred Delete Account). |
| 2.4.0 | 2026-12-19 | Locked corrective audit decisions (Findings E–I): (1) Gate and `Ready` sessions cancel & clean up on connectivity loss while already-verified `Active` sessions may continue offline (no `PausedOffline`, no auto-restart on reconnect, new stories/downloads/network ops blocked offline); (2) `Ready -> Active` performs cancellation-aware `16 KiB` streaming SHA-256 re-verification with NOFOLLOW symlink safety (`DEFAULT_CONCURRENCY = 2`); (3) `UserPreferences.autoTurn` defaults to `false`, `"preferences"` omitted on initial profile creation and optional/non-strippable in `firestore.rules` (Phase 6 `updatePreferences` deferred); (4) story-bound `isValidProgressForStory` enforced on progress create/update; (5) root `admin.html` confirmed canonical Studio while legacy `admin_01653fc0.html` remains unmodified/deprecated with zero active PAT persistence/Bearer paths; Story Details retains single `Start Reading` CTA until Phase 6. |
| 2.5.0 | 2026-12-19 | Post-push residual hardening (Findings K–N, following Run #25 `50487329626` on `308af98`): (1) explicit fail-closed FS outcome types (`SymlinkInspectionResult`, `DirectoryListingResult`, `DirectorySizeResult`, `PartScanResult`, `hasMeasurementError`); (2) `ReaderEntryGateScreen` keeps prepared sessions in `Ready` (no premature `Active` promotion before Phase 6 Reader; UI title updated to `Session Ready & Verified`); (3) generation-fenced off-Main-thread `verifySessionFilesOnIo` used in Gate (once per session identity) and `StoryDetailsViewModel.startReading()`; (4) `SessionCleanupStatus` surfaced via non-blocking Library/Settings retry banners and unavailable storage labels without blocking close/sign-out; (5) fixed single-publisher policy confirmed (Multi-Admin removed from open decisions). |


