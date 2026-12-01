# StoryMotion Phase 4 & Phase 5 — Resume, Complete, and Independently Verify

## 1. Resume from the Exact Current Workspace State

Resume the interrupted StoryMotion implementation from the existing workspace and the exact point where the previous execution stopped.

**Do not restart the implementation. Do not recreate files. Do not discard, reset, overwrite, or revert existing work.**

The previous execution was interrupted by the Gemini daily usage limit. Some files were modified, but the implementation and verification were not completed.

Your first responsibility is to establish the exact current state before making any additional changes.

Start by capturing and reporting:

1. Current Git branch.
2. Current HEAD commit hash.
3. `git status`.
4. Changed-file list.
5. `git diff --stat`.
6. Complete tracked and untracked change inventory.
7. Any staged, unstaged, or untracked changes.
8. Existing test results and the exact commands previously executed, where available.

Preserve every existing modification. Do not assume that the previous execution completed a file merely because it appears in the changed-file list.

## 2. Complete a Read-Only Review Before Further Editing

The previous execution began modifying files before completing its source review and was interrupted while inspecting `UserPreferencesDataStore.kt`.

First, finish reviewing the current implementation and its dependencies.

At minimum, inspect the complete current state of:

### Schema, CDN, and publishing workflow
- `schema/validate-story-bundle.mjs`
- `schema/fixtures/valid_en_story_v3.json`
- `schema/validate-story-bundle.test.mjs`
- `schema/README.md`
- `schema/github-validate-stories.yml`
- `admin.html`
- `studio/admin-studio.test.mjs`

### Android implementation
- `StorySessionManager.kt`
- `FirestoreModels.kt`
- `UserPreferencesDataStore.kt`
- `UserDataRepository.kt`
- `StoryRepository.kt`
- `AuthRepository.kt`
- `LibraryModels.kt`
- `LibraryViewModel.kt`
- `LibraryScreen.kt`
- `StoryDetailsViewModel.kt`
- `StoryDetailsScreen.kt`
- `ReaderEntryGateScreen.kt`
- `SettingsViewModel.kt`
- `SettingsScreen.kt`
- `MainActivity.kt`
- English and Arabic string resources.

### Tests
- `CatalogAndLibraryProcessorTest.kt`
- `StoryManifestCompatTest.kt`
- `StorySessionManagerTest.kt`

Also inspect all relevant callers, dependencies, navigation, repositories, data models, and configuration files. The listed files are not necessarily the complete scope of the changes.

Do not start another implementation pass until you understand the current changes and their effects on the existing architecture.

## 3. Approved Scope and Non-Negotiable Constraints

The approved scope is Phase 4 and Phase 5 only.

### Phase 4
- Library.
- Discovery.
- Story Details.
- Functional Settings.
- Search, filtering, sorting, favorites, and state preservation.
- Real published catalog data only.

### Phase 5
- Online catalog integration.
- Manifest validation.
- Temporary story bundle download.
- Asset integrity verification.
- Reader-ready session preparation.
- Strict CDN URL validation.
- Schema v3 integration across Android and publishing tools.

**Do not implement Phase 6 or later.**

Specifically, do not implement:
- Reader Engine.
- Page turning or book rendering.
- Age Gate.
- AdMob.
- New unrelated features.

### Online-only media policy

StoryMotion is online-only.

- No offline story reading.
- No permanent story downloads.
- No durable local story library.
- No permanent story-media cache.
- No storing story media in `filesDir`.
- No external/public storage for story media.
- No Room-based permanent story-media storage.

Temporary session media must be stored exclusively under:

`cacheDir/story_sessions/{sessionId}/`

Use disk-backed audio and bounded memory/download buffers.

Handle missing files and operating-system cache eviction safely.

Never delete a valid active session merely because its directory is old or because another screen was opened.

Do not delete an active session during recomposition, rotation, configuration changes, or ordinary navigation.

Disable Coil disk caching for story media. Memory caching is acceptable only if its lifecycle and memory behavior are safe.

Do not remove legacy components blindly. Trace their dependencies and migration impact first.

## 4. Schema v3 and Strict CDN Security

The selected approach is:

**Strict raw.githubusercontent.com host/path allowlist + complete self-contained Schema v3 integration, including admin.html authoring and validation.**

Implement and verify the following:

1. Allow only explicitly approved `raw.githubusercontent.com` host and repository paths.
2. Do not broadly allow `github.com`, arbitrary hosts, or unrestricted redirects.
3. Validate every redirect destination against the same strict policy.
4. Reject redirects to untrusted hosts or paths.
5. Prevent path traversal and unsafe URL/path resolution.
6. Validate the manifest URL and every asset URL independently.
7. Do not trust file extensions, MIME types, or Content-Length alone.
8. Verify actual downloaded byte counts.
9. Verify SHA-256 where required.
10. Validate file signatures/formats where applicable.
11. Bound manifest reads, asset buffers, and concurrent downloads.

### Schema v3 requirements

Schema v3 must be implemented consistently in:

- The schema validator.
- Android manifest compatibility and validation.
- `admin.html` authoring and validation.
- Relevant Studio tests.
- Documentation and fixtures.

Every required v3 asset must include:

- `sha256`
- `sizeBytes`

Do not silently weaken integrity requirements to accommodate legacy bundles.

Audit the actual published CDN inventory before making compatibility assumptions.

Support v1/v2 only to the extent that their actual metadata permits meaningful verification.

Explicitly distinguish:

- Fully verified assets.
- Partially verified legacy assets.
- Unsupported or invalid assets.

Document exactly what can and cannot be verified for each schema version.

Do not modify, replace, or republish existing CDN v001/v002 stories.

Do not change production publisher authorization.

Do not deploy production Firebase Rules or indexes.

## 5. Session Lifecycle and READY Gate

Review and complete the session lifecycle.

The lifecycle must explicitly account for:

`CREATED → DOWNLOADING → VERIFYING → READY → ACTIVE → CLOSED`

Also account for failure and cancellation states.

Verify ownership and cleanup behavior across:

- Activity recreation.
- Rotation.
- Locale changes.
- Navigation.
- Download cancellation.
- Network loss.
- Process death.
- Application restart.
- Cache eviction.
- Stale-session recovery.
- User sign-out and account switching.

The READY gate must be impossible to bypass.

A session must not become READY until every required asset has completed the required verification.

A partially downloaded, missing, corrupt, or unverified bundle must never be exposed as a valid reader-ready session.

Do not mistake the existence of a directory or manifest for a valid READY session.

Do not introduce Reader Engine functionality.

### ReaderEntryGate navigation and network policy

The previously approved behavior is:

- Explicitly closing ReaderEntryGate returns directly to Library.
- Losing internet while in the gate safely cancels the active download.
- Incomplete or unverified sessions must not be exposed.
- The user returns to Library with a clear message that internet access is required.
- Library search, filters, category selection, and scroll position must be preserved.
- Connectivity restoration must not automatically restart or reopen the gate.
- The user must explicitly initiate another attempt.

Do not retain a misleading PausedOffline/resume workflow.

Inspect the final implementation for obsolete `PausedOffline` branches and remove or adapt them only after tracing all dependencies.

## 6. Firestore Pagination and Database Efficiency

The approved Library pagination approach is bounded cursor pagination using Firestore document snapshots and document-ID ordering where appropriate.

Use:

- Document snapshots as cursors.
- `startAfter(lastDocumentSnapshot)`.
- Configurable bounded page sizes.
- No offset-based pagination.
- No downloading the entire catalog and slicing it in memory.

Verify:

1. No duplicate records across pages.
2. No unintended missing records.
3. Correct cursor reset when the underlying query changes.
4. Correct behavior for empty pages.
5. Safe handling of deleted or modified documents between page requests.
6. Safe concurrent Load More operations.
7. Cancellation of obsolete requests.
8. In-flight request deduplication.
9. Correct retry behavior.
10. Preservation of loaded items and cursor state during configuration changes when appropriate.

**Important:** Document-ID ordering is a pagination mechanism, not a substitute for Recently Added or Top Rated semantics.

- Recently Added must use actual `createdAt`.
- Top Rated must use valid real ratings.
- Stories with `ratingCount <= 0` must not appear in Top Rated.
- Unrated stories must remain available in the general Library.
- Do not invent metadata or sort semantics.
- Verify required query/index behavior before enabling a sort option.
- Do not deploy production indexes without explicit approval.

### Database architecture and scalability

Do not treat successful pagination as proof of an efficient database architecture.

Review the entire read/write strategy, including:

- Repository/Data Source separation.
- Firestore SDK isolation from UI.
- Fetching only required fields/documents where supported.
- Avoiding N+1 queries.
- Search debounce.
- Cancellation of obsolete requests.
- In-flight request deduplication.
- Explicit concurrency limits.
- Avoiding unnecessary real-time listeners.
- Bounded caching with documented freshness and invalidation.
- Account-switch and sign-out cache behavior.
- Writing only changed fields.
- Idempotent operations.
- Transactions and batching only when justified.
- Bounded retries using exponential backoff and jitter.
- Avoiding duplicate writes and request storms.

Keep the architecture ready to scale to a larger database plan without requiring a complete redesign.

Do not introduce unnecessary abstraction layers or premature multi-provider architecture.

### Required measurements

Where the available test environment permits, measure and report:

- Firestore reads and writes per user journey.
- Documents fetched per page.
- Requests per screen.
- Duplicate requests.
- Cancelled requests.
- Cache hits and misses.
- Query latency.
- Retry and failure rates.
- Downloaded bytes.
- Memory consumption and buffer bounds.
- Estimated database costs, clearly identified as estimates.

Do not fabricate measurements. If instrumentation or a suitable environment is unavailable, mark the measurement as not verified and explain what is required.

## 7. Preferences and Settings

The previously approved decision for deferred Reader and Audio settings is:

- Hide Auto Turn, SFX, Volume, and Text Scale controls during Phase 4/5.
- Do not create new DataStore values for settings that have no functional consumer.
- Do not write new Firestore values for these deferred settings.
- Preserve existing Firestore fields and values for backward compatibility.
- Never delete, reset, or overwrite existing user preference data merely because the controls are deferred.
- Document these settings as deferred to Phase 6.

Audit `UserPreferencesDataStore.kt`, `UserDataRepository.kt`, and all relevant call sites carefully.

Settings shown in Phase 4/5 must be genuinely functional.

Do not leave dead buttons, fake settings, or misleading controls.

Locale persistence and language switching must be correct.

Arabic/English and RTL/LTR support must be consistent if exposed.

Privacy and Terms entries must not point to fake or dead destinations.

Cache clearing must not delete active sessions.

Sign-out must be safe and must not destroy another user's active session.

## 8. Phase 4 Functional Correctness

Use real published catalog data only.

Verify:

- Missing author or synopsis fields are omitted rather than fabricated.
- Recently Added uses actual `createdAt`.
- Top Rated excludes `ratingCount <= 0`.
- Unrated stories remain visible in the general Library.
- No fake New badge.
- Search works correctly.
- Category filtering works correctly.
- Sorting preserves its documented semantics.
- Favorites are correctly persisted and scoped to the authenticated user.
- Loading, empty, error, and retry states work.
- Library state is preserved appropriately across navigation and configuration changes.
- Story Details receives the correct selected story.
- No screen performs network requests directly from composables.
- No unnecessary duplicate requests or recompositions.

## 9. Performance, Storage, and Download Reliability

Review the downloader and session manager in detail.

A concurrency limit of three is an acceptable initial design target, but verify the actual implementation rather than assuming the number itself guarantees safety.

Verify:

- Bounded concurrent downloads.
- Bounded memory usage.
- Bounded download buffers.
- Duplicate asset request suppression.
- Correct cancellation.
- Timeouts.
- Bounded retries.
- Byte-accurate progress.
- Storage preflight.
- Insufficient-storage handling.
- Integrity mismatch handling.
- Missing asset handling.
- Safe cleanup of incomplete sessions.
- No UI-thread blocking.
- No full narration loaded into RAM.
- Efficient image decoding.
- No duplicate network requests caused by recomposition.

Document the actual guarantees and limitations.

## 10. Testing — Execute, Do Not Merely Describe

Run every relevant check that can be executed safely.

At minimum:

### Schema
- `npm run test:schema`

### Studio
- `npm run test:studio`

### Android
Run the appropriate Gradle tasks for:

- Unit tests.
- Relevant JVM/Robolectric tests.
- Compilation.
- Lint, if configured.
- Debug APK assembly.
- Instrumentation tests, if a suitable environment exists.

Inspect the actual project scripts and Gradle configuration before choosing commands.

Do not assume the commands or test setup are unchanged.

### Important previous results

The previous execution recorded:

- Schema tests: 14/14 passed.
- Studio targeted tests: 10 tests, 6 passed and 4 failed because `fetch failed` occurred during named Firestore database setup (`clearAndSeedNamedDb`).

These are historical results, not proof of the current code.

Rerun the tests after reviewing the current changes.

The four Studio failures must remain classified as blocked/unverified if the test environment cannot reach the required service. Do not relabel network failures as passes.

Never seed, clear, or mutate production Firestore data to make tests pass.

Use an isolated test project, emulator, or deterministic mocks where available. If the required environment is unavailable, report the blocker and provide the exact next step.

### Required failure scenarios

Where technically possible, test:

- Invalid manifest.
- Unsupported schema version.
- Missing integrity metadata.
- Incorrect SHA-256.
- Incorrect byte count.
- Malicious URL.
- Redirect to untrusted host.
- Path traversal.
- Missing asset.
- Insufficient storage.
- Network loss.
- Cancellation.
- Retry.
- Process death.
- Cache eviction.
- Duplicate download requests.
- Concurrent Load More.
- Duplicate pagination results.
- Deleted records between pages.
- User ownership and account switching.
- Active-session cleanup.
- READY gate bypass attempts.

Distinguish clearly between:

- Passed.
- Failed.
- Blocked by environment.
- Not run.
- Not applicable.

A test that was not executed is not a passed test.

Unit tests do not prove physical-device or end-to-end behavior.

## 11. Physical Android Device Verification

A previous user-reported physical-device problem remains unresolved:

- No story content appeared.
- The app displayed `Reader Entry Blocked`.
- The error stated: `No verified ready story session is active, or temporary session files are missing.`

Do not claim this problem is fixed without direct evidence.

If you have access to a physical Android device, test the complete Phase 4/5 user journey with a real published test story:

1. Launch the app.
2. Authenticate.
3. Load the real published catalog.
4. Confirm that stories are visible.
5. Open Story Details.
6. Initiate the Reader Entry Gate.
7. Download the required bundle.
8. Verify all required assets.
9. Confirm READY state.
10. Verify temporary session files.
11. Verify safe behavior after cancellation and network loss.
12. Verify navigation back to Library.
13. Verify rotation and configuration changes.

If no physical device is available, explicitly mark device verification as BLOCKED.

Provide a precise manual test procedure for the user.

Do not fabricate device logs, screenshots, APK installation results, or successful end-to-end tests.

## 12. Production Safety

Without explicit user approval, do not:

- Deploy Firestore Rules.
- Deploy Firestore indexes.
- Modify production Firestore data.
- Clear or seed production databases.
- Change publisher authorization.
- Change Firebase project or named database configuration.
- Modify or republish CDN v001/v002.
- Perform production migrations.
- Change production secrets or credentials.

You may inspect local source and configuration files and run safe isolated tests.

Clearly report any production-side behavior that cannot be verified from the current workspace.

## 13. Fix Only Verified Issues Within Approved Scope

After completing the read-only review:

1. Create a prioritized issue list.
2. Identify each issue with exact file and code references.
3. Explain the technical impact.
4. Define the required correction.
5. Define acceptance criteria.
6. Define regression tests.
7. Implement the necessary corrections within the approved Phase 4/5 scope.
8. Avoid unrelated refactoring.
9. Preserve working features and existing user data.
10. Re-run all relevant tests after the fixes.

Do not hide or work around a failure by weakening validation, removing tests, changing expected behavior, or silently relaxing security.

## 14. Final Deliverable — Evidence-Based Audit Report

Provide a comprehensive final report that includes:

### A. Workspace and change summary
- Branch and HEAD.
- Exact changed-file list.
- Diff statistics.
- Summary of changes completed by the previous execution.
- Summary of additional changes made during this continuation.

### B. Requirement verification matrix

For every major Phase 4/5 requirement, report one of:

- VERIFIED
- PARTIALLY VERIFIED
- FAILED
- BLOCKED
- NOT TESTED

Include supporting evidence and exact file/test references.

### C. Issues and corrective actions

For every unresolved issue, provide:

- Severity: Critical / High / Medium / Low.
- Exact evidence.
- Affected file and code location.
- User or system impact.
- Exact remediation.
- Acceptance criteria.
- Regression test.

### D. Test results

For every command, provide:

- Exact command.
- Execution status.
- Actual result.
- Number of passed/failed tests where applicable.
- Relevant error output.
- Whether the result is independently reproducible.

### E. Security and storage audit

Explicitly verify:

- Strict CDN host/path allowlist.
- Redirect validation.
- Schema v1/v2/v3 compatibility.
- Integrity requirements.
- Temporary-only story storage.
- READY gate enforcement.
- Active-session ownership and cleanup.
- No permanent media cache.
- No offline reading.

### F. Database efficiency and scalability audit

Include:

- Data-flow architecture.
- Read/write strategy.
- Pagination semantics.
- Query/index requirements.
- Cache policy.
- Concurrency policy.
- Retry and cancellation policy.
- Measured efficiency metrics where available.
- Unverified measurements and why they could not be obtained.

### G. Remaining blockers

Clearly separate code defects from environment limitations, missing credentials, unavailable services, and unavailable physical-device access.

Do not disguise blockers as completed work.

## 15. Phase Approval Boundary

**Do not start Phase 6. Do not prepare or implement Reader Engine, Age Gate, or AdMob work as part of this continuation.**

Do not declare Phase 4/5 complete merely because some tests pass.

The phase can only be considered ready for user review after:

- All approved requirements have been audited.
- All in-scope critical/high issues have been corrected or explicitly presented for user decision.
- Relevant tests have been rerun.
- Evidence and limitations have been documented.
- The complete final diff has been reviewed.

End by presenting the consolidated report and waiting for the user's explicit approval.

Do not advance to another phase automatically.

**Priority: preserve existing work, finish the interrupted review, correct verified defects, and provide honest, reproducible evidence.**