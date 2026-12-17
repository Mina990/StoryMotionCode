# STORYMOTION — PHASE 4 + PHASE 5
## Complete Implementation, Integration, Verification & Delivery Plan

**Target Android repository:** `Mina990/StoryMotionCode`  
**Target CDN repository:** `Mina990/storymotion-cdn`  
**Android application ID:** `com.storymotion.app`  
**Firebase Project:** `storymotion-1d8cb`  
**Firestore Database:** `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3`

---

# 1. YOUR ROLE AND MISSION

Act as the senior Android architect, Jetpack Compose engineer, Firebase engineer, application security engineer, QA engineer, and technical auditor responsible for delivering StoryMotion Phase 4 and Phase 5.

Your task is to implement the next two phases as one coherent, integrated product milestone:

- **Phase 4 — Library, Discovery, Story Details, Settings, and User Experience.**
- **Phase 5 — Online Catalog Integration, Manifest Validation, Temporary Story Download, Asset Integrity, and Reader-Ready Session Preparation.**

This is an implementation task, not merely a documentation exercise.

However, implementation must begin with a complete audit of the actual current workspace, Git state, source code, existing specification, and previous completed work.

Do not assume that a feature is complete because a class, function, screen, or test exists.

Do not replace working architecture without evidence.

Do not introduce new features, dependencies, services, or architectural decisions that conflict with the owner's approved requirements.

The final result must be a working Android application in which a real user can:

1. Sign in.
2. Browse a real online story catalog.
3. Discover stories through categories, search, sorting, and curated sections.
4. Open a real Story Details screen.
5. Start a story.
6. Wait for the complete story bundle to download and pass integrity verification.
7. Enter the reader only after all required files have been verified.
8. Close the story and have its temporary files cleaned up.

The reader engine and its visual book experience belong to later phases. Do not prematurely implement Phase 6 or Phase 7.

---

# 2. NON-NEGOTIABLE PRODUCT DECISIONS

These decisions are authoritative unless the owner explicitly changes them.

## 2.1 Online-only application

StoryMotion is an online-only application.

- An active internet connection is required for the application to function.
- Stories must not be playable offline.
- Do not introduce offline reading.
- Do not introduce persistent offline downloads.
- Do not save complete story bundles as permanent local content.
- Do not use a local database as a permanent story-media store.
- Do not treat a previously downloaded story as an offline entitlement.

Temporary files may exist only for the active story session.

## 2.2 Full story download before Reader entry

The approved behavior is:

**The entire story bundle must be downloaded and verified before opening the Reader.**

Do not replace this with current-page-only downloads, progressive partial downloads, or current-page-plus-next-page preloading.

The expected flow is:

`Story Details → Start Reading → Download Preparation → Verification → Reader Entry`

The Reader must not open while required story assets are still downloading.

## 2.3 Temporary storage architecture

Use:

- App-private `cacheDir`.
- A unique directory for each active story session.
- Bounded RAM for decoded images, audio buffers, and playback resources.
- Disk-backed temporary media files.

A suitable directory structure is:

`cacheDir/story_sessions/{sessionId}/`

Never use the following for persistent story media:

- `filesDir`
- External storage
- Public Downloads
- Persistent Room entities containing story media
- A permanent offline story library
- An application-managed durable story cache

The operating system may clear cache files. The application must detect missing files and handle recovery safely.

## 2.4 Technology choice for lists

The application uses Jetpack Compose.

Use `LazyColumn` for vertically scrolling lists.

`RecyclerView` is NOT a mandatory technology requirement.

However, the functional performance characteristics traditionally expected from RecyclerView are mandatory:

- Lazy item composition.
- Stable item keys.
- Efficient state updates.
- Smooth scrolling.
- Proper image loading and disposal.
- Correct scroll-state preservation.
- Efficient handling of large catalogs.
- No unnecessary recomposition of the entire list.
- No UI-thread blocking.
- No duplicate network requests caused by recomposition.

Do not add RecyclerView merely to satisfy a literal technology choice.

Do not assume that using LazyColumn automatically guarantees performance. Prove that the implementation meets the requirements.

---

# 3. PROJECT IDENTITY AND SECURITY BASELINE

Verify these values against the actual workspace before using them.

| Item | Required value |
|---|---|
| Android repository | `Mina990/StoryMotionCode` |
| CDN repository | `Mina990/storymotion-cdn` |
| Application ID | `com.storymotion.app` |
| Firebase Project ID | `storymotion-1d8cb` |
| Firestore database | `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3` |
| Authorized publisher UID | `<CONFIGURED_PUBLISHER_UID>` |
| Authorized publisher email | `<CONFIGURED_PUBLISHER_EMAIL>` |
| Required email verification | `email_verified == true` |

The authorized publisher identity must remain consistent with the previously approved security policy:

- Fixed UID.
- Matching verified email claim.
- No email-only authorization.
- No client-controlled admin flag.
- No weakening of Firestore Security Rules.

The `/admins/{uid}` document may remain an operational diagnostic if appropriate, but it must not contradict the authoritative authorization policy.

Ordinary users may read published stories only.

Ordinary users may not edit shared story metadata, story content, or CDN assets.

Their own favorites and reading progress remain private and user-owned.

Rating operations must follow the existing validated rating model. Do not introduce arbitrary client writes to shared rating aggregates.

Do not change publisher authorization while implementing Phase 4 or Phase 5.

---

# 4. FIRST TASK — COMPLETE WORKSPACE AUDIT

Before modifying any code, inspect the actual local workspace.

Do not rely exclusively on GitHub source because the local workspace may contain newer uncommitted work.

## 4.1 Inspect Git state

Report:

- Current directory.
- Current branch.
- Current commit SHA.
- `git status --short`.
- `git log` for recent commits.
- Remote configuration.
- Whether the workspace has uncommitted changes.
- Whether local commits differ from the GitHub default branch.
- Whether any files are ignored or untracked.

Inspect the relationship between the current workspace and the previously reviewed baseline.

Previously identified GitHub baseline:

`2adc09292d1ddeb7862d0d5984e2928117a4f413`

Previously observed newer GitHub commit:

`39b15bba4774b714590e90e5df09ddd54b556d64`

These are historical reference points. Re-check the actual current branch and repository before relying on either SHA.

Do not reset, clean, rebase, overwrite, or discard local work.

Do not force-push.

Do not automatically synchronize the local workspace with GitHub.

If the local workspace cannot be inspected, report that limitation and request the required information rather than pretending it was inspected.

## 4.2 Inspect the complete Android implementation

Inspect at minimum:

- `MainActivity.kt`
- Authentication and session management.
- Navigation implementation.
- `FoundationHomeScreen.kt`
- `FirestoreModels.kt`
- `StoryRepository.kt`
- Existing catalog models.
- Existing story models.
- Existing image-loading implementation.
- Existing Firebase initialization.
- Existing Room database.
- `LocalBundleRepository`.
- Existing DAO and entity classes.
- Existing temporary file handling.
- Existing download-related code.
- Existing settings implementation, if any.
- Gradle configuration.
- Manifest and permissions.
- ProGuard/R8 configuration.
- Existing tests.

Search the entire repository for:

- `filesDir`
- `cacheDir`
- `LocalBundleRepository`
- Room entities and DAOs
- Story bundle paths
- Manifest parsing
- SHA-256 verification
- Image loading
- Story navigation
- Download functions
- Persistent story storage
- Legacy local bundle functionality

## 4.3 Inspect CDN and Studio implementation

Inspect:

- Story Schema v1 and v2.
- JSON Schema validators.
- Manifest examples.
- Story asset structures.
- Publishing workflow.
- CDN URL construction.
- SHA-256 validation.
- Existing SFX model.
- Existing narration model.
- Studio publishing and validation tests.

Do not assume that Android, Studio, and CDN are synchronized.

## 4.4 Produce a gap analysis

Create a table containing:

| Feature | Existing implementation | Actual status | Required action |
|---|---|---|---|
| Authentication | Evidence from source | Complete / Partial / Missing | Action |
| Library | Evidence from source | Complete / Partial / Missing | Action |
| Story cards | Evidence from source | Complete / Partial / Missing | Action |
| Story Details | Evidence from source | Complete / Partial / Missing | Action |
| Settings | Evidence from source | Complete / Partial / Missing | Action |
| Catalog integration | Evidence from source | Complete / Partial / Missing | Action |
| Manifest validation | Evidence from source | Complete / Partial / Missing | Action |
| Temporary downloads | Evidence from source | Complete / Partial / Missing | Action |
| Integrity verification | Evidence from source | Complete / Partial / Missing | Action |
| Session cleanup | Evidence from source | Complete / Partial / Missing | Action |

Distinguish between:

- Implemented and tested.
- Implemented but not tested.
- Partially implemented.
- Present but not connected to the application.
- Missing.
- Blocked by an unresolved requirement.

Do not report a feature as complete based only on the existence of source files.

---

# 5. PHASE 4 — LIBRARY AND DISCOVERY EXPERIENCE

## 5.1 Visual direction

Implement the approved StoryMotion visual identity.

The application should feel like a premium digital story library, not a generic administrative dashboard.

Use:

- Dark visual foundation.
- Warm gold accents.
- Elegant typography.
- Clear visual hierarchy.
- High-quality portrait story covers.
- Rounded cards.
- Consistent spacing.
- Carefully controlled visual density.
- Smooth transitions.
- Appropriate empty, loading, and error states.

Use the owner's original visual reference images as the primary design reference.

Do not substitute unrelated mockups or generic UI templates.

If the original reference images are unavailable in the workspace, report that limitation. Do not claim exact visual matching without comparing against the actual references.

The cover aspect ratio should be approximately `0.70` (width divided by height).

Use real CDN cover images.

Do not create fake story covers or hardcoded production stories.

## 5.2 Application navigation

Implement a coherent navigation flow:

`Authentication → Library → Story Details → Download Preparation → Reader Entry`

Settings must be accessible from the Library/account interface.

Do not introduce a permanent bottom navigation bar.

Preserve the approved navigation identity and avoid redesigning unrelated authentication screens.

Use a clear and maintainable navigation architecture consistent with the existing application.

## 5.3 Library screen

The Library must display real published stories from Firestore.

It must support:

- Featured or prominent story section, if supported by actual catalog data.
- Recently Added.
- Top Rated.
- Dynamic categories.
- Search.
- Sorting.
- Favorites access, if supported by the existing user-data model.
- Clear loading states.
- Empty catalog state.
- Network error state.
- Retry behavior.

Do not hardcode example stories.

Do not invent metadata.

If the catalog is empty, display a proper empty state rather than fake content.

## 5.4 Story cards

Each card must use actual story metadata.

Display, where available:

- Real cover.
- Title.
- Category.
- Language.
- Rating.
- Rating count.
- New indicator where its actual semantics are satisfied.

Cards must be tappable.

Tapping a story card must open the corresponding Story Details screen.

Do not use an unrelated user avatar or placeholder image as a story cover.

Use stable story IDs as LazyColumn item keys.

Avoid using list positions as stable keys.

Ensure that updating one story does not cause unrelated cards to display incorrect state.

## 5.5 Recently Added

Sort using actual publication or creation timestamps, according to the approved data model.

Do not use:

- Alphabetical order.
- Local device time.
- Arbitrary list order.
- A hardcoded featured list.

Handle missing or invalid timestamps deterministically.

## 5.6 Top Rated

Use actual rating aggregates.

A story with `ratingCount <= 0` must be considered unrated.

Unrated stories must not appear as top-rated stories.

Do not confuse:

- New stories.
- Recently added stories.
- Top-rated stories.
- Unrated stories.

Use a stable sorting policy for ties.

Do not create artificial ratings or rating counts.

## 5.7 Dynamic categories

Categories must come from actual catalog metadata.

Do not hardcode the available categories as a permanent list.

Handle:

- Empty category.
- Unknown category.
- Duplicate categories.
- Category changes after catalog refresh.
- Localization where supported.

## 5.8 Search

Implement real search against the available catalog data.

Search should support relevant fields such as:

- Story title.
- Author, if available.
- Category, if appropriate.
- Other explicitly approved searchable metadata.

Requirements:

- Debounce input when necessary.
- Do not send a new network request on every keystroke unnecessarily.
- Preserve search text when returning from Story Details.
- Handle no-results state.
- Handle clearing the query.
- Avoid stale results overwriting newer results.
- Avoid blocking the UI.

Do not pretend a local-only search is a server-side search if the actual implementation is local.

Document the actual search strategy and its limitations.

## 5.9 Sorting

Support the approved sorting options:

- Newest.
- Oldest.
- Highest rating.
- Page count.
- Title.

Handle missing values deterministically.

Ensure that sorting does not break the currently selected category or search query.

## 5.10 Story Details screen

Implement a real Story Details screen.

It must display actual metadata where available:

- Cover.
- Title.
- Category.
- Language.
- Synopsis.
- Author, if available.
- Page count.
- Rating and rating count.
- Publication information, if available.

Do not invent missing metadata.

The screen must contain a clear Start Reading action.

Before starting a story, validate that the story is published and that its manifest and required metadata are valid.

Invalid or incomplete stories must not proceed to download or Reader entry.

The Details screen must provide appropriate loading, retry, unavailable, and error states.

## 5.11 Favorites

Implement favorites using the existing approved user-data model.

Requirements:

- A user can add or remove their own favorite.
- Favorites are scoped to the authenticated user's UID.
- Another user cannot access or modify those records.
- Favorites do not modify shared story metadata.
- UI state remains consistent after network failures.
- Do not create duplicate favorite records.

Do not weaken Firestore Rules to support favorites.

## 5.12 Settings screen — mandatory

Settings must be implemented as a real screen, not omitted.

Include only functional settings.

Expected sections:

### Account

- Signed-in account information.
- Email.
- Sign-out action.
- Appropriate confirmation before signing out.

### Language

- Arabic and English, if both are supported by the current localization architecture.
- Correct RTL/LTR behavior.
- No mixed or broken directionality.

### Audio preferences

Prepare the settings structure for the later Reader phase.

Do not add fake audio controls that have no effect.

### Sound effects preferences

Expose only options that can be implemented and persisted correctly.

### Reading preferences

Only include preferences supported by the approved product design.

### Application information

- Application name.
- Version.
- Privacy policy.
- Terms of use.
- About information.

### Session and temporary storage

If useful, display meaningful temporary-session information.

Do not expose misleading persistent story storage statistics.

### Sign-out

Sign-out must:

- End the authenticated session.
- Cancel active story downloads.
- Clean temporary story-session files.
- Release associated resources.
- Return to the appropriate authentication screen.

Do not delete unrelated user data.

## 5.13 Library state preservation

Preserve:

- Scroll position.
- Search query.
- Selected category.
- Selected sorting mode.
- Relevant UI state.

Returning from Story Details must not unexpectedly reset the Library.

Configuration changes must not restart the entire Library experience.

Use appropriate state holders and lifecycle-aware collection.

---

# 6. PHASE 5 — ONLINE CATALOG AND STORY DELIVERY

## 6.1 Firestore catalog integration

Use the intended Firebase project and named Firestore database.

Do not silently switch to the default Firestore database.

Ordinary reader queries must return published stories only.

The Android reader must not query drafts or unpublished content.

Preserve the approved authorization model.

Handle:

- Empty catalog.
- Network failure.
- Permission denied.
- Invalid records.
- Missing fields.
- Unsupported schema versions.
- Duplicate or malformed records.

Do not silently convert invalid records into valid stories.

## 6.2 Catalog model validation

Create a clear boundary between Firestore catalog metadata and CDN manifest data.

Do not treat the Firestore story document as proof that the corresponding CDN story is valid.

A story must pass all required checks before it becomes readable.

Validate:

- Story ID.
- Publication status.
- Manifest URL.
- Version.
- Supported schema version.
- Required metadata.
- Page count.
- Asset references.
- Required media metadata.

Do not trust arbitrary URLs or file paths received from remote data.

Reject malformed or unsupported references safely.

## 6.3 Schema compatibility

Existing published CDN bundles `v001` and `v002` are immutable.

Do not modify them in place.

The current reviewed Schema v2 has incomplete per-asset integrity metadata:

- Narration has a SHA-256 and size.
- SFX has a SHA-256 but lacks a size field.
- Page images do not consistently have SHA-256 and size metadata.

This is insufficient to claim integrity verification for every downloaded asset.

Design a backward-compatible solution for future story bundles.

Prefer a new schema version or a clearly versioned optional integrity descriptor that covers every required asset.

The exact schema change must be justified and documented.

The solution must support:

- Existing valid v1 bundles.
- Existing valid v2 bundles.
- New bundles with complete integrity metadata.

Do not silently reinterpret legacy bundles as the new schema.

Do not make v001 or v002 mutable.

Do not publish a new CDN version without explicit owner approval.

## 6.4 Required asset integrity metadata

For new bundles, define and validate the integrity metadata for every required asset.

At minimum:

- Cover image.
- Page primary images.
- Page secondary images, where present.
- Narration file.
- SFX files.
- Any other required story media.

The integrity descriptor must include appropriate:

- Expected file size.
- SHA-256.
- MIME type or format validation where applicable.
- Asset role and reference.

Reject incomplete integrity metadata for new bundles where the new schema requires it.

Do not claim a file is verified merely because it downloaded successfully.

## 6.5 Full story download workflow

When the user presses Start Reading:

1. Confirm that internet connectivity is available.
2. Confirm that the authenticated session is valid.
3. Validate story publication status.
4. Fetch and validate the manifest.
5. Validate the supported schema version.
6. Validate every required asset reference.
7. Calculate the total expected download size.
8. Check available cache storage before beginning.
9. Create a unique temporary session directory.
10. Download every required asset.
11. Store downloads as temporary `.part` files.
12. Validate expected byte counts.
13. Calculate and verify SHA-256 for each asset when metadata is available.
14. Validate actual file format and content where appropriate.
15. Atomically promote verified `.part` files to their final session filenames.
16. Verify that every required asset is present.
17. Mark the session READY only after all required assets pass validation.
18. Only then allow Reader entry.

The Reader must never receive a partially prepared story session.

Do not render incomplete images progressively.

Do not allow an asset to be displayed before its required validation is complete.

## 6.6 Download manager

Implement a dedicated, testable download/session component.

It should support:

- Progress reporting.
- Cancellation.
- Retry.
- Bounded concurrency.
- Timeouts.
- Network failure handling.
- Storage failure handling.
- Duplicate request prevention.
- Session ownership.
- Cleanup.

Progress must represent actual downloaded bytes, not an arbitrary percentage.

Prevent two simultaneous requests from downloading the same story into conflicting session directories.

Use a bounded download concurrency policy.

Do not download every asset concurrently without limits.

Do not block the main thread.

## 6.7 Storage and memory management

Before downloading:

- Calculate required bytes.
- Check available cache space.
- Apply reasonable per-asset and per-story limits.
- Handle insufficient storage gracefully.

During the session:

- Keep media files on disk.
- Use bounded RAM.
- Avoid loading the entire narration file into memory.
- Use disk-backed audio playback where supported.
- Decode images efficiently.
- Avoid retaining unnecessary decoded bitmaps.

Do not introduce unbounded caches.

Do not assume that Android will always preserve cache files during an active session.

## 6.8 Narration handling

The existing v002 narration model contains a complete narration file with one SHA-256.

For that model:

- Download the complete narration file.
- Verify the complete file.
- Keep it in temporary session storage.
- Use disk-backed playback with bounded buffers.
- Do not load the entire narration into RAM.

Do not claim individual audio segments have independent integrity verification when the manifest only provides one whole-file hash.

If segment-based narration becomes necessary, propose a compatible future schema and publisher change separately.

Do not silently change the current narration format.

## 6.9 SFX handling

Preserve the previously implemented hybrid SFX model and its existing scheduling behavior.

Inspect the current implementation before changing it.

Do not replace or regress:

- Existing SFX timing.
- Preloaded look-ahead scheduling.
- Timing provenance verification.
- SHA-256 verification.

Phase 5 must prepare and verify required SFX assets correctly.

Do not implement a new audio engine in this phase.

## 6.10 Network interruption behavior

StoryMotion is online-only.

The application must not continue to offer offline reading merely because temporary files remain on disk.

Implement a clear policy for connectivity loss:

- Detect loss of required connectivity.
- Prevent a new Reader session from opening while offline.
- During an active session, follow the explicitly approved online-only behavior.
- Do not claim that a public CDN URL provides DRM or cryptographic entitlement enforcement.

If the existing product specification does not define the exact active-session interruption behavior, document the proposed behavior and obtain owner approval before implementing a materially different policy.

Do not pretend that a client-side connectivity check provides strong media protection.

## 6.11 Temporary session lifecycle

Temporary story files must be removed when:

- The user closes the story.
- The user navigates back before Reader entry.
- The user cancels preparation.
- Download fails permanently.
- Integrity validation fails.
- The user signs out.
- The session is explicitly terminated.

Also implement stale-session cleanup at application startup.

Handle:

- App process death.
- Application crash.
- Device restart.
- Cache eviction.
- Partial downloads.
- Interrupted atomic promotion.
- Multiple stale session directories.

Do not depend on the operating system to clean up the files.

Never delete a currently active session's files because another screen recomposed or the device rotated.

Use explicit session ownership and lifecycle management.

## 6.12 No persistent local story database

The current implementation may contain legacy components such as:

- `LocalBundleRepository`
- Room database entities.
- Room DAOs.
- `filesDir/story_bundles`.

Do not blindly delete them.

First identify every active call site and dependency.

Then migrate the application to the approved temporary session architecture.

Only remove legacy components after proving that:

- No active application path depends on them.
- No required user data is stored there.
- The replacement is functional.
- Tests cover the replacement.
- No unrelated functionality is lost.

Room may remain for unrelated legitimate application data if justified, but it must not be used to persist complete story media.

---

# 7. STORY CATALOG AND MANIFEST VALIDATION

Implement a clear validation pipeline.

A catalog item should be classified as one of:

- Valid supported schema v1.
- Valid supported schema v2.
- Valid new schema version.
- Legacy/incomplete record.
- Unsupported schema.
- Invalid manifest.
- Invalid asset metadata.

Do not silently treat every record as a valid story.

Do not allow invalid records to enter the Reader.

Use actionable error messages for the user and detailed safe diagnostics for developers.

Do not expose tokens or secrets in logs.

Use structured validation errors that identify the failing story and asset without exposing sensitive information.

---

# 8. AGE ELIGIBILITY AND ADS — DO NOT IMPLEMENT IN THIS MILESTONE

Age eligibility and AdMob treatment belong to Phase 6.

Preserve the approved future requirements without prematurely implementing them here.

The future model requires:

- Minimum app age 16.
- Age group `TEEN_16_17` or `ADULT_18_PLUS`.
- Unknown age must never be treated as adult.
- First authenticated sign-in must require age declaration before library access or any ad request.
- Persist the age group rather than full date of birth where possible.
- Client-side code must not be able to upgrade a user to adult status.
- AdMob initialization must respect the verified age group and applicable consent/privacy requirements.

Phase 4 and Phase 5 must not introduce an ad request before the approved Phase 6 age gate exists.

Do not create a temporary bypass.

Do not implement AdMob in this task.

Do not implement 18+ story entitlement enforcement here.

Public GitHub Raw/CDN URLs must not be described as protected adult-content delivery.

Document this as a Phase 6 dependency.

---

# 9. READER AND ROTATION — PREPARE, DO NOT IMPLEMENT

The actual Reader experience belongs to Phase 6 and Phase 7.

Do not implement the full reader UI now.

However, Phase 5 must produce a clean, verified, session-based interface that the future Reader can consume.

The session interface should expose only verified assets and validated metadata.

Avoid coupling the download manager directly to Compose UI.

Prepare for future requirements:

- Portrait phone: single-page reading.
- Landscape phone: two-page spread.
- Tablet portrait: two-page spread.
- Tablet landscape: two-page spread.
- RTL/LTR support.
- Exact reading-position preservation on rotation.
- Exact audio-position preservation.
- Narration and highlight synchronization.
- No unnecessary redownload during configuration changes.

Do not implement page-turn animations or the final reader UI in Phase 5.

---

# 10. PERFORMANCE AND QUALITY REQUIREMENTS

## 10.1 Compose performance

For every LazyColumn:

- Use stable keys.
- Use immutable or stable UI models where appropriate.
- Avoid expensive work inside composable functions.
- Avoid network calls directly from composables.
- Avoid repeated image requests.
- Preserve scroll state.
- Avoid unnecessary recomposition.
- Use lifecycle-aware state collection.
- Avoid main-thread disk I/O.
- Avoid main-thread JSON parsing for large payloads.

## 10.2 Image loading

Use a suitable image-loading solution already present in the project if it meets requirements.

Do not add a paid dependency.

Ensure:

- Correct cover aspect ratio.
- Placeholder state.
- Error state.
- Efficient image sizing.
- Memory-aware decoding.
- Proper cancellation when items leave the composition.
- No repeated downloads due to recomposition.
- No use of a user avatar as a story cover.

## 10.3 Large catalog testing

Test with a sufficiently large generated catalog.

Verify:

- Smooth scrolling.
- Stable item identity.
- Correct sorting.
- Correct search results.
- Correct category filtering.
- No duplicated requests.
- No incorrect image reuse.
- No state leakage between cards.
- No excessive memory growth.

Do not use a tiny test catalog as proof of scalability.

---

# 11. ERROR HANDLING AND USER EXPERIENCE

Every major operation must have an explicit UI state.

At minimum:

- Initial loading.
- Refreshing.
- Empty catalog.
- No search results.
- Network unavailable.
- Permission denied.
- Invalid story metadata.
- Unsupported manifest version.
- Downloading.
- Download paused or interrupted.
- Retry available.
- Insufficient storage.
- Integrity verification failed.
- Story ready.
- Session cleanup.

Avoid generic error messages for every failure.

Do not show a false success state.

Do not enter the Reader after a failed integrity check.

Do not silently retry forever.

Provide cancellation when the operation is cancellable.

---

# 12. TESTING REQUIREMENTS

Testing must cover both isolated components and end-to-end application behavior.

## 12.1 Existing tests

First inspect the existing test suite and preserve all passing tests.

Do not remove tests merely because they expose a regression.

Do not change expected results simply to make tests pass.

## 12.2 Phase 4 tests

Test:

- Library loading.
- Empty state.
- Error state.
- Retry.
- Story card navigation.
- Correct cover binding.
- Story Details rendering.
- Search.
- Category filtering.
- Sorting.
- Recently Added.
- Top Rated.
- Unrated exclusion.
- Favorites.
- Settings navigation.
- Sign-out confirmation.
- Scroll-state preservation.
- Search-state preservation.
- Configuration changes.

## 12.3 Phase 5 tests

Test:

- Published story query.
- Draft exclusion.
- Manifest parsing.
- Schema v1 compatibility.
- Schema v2 compatibility.
- New schema validation.
- Unsupported schema rejection.
- Missing manifest URL.
- Invalid URL.
- Invalid asset path.
- Missing required asset.
- Invalid byte count.
- SHA-256 mismatch.
- Truncated download.
- Invalid file format.
- Storage exhaustion.
- Download cancellation.
- Retry.
- Network interruption.
- Duplicate download prevention.
- Session ownership.
- Atomic promotion.
- Reader blocked before READY.
- Reader allowed only after READY.
- Cleanup after normal close.
- Cleanup after failure.
- Cleanup after cancellation.
- Cleanup after sign-out.
- Stale session cleanup after process restart.
- Missing cache file detection.

## 12.4 Security tests

Preserve and run the existing Firestore Rules tests.

Verify that:

- Ordinary users read published stories only.
- Ordinary users cannot read drafts.
- Ordinary users cannot edit shared story metadata.
- Ordinary users cannot modify CDN assets.
- Users can only access their own favorites.
- Users can only access their own progress.
- No cross-user access is possible.
- Publisher authorization remains unchanged.

Do not deploy production rules.

## 12.5 End-to-end tests

Use a valid test story and test CDN assets.

Demonstrate the complete flow:

`Sign In → Library → Story Details → Start Reading → Full Download → Integrity Verification → READY`

Then demonstrate:

`Close Story → Temporary Session Cleanup`

The test must use actual valid manifests and assets, not fabricated success responses.

If a valid test story is unavailable, identify the exact missing dependency. Do not publish a story to production without approval.

---

# 13. VISUAL VERIFICATION — MANDATORY

Provide actual Android emulator screenshots from the implemented application.

Do not provide only Figma designs, generated mockups, or descriptions.

Required screenshots:

1. Library initial screen.
2. Library with actual story covers.
3. Category selection.
4. Search results.
5. Recently Added.
6. Top Rated.
7. Story Details.
8. Settings.
9. Download preparation screen.
10. Download progress.
11. Verification success / READY state.
12. Empty catalog.
13. Network error.
14. Invalid story or manifest error.
15. Search with no results.

Use actual test data and actual CDN images.

If the original design references are available, compare the emulator screenshots against them.

Report visible differences.

Do not claim exact visual fidelity without evidence.

---

# 14. IMPLEMENTATION ORDER

Implement the milestone in controlled stages.

## Stage A — Audit and reconciliation

- Inspect workspace.
- Inspect Git.
- Inspect architecture.
- Inspect existing tests.
- Inspect specification.
- Identify conflicts.
- Produce gap analysis.
- Identify blockers.

Do not modify code until this audit is complete.

## Stage B — Phase 4 foundation

- Navigation.
- Library screen.
- Real story cards.
- Story Details.
- Search.
- Categories.
- Sorting.
- Recently Added.
- Top Rated.
- Favorites.
- Settings.
- State preservation.

Verify the entire Phase 4 experience before proceeding.

## Stage C — Phase 5 architecture

- Catalog model.
- Manifest models.
- Schema compatibility.
- Integrity descriptor.
- Download/session manager.
- Temporary storage.
- Validation pipeline.
- Cancellation and retry.
- Cleanup lifecycle.

## Stage D — Phase 5 integration

Connect:

`Library → Story Details → Download Manager → Validated Session → Reader Entry Gate`

Do not build the final Reader UI.

The Reader Entry Gate may initially route to an explicitly marked temporary integration screen if necessary, but it must prove that only a READY session can be entered. Do not present a placeholder as the completed Reader.

## Stage E — Regression and verification

- Run all existing tests.
- Run all new tests.
- Run build variants.
- Run emulator tests.
- Inspect logs.
- Inspect memory behavior.
- Verify temporary file cleanup.
- Capture screenshots.
- Fix regressions.

## Stage F — Delivery

Deliver separate commits for Phase 4 and Phase 5, only after the respective acceptance criteria pass.

Do not combine both phases into one unreviewable commit.

---

# 15. GIT AND CHANGE SAFETY

Before making changes:

- Inspect secrets and credentials.
- Inspect `.gitignore`.
- Ensure generated files and local configuration secrets are excluded.
- Preserve existing local changes.
- Do not overwrite uncommitted work.
- Do not reset or clean the workspace.
- Do not rebase without explicit approval.
- Do not force-push.
- Do not push to any remote.

Create a Phase 4 commit only after Phase 4 tests pass.

Create a Phase 5 commit only after Phase 5 tests pass.

If mandatory tests fail:

- Do not create a misleading completion commit.
- Report the failures.
- Identify the affected components.
- Preserve the workspace for review.

For each commit report:

- Commit SHA.
- Commit message.
- Files changed.
- Tests executed.
- Test results.
- Git status after commit.

The owner must review the results before any remote push.

---

# 16. STRICTLY PROHIBITED ACTIONS

Do not:

1. Deploy Firebase production Rules.
2. Write, modify, or delete production Firestore records.
3. Publish, replace, or delete CDN story assets.
4. Modify immutable v001/v002 story bundles.
5. Change Firebase project or named database.
6. Change publisher authorization.
7. Introduce paid services or paid dependencies.
8. Introduce subscriptions, purchases, or IAP.
9. Implement offline reading.
10. Persist story media in filesDir or external storage.
11. Open Reader before full download and verification.
12. Introduce RecyclerView solely as a literal requirement.
13. Replace the approved Compose architecture without evidence.
14. Delete legacy code before checking its dependencies.
15. Remove existing functionality without approval.
16. Add fake story records or hardcoded production stories.
17. Add fake metadata, ratings, or categories.
18. Implement Phase 6 age/AdMob features prematurely.
19. Implement the full Phase 7 reader animation prematurely.
20. Claim a test passed unless it was actually executed and its result was observed.
21. Claim a complete workflow works based only on unit tests.
22. Claim that public CDN URLs provide DRM or strong access protection.

If a requirement cannot be completed safely without a new product decision, stop at that specific decision and present the owner with the conflict and recommended resolution.

Do not silently choose a materially different product behavior.

---

# 17. ACCEPTANCE CRITERIA

The milestone is complete only when all applicable criteria are met.

## Phase 4 acceptance

- Real Library screen is implemented.
- Real published catalog data is displayed.
- Real cover images are displayed.
- Story cards are interactive.
- Story Details works.
- Search works.
- Categories are dynamic.
- Sorting works.
- Recently Added uses real timestamps.
- Top Rated excludes unrated stories.
- Favorites work with correct ownership.
- Settings screen exists and works.
- No permanent bottom navigation bar is introduced.
- LazyColumn performance requirements are met.
- Library state is preserved.
- Emulator screenshots are supplied.
- Phase 4 tests pass.

## Phase 5 acceptance

- Catalog integration works.
- Manifest validation works.
- Supported legacy versions remain compatible.
- New integrity metadata is validated.
- All required story assets download before Reader entry.
- Every required downloaded asset is verified according to its supported schema.
- Temporary files are stored only in cacheDir.
- No persistent story media is created.
- Downloads support cancellation and retry.
- Storage limits are handled.
- Session ownership is correct.
- Reader entry is blocked until READY.
- Session cleanup works.
- Stale-session cleanup works.
- Network interruption is handled according to the approved online-only policy.
- Phase 5 tests pass.
- End-to-end evidence is supplied.

## Overall acceptance

- No existing approved functionality has regressed.
- No unauthorized production changes have occurred.
- No secrets have been committed.
- Git history is clear.
- Separate Phase 4 and Phase 5 commits exist.
- Build and tests are verified.
- Actual emulator screenshots are supplied.
- Documentation matches the implemented behavior.

Do not use a percentage-complete estimate as a substitute for these acceptance criteria.

---

# 18. FINAL REPORT FORMAT

At completion, provide a detailed report in Arabic.

Use this structure:

## A. Executive summary

Explain what was actually completed.

## B. Before-and-after architecture

Show the old architecture and the final architecture.

## C. Phase 4 implementation

For every feature, provide:

- Files changed.
- Actual implementation.
- Test evidence.
- Screenshot evidence.
- Known limitations.

## D. Phase 5 implementation

Explain:

- Catalog flow.
- Manifest validation.
- Schema compatibility.
- Integrity verification.
- Download architecture.
- Temporary storage.
- Session lifecycle.
- Cleanup.
- Reader entry gate.

## E. Legacy architecture migration

Explain what happened to:

- LocalBundleRepository.
- Room.
- Old story storage.
- Legacy file paths.

Identify what was retained and why.

## F. Testing report

Provide the exact test commands and observed results.

Distinguish:

- Passed.
- Failed.
- Skipped.
- Not executed.

Never label skipped tests as passed.

## G. Visual verification

Provide the actual emulator screenshots and explain any remaining visual differences.

## H. Security review

Confirm that publisher authorization and ordinary-user permissions were preserved.

List anything that could not be independently verified.

## I. Git report

Provide:

- Branch.
- Before/after SHAs.
- Phase 4 commit SHA.
- Phase 5 commit SHA.
- Git status.
- Remote push status.

## J. Outstanding issues

List unresolved issues, dependencies, and risks.

## K. Phase 6 readiness

Explain whether the output of Phase 5 is technically ready for the future Reader Engine and Age/AdMob work.

Do not start Phase 6.

---

# 19. FINAL EXECUTION INSTRUCTION

Begin with Stage A: complete audit and reconciliation.

Do not rush into coding.

Do not assume the specification is internally consistent merely because it exists.

Resolve contradictions between the current source code, approved decisions, and documentation.

If the audit identifies a material conflict that changes the product behavior, present it to the owner before implementation.

Once the audit is complete and there are no unresolved owner decisions, implement Phase 4 and Phase 5 in the specified order.

The objective is not merely to produce code that compiles.

The objective is to deliver a coherent, secure, testable, visually verified StoryMotion application whose real user journey works from the Library through complete story preparation and verified Reader entry.

**Preserve all approved work. Verify every claim. Do not invent completion.**