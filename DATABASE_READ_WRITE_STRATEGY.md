# StoryMotion Database Read/Write Strategy (Cloud Firestore)

**Target Project & Database:** Project `storymotion-1d8cb`, named Firestore database `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3` (`res/values/firebase_applet_config.xml`).  
**Authentication Gate:** All Firestore reads/writes require signed-in Firebase Auth (`request.auth != null`). Anonymous auth is prohibited.

---

## 1. Collection Access & Cost-Control Patterns

| Collection / Path | Android Consumer | Read Strategy | Write Strategy | Read/Cost Cap |
|---|---|---|---|---|
| `/stories` | `StoryRepository.fetchPublishedCatalogPage` | Cursor-based paged `.get()` filtered by `isPublished == true` ordered by `FieldPath.documentId()`. | Read-only on Android (Admin Studio only via optimistic REST commits). | `pageSize = 18` per page; zero custom composite indexes required (`firestore.indexes.json` untouched on production). |
| `/stories/{storyId}` | `StoryRepository.observePublishedStory` | Single-document `.snapshots()` listener scoped to the active Story Details screen. | Reader rating aggregate (`ratingCount`, `ratingSum`, `averageRating`) updated ONLY atomically inside `submitRatingTransaction` / `deleteRatingTransaction` (Phase 6 UI deferred). | 1 document listener while Details screen is open. |
| `/users/{uid}` | `UserDataRepository.ensureUserProfileInitialized`, `observeUserProfile` | One-time `get()` + transaction check on sign-in; shared `WhileSubscribed(5_000L)` listener deduplicated per `uid`. | Owner transaction create on first sign-in (`createdAt`/`updatedAt` via `FieldValue.serverTimestamp()`). Omits `preferences` until Phase 6 reader controls are introduced; `firestore.rules` validates `preferences` strictly when present and blocks stripping it on update. | 1 document per user session. |
| `/users/{uid}/favorites` | `LibraryViewModel` (`UserDataRepository.observeFavorites`) | Shared `WhileSubscribed(5_000L)` listener `.limit(200)`. UI surfaces non-blocking notice (`isFavoritesCapped`) when count reaches 200. | Direct 1-doc `set`/`delete` via `toggleFavorite`. | Capped at `200` docs (`MAX_USER_SUBCOLLECTION_DOCS = 200L`). |
| `/users/{uid}/favorites/{storyId}` | `StoryDetailsViewModel` (`UserDataRepository.observeStoryFavorite`) | Direct single-document `.snapshots()` listener (works accurately even when user has `> 200` favorites). | `toggleFavorite` single-doc `set`/`delete`. | **1 document** regardless of collection size. |
| `/users/{uid}/progress` | `LibraryViewModel` (`UserDataRepository.fetchProgressSnapshotResult`) | **One-time** `.get().limit(200)` per session (NO live collection listener in Phase 4/5). Single-flight `Mutex` per `uid` prevents concurrent duplicate reads. | Phase 6 playback writes deferred; `saveProgress` validates inputs (`storyPageCount`, bounds) and updates both Firestore & `BoundedProgressSessionCache`. In `firestore.rules`, `isValidProgressForStory` evaluates `exists()`/`get()` on `/stories/{storyId}` (deduplicated to **1 story document read** per create or update). | Max `200` reads per session; served from `BoundedProgressSessionCache` across navigation unless `forceRefresh = true`; `+1` rule read per progress update/create. |
| `/users/{uid}/progress/{storyId}` | `StoryDetailsViewModel` (`UserDataRepository.fetchStoryProgressResult`) | Checks `BoundedProgressSessionCache` first: `Hit` -> `Found` (0 reads); `isComplete (< 200)` miss -> `NotFound` (0 reads); `isComplete == false` (`== 200`) or `forceRefresh = true` -> direct 1-doc `.get()`. | Upserts into `BoundedProgressSessionCache` on hit, evicts on `NotFound` after `forceRefresh`. | **0 reads** when cached & complete; **max 1 read** when capped (`200+`) or retried. |

---

## 2. Error Classification & Non-Destructive Cache Rules

1. **Missing vs. Failed Reads:** `StoryProgressResult` explicitly separates `Found(ReadingProgress)`, `NotFound` (confirmed absence from complete snapshot or `exists() == false` on single-doc lookup), and `LoadError(message, cause)`. Read errors NEVER silently render `"Not started yet"`.
2. **Library Snapshot Failures:** `LibraryViewModel` surfaces `progressSnapshotFailed = true` (`library_progress_error_banner` with `library_retry_progress_button`) and `favoritesLoadFailed = true` (`library_favorites_error_banner`) without wiping loaded catalog items.
3. **Pagination & Refresh Cancellation:** `LibraryViewModel` maintains active `Job` references (`initialOrRefreshJob`, `loadMoreJob`, `progressJob`) with `catalogEpoch` fencing and `pagingMutex` so `retryCatalog()` / `refreshCatalog()` cancels stale requests cleanly and `loadMore()` deduplicates concurrent calls.
4. **SharedFlow Error Recovery:** `sharedProfileResults` and `sharedFavoriteResults` remove the `userId` key on upstream error before emitting `Result.failure`, allowing retries to open a fresh Firestore subscription instead of replaying a dead error.

---

## 3. Resolved Product Decision (`autoTurn` & Deferred `preferences` — Finding E)

- **Decision (Locked):** `UserPreferences.autoTurn` defaults to `false` (`FirestoreModels.kt:55`), with `narrationVolume = 1.0`, `sfxEnabled = true`, and `textScale = 1.0`.
- `UserDataRepository.ensureUserProfileInitialized` **does not** write a `"preferences"` field on initial profile creation while Phase 6 reader preference controls remain deferred (and no `updatePreferences()` API is added yet).
- `firebase-blueprint.json` removes `"preferences"` from `UserProfile.required`, and `firestore.rules` makes `preferences` optional in `isValidUserProfile` while continuing to enforce strict schema validation (`isValidPreferences`) whenever present and blocking updates from stripping an existing `preferences` map.
- Missing `preferences` on existing or new user profiles safely fall back to the client defaults above without mutating stored user documents.
- **Verification & Deployment Note:** Rules behavior above is verified in local Firebase Emulators (`11/11` Rules, `18/18` Studio) and CI Run #25 (`308af98`, ID `50487329626`). Production `firestore.rules` deployment to `storymotion-1d8cb` remains untouched and pending explicit owner approval.

