# COPY-PASTE PROMPT — StoryMotion Consolidated Specification Amendment & Roadmap Reconciliation

**Prompt version:** 1.3.0  
**Date:** 29 November 2026  
**Target repository:** `Mina990/StoryMotionCode`  
**Target specification:** `public/assets/aistudio/StoryMotion-Technical-Specification_7fc01d07.md`  
**Related content repository:** `Mina990/storymotion-cdn`

---

## 0. Your Role and Primary Objective

Act as the senior Android/Firebase architect, application security reviewer, technical writer, and roadmap auditor for StoryMotion.

Your immediate assignment is to **audit and amend the existing StoryMotion Technical Product Specification in place**. Produce one coherent, internally consistent, implementation-ready specification that incorporates:

1. The Firestore/Studio remediation findings and security requirements documented in the owner's 29 November 2026 incident report.
2. The existing approved StoryMotion product vision, architecture, Story Schema v2, Studio workflow, security model, and original eight-phase roadmap.
3. The owner's latest explicit product decision: **stories must require an active internet connection; stories must not be playable offline; story manifests, narration, illustrations, and SFX must not be persistently stored on the reader's device.**
4. The required completion of the Android Library experience: real cover images, tappable story cards, a Story Details screen, and a clear path into online reading.
5. A precise reader authorization and data-ownership model: shared published story content is read-only for ordinary users; they may write only their own rating, reading progress, and favorites records under strict ownership and validation rules.
6. The owner's 2D-only animation constraint: do not introduce 3D transforms, perspective, or `rotateY` for book or page animations.

This is first a **specification reconciliation and amendment task**, not permission to rewrite the app, redesign the architecture from scratch, deploy production rules, or delete data. Inspect the implementation to make the specification accurate, then update the specification and any directly associated planning references only when explicitly required by the owner.

Do not claim that a feature, phase, test, deployment, or end-to-end workflow is complete merely because a relevant class, function, or test file exists.

---

## 1. Non-Negotiable Project Identity and Configuration

Use these exact project identifiers as the known baseline. Verify them against the repository and Firebase configuration; do not silently change them.

| Item | Required value |
|---|---|
| Android source repository | `https://github.com/Mina990/StoryMotionCode` |
| Story CDN/content repository | `https://github.com/Mina990/storymotion-cdn` |
| Firebase Project ID | `storymotion-1d8cb` |
| Firestore named Database ID | `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3` |
| Android `applicationId` | `com.storymotion.app` |
| Android namespace | `com.storymotion.app` |
| Minimum SDK | API 26 |
| Target SDK baseline in the reviewed project | API 36; re-check applicable Play policy before release |
| Sole currently authorized publisher email | `dr.developer.90@gmail.com` |
| Publisher Firebase Auth UID observed in the owner's tests | `PHA14vbeWyQHeUWPArrnNoDTBYq1` |
| Firebase CLI version observed during remediation | `15.37.0` |
| Local Studio | Existing standalone/local `admin.html` / StoryMotion Studio; it is not an Android WebView feature or a public hosted admin service |

The named Firestore database is intentional. Do not silently switch to `(default)`, create another database, or use a different Firebase project. The Android app and Studio must consistently target the project/database appropriate to their responsibilities.

The owner's previously inspected `firebase.json` mapping was equivalent to:

```json
{
  "firestore": [
    {
      "database": "ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3",
      "rules": "firestore.rules"
    }
  ],
  "emulators": {
    "firestore": { "host": "127.0.0.1", "port": 8085 },
    "ui": { "enabled": false }
  }
}
```

The corresponding Firestore REST documents endpoint observed in the Studio configuration was:

```text
https://firestore.googleapis.com/v1/projects/storymotion-1d8cb/databases/ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3/documents
```

Verify the current checked-in values before relying on this historical snapshot.

Do not expose, request, print, log, or commit any Firebase ID token, Google token, GitHub PAT, service-account key, private key, or other secret. The publisher email and UID above are configuration identifiers, not credentials.

---

## 2. Evidence-Based Incident Record — Preserve These Findings

Treat the following as owner-provided observed evidence. Preserve the distinction between what was verified and what remains unverified.

### 2.1 Firestore catalog incident

The local StoryMotion Studio successfully:

- Signed in with the authorized Google account.
- Checked the signed-in user's email and email-verification status.
- Refreshed and inspected Firebase ID token claims using `getIdTokenResult(user, true)`.
- Checked the `email` and `email_verified` claims.
- Read `/admins/PHA14vbeWyQHeUWPArrnNoDTBYq1` in the intended named Firestore database and compared the stored email with the authorized publisher email.

The original Firestore REST request using `GET /stories?pageSize=100` (the `listDocuments` path) returned `PERMISSION_DENIED: Missing or insufficient permissions` during the owner's test.

A published-only fallback query using `POST :runQuery` with `isPublished == true` succeeded but returned zero published story documents. This was not sufficient for an administrator because it did not expose drafts.

The owner used Firebase CLI through the Windows command shim because PowerShell's script policy blocked the `firebase.ps1` entry point. The commands used included `firebase.cmd --version` and `firebase.cmd login`; the reported CLI version was `15.37.0`. The owner also reported a successful targeted rules deployment using:

```powershell
firebase.cmd deploy --only firestore:ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3 --project storymotion-1d8cb
```

The CLI output reported successful rules compilation, upload, release, and `Deploy complete!`. This historical CLI result does not prove that the deployed rules currently match GitHub; verify the live and tracked copies independently.

The owner then changed the **local** `admin.html` primary admin catalog query to an unfiltered structured `runQuery` with a limit of 100, after admin verification. The relevant form was equivalent to:

```javascript
const queryResult = await firestoreRestRequest({
  operation: "LIST_STORIES_ADMIN_QUERY",
  path: ":runQuery",
  method: "POST",
  body: {
    structuredQuery: {
      from: [{ collectionId: "stories" }],
      limit: 100
    }
  }
});

docs = queryResult
  .filter(item => item && item.document && item.document.name)
  .map(item => decodeFirestoreDoc(item.document));
```

After correcting duplicate `try` blocks, stale references to `data.documents`, and a `data is not defined` JavaScript error by replacing the entire `window.loadPublishedStories` function, the local Studio logs confirmed successful publisher verification and successful loading of one catalog document.

That single document was `stories/admin_rules_probe`. It contained only:

```text
isPublished: false
```

It was a test/probe record, not a valid Story Schema v2 story. It had no valid `manifestUrl`, cover, title, or complete story metadata. Studio correctly failed to open it because the manifest URL was missing/invalid. The owner deleted the probe document. The Studio then showed the correct empty-catalog state:

```text
There are currently no stories registered in the catalog.
```

**Confirmed interpretation:** at the time of the test, the target named Firestore database contained no actual story documents in the `stories` collection after the probe record was removed. This does not prove that the GitHub CDN repository contains no historical or orphaned files.

### 2.2 What this incident does and does not prove

Confirmed by the owner's observed run:

- Publisher sign-in and the Studio's identity checks succeeded.
- The intended named database was selected in the tested Studio configuration and local `firebase.json`.
- The old `listDocuments` request was rejected in that test.
- The unfiltered admin `runQuery` succeeded in that local test and returned the probe document.
- The probe was not a valid story.
- The catalog-empty state after deleting the probe was correct.

Not established by that incident:

- A real story has not yet been proven to complete the full Studio → GitHub CDN → Firestore → Android publication/reading journey.
- The entire Node, Firestore Emulator, Studio, Android, or CI test suite has not been proven to pass merely from the catalog query result.
- The local `admin.html` fix was not proven to have been committed/merged into GitHub's default branch.
- The `firestore.rules` file in GitHub was not proven to match the rules currently deployed in Firebase Console.
- The CDN repository was not proven empty or fully audited for stale/orphaned bundles.
- A Rules Simulator `get` result does not prove that a collection `list` or query is authorized.

Never describe the catalog-read fix as completion of Stage 1, Phase 1, Phase 2, or release readiness.

### 2.3 Important source-of-truth drift observed at the time of the report

The owner's review found that the default GitHub branch did not match the successful local state:

| Area | Owner-tested/local or Console state | GitHub default-branch state observed at the time |
|---|---|---|
| `admin.html` catalog loading | Local file used unfiltered `:runQuery` for the verified admin catalog | Repository file still used the old `GET /stories?pageSize=100` path |
| `firestore.rules` admin check | Rules shown by the owner in Firebase Console used the fixed publisher UID plus verified email claims | Repository copy still used `exists()` / `get()` against `/admins/{uid}` |
| Studio authorization | UI checked token claims and the `/admins/{uid}` record | Must be aligned with whichever authorization source is formally approved |
| `firebase.json` | Local configuration mapped `firestore.rules` to the named database | The tracked rules/configuration must be verified against the production rules actually deployed |

Treat this as a **known historical drift to investigate**, not as proof that the files still have exactly the same contents now. Fetch the current files and inspect the current branch/commit before deciding what remains unresolved. Never assume local, GitHub, and Firebase Console are synchronized.

---

## 3. Required Reconciliation Before Any Specification Claims or Code Changes

Inspect the actual repository, branches, commit history, configuration files, and current Firebase-related source. Compare the following independently:

1. Current GitHub default-branch `admin.html`.
2. The local/owner-tested `admin.html` containing the successful unfiltered admin `runQuery`, if that local version is accessible. If it is not available to you, state that limitation; do not fabricate or claim to have recovered it.
3. Current GitHub `firestore.rules`.
4. Current Firebase Console deployed rules, if an authorized inspection path is available. If not, record that Console state could not be independently inspected and request owner-provided evidence rather than assuming.
5. Current `firebase.json` and its database-to-rules mapping.
6. Firestore rules tests and test fixtures.
7. Current Story Schema v2 JSON Schema, validator, publishing implementation, and Studio tests.
8. Android Firebase configuration and the `FirestoreModels.kt`, `StoryRepository.kt`, `FoundationHomeScreen.kt`, and related navigation/catalog files.
9. Current content repository structure and any relevant manifest/asset references.

Produce a source-of-truth matrix with the exact commit SHA or configuration evidence available for each source. Mark anything unavailable as **Not independently verified**.

Do not deploy Firestore rules, write to production Firestore, publish/delete CDN assets, or modify real story documents during this specification-amendment task. Production changes require a separate reviewed implementation task and explicit authorization.

### 3.1 Explicit owner request: review the changes made to solve the Admin catalog/book-recognition problem

The owner specifically requests that you **review and understand the existing changes before proposing further fixes**. This is not a request to blindly accept, revert, or rewrite them. Review all changes made in response to StoryMotion Studio failing to recognize, list, or open story records, including:

- Changes to `firestore.rules`, including the currently deployed rules and the tracked GitHub copy.
- Changes to Firebase configuration and Firebase Console setup, including the Firebase project, named Firestore database, database targeting, and relevant authentication/admin configuration.
- Changes to local and GitHub `admin.html`, especially the catalog loading implementation and the move from `listDocuments` (`GET /stories?pageSize=100`) to the admin-only unfiltered `runQuery` path.
- Changes to `firebase.json`, Rules deployment commands, Studio authorization checks, `/admins/{uid}` verification, and related automated tests/fixtures.

For every relevant change, explain: (1) the previous behavior/problem; (2) what changed and where (local file, GitHub branch/commit, Firebase Console, or deployed configuration); (3) why it changed and what evidence supports it; (4) whether it is consistent across local files, GitHub, Firebase Console, and tests; (5) security, data-integrity, compatibility, and maintenance risks; (6) conflicts with another layer or product requirement; and (7) whether you recommend keeping, adjusting, or reverting it, with a technical reason.

**Discuss material conflicts or risky proposed changes with the owner before making them.** Present the conflict, affected files/rules, impact, and recommended resolution. Do not silently change production Rules, Firebase settings, or live data. Do not weaken authorization merely to make the Admin page load. If the exact local version or Firebase Console state is inaccessible, state that limitation and request evidence; do not guess.

---

## 4. Single-Publisher Authorization and Firestore Security Requirements

### 4.1 Select and document one coherent authorization policy

The project must retain a single-publisher model for the currently authorized publisher:

- Firebase UID: `PHA14vbeWyQHeUWPArrnNoDTBYq1`
- Email: `dr.developer.90@gmail.com`
- The email must be verified.

Review the current implementations and select one authoritative authorization source, such as the fixed UID + verified email claim policy, or another explicitly justified trusted mechanism. Do not change mechanisms merely to make an error disappear.

The following must agree with one another:

- Firestore Security Rules.
- Studio's UI-side authorization checks.
- Emulator test contexts and fixtures.
- Publisher provisioning/documentation.
- Any admin diagnostics or `/admins/{uid}` lookup.

If `/admins/{uid}` remains in Studio as an additional operational integrity check but is not used by Firestore Rules as the actual authorization source, explicitly label it as such. Do not let the UI and Rules independently implement contradictory definitions of an admin. If a document-based source is selected instead, implement and test it consistently in every layer. Document the reasoning and security implications.

Never authorize by email alone. Never authorize any account with a different UID merely because it uses the same email string. Do not weaken checks for convenience.

### 4.2 Security Rules must remain restrictive

Preserve default deny:

```javascript
match /{document=**} {
  allow read, write: if false;
}
```

Requirements:

- Only the authorized publisher may read the complete stories catalog, including drafts.
- Ordinary authenticated readers may read only published stories, and their queries must include `isPublished == true` where required by Firestore query authorization.
- Ordinary readers must not read drafts directly by document ID.
- Ordinary clients must not create, update, or delete story metadata or admin records.
- Clients must not directly edit `ratingSum`, `ratingCount`, or `averageRating` outside the validated rating transaction contract.
- User profile, favorites, progress, and ratings remain isolated to their owner.
- Ordinary readers cannot write shared story metadata or content; their only permitted writes are their own validated rating, their own private reading progress, and their own private favorites.
- Users must not read or write another user's private subcollections.
- No broad authenticated-user read/write rule and no `allow read, write: if true` rule.

### 4.2.1 Explicit ordinary-reader permission model and private user state

The phrase **read-only for ordinary users applies to the shared story catalog and story content**, not to the reader's own private account state. Keep these two permission domains strictly separate.

#### A. Shared story catalog and story content — read-only for ordinary users

An ordinary authenticated reader may read published `stories/{storyId}` metadata only (`isPublished == true`) and fetch the public immutable story manifest and referenced story media over HTTPS while online, subject to the online-only/no-persistent-media-storage requirements.

An ordinary reader MUST NOT create, edit, update, publish, unpublish, or delete any shared story document or story asset. This includes (but is not limited to) `title`, `category`, `language`, `coverUrl`, `manifestUrl`, `version`, `pageCount`, `durationMs`, `isPublished`, `createdAt`, `updatedAt`, or any CDN content. Only the single authorized publisher/Studio workflow may change shared story catalog/content data.

#### B. Ratings — own rating only; shared aggregates are protected

A reader may create, change, or remove **their own rating for a story**, subject to the existing 1–10 rating contract and one-current-rating-per-user-per-story rule. The individual rating record must be scoped to the authenticated UID, for example `users/{uid}/ratings/{storyId}`.

The reader MUST NOT directly write arbitrary values to `stories/{storyId}.ratingSum`, `ratingCount`, or `averageRating`. Any aggregate change must occur only through the validated atomic rating transaction/invariant already defined by the project, with Rules/tests proving that the corresponding individual-rating change and aggregate delta are consistent. Do not replace this with unrestricted client writes.

#### C. Reading progress — private and writable only by its owner

A reader may create or update only their own progress record, for example `users/{uid}/progress/{storyId}`. This record represents that user's own last-read position for that book (such as page number, narration position, completion state, and timestamps, according to the approved data model).

- The owner may read and update their own progress record.
- No other user may read, create, update, or delete that record.
- Progress is not stored in the shared `stories/{storyId}` document and must never expose one reader's last-read position to another reader.
- Progress writes must be constrained to approved fields and valid ranges; a user must not be able to write under another UID or to arbitrary story IDs outside the intended contract.

#### D. Favorites — private and writable only by their owner

A reader may add or remove a favorite record only in their own namespace, for example `users/{uid}/favorites/{storyId}`. They may read their own favorites. No other user may read or modify those records. Favorites must not alter the shared story catalog or another user's state.

#### E. User-data boundary summary

| Data/action | Ordinary user | Visibility/ownership |
|---|---|---|
| Read published story metadata/content | Allow | Shared published content; read-only |
| Read draft/unpublished story | Deny | Publisher only |
| Create/update/delete story metadata or CDN assets | Deny | Authorized publisher only |
| Create/change/remove own rating | Allow under validation | Individual record owned by UID |
| Directly edit shared rating aggregates | Deny | Only validated rating transaction may change them |
| Read/create/update own reading progress | Allow under field/range validation | Private to UID; stores only that user's last-read position |
| Read/create/delete own favorites | Allow | Private to UID |
| Read/write another user's ratings, progress, or favorites | Deny | Never cross-user |

Readers cannot edit the books themselves. Their permitted writes are limited to their own rating, their own reading progress, and their own favorites. **Rating is the only one of these that affects a shared aggregate; progress and favorites remain private to the individual reader.**

If the current Firestore schema or Rules do not implement this model exactly, report the mismatch and propose the smallest safe correction. Do not silently expand permissions or change the product model.

### 4.3 Explain and regression-test `listDocuments` versus `runQuery`

`runQuery` is an official Firestore REST structured-query endpoint, not a Security Rules bypass. Its use does not remove the need for rules authorization.

If the final Studio design uses an unfiltered `runQuery` for the publisher, it must be executed only after the verified publisher gate and remain protected by Firestore Rules. Android/reader queries must remain published-only.

Do not assume the earlier `listDocuments` denial was caused by only one specific condition. The observed test proved that the old request failed and a later `runQuery` worked; it did not fully isolate every cause. Diagnose and document the actual difference based on reproducible tests.

Test these operations separately:

- `listDocuments` for the publisher.
- Unfiltered `runQuery` for the publisher.
- Published-only `runQuery` for an ordinary authenticated reader.
- Unfiltered `runQuery` for an ordinary reader.
- Direct read of a draft by an ordinary reader.
- Direct read of a published story by an ordinary reader.

Never treat a simulator `get` success as evidence that collection listing or query access works.

### 4.3.1 Final Studio catalog behavior

- The verified publisher path should use the approved unfiltered admin query to list all story documents, including drafts.
- Ordinary Android/reader paths must use a query constrained to `isPublished == true`.
- If the admin query specifically fails with `PERMISSION_DENIED`, Studio may offer a clearly labelled `published-only / read-only fallback` if that fallback is intentionally retained. It must never display that fallback as the complete admin catalog and must not enable edit/delete actions for it.
- Do not invoke a published-only fallback for network errors, invalid queries, missing databases, malformed responses, or unrelated failures; show the actual error.
- Support pagination/cursors for growing catalogs; do not assume a hard limit of 100 is a permanent catalog limit.
- Keep the query parsing defensive: accept only `runQuery` result entries containing a valid `document.name`, decode those documents, and surface malformed records as diagnostics rather than silently treating them as valid stories.
- Keep one authoritative `window.loadPublishedStories` implementation. Avoid duplicate `try` blocks, duplicate variable declarations, stale `data.documents` references, or mixed old/new response parsing.

### 4.4 Required authorization test matrix

Use Firestore Emulator and `@firebase/rules-unit-testing`. Add or update tests for at least:

| Test identity/action | Expected result |
|---|---|
| Correct publisher UID + correct verified email | Can query all story documents, including drafts |
| Same email, different UID | Admin operations denied |
| Same UID, different email | Admin operations denied |
| Correct UID/email but `email_verified=false` | Admin operations denied |
| Ordinary authenticated user, published-only query | Allowed |
| Ordinary authenticated user, unfiltered stories query | Denied |
| Ordinary authenticated user, direct draft read | Denied |
| Ordinary authenticated user, direct published-story read | Allowed |
| Unauthenticated user, protected catalog/user operations | Denied |
| Ordinary user creates/updates/deletes story document | Denied |
| Client creates/updates/deletes `/admins/{uid}` | Denied |
| Client directly edits rating aggregates | Denied |
| User creates/updates/deletes shared story metadata or story assets | Denied |
| User creates/changes/removes their own rating record | Allowed only within the 1–10 and one-rating-per-story contract |
| User directly edits `ratingSum`, `ratingCount`, or `averageRating` | Denied; aggregate changes only through the validated atomic rating invariant |
| User creates/updates/reads their own reading progress (last-read position) | Allowed only within approved fields/ranges |
| User creates/reads/deletes their own favorite record | Allowed |
| User reads/writes another user's rating, progress, or favorite record | Denied |
| User accesses own permitted profile fields | Allowed only within explicit field/rule constraints |

Also add REST integration/regression checks that use the correct project and named database, and verify the exact endpoint and operation. Log only operation name, status code, database ID, and document count. Never log auth tokens or PATs.

---

## 5. Story Document Classification and Safe Recovery

The previous probe record exposed a Studio integrity defect: a document must not be assumed to be valid Schema v2 simply because it does not match a known legacy snake_case pattern.

Implement or specify three explicit classifications:

1. **Valid Schema v2** — all required fields exist, types are valid, URLs are safe HTTPS URLs, and the document passes the current catalog contract.
2. **Recognized Legacy v1** — a known legacy structure with sufficient data for an explicit migration path.
3. **Incomplete / Invalid / Test / Unknown** — missing required fields, probe records, malformed records, or documents that cannot be safely interpreted.

Requirements:

- An incomplete record must never be shown as a normal story card or treated as editable V2.
- Studio must not attempt to open a manifest when `manifestUrl` is missing, invalid, non-HTTPS, or not schema-valid.
- Display a clear `Incomplete record` or equivalent status with safe diagnostic details.
- Do not silently delete, overwrite, auto-migrate, or republish an incomplete record.
- Provide an explicit, reviewed recovery/migration path where necessary.
- Preserve real story ratings, `createdAt`, version history, and any meaningful data.
- A test/probe record may be removed only through a deliberate and clearly confirmed cleanup after inspecting its document ID and fields.

Audit `isLegacySnakeCaseStory()` and any equivalent classification code. Do not use the logic "not legacy = valid V2".

Audit `commitFirestoreCatalogMetadata()` and related create/update behavior. A present but incomplete document must not enter the normal V2 update path. Do not allow update masks to leave required fields permanently absent. A recovery process must be explicit, preserve aggregates and creation timestamps, and be reversible where practical.

---

## 6. StoryMotion Studio Publishing Contract

Keep the current local StoryMotion Studio and its capabilities. Do not rebuild it from scratch or turn it into a public hosted admin service.

Preserve text/page editing, image management, audio waveform, word timeline/alignment, SFX management, preview, manifest generation/validation, GitHub publishing, and Firestore metadata publication.

### 6.1 Publish validation

Before publishing, Studio must:

1. Verify the authorized publisher identity.
2. Validate the story ID and create-versus-update intent.
3. Require a valid cover and all required story images/audio/SFX assets.
4. Validate all page ranges, word timing, and audio duration consistency.
5. Generate Schema v2 manifest and validate it using the canonical schema validator.
6. Calculate SHA-256 and byte-size metadata for published assets.
7. Verify that every referenced asset exists and is readable at the immutable version path.
8. Require HTTPS for `manifestUrl`, `coverUrl`, and every asset URL.
9. Reject malformed, incomplete, unsafe, or unsupported manifests before GitHub commit.

Keep the Firestore catalog document contract aligned with the current schema, including the established fields:

- `title`
- `category`
- `language`
- `coverUrl`
- `manifestUrl`
- `version`
- `pageCount`
- `durationMs`
- `isPublished`
- `ratingSum`
- `ratingCount`
- `averageRating`
- `createdAt`
- `updatedAt`

Do not add a separate `audioUrl` or large audio/media payload to the Firestore story document. The manifest remains the source of truth for story media, narration, pages, timing, and SFX.

### 6.2 Immutable publication sequence

Retain this sequence:

1. Validate the complete story and all assets.
2. Create an immutable new version path in `Mina990/storymotion-cdn`.
3. Commit the bundle to GitHub atomically.
4. Only after the GitHub commit succeeds, write/update Firestore metadata in the correct named database.
5. Report success only after the Firestore metadata write succeeds.
6. If GitHub succeeds but Firestore fails, show a clearly partial state and offer a Firestore-only retry. Do not upload the same assets again just to retry the Firestore metadata write.
7. Prevent repeated Publish clicks from causing duplicate commits/versions.
8. Preserve `createdAt`, ratings, and history when updating a story.
9. Never overwrite a previously published bundle; publish a new immutable version.
10. Deleting Firestore metadata must not automatically delete historical CDN files.

Test GitHub-success/Firestore-failure, Firestore-only retry, repeated publish, old-version preservation, unpublish behavior, and incomplete-record rejection.

### 6.3 GitHub PAT handling

Keep a fine-grained PAT restricted to the content repository and the minimum required contents permissions. The token must:

- Never be embedded in source code, Android, or Git.
- Never be stored in `localStorage` or other persistent browser storage.
- Exist only in the current page/session memory and be clearable by the user.
- Never appear in logs, errors, screenshots, or telemetry.

Be honest about the threat model: in-memory browser storage is not equivalent to server-side secret isolation. Browser extensions, malicious local scripts, and devtools may expose data available to the page. Do not claim that in-memory storage provides server-grade protection.

---

## 7. Preserve and Verify the Existing Test/Build Infrastructure

Inspect the current repository rather than trusting an earlier inventory. The owner's report identified these files as present at the time:

- `package.json`
- `package-lock.json`
- `firestore.test.js`
- `studio/admin-studio.test.mjs`
- `schema/story-manifest-v2.schema.json`
- Schema and validation-related files

The report also noted that `firestore.test.js` contained a rating-concurrency test using real parallel operations such as `Promise.allSettled` / `Promise.all` and transactional assertions. The presence of that test does not prove it passes.

### 7.1 Required verification commands

Run from a clean checkout where possible:

- `npm ci`
- `npm run test:schema`
- `npm run test:rules`
- `npm run test:studio`
- `npm run test:all`

Record exact command, environment, pass/fail/skip counts, and errors. Do not invent results. If the environment cannot run a test, mark it blocked and explain why.

### 7.2 Windows compatibility

The prior report flagged POSIX-style environment variable assignment in npm scripts, for example:

```text
FIRESTORE_EMULATOR_HOST=${FIRESTORE_EMULATOR_HOST:-127.0.0.1:8085} node --test ...
```

Verify the scripts in the actual Windows PowerShell environment. If they are not cross-platform, make a narrowly scoped, reliable correction (for example, `cross-env` or a Node launcher) and update `package-lock.json`. Do not assume Bash syntax works in Windows PowerShell.

### 7.3 Android and runtime checks

The reviewed Android Gradle configuration already showed:

```kotlin
namespace = "com.storymotion.app"
applicationId = "com.storymotion.app"
minSdk = 26
targetSdk = 36
```

Verify current values before editing. Do not regress to older values such as `com.example` or minSdk 24.

Run the Android build and available JVM/unit tests. Verify the local `google-services.json` maps to the intended Firebase project but remains excluded from public source control according to repository policy.

The previous report identified two runtime/tooling issues that must be investigated if still reproducible:

- Android/Cloud Emulator `SurfaceSyncGroup` transaction-ready timeout.
- IntelliJ/KSP backend `AWT-EventQueue-0` `NullPointerException` involving `ApplicationManager`.

Do not hide warnings, add arbitrary delays, or claim the errors are fixed without identifying their cause and collecting reproducible evidence. Provide runtime evidence for app startup, authentication/profile initialization, and first rendered frame where the environment supports it.

---

## 8. Product Decision: Online-Only Stories, No Persistent Local Story Storage

This is the owner's latest explicit product decision and overrides conflicting statements in older specification text.

### 8.1 Mandatory rules

- A story MUST require an active network connection to open and play.
- A story MUST NOT be playable offline, including after it has been opened previously.
- The app MUST NOT download a complete story bundle for offline use.
- The app MUST NOT persistently store story manifests, story text, narration audio, page illustrations, cover files, or SFX on the reader's device.
- The app MUST NOT create a permanent local story-bundle directory, local bundle index, downloaded-book database, or offline-ready state.
- The app MUST NOT offer offline mode, download-for-offline, downloaded stories, repair downloaded bundle, or a local story downloads management feature.
- When connectivity is lost, pause/fail story loading or playback gracefully and provide retry/reconnect UI. Never silently fall back to a local story copy.
- Story assets must be requested from the remote immutable version URLs in the manifest/CDN.

### 8.2 Permitted transient memory buffering

Network streaming inevitably requires temporary buffering. The following are permitted only as transient runtime data and must not become persistent story storage:

- ExoPlayer/Media3 in-memory playback buffers.
- In-memory manifest parsing and story state while the Reader is active.
- In-memory image memory cache for active/recent UI use.
- Bounded in-memory prefetch of the next image or short SFX where required for smooth playback.
- Temporary network packet/socket buffers controlled by the platform.

Transient data must be released/invalidated when the relevant story session ends and must not be written to app-private files, cache directories, database blobs, shared storage, or a persistent HTTP/media cache.

### 8.3 Explicitly disallowed implementation patterns

Do not use or retain these for story assets:

- `filesDir/story_bundles/` or equivalent persistent story directory.
- Room database as a local story bundle index or media store.
- `WorkManager`/background jobs for downloading story bundles.
- Download-to-`.part` then atomic directory installation.
- Persistent Coil disk caching for story covers/page illustrations.
- OkHttp disk cache or Media3 `SimpleCache` for story media.
- A hidden local-file fallback when network playback fails.
- Settings action such as `Clear Local Story Downloads`.
- Acceptance tests that expect a previously downloaded story to run offline.

Keep user/account data conceptually separate from story media. Firestore may cache small catalog metadata or user state according to the app's approved Firebase behavior, but that does not authorize caching story manifests, story text, narration, illustrations, or SFX. If the app stores pending progress/favorite mutations locally, document this narrowly as user-state synchronization, not as a story bundle or offline Reader capability.

### 8.4 Online access and network behavior

The specification must define:

- Connectivity validation before opening a story.
- Fetching the current published Firestore story metadata and resolving its exact immutable manifest URL.
- Manifest schema validation in memory.
- HTTPS-only URL and path validation.
- Handling HTTP status errors, timeouts, interrupted streams, missing assets, expired/invalid URLs, malformed manifests, and CDN unavailability.
- Retry behavior without creating a persistent local copy.
- Pause/resume and seek behavior when the narration is remotely streamed.
- Cancellation of image/audio requests when leaving the Reader.
- Release of active ExoPlayer, image, and SFX resources at session end.
- A clear message when network connectivity is lost; no offline fallback.

### 8.5 Verify the CDN streaming capability before locking implementation details

The existing content repository uses immutable GitHub-hosted assets and the app consumes HTTPS URLs. Do not assume that GitHub Raw delivery provides every streaming capability needed by the Reader.

Before specifying a concrete audio transport implementation, verify the actual host behavior for:

- HTTPS content delivery.
- Correct MIME type and content length.
- HTTP `Range` requests and `206 Partial Content` responses, if required for seeking/progressive playback.
- Stable immutable version URLs.
- CORS only where relevant to the Studio/browser workflow; Android native requests are not governed by browser CORS in the same way.
- Rate limits, bandwidth, repository size constraints, and realistic free-tier limits.

Test representative narration files and image assets using the same network client/Media3 path planned for Android. Do not claim Range support without a reproducible test.

If the current free static hosting cannot reliably support streaming/seek requirements, document the limitation and present the smallest viable architecture alternatives that preserve the owner's no-paid-service preference. Do not add a paid CDN, backend, Cloud Function, or third-party service without explicit approval. Do not solve a streaming limitation by downloading and persistently caching the entire story.

### 8.6 Integrity checks in an online-only design

Keep SHA-256 and byte-size validation in Studio publishing and GitHub Actions/CI, where the full assets are available before publication. The manifest continues to carry the hashes and sizes.

Do not require the Android client to download an entire file merely to calculate a full-file hash before streaming, because that would defeat the online-streaming design. Define an appropriate client-side validation strategy based on HTTPS, immutable versioned URLs, manifest schema, expected headers/size where available, and server-side publication validation. Any stronger streaming integrity method must be specified without persistent local storage or full pre-download and must be practically tested.

---

## 9. Amend Phase 4: Library, Discovery, Story Cards, and Story Details

The current Android foundation screen was observed to render metadata-only rows. It did not load `coverUrl`, and its story card did not expose a click action. This is an incomplete foundation screen, not proof of a Firestore publication failure.

The revised Phase 4 must explicitly complete the user-facing catalog flow.

### 9.1 Cover images

- Load each real cover using the Firestore `coverUrl` field.
- Preserve the specified cover aspect ratio of 0.70 width-to-height ratio.
- Use a proper loading placeholder, broken-image fallback, and stable layout to avoid card jumps.
- Use memory caching only for story cover/page assets; disable persistent disk caching for story media.
- Validate HTTPS URLs and reject unsafe/empty values.
- Do not substitute a generated or generic cover when a real published cover exists.

### 9.2 Interactive story cards

Every valid published story card must be genuinely tappable and have a clear semantic action.

A card should show, where data exists:

- Cover image.
- Title (maximum two lines where appropriate).
- Category and language.
- Page count.
- Rating average and rating count, or `New` when the story has no ratings.
- Favorite/completion/progress indicators only when the underlying feature/state is available and valid.

`New` means unrated (`ratingCount <= 0`) in the existing design. It must not be interpreted as recently published. Use the `createdAt` timestamp for Recently Added ordering.

Do not render invalid/incomplete catalog documents as tappable stories. Show a diagnostic/omission state where appropriate, without attempting to load an invalid manifest.

### 9.3 Story Details screen

Tapping a valid story card must navigate to a dedicated Story Details screen or an equivalently clear, testable details state before reading begins.

The details screen should display only fields supported by the story data contract/manifest, such as:

- Cover artwork.
- Title.
- Category and language.
- Page count.
- Duration when present.
- Rating and rating count / `New` state.
- Synopsis/description only if that field is actually present in the approved schema; do not invent mandatory data fields.

Provide an obvious `Start Reading` action. Handle loading, invalid story metadata, missing manifest, unpublished version, and network failure with explicit UI states.

### 9.4 Start Reading flow

On `Start Reading`:

1. Confirm active network access.
2. Re-fetch or validate the current published story metadata/version as required by the repository's freshness policy.
3. Resolve the exact immutable `manifestUrl` for that version.
4. Fetch the manifest into memory only.
5. Validate Schema v2 and all required fields/path references.
6. Validate required remote assets are resolvable without downloading the complete story to local storage.
7. Prepare the Reader's streaming sources and minimal in-memory buffers.
8. Continue to the 2D book-opening/Reader flow only when required remote content is sufficiently available to start safely.

Do not make the card itself trigger a silent bulk download. The user must have a clear transition from Library → Story Details → Start Reading → Reader.

### 9.5 Discovery functions

Keep the approved library discovery functionality:

- Top Rated.
- Recently Added.
- Search title/category.
- Dynamic categories.
- Favorites filter (if already in the approved feature scope and backed by the current user repository).
- Sorting by newest/oldest, rating, page count, and title as supported.
- Empty, loading, retry, invalid-record, and network states.
- Adaptive responsive grid and state retention across rotation/window-size changes.

Do not add new user features or alter rating rules merely to complete the visual grid.

### 9.6 Phase 4 exit criteria

Phase 4 is not complete until:

- Real Firestore catalog stories show their actual cover images.
- Valid story cards are tappable and accessible.
- A tap opens the correct Story Details state.
- `Start Reading` enters the online content-validation path.
- Invalid/incomplete documents cannot be opened as stories.
- Search, categories, ordering, Top Rated, Recently Added, and existing state behavior pass tests.
- Loading/error/empty/retry states work.
- Rotation and adaptive layouts preserve UI state.
- No story media is persistently written to disk.

---

## 10. Amend Phase 5: Replace Offline Story Bundle Engine with Online Story Access and Streaming

Rename the phase. The previous `Offline Story Bundle Engine` is no longer valid for this product.

**New name:** `Phase 5 — Online Story Manifest and Streaming Access`.

### 10.1 New deliverables

- Remote manifest fetcher and Schema v2 parser using in-memory data only.
- Safe HTTPS URL/path resolver for immutable versioned content.
- Remote image loading configuration with memory cache only and no persistent story-media disk cache.
- Remote narration streaming configuration compatible with Media3/ExoPlayer.
- Verification of hosting support for progressive playback and seeking/HTTP Range where required.
- Bounded in-memory prefetch/buffering strategy for next-page image/SFX.
- Connectivity, timeout, retry, cancel, and session teardown handling.
- Online-only story access state machine.
- Automated tests proving no persistent story files are created and no offline playback path exists.

### 10.2 Explicitly remove from Phase 5

Remove all former offline-bundle deliverables and terminology:

- Complete story bundle downloads.
- Persistent local bundle folders.
- Room bundle index.
- Local downloaded-version registry.
- Atomic disk bundle installation.
- Downloaded-file hash verification on device.
- Download repair and clear-storage flows.
- Offline-ready state.
- Offline story playback.
- Storage caps/LRU cleanup for story bundles.

### 10.3 New exit criteria

- Reader manifest is fetched and parsed only while online and held in memory as needed.
- Narration plays from a remote source without downloading the entire file as a persistent local asset.
- Seeking/progressive playback works against the actual tested host or the limitation is explicitly reported as a blocker.
- Page images/SFX are loaded remotely and only transiently buffered in memory.
- Loss of network interrupts/pauses the story with clear retry behavior; offline playback is impossible.
- Leaving the story releases media resources and transient data.
- Tests inspect app-private files/cache and confirm no persistent copies of story manifests/text/audio/illustrations/SFX are created.
- No `SimpleCache`, persistent OkHttp media cache, Coil disk cache, Room bundle index, `filesDir/story_bundles`, or equivalent story-media persistence remains.

---

## 11. Amend Phase 6: Reader and Audio Engine for Remote Sources

Keep the existing Reader requirements, but update them for online-only media delivery.

- Media3/ExoPlayer must consume the narration URL declared in the validated manifest.
- The audio clock remains the source of truth for global narration position.
- Word timing and page boundaries remain global offsets into the single master narration track.
- Word highlighting, image cross-fade, SFX triggering, auto-turn/manual navigation, seeking, and progress persistence remain deterministic.
- Images and SFX are remote assets and may only be prefetched/buffered transiently in memory.
- SFX playback implementation must not depend on persistent local story files. Select a remote/in-memory-compatible path and test it.
- When the network fails, pause or fail gracefully; never read a previously downloaded local file.
- When the user exits, stop narration/SFX, cancel in-flight requests, release player resources, and clear session-scoped story references/buffers as far as the platform/API allows.
- Do not claim guaranteed background playback; preserve the existing first-release policy that playback is paused when the app leaves the active reading experience unless a separate approved decision changes it.

Phase 6 exit criteria must include real remote playback, network interruption/recovery, seeking behavior, and proof that playback does not rely on persistent media files.

---

## 12. Amend Phase 7: Physical Book Experience Must Be 2D Only

The owner's product constraint is that all app book/page animations are **2D only**.

Do not use:

- `rotationY`.
- 3D camera distance.
- Perspective transforms.
- 3D mesh/deformation.
- Simulated depth transforms that require a 3D camera.

Update all conflicting older specification language that says the hardcover rotates around a 3D left hinge or opens by a 90-degree `rotationY` transform.

The physical-book illusion may still be created with 2D techniques such as:

- Translation and scale in the screen plane.
- Clipping and layered cover/page compositing.
- 2D width/height reveal masks.
- Gradient highlights and procedural shadows.
- Cross-fades and wipes.
- 2D page overlays and corner masks, where readable and performant.

Keep the selected story identity and source position connected throughout the library/details-to-book transition. The animation must not delay or bypass online manifest validation.

Retain the original phase's visual goals where they can be achieved in 2D: shelf presentation, book extraction, cover reveal, parchment Reader, page transitions, closing/return animation. Do not sacrifice accessibility, reading clarity, or performance for decorative effects.

---

## 13. Update Settings, Storage, Privacy, Error Handling, and Performance Sections

Amend all affected specification sections, not just the phase descriptions.

### 13.1 Settings

Remove `Clear Local Story Downloads`, story storage usage, offline download management, pinned downloaded stories, and any related settings.

Keep appropriate account/profile, support, privacy, sign-out, and account deletion options.

### 13.2 Privacy policy

The privacy description must state the actual data behavior after implementation:

- Story metadata is read from Firestore.
- Story manifests and media are streamed/fetched from the configured HTTPS content host while online.
- Story media is not intentionally persistently stored on the device.
- Small user/account state and reading progress may be stored/synchronized according to the approved Firestore/user-state design.

Do not make claims about zero platform/network buffering if the system uses transient buffers. Describe transient runtime buffering accurately and distinguish it from persistent downloaded/offline story storage.

### 13.3 Error handling

Add explicit cases for:

- No network before opening a story.
- Network loss while fetching manifest.
- Network loss during audio playback.
- HTTP Range/seek unsupported by host.
- Remote image/SFX failure.
- CDN throttling/rate limiting or outage.
- Manifest version changed between card display and Start Reading.
- Reader exit while requests are active.

Remove obsolete offline-bundle repair/download errors and replace them with remote-stream retry/session errors.

### 13.4 Performance

Measure network startup delay, time-to-first-audio, seek latency, image readiness, memory pressure, repeated request behavior, and lower-end device performance. Keep buffers bounded. Do not use persistent media cache as an unapproved performance shortcut.

---

## 14. Preserve the Original Eight-Phase Roadmap and Audit Completion Honestly

Do not invent a replacement roadmap. Keep the original sequence and names where still valid, with only the explicitly required Phase 5 rename and Phase 7 2D clarification.

### Phase 1 — Architecture and Data Foundation

Original outputs remain:

- Final Story Schema v2 JSON Schema.
- Firestore collection/field contract.
- Firestore Security Rules and Emulator tests.
- Admin authorization/provisioning policy.
- GitHub versioned content layout.
- Migration plan for `lighthouse_signal`.
- Valid/invalid fixtures.

Before declaring it complete, reconcile deployed rules with GitHub and tests, and verify the single-publisher policy.

### Phase 2 — StoryMotion Studio

Original outputs remain:

- Local admin UI.
- Text pagination/page editing.
- Master audio waveform.
- Word timeline/alignment import/manual correction.
- Image and SFX management.
- Preview player.
- Manifest generation/validation.
- Immutable GitHub publishing.
- Firestore metadata publication after Git commit.

Do not declare Phase 2 complete until a real valid story completes creation → preview → validation → immutable GitHub commit → Firestore metadata write → catalog reload → edit/new version, with failure/retry cases tested.

### Phase 3 — Android Foundation

Original outputs remain:

- Pinned compatible toolchain.
- Firebase configuration.
- Google Sign-In.
- Auth gate.
- Profile initialization.
- Repositories/navigation state.

Confirm signed-out users cannot access Library and signed-in users can enter/sign out cleanly.

### Phase 4 — Library and Discovery

Use the expanded requirements in Section 9 above: cover grid, actual images, interactive cards, Story Details, Start Reading, search/filter/sort/curated sections, and all catalog/network states.

### Phase 5 — Online Story Manifest and Streaming Access

Use the revised online-only requirements in Section 10 above. Offline story bundles and offline playback are prohibited.

### Phase 6 — Audio and Reader Engine

Use remote streaming-compatible narration, images, and SFX as described in Section 11.

### Phase 7 — 2D Physical Book Experience

Keep the shelf/book/reader choreography but use 2D-only techniques as described in Section 12. No 3D, perspective, or `rotateY`.

### Phase 8 — User Features and Release Hardening

Original outputs remain:

- Favorites.
- Rating transaction/star display.
- Completion card.
- Settings.
- Account deletion/privacy policy.
- Accessibility.
- CI.
- Regression/performance testing.

### 14.1 Phase-by-phase audit method

Before continuing implementation, classify each requirement based on source inspection and actual test evidence:

- **Implemented and Tested** — present and passed a reproducible test.
- **Implemented, Not Yet Tested** — present in code, but no adequate test result.
- **Partially Implemented** — some, but not all, acceptance requirements are met.
- **Not Implemented** — absent.
- **Broken** — implementation exists but fails.
- **Blocked** — external permission, service limitation, or unresolved product decision prevents progress.

Do not reimplement an already working feature. Do not skip incomplete dependencies. Complete each phase's actual exit criteria before advancing.

### 14.2 Stage 1 / Phase 1 / Phase 2 distinction

The owner’s earlier remediation plan used a broader **Stage 1 — Critical Remediation** label, which spans cross-cutting security, configuration, tests, Studio integration, and Android validation. Do not confuse this remediation stage with the original numbered product phases.

Catalog query success is only one incident fix. It does not close Stage 1, Phase 1, or Phase 2. Provide separate evidence-based status for:

- Critical remediation/source-of-truth reconciliation.
- Phase 1 — Architecture and Data Foundation.
- Phase 2 — StoryMotion Studio.
- Phase 3 — Android Foundation.
- Each later phase.

Only after the blockers and acceptance criteria of the preceding phases are satisfied should implementation continue to the next incomplete original phase.

---

## 15. Required Specification Sections to Edit

Update the existing specification in place and ensure no contradictory offline or 3D requirements remain. Review at least these sections and all cross-references:

- Product Concept and First-Release Scope.
- Experience Flow.
- Technology and Architecture Baseline.
- Recommended Code Boundaries and Single Sources of Truth.
- Library and Discovery.
- Story Selection and Physical-Book Animation.
- Firestore Data Model only where necessary; preserve the established Story Schema v2 contract unless a justified schema change is approved.
- Firestore Security and transaction requirements.
- Story Content Bundle and Manifest Schema.
- StoryMotion Studio and publication/security requirements.
- Entire former Preload, Local Storage, and Offline Playback section — replace it with online-only manifest access/streaming requirements.
- Reader and Audio Synchronization Engine.
- Page-Turn Interaction and Animation Strategy.
- Visual Design System where needed.
- Settings, User State, and Account Deletion.
- Privacy Policy.
- GitHub Repository and CI.
- Error Handling and Resilience.
- Performance and Accessibility.
- Implementation Phases and Deliverables.
- Release Acceptance Criteria.
- Open Decisions and Change Log.

Search the full document for conflicting terms/requirements, including but not limited to:

`offline`, `download`, `bundle`, `filesDir`, `Room`, `SimpleCache`, `WorkManager`, `Clear Local Story Downloads`, `local bundle`, `rotationY`, `camera distance`, `perspective`, `3D`, `90-degree hardcover`.

Not every occurrence of the word "download" is automatically invalid: Studio publishing/authoring on the developer's computer is distinct from story downloading by the reader. Make the intended actor and data location explicit. GitHub CI may read/validate content assets. The prohibition applies to persistent story-media storage on the reader's Android device.

---

## 16. Release Acceptance Criteria — Replace Contradictory Items

The revised acceptance criteria must include at least the following.

### Security and Studio

- [ ] One documented publisher authorization policy is consistent across Rules, Studio, tests, and provisioning.
- [ ] Publisher UID/email/verified status are checked as specified.
- [ ] Default deny is preserved.
- [ ] Ordinary users cannot read drafts or mutate story metadata/admin records.
- [ ] Rating aggregates cannot be forged by ordinary clients.
- [ ] Shared story metadata and story assets are read-only for ordinary readers.
- [ ] Ordinary readers can write only their own rating, progress, and favorites records under explicit ownership/field validation.
- [ ] A reader's last-read position is stored only under that reader's UID and is never visible to other users.
- [ ] Favorites are private to the owning reader.
- [ ] Only the validated rating transaction may update shared rating aggregates; direct client aggregate writes are denied.
- [ ] User data remains isolated.
- [ ] The GitHub tracked rules and deployed Firebase rules are reconciled and evidence is recorded.
- [ ] Admin catalog `runQuery` and ordinary published-only query behavior are separately tested.
- [ ] `admin_rules_probe` and other incomplete records cannot be treated as valid stories.
- [ ] Valid V2, legacy V1, and incomplete records are classified safely.
- [ ] A real story is published and reloaded from Studio with immutable versioning.
- [ ] GitHub commit / Firestore failure and retry behavior works.
- [ ] No PAT/service-account/token secrets are committed or logged.

### Android Foundation and Library

- [ ] Authentication gate works.
- [ ] Published catalog loads from the correct named database.
- [ ] Actual cover images load using `coverUrl`.
- [ ] Invalid/missing covers have stable fallback UI.
- [ ] Valid cards are tappable.
- [ ] Tapping a card opens the right Story Details.
- [ ] `Start Reading` checks online availability and validates current manifest/version.
- [ ] `New` is shown for unrated stories, not as a synonym for newest.
- [ ] Search/categories/sorting/Top Rated/Recently Added work.
- [ ] Loading, empty, error, no-network, retry, and incomplete-record states work.
- [ ] UI state survives rotation and adaptive layout changes.

### Online-Only Story Access and Streaming

- [ ] Manifest is fetched remotely and held in memory only.
- [ ] Audio plays from a remote source.
- [ ] Host behavior for Range/seek/progressive playback is tested.
- [ ] Page images and SFX load remotely.
- [ ] Transient buffers are bounded and are not persistent media caches.
- [ ] Loss of internet blocks story start or interrupts playback with clear retry behavior.
- [ ] No story can be played offline.
- [ ] No story manifest, story text, narration, page illustration, cover file, or SFX is persistently stored on device.
- [ ] No local story bundle directory/index, Room bundle table, disk media cache, or downloaded-story management flow exists.
- [ ] Reader exit releases media resources and session data.

### Reader and Audio

- [ ] One master narration track is used.
- [ ] Global word timestamps drive highlighting.
- [ ] Arabic and English layout/timing are tested.
- [ ] Secondary image cross-fade follows `swapAtMs`.
- [ ] SFX trigger behavior is deterministic and does not pause narration.
- [ ] Seek, rewind, forward, pause, resume, manual page change, and auto-turn update active word/page correctly.
- [ ] Network interruption and retry do not create a local offline fallback.
- [ ] Player/request lifecycle does not leak resources.
- [ ] Rotation does not unexpectedly restart narration.

### 2D Book Experience

- [ ] Story opening/closing and page transitions use 2D-only animation.
- [ ] No `rotationY`, 3D perspective, 3D camera distance, or mesh deformation is used.
- [ ] The selected book identity is preserved through the transition.
- [ ] Every exit path returns cleanly to Library and releases playback resources.
- [ ] Non-gesture controls exist for page navigation.

### Build, CI, and Release

- [ ] `npm ci` succeeds from a clean checkout.
- [ ] Schema tests pass.
- [ ] Firestore Emulator security tests pass, including real query authorization paths.
- [ ] Studio tests pass.
- [ ] Rating concurrency test passes.
- [ ] Full test command passes or exceptions are clearly documented.
- [ ] Android build and JVM tests pass.
- [ ] Runtime authentication/profile/first-frame evidence is captured where feasible.
- [ ] Windows scripts are verified on the actual developer environment.
- [ ] Privacy and accessibility requirements match implemented behavior.
- [ ] Performance is measured on lower-end and modern devices.

---

## 17. Implementation Constraints and Decisions That Must Not Change Implicitly

- One Firebase project: `storymotion-1d8cb`.
- One intended named Firestore database: `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3`.
- Android `applicationId`: `com.storymotion.app`.
- Unified Story Schema v2 is the source of truth for story content.
- CDN/content repository: `Mina990/storymotion-cdn`.
- One authorized publisher account as defined above.
- Do not put PATs, service-account keys, or private keys in Android, HTML source, or Git.
- No paid backend, Cloud Functions, paid CDN, or third-party paid service without demonstrated need and explicit owner approval.
- No ads, subscriptions, daily quota, or monetization additions in the first release.
- Preserve the current Studio authoring/publishing capabilities.
- Stories are online-only and may not be persistently stored on the reader device.
- All book/page animations are 2D only; no perspective/3D/`rotateY`.
- Do not delete real stories, ratings, user data, or historical CDN assets during reconciliation.
- Deleting Firestore metadata does not authorize deleting CDN history.
- Compilation success is not proof of runtime/authentication success.
- Source file presence is not proof of a passing test.

---

## 18. Required Work Order and Deliverables

Perform the work in this order.

### Batch A — Repository and Environment Audit

1. Inspect the current default branch and relevant feature branches.
2. Record current commit SHAs.
3. Inspect `admin.html`, `firestore.rules`, `firebase.json`, tests, schemas, Studio publishing code, and Android source/configuration.
4. Compare available local changes with GitHub; identify any missing local-only changes.
5. Compare deployed Firebase rules with the tracked source if an authorized inspection path is available.
6. Inspect CDN repository layout and sample manifests/assets without deleting or changing content.
7. Produce the source-of-truth drift matrix.

### Batch B — Security and Studio Integrity Audit

1. Select and document one publisher authorization policy.
2. Review the default-deny rules and reader/admin query separation.
3. Audit and test listDocuments versus runQuery separately.
4. Add/repair V2/Legacy/Incomplete classification.
5. Repair incomplete-record handling and explicit recovery rules.
6. Validate immutable GitHub-first/Firestore-second publishing and retry behavior.
7. Review PAT handling and secret exposure.
8. Record what is tested and what remains unverified.

### Batch C — Stage 1 and Original Phase 1/2 Acceptance Review

1. Run `npm ci`.
2. Run schema, rules, Studio, and full test suites.
3. Fix narrowly scoped cross-platform test scripts if required.
4. Run Android build and JVM tests.
5. Verify Firebase project configuration and secret exclusions.
6. Investigate the previously reported runtime/tooling errors if reproducible.
7. Execute an end-to-end real-story publish/reload/edit/version test only in an approved test environment and with explicit owner permission; do not fabricate a story publication result.
8. Report Critical Remediation, Phase 1, and Phase 2 statuses separately.

### Batch D — Amend the Technical Specification

Update `public/assets/aistudio/StoryMotion-Technical-Specification_7fc01d07.md` in place. Preserve its existing valid content and phase structure while applying the required online-only, 2D-only, Phase 4, Phase 5, and security/roadmap amendments above.

Do not replace the whole specification with a short summary. Retain detailed contracts, data models, schema rules, reader behavior, and useful existing reference material. Fix contradictions across sections rather than appending a small note while leaving conflicting instructions elsewhere.

Update the specification version and Change Log. Add a concise section stating that the online-only/no-persistent-story-storage and 2D-only decisions supersede older conflicting language.

### Batch E — Present the Next Implementation Step

After the specification is amended and the audit is reported, identify the **next original phase that is genuinely incomplete**, based on verified current code and test results. Do not jump straight to Phase 4 just because the visual library is incomplete if Phase 1/2/3 have unresolved blockers.

If Phases 1–3 and the Studio acceptance requirements are verified complete, recommend beginning Phase 4 Library and Discovery using the expanded acceptance criteria. Otherwise state the exact blockers first.

Do not implement downstream application features as part of the specification-only amendment unless the owner has separately authorized implementation.

---

## 19. Required Final Report Format

Return a precise report containing:

1. Branch name, base commit SHA, working commit SHA, and PR/commit URL if changes were committed.
2. Files inspected.
3. Files modified.
4. Exact specification sections changed.
5. Source-of-truth reconciliation matrix for local/GitHub/Firebase Console.
6. Chosen publisher authorization policy and rationale.
7. Explicit ordinary-reader permission matrix: published story read-only access, own rating writes, own private progress writes, own private favorites writes, and denial of all cross-user access.
8. Review of every relevant prior `firestore.rules`, Firebase configuration/Console, and `admin.html` change, including conflicts found and recommendations discussed with the owner.
9. Security-rule test matrix with actual pass/fail results.
10. `npm ci` and test command results, including counts and environment.
11. Android build/JVM/runtime results.
12. Real-story end-to-end publication result, or an explicit statement that it was not performed.
13. Confirmation that the old offline requirements were removed consistently and replaced with online-only streaming.
14. Confirmation that story media persistence and 3D animation requirements are not reintroduced elsewhere in the specification.
15. CDN/HTTP Range verification results, or explicit hosting limitation/blocker.
16. Current status of Critical Remediation, Phase 1, Phase 2, and Phase 3 separately.
17. The next original phase and evidence supporting that choice.
18. Remaining risks, unresolved decisions, and owner approvals required.

Use only these status terms accurately:

- **Implemented and Tested**
- **Implemented, Not Yet Tested**
- **Partially Implemented**
- **Not Implemented**
- **Broken**
- **Blocked**
- **Not Independently Verified**

Do not write "Done", "Fixed", "Secure", "Phase Complete", or "Release Ready" based only on reading source code, seeing a successful compilation, or observing one successful catalog query.

---

## 20. Final Instruction

Do not restart the investigation from zero and do not dismiss the owner's observed successful `runQuery` test. Equally, do not overstate what that test proved.

Reconcile the current source of truth, preserve the security boundary, fix document classification and Studio data integrity, verify the actual test/build state, and amend the existing Technical Specification comprehensively.

The latest owner decisions are authoritative where they conflict with older specification text:

1. **Online-only stories; no offline playback and no persistent local story-media storage.**
2. **2D-only book and page animations; no 3D, perspective, or `rotateY`.**
3. **A complete interactive Android Library experience with real cover images, tappable cards, Story Details, and a clear Start Reading flow.**

Preserve the original approved roadmap and advance only from the next phase that is genuinely incomplete. Do not weaken security, erase data, silently change architecture, introduce paid services, or claim unverified results.


---

## Version 1.3.0 Addendum — Explicit Reader Permissions and Prior-Change Review

This version clarifies two owner requirements that must not be left to inference:

1. The implementer must inspect and explain the prior changes to `firestore.rules`, Firebase configuration/Console, and local/GitHub `admin.html` made while resolving the Admin catalog/book-recognition failure. Material conflicts must be presented to the owner with a recommendation before risky changes are made.
2. Ordinary readers have read-only access to shared published story content. Their only permitted writes are their own rating, their own private reading progress/last-read position, and their own private favorites. They may never edit shared story metadata/assets or another user's records. Only a validated rating transaction may update shared rating aggregates.

This version supersedes v1.2.0 where those permission boundaries or the required explicit review procedure were previously only implicit.
