# StoryMotion — Independent Investigation, Technical Validation, and Evidence-Based Resolution of Phase 4/5 Review Findings

## 1. Mission and Operating Principle

Continue working on the existing StoryMotion implementation. Do not restart the project, rebuild completed features, or replace working implementations without a demonstrated technical reason.

An independent GitHub review identified five potential issues in the current Phase 4/5 implementation. These findings are **investigation hypotheses, not confirmed defects**.

Your responsibility is to independently investigate each finding, inspect the actual implementation and its dependencies, determine whether the finding is technically correct, assess its real impact, and make the appropriate engineering decision.

Do not assume that the previous reviewer is correct.

Do not assume that the previous proposed solution is necessarily the best solution.

You have engineering authority to determine whether each finding is:
- Confirmed and requires correction.
- Partially correct and requires a different or narrower correction.
- Incorrect or already handled by the implementation.
- Intentional behavior that is consistent with the approved architecture.
- A design decision that cannot safely be inferred from the available requirements.

For every finding, explain your reasoning and support your conclusion with actual source-code references, query behavior, tests, or other verifiable evidence.

**The objective is technical correctness, architectural consistency, scalability, security, and preservation of existing functionality — not simply making the previous review findings disappear.**

If a finding is confirmed, choose and implement the most appropriate solution within the authorized scope.

If a finding is false, do not change working code merely to satisfy the previous review.

If an important product or architectural decision cannot be established from the existing requirements, do not invent a decision. Explain the conflict, present the technically justified alternatives, and request clarification only for that unresolved decision.

---

## 2. Repositories and Current Baseline

Android repository:

`Mina990/StoryMotionCode`

CDN repository:

`Mina990/storymotion-cdn`

Android package:

`com.storymotion.app`

Firebase project:

`storymotion-1d8cb`

Current Android `main` baseline observed during the previous review:

`87410efc8d5dc14f5c760348a06b81ff0ce13192`

Previous comparison baseline:

`39b15bba4774b714590e90e5df09ddd54b556d64`

Current CDN `main` baseline observed during the previous review:

`982f4e99b2b8a9068a36d36c333fbbc93b088d7a`

**Important:** Recheck the actual repository state and current branch before making any changes. The SHAs above are historical reference points, not permission to reset, overwrite, or discard newer work.

Work from the current authoritative `main` branch unless the actual repository state provides a compelling reason not to.

Do not merge stale or diverged branches without independently reviewing their complete differences and dependencies.

---

## 3. Mandatory Project Constraints

These requirements remain binding throughout this task.

### 3.1 Preserve the working application

The user has physically tested the application and reported that its current functionality works.

Treat that as user-confirmed device testing.

Preserve existing working behavior, screens, navigation, and features unless a specific confirmed defect requires a change.

Do not:
- Restart implementation from scratch.
- Replace entire modules unnecessarily.
- Remove features simply because they are not part of your preferred architecture.
- Perform broad refactoring unrelated to confirmed findings.
- Introduce regressions to existing flows.
- Change unrelated visual design or navigation.

Before changing any component, trace its actual dependencies and consumers.

### 3.2 Phase boundaries

The current scope is Phase 4 and Phase 5 only.

Phase 4:
- Library.
- Discovery.
- Story Details.
- Settings.
- Related UX and navigation.

Phase 5:
- Online catalog.
- Manifest validation.
- Temporary story download.
- Asset integrity verification.
- Reader-ready session preparation.

Do not implement Phase 6 or later.

Specifically, do not introduce:
- Reader Engine.
- Page-turning functionality.
- New reading/resume functionality.
- Age Gate.
- AdMob integration.
- Reader/Audio settings functionality.

### 3.3 Temporary story media and online-only architecture

The application is online-only.

Story media must remain temporary and session-scoped:

`cacheDir/story_sessions/{sessionId}/`

Do not introduce:
- Persistent story downloads.
- Offline reading.
- Permanent story-media storage.
- Story assets in `filesDir`.
- Public or external-storage story downloads.
- Room entities intended to store permanent story media.
- Permanent Coil disk caching for story media.

The full story bundle must be downloaded and verified before a future Reader can open it.

Use bounded RAM and bounded download buffers.

Handle operating-system cache eviction and missing temporary files safely.

Never delete an active session because of recomposition, rotation, or ordinary navigation.

### 3.4 Production safety restrictions

You are authorized to investigate, modify code, update local test fixtures, and update source-controlled rules/schema/tests where justified.

You are NOT authorized to:
- Deploy Firestore Rules to production.
- Modify production Firestore data.
- Perform production data migrations.
- Change production Firebase configuration.
- Deploy or modify production indexes.
- Change publisher authorization or ownership.
- Change Firebase project or named database configuration.
- Modify or republish production CDN content.
- Modify published CDN v001 or v002 content.
- Publish new production stories.
- Change production authentication configuration.

Any required production operation must be reported separately and must wait for explicit user approval.

### 3.5 No paid services

Do not introduce paid services, paid dependencies, or new recurring infrastructure costs.

---

# 4. Investigation Finding 1 — Deferred Reader/Audio Preferences Are Still Written to Firestore

## Previous observation

The previous review identified:

File:

`app/src/main/java/com/storymotion/app/data/remote/UserDataRepository.kt`

Around line 88:

`"preferences" to UserPreferences().toMap()`

This appears to write default preferences when creating a new user profile.

The reported fields include:
- `autoTurn`
- `narrationVolume`
- `sfxEnabled`
- `textScale`

These settings were explicitly deferred until the future Reader/Audio implementation.

The previous review also observed that Firestore Rules appear to require the preferences map and/or its fields. This may explain why the client writes those defaults.

## Investigation required

Do not immediately remove this field.

First investigate:

1. Every code path that creates a user profile.
2. Every code path that updates user preferences.
3. Whether the preferences map is required by current application functionality.
4. Whether any Phase 4/5 screen reads or modifies these fields.
5. Whether the fields are used by any existing feature beyond the future Reader.
6. Whether the current Firestore Rules require the fields for profile creation or subsequent updates.
7. Whether existing user documents contain these fields.
8. Whether profile creation and update operations use full-document replacement or partial updates.
9. Whether changing this representation could break old accounts or authentication flows.
10. Whether emulator tests accurately reflect the actual production Rules contract.

## Architectural context

The agreed decision is:

- Auto Turn, SFX, Volume, and Text Scale are deferred until Phase 6.
- Do not create or persist these settings in DataStore during Phase 4/5.
- Do not write new values to Firestore for settings that have no functional consumers.
- Preserve existing Firestore fields and values for backward compatibility.
- Do not delete, reset, or overwrite existing user preferences.
- Do not claim these settings are functional until the Reader/Audio engine consumes and applies them.

## Your engineering decision

Determine whether the current implementation violates this agreement.

If confirmed:
- Choose the safest compatible representation for newly created profiles.
- Consider the actual Firestore Rules contract rather than modifying client code in isolation.
- Ensure profile creation continues to work.
- Preserve all existing preference values in existing accounts.
- Avoid unnecessary writes and avoid overwriting unrelated user fields.
- Update local/source-controlled Rules and emulator tests only if justified.
- Do not deploy production Rules.

If not confirmed:
- Explain exactly why the current write is necessary or harmless.
- Show how the implementation preserves the deferred-settings decision.
- Provide code references and test evidence.

Do not assume that making the preferences map optional is automatically the correct solution. Evaluate compatibility and data integrity first.

---

# 5. Investigation Finding 2 — Progress UI and Progress Collection Reads May Be Premature

## Previous observation

The previous review identified these locations:

`LibraryViewModel.kt`

Around line 95:

`observeProgress(currentUserId)`

`StoryDetailsViewModel.kt`

Around line 141:

`observeProgress(currentUserId)`

`StoryDetailsScreen.kt`

Around lines 349–360:

Progress status is displayed, including states such as:
- Not started.
- In progress.
- Completed.

`StoryCard.kt`

Around line 188:

A completed badge is displayed.

The previous reviewer believes these features are premature because Reader progress, resume, and reset functionality were deferred until the future Reader phase.

The previous reviewer also raised a concern that observing the entire progress collection may produce unnecessary Firestore reads/listeners.

## Investigation required

Trace the complete progress data flow.

Inspect:

1. The Firestore progress collection structure.
2. The repository methods used to observe progress.
3. Whether these methods attach real-time listeners or execute one-time queries.
4. Whether they read the entire progress subcollection or use bounded queries.
5. Whether subscriptions are duplicated across screens or ViewModels.
6. Whether listeners are correctly cancelled when no longer needed.
7. Whether progress is actually updated by any current Phase 4/5 feature.
8. Whether progress information is required for an existing user-visible feature.
9. Whether the UI labels represent real persisted progress or inferred/default states.
10. Whether any existing tests depend on the progress UI or repository behavior.
11. Whether progress reads can grow proportionally with the number of stories or users.
12. Whether the same progress data is fetched repeatedly during navigation or recomposition.

## Architectural context

The agreed Phase 4/5 boundary defers functional Reader progress, resume, and reset behavior.

The application should not perform unnecessary database reads or maintain unnecessary real-time listeners.

However, existing progress documents must remain intact.

Do not delete or migrate user progress data.

Do not remove a repository API blindly if another legitimate feature depends on it.

## Your engineering decision

Determine whether these UI elements and subscriptions are legitimate Phase 4/5 functionality or premature Reader functionality.

If confirmed as unnecessary:
- Choose the least disruptive way to remove or defer the unnecessary UI and reads.
- Preserve existing Firestore progress documents.
- Avoid deleting data or changing its schema.
- Ensure listeners are not left active unnecessarily.
- Preserve unrelated Library and Story Details functionality.
- Add appropriate regression tests.

If the current behavior is justified:
- Explain which current feature requires it.
- Demonstrate why its reads/listeners are bounded and appropriately managed.
- Explain why it does not violate the agreed Phase 4/5 boundary.

Do not remove the progress system wholesale without tracing its dependencies.

---

# 6. Investigation Finding 3 — CDN Allowlist May Permit Unapproved Git References

## Previous observation

The previous review identified:

File:

`app/src/main/java/com/storymotion/app/model/CatalogRecord.kt`

Around lines 95 and 123:

`APPROVED_CDN_PATH_PREFIX = "/Mina990/storymotion-cdn/"`

The validation appears to check whether the URL path starts with this repository-wide prefix.

The concern is that this may permit paths under arbitrary branches or Git references, rather than restricting content to the approved production branch.

For example, the application might accept paths from:
- `main`
- Development branches.
- Feature branches.
- Pull request references.
- Other Git references.

The exact behavior must be established by inspecting the real URL parser and validation logic.

## Agreed security decision

The approved host is:

`raw.githubusercontent.com`

The approved repository is:

`Mina990/storymotion-cdn`

The selected policy is a strict raw.githubusercontent.com CDN path allowlist.

Do not broadly allow:
- `github.com`.
- Arbitrary redirect destinations.
- Arbitrary hosts.
- Unapproved repositories.
- Unapproved Git references.

Redirect destinations must also be validated.

## Investigation required

Inspect:

1. All code paths that accept CDN URLs.
2. URL parsing and normalization.
3. Hostname validation.
4. Repository/path validation.
5. Branch/reference validation.
6. URL-encoded path handling.
7. Path traversal possibilities.
8. Redirect behavior in the HTTP client.
9. Whether redirects are followed automatically.
10. Whether the final destination is revalidated before downloading.
11. Whether alternate URL representations or encoded characters can bypass validation.
12. Whether the manifest and every asset URL are subject to the same validation policy.

Do not rely only on a string-prefix check without evaluating normalization and encoding behavior.

## Your engineering decision

Determine whether the current implementation truly enforces the intended strict allowlist.

If it does not:
- Select a robust validation strategy.
- Restrict accepted production CDN paths to the approved repository and production reference/path policy.
- Validate redirect destinations.
- Reject untrusted hosts and unexpected Git references.
- Avoid introducing fragile URL matching.
- Keep manifest and asset validation consistent.

The previous review suggested pinning the path to:

`/Mina990/storymotion-cdn/main/`

Evaluate this suggestion against the actual CDN structure and all legitimate published story/version paths.

Do not blindly implement it if the actual content layout requires a more precise rule.

## Required security tests

Where applicable, test:

- Approved production `main` paths.
- Other branch names.
- Pull request references.
- Unexpected Git references.
- Different repositories.
- Different hosts.
- `github.com` URLs.
- Lookalike hostnames.
- Encoded path traversal.
- Double-encoded paths.
- Unexpected ports or URL schemes.
- Redirects to an unapproved host.
- Redirects to an unapproved repository or reference.
- Valid manifest and asset URLs.

Tests must exercise the actual production validation code, not a separate simplified implementation.

Do not modify or republish production CDN content.

---

# 7. Investigation Finding 4 — Search and Sorting May Operate Only on Loaded Catalog Pages

## Previous observation

The previous review identified:

`LibraryViewModel.kt`

Around lines 181–203:

`filterAndSort`, `topRatedStories`, and `recentlyAddedStories` appear to be derived from the currently loaded `recordsById`.

The initial catalog page reportedly contains 18 documents.

Additional pages are loaded through a Load More mechanism.

The concern is that local filtering and sorting over loaded records may produce incomplete results when the catalog contains more stories than the currently loaded pages.

Potential examples:

- A user searches for a story that exists in Firestore but has not yet been loaded.
- The story is absent from the visible search results.
- Top Rated may show the highest-rated story among loaded records rather than across the complete catalog.
- Recently Added may show the newest among loaded records rather than the newest across the complete catalog.

This may be a genuine scalability and correctness issue.

However, investigate the complete catalog processing pipeline before reaching a conclusion.

## Investigation required

Inspect:

1. The catalog repository and Data Source.
2. Firestore query construction.
3. Cursor pagination implementation.
4. Initial page size and configurable limits.
5. The actual query order.
6. Search implementation and its data source.
7. Category filtering behavior.
8. Top Rated implementation.
9. Recently Added implementation.
10. `LibraryCatalogProcessor` and all relevant helper classes.
11. Whether the backend query already applies filters or ordering.
12. Whether the local processor receives all records or only the current page.
13. Whether search is intended to be global or limited to loaded records.
14. Whether the UI communicates any loaded-subset limitation.
15. Whether Firestore indexes support the required queries.
16. Whether current query semantics can remain correct when the catalog grows substantially.

## Critical distinction

Do not confuse pagination order with business sorting semantics.

Document ID ordering is not equivalent to:
- Recently Added.
- Top Rated.

The previously agreed pagination requirements remain mandatory:

- Use Firestore document snapshots as cursors.
- Do not use offsets.
- Use deterministic ordering.
- Use `startAfter(lastDocumentSnapshot)`.
- Use configurable bounded page sizes.
- Prevent duplicate or missing records across pages.
- Handle empty pages, deleted documents, retries, and concurrent Load More requests.
- Preserve cursor and loaded items across operations that do not change the underlying query.
- Reset the cursor when the underlying query changes.
- Define behavior for records added, deleted, or modified between page requests.
- Separate pagination order from business sorting semantics.

## Your engineering decision

Determine which operations are actually incomplete and whether the current behavior is misleading.

If confirmed:
- Choose the correct server-side query strategy where supported.
- Use real `createdAt` data for Recently Added if available and reliable.
- Use valid rating data for Top Rated if available and reliable.
- Verify required Firestore indexes and query semantics.
- Do not silently use document ID order as a substitute.
- Do not download the entire catalog to the client as a workaround.
- Do not introduce unbounded loading.
- Do not invent ratings, timestamps, categories, or catalog metadata.
- If a global operation cannot currently be implemented correctly, clearly expose its limitation or defer the feature rather than presenting a loaded-subset result as a global result.

If the current implementation is already correct:
- Demonstrate how global search and sorting work across unloaded pages.
- Provide the actual query semantics and evidence.
- Explain why the previous concern does not apply.

## Index and production restrictions

You may inspect existing index definitions and test query requirements.

You may update source-controlled index configuration or test fixtures if justified.

You must not deploy production indexes or change production Firebase configuration.

If an index is required but not deployed:
- Identify the exact collection, filters, ordering, and composite index fields.
- Explain which functionality depends on it.
- Report it as a deployment dependency.
- Do not silently weaken the query or return incorrect results.

---

# 8. Investigation Finding 5 — Schema v3 Page Audio Clip Contract May Be Inconsistent

## Previous observation

The previous review found a possible discrepancy between the implementation report and the actual v3 schema.

The implementation report reportedly described `page_audio_clip` as a required or supported v3 asset type.

However, the previous source inspection found:

`StoryManifestCompat.kt`

`ManifestV3Page` appeared not to expose a page audio clip property.

And:

`schema/story-manifest-v3.schema.json`

The page schema appeared not to define an `audioClip` field, while using:

`additionalProperties: false`

The published v2 `lighthouse_signal` manifests also appeared not to include page-level audio clips.

Older v1/root schema behavior reportedly supported page audio clips.

This may be:
- An accidental omission.
- An intentional v3 redesign.
- A difference between asset types and page-level fields.
- An inaccurate implementation report.
- A feature that is not required by the current product contract.

Do not assume any of these explanations.

## Investigation required

Inspect:

1. The complete v1, v2, and v3 schemas.
2. All Kotlin manifest models.
3. Schema validation logic.
4. Manifest compatibility and version detection.
5. Required and optional asset definitions.
6. The admin.html authoring and validation implementation.
7. Existing published story manifests.
8. Existing test fixtures.
9. The historical contract for page-level audio.
10. Whether the future Reader architecture requires page-level audio clips.
11. Whether the v3 contract explicitly removes or replaces this capability.
12. Whether implementation reports accurately describe the actual schema.

## Your engineering decision

Determine whether page-level audio clips are part of the intended v3 contract.

If they are:
- Identify the correct schema representation.
- Ensure the JSON Schema, Kotlin models, validation logic, admin authoring, and tests agree.
- Define whether the field is required or optional.
- Define its integrity metadata requirements.
- Preserve backward compatibility with existing v1/v2 content.
- Do not publish or modify production stories.

If they are intentionally excluded:
- Confirm the evidence for that design decision.
- Correct inaccurate reports and documentation.
- Explain how the future product requirements are handled.
- Ensure no required functionality is silently lost.

If the available product requirements do not establish the intended behavior:
- Do not invent a contract.
- Present the exact ambiguity and the available technically valid options.
- Request a decision before making an irreversible schema change.

**Do not add a field merely because the previous reviewer expected it. Likewise, do not remove or ignore a supported feature without evidence that the new schema intentionally excludes it.**

---

# 9. Mandatory Database Architecture and Scalability Review

In addition to the five findings, verify that the existing implementation satisfies the project's mandatory database architecture requirements.

The project requires a modern, efficient, measurable, and scalable read/write/data-flow strategy from the beginning.

Inspect the actual architecture and identify any remaining gaps.

## Required principles

### Architecture boundaries
- Clear Repository/Data Source boundaries.
- Firestore SDK isolated from UI.
- UI must not directly construct or execute Firestore queries.
- Provider details should remain behind replaceable interfaces.
- Avoid premature multi-provider overengineering.

### Read efficiency
- Fetch only fields and documents actually required.
- Avoid N+1 query patterns.
- Avoid duplicate requests.
- Debounce search where appropriate.
- Cancel obsolete requests.
- Deduplicate in-flight requests.
- Bound concurrent network/database operations.
- Avoid unnecessary real-time listeners.
- Avoid request storms during navigation, recomposition, or rapid input.

### Pagination
- Bounded cursor pagination.
- Correct query semantics.
- Stable ordering.
- Explicit behavior for changing records.
- No unbounded catalog loading.

### Caching
- Bounded cache size.
- Explicit freshness policy.
- Clear invalidation behavior.
- Correct behavior on sign-out and account switching.
- No permanent story-media caching.
- Distinguish catalog metadata caching from story-media storage.

### Write efficiency and correctness
- Write only changed fields.
- Avoid redundant writes.
- Use idempotent operations where appropriate.
- Use batching or transactions only when justified.
- Prevent accidental overwriting of unrelated profile fields.
- Use bounded retries with exponential backoff and jitter where appropriate.

### Reliability and concurrency
- Prevent duplicate concurrent operations.
- Avoid uncontrolled retries.
- Handle cancellation correctly.
- Ensure stale requests cannot overwrite newer UI state.
- Handle sign-out and account switching safely.

### Data model
Inspect for:
- Duplicate data.
- Unbounded arrays or documents.
- Contention-prone documents.
- Query/index implications.
- Security Rules implications.
- Migration and backward-compatibility risks.

Do not change production data or schema without explicit authorization.

## Required measurement strategy

Do not claim that the database architecture is efficient merely because pagination works or tests pass.

Identify and measure, where feasible:

- Firestore document reads per user journey.
- Firestore writes per user journey.
- Requests per screen.
- Duplicate requests.
- Cancelled requests.
- Query latency.
- Cache hit/miss behavior.
- Retry counts and failures.
- Memory usage.
- Downloaded bytes.
- Estimated database cost.

Clearly distinguish:
- Actual measured values.
- Test-environment observations.
- Estimates.
- Unverified assumptions.

Do not invent performance or cost measurements.

Provide a data-flow diagram and a concise operation-level policy describing which data is read, written, cached, invalidated, and why.

Use realistic bounded-load and concurrency tests where practical.

---

# 10. Testing and Evidence Requirements

The previous implementation report claimed:

- Schema tests: 14/14.
- Studio tests: 17/17.
- Firestore Rules emulator tests: 7/7.
- Android tests: 39/39.
- APK build succeeded.
- Lint succeeded.

These are previous execution claims, not automatic proof that the current code passes.

Re-run the relevant tests against the actual current code after your investigation and any corrections.

Do not fabricate or infer successful test execution.

For every test category, report:

- Exact command.
- Actual execution result.
- Passed count.
- Failed count.
- Skipped count.
- Relevant logs or failure output.
- Environment limitations.
- Whether the test exercises the real implementation or only isolated logic.

At minimum, assess:

1. Android unit tests.
2. Android build.
3. Android lint.
4. Schema validation tests.
5. Admin/Studio tests.
6. Firestore Rules emulator tests.
7. URL allowlist and redirect security tests.
8. Pagination correctness tests.
9. Search and sorting correctness tests.
10. User profile creation and preference compatibility tests.
11. Progress listener lifecycle tests.
12. Manifest compatibility tests.
13. Temporary session cleanup and asset integrity tests.

Add regression tests for confirmed defects.

Do not claim physical-device testing was repeated unless you actually performed it. The user's previously reported physical-device test remains user-confirmed, but it does not replace the need for targeted regression testing.

If a test cannot be run because of environment limitations, state that explicitly and identify what evidence is still missing.

---

# 11. Change Management and Git Discipline

Before changing code:

1. Inspect the current branch and working tree.
2. Identify all existing modifications.
3. Review the relevant files and their dependencies.
4. Establish the exact current baseline.
5. Record the investigation conclusions for each finding.

Do not:
- Reset the repository.
- Force-push.
- Discard existing changes.
- Rewrite unrelated history.
- Merge stale branches blindly.
- Make broad unrelated commits.
- Hide failed tests.
- Claim a commit exists unless it is visible in Git.

Implement only confirmed and justified corrections.

Keep changes focused and logically grouped.

Preserve existing working functionality.

After implementation:
- Run relevant tests.
- Review the final diff.
- Check for accidental unrelated changes.
- Verify that no production configuration or data was changed.
- Commit changes only if the repository workflow permits it and the changes are verified.
- Report the exact commit SHA if a commit was actually created.

If Git operations are unavailable, report that limitation. Do not fabricate commit metadata.

---

# 12. Required Final Report

Return a structured report with the following sections.

## A. Executive Summary

Summarize:
- What was investigated.
- Which findings were confirmed.
- Which findings were partially confirmed.
- Which findings were rejected.
- Which corrections were implemented.
- Which issues remain unresolved.

## B. Finding-by-Finding Decision Matrix

Use a table:

| Finding | Previous Concern | Investigation Evidence | Your Conclusion | Actual Impact | Decision |
|---|---|---|---|---|---|

For each of the five findings, explicitly classify it as:

- Confirmed.
- Partially confirmed.
- Not confirmed.
- Intentional behavior.
- Requires product decision.

Do not leave any finding without a conclusion.

## C. Technical Evidence

For every conclusion provide:
- Exact file paths.
- Relevant classes/functions.
- Line references where available.
- Relevant query or data-flow behavior.
- Relevant test evidence.
- Explanation of why the evidence supports your conclusion.

Clearly distinguish facts from inference.

## D. Engineering Decisions

For each confirmed or partially confirmed issue, explain:

1. Why the issue exists.
2. Why the selected solution is appropriate.
3. What alternatives were considered.
4. Why the selected approach is safer or more scalable.
5. What compatibility risks exist.
6. How existing user data and behavior are preserved.

For rejected findings, explain why no change was necessary.

## E. Implemented Changes

List:
- Files changed.
- Purpose of each change.
- Behavior before and after.
- Tests added or modified.
- Compatibility considerations.

## F. Database Architecture Report

Include:
- Data-flow diagram.
- Repository/Data Source boundaries.
- Read/write policies.
- Pagination and query semantics.
- Cache policies.
- Request deduplication and concurrency controls.
- Retry policies.
- Measurement results.
- Cost estimates, clearly labeled as estimates.
- Remaining scalability risks.

## G. Test Evidence

Provide exact commands and actual results.

Do not use general statements such as "all tests passed" without showing which tests were executed.

## H. Production and Deployment Dependencies

List anything that would require:
- Production Firestore Rules deployment.
- Production index deployment.
- Production Firebase configuration changes.
- Production data migration.
- CDN publication or modification.

Do not perform these operations.

## I. Remaining Decisions and Blockers

For every unresolved issue:
- Explain the exact ambiguity.
- Explain why it cannot be safely inferred.
- Present the technically valid alternatives.
- Recommend an option with rationale.
- Ask only the specific question needed to proceed.

Do not hide unresolved decisions inside a general summary.

## J. Final Git State

Report:
- Repository.
- Branch.
- Starting commit.
- Final commit, if created.
- Working-tree status.
- Changed files.
- Whether all changes are committed.
- Whether any production resources were touched.

---

# 13. Completion and Approval Boundary

This task is limited to investigating and resolving the five findings and verifying the relevant Phase 4/5 architecture.

Do not begin Phase 6.

Do not implement Reader Engine, Age Gate, or AdMob.

Do not interpret completion of this task as automatic approval of Phase 4/5.

The final report must allow the user to independently understand what was confirmed, what was changed, what remains uncertain, and what evidence supports the result.

Wait for the user's explicit review and approval before advancing to another phase.

## Final Instruction

Think independently.

Investigate before modifying.

Use evidence rather than assumptions.

Preserve what already works.

Choose technically justified solutions rather than mechanically following suggested fixes.

If the previous review is wrong, say so clearly and prove it.

If the previous review is right, correct the problem carefully and verify the correction.

The quality of the engineering decision matters more than the number of changes made.