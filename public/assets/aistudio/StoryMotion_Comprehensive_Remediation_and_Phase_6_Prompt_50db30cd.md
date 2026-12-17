# StoryMotion --- Comprehensive Remediation, Verification, and Phase 6 Engineering Execution Brief

**Document type:** Implementation and verification brief for an
autonomous coding agent\
**Project:** StoryMotion Android application and supporting story CDN /
authoring repository\
**Prepared:** 2026-12-01\
**Primary language of this brief:** English\
**Execution style:** Evidence-driven, incremental, security-first,
cost-aware\
**Important:** This brief is an engineering specification. It does not
prescribe a specific class layout, library wrapper, state-management
pattern, or exact code implementation unless a constraint below requires
it. Select the most maintainable solution that fits the existing
architecture, and explain material trade-offs.

------------------------------------------------------------------------

# 1. Mission and Expected Outcome

You are responsible for performing a fresh, comprehensive engineering
audit of StoryMotion, correcting verified defects and incomplete work
from earlier phases, and preparing Phase 6 (Reader Engine, Audio Engine,
Age Eligibility, and AdMob integration) for implementation.

The work must not be based on assumptions that prior AI-generated
reports are accurate. Inspect the actual current repositories, code,
tests, manifests, Firestore rules, authoring tool, configuration, and
commit history. Establish what is genuinely implemented, what is tested,
what is only claimed, what is incomplete, and what remains a product or
policy decision.

The intended outcome is:

1.  A traceable audit of all relevant earlier phases and decisions.
2.  A verified remediation of outstanding Phase 4/5 defects and any
    prerequisite blockers discovered in earlier phases.
3.  A clear Phase 4/5 readiness and acceptance report, supported by
    repeatable test evidence.
4.  Phase 6 implemented only after the prerequisite phase gate and
    explicit user approval described in Section 3.
5.  Comprehensive automated and manual verification of Phase 6, with
    repeated fix-test cycles until acceptance criteria pass or a genuine
    external blocker is documented.
6.  Updated technical documentation, test evidence, and operational
    notes.
7.  Changes committed to appropriate branches in the connected GitHub
    repositories and submitted as pull requests where repository
    permissions permit. Do not merge pull requests or deploy production
    changes without explicit authorization.

Do not optimize for the number of files changed or for a quick "all
done" response. Optimize for correctness, maintainability, security,
user experience, verifiable behavior, and predictable operating cost.

# 2. Project Identity and Repository Baseline

Use these identifiers as initial reference points. Re-check the current
default branches and latest commits before doing any work; never assume
these SHAs remain current.

## 2.1 Android application

-   Repository: `Mina990/StoryMotionCode`
-   Package / application ID: `com.storymotion.app`
-   Firebase project: `storymotion-1d8cb`
-   Firestore named database ID:
    `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3`
-   Previously reviewed `main` commit:
    `f27e365ddd7428cad68c8a2a9d65c1db12935a2a`
-   Previous commit URL:
    https://github.com/Mina990/StoryMotionCode/commit/f27e365ddd7428cad68c8a2a9d65c1db12935a2a

## 2.2 Story CDN and authoring assets

-   Repository: `Mina990/storymotion-cdn`
-   Previously reviewed `main` commit:
    `982f4e99b2b8a9068a36d36c333fbbc93b088d7a`
-   Previous story inventory included `stories/lighthouse_signal`, with
    legacy and newer version directories.
-   Previous CDN tree URL:
    https://github.com/Mina990/storymotion-cdn/tree/main/stories/lighthouse_signal

## 2.3 Publisher identity used by the existing project

The existing Firestore rules and Studio implementation have used a
single publisher identity. Verify the current implementation and
configuration rather than copying these values into new client-side
code:

-   Publisher UID: `<CONFIGURED_PUBLISHER_UID>`
-   Publisher email: `<CONFIGURED_PUBLISHER_EMAIL>`

Never introduce private credentials, service-account keys, signing keys,
access tokens, or secrets into source control, logs, screenshots,
reports, or client binaries.

## 2.4 Known Android build configuration to verify

The last reviewed Android Gradle configuration showed:

-   `minSdk = 26`
-   `targetSdk = 36`
-   `compileSdk = 36` with a minor API level configured
-   Kotlin / Jetpack Compose / Firebase-based Android application
-   Existing AI Studio signing configuration that must not be casually
    removed or altered.

Inspect the actual version catalog, Gradle wrapper, plugin versions, SDK
configuration, and dependency graph. Do not upgrade build tools or
dependencies merely to make the project look newer. Upgrade only where
required for compatibility, security, support, or Phase 6, and explain
the impact.

# 3. Mandatory Execution Governance and Approval Gates

## 3.1 Sequential phase governance

StoryMotion follows this lifecycle:

**Audit → Plan/Findings → User approval where required → Implementation
→ Independent verification → Remediation → Re-verification → User phase
acceptance.**

Do not treat the presence of code, a successful build, or an AI agent's
claim as proof that a phase is complete.

The user has requested this comprehensive plan and Phase 6 scope.
However, the existing project workflow requires Phase 4/5 to be
independently verified and explicitly accepted before Phase 6
implementation begins.

Therefore:

1.  Start with the complete audit and remediation of prerequisite work.
2.  Do not begin Phase 6 implementation while Phase 4/5 has unresolved
    release-blocking defects or lacks the required acceptance evidence.
3.  Produce a concise but complete Phase 4/5 gate report, including all
    test results and remaining risks.
4.  Stop and request the user's explicit approval to cross the Phase 4/5
    → Phase 6 boundary.
5.  Once the user approves, implement Phase 6 under this specification.
6.  Do not begin Phase 7 or Phase 8.

The user's request to prepare this brief is not permission to deploy
production Firebase rules, indexes, data migrations, CDN releases,
publisher changes, AdMob production IDs, or merge a pull request.

## 3.2 Scope control

-   Do not remove working functionality without tracing dependencies and
    documenting the reason.
-   Do not silently change existing product behavior, schema
    compatibility, user data, or security boundaries.
-   Do not implement Phase 7 page-turn effects in Phase 6.
-   Do not add unrelated features, social functionality, subscriptions,
    in-app purchases, analytics SDKs, or paid infrastructure.
-   Do not introduce a new paid service or dependency without explicit
    approval.
-   Do not create mock catalog metadata, fabricated ratings, placeholder
    production stories, or false test data in production.
-   Test fixtures and emulator-only data are allowed when clearly
    isolated from production.
-   Do not make destructive changes to production data or existing CDN
    story versions.

## 3.3 Evidence and status vocabulary

Every requirement in the audit ledger must use exactly one of these
statuses:

-   **Verified complete:** inspected implementation and repeatable test
    evidence both support the requirement.
-   **Implemented, not verified:** implementation exists but required
    test evidence is absent or insufficient.
-   **Partially implemented:** only part of the requirement is
    implemented.
-   **Not implemented:** no effective implementation exists.
-   **Regression:** previously working behavior is now broken.
-   **Blocked:** cannot safely proceed because an external dependency,
    product decision, credential, permission, or environment is
    unavailable.
-   **Not applicable:** explain why, with evidence.

For every defect, record:

-   Unique finding ID.
-   Exact repository, file, symbol, and line range or reproducible
    location.
-   Observed behavior and evidence.
-   Expected behavior and the decision/specification it violates.
-   Severity: Critical / High / Medium / Low.
-   User impact, security impact, data-integrity impact, and cost
    impact.
-   Root cause, not merely the visible symptom.
-   Proposed remediation and alternatives considered.
-   Acceptance criteria.
-   Automated regression tests and any required manual test.
-   Actual verification result, environment, date, and artifact/log
    reference.

Never state that a test passed unless it was actually run. Never invent
device tests, screenshots, build results, Firebase emulator output,
performance measurements, CI runs, commits, or PR URLs.

# 4. Product Decisions That Must Be Preserved

The following are the user's current approved product decisions.
Preserve them unless a contradiction or legal/policy requirement makes
implementation unsafe; in that case, explain the conflict and request a
decision instead of silently changing them.

## 4.1 Online-only story access

-   StoryMotion is online-only.
-   There is no offline story library, no permanent story download, and
    no durable local story-media cache.
-   The complete required story bundle must be prepared and
    integrity-verified before entering the Reader.
-   Temporary story media may exist only under
    `cacheDir/story_sessions/{sessionId}/`.
-   Never place story media in `filesDir`, external storage, public
    downloads, Room permanent media entities, or a permanent media
    cache.
-   Use disk-backed temporary media and bounded RAM/download buffers.
-   Handle OS cache eviction and missing temporary files safely.
-   Do not delete a valid active session because of recomposition,
    rotation, ordinary navigation, or an unrelated UI lifecycle event.
-   Coil disk caching must remain disabled for story media. Memory
    caching is permitted only when lifecycle-safe and bounded.
-   Clean incomplete temporary files safely. Never delete a different
    valid active session.
-   On sign-out, ensure all user-scoped temporary sessions are cleaned
    up according to the existing approved lifecycle.
-   Do not claim public GitHub CDN URLs provide DRM or prevent direct
    access.

## 4.2 ReaderEntryGate and connectivity behavior

-   Explicitly closing ReaderEntryGate returns directly to Library.
-   If connectivity is lost while the Gate is preparing a story: cancel
    the active download safely, release resources, do not expose an
    incomplete or unverified session, and return to Library with a
    clear, non-blocking "internet required" message.
-   Preserve Library state, including search, category, filters, and
    scroll position.
-   Do not automatically reopen the Gate or restart the download when
    connectivity returns. The user must initiate the action again.
-   Do not redirect automatically to Story Details when the Gate closes
    or connectivity is lost.
-   Story Details remains a normal navigation destination.
-   Do not invent a `PausedOffline` or resume state that was not
    approved.

**Open behavior requiring explicit product clarification if not already
settled in project documentation:** what should happen if connectivity
is lost after the user has entered the Reader with a fully downloaded
and verified temporary session. Do not silently equate this with Gate
connectivity loss. Present the exact alternatives and implications to
the user before implementing a new behavior.

## 4.3 Temporary media integrity and CDN validation

-   Maintain a strict host allowlist for `raw.githubusercontent.com` and
    the approved repository/path only.
-   Validate every redirect destination; do not broadly allow
    `github.com`, arbitrary GitHub repositories, arbitrary branches, or
    arbitrary hosts.
-   Inspect the actual CDN inventory before changing schema or media.
-   Schema v3 must require `sha256` and `sizeBytes` for every required
    asset.
-   Android must identify and validate Schema v1, v2, and v3 correctly.
-   Legacy compatibility must never weaken integrity guarantees
    silently.
-   Distinguish fully verified assets from legacy/partially verified
    assets in internal models and diagnostics.
-   The root `admin.html` is the current canonical authoring tool unless
    repository references prove otherwise.
-   Keep `admin.html` aligned with Schema v3 authoring and validation.
-   Do not publish or modify production stories as part of a
    schema/tooling fix.
-   Do not alter CDN `v001` or `v002` story versions.
-   Do not deploy CDN changes or change public production content
    without explicit approval.

## 4.4 Reader and audio behavior decisions

The user has provisionally approved the following Phase 6 behavior:

1.  **Schema v1:** Support fully only if accurate synchronization can be
    demonstrated with evidence. Do not claim support merely because
    parsing succeeds.
2.  **Auto Turn:** Disabled by default. When disabled, playback stops at
    the end of the current page; it must not automatically advance to
    the next page.
3.  **Teen-to-adult transition:** Reconfirmation is required before
    treating a user as 18+.
4.  **Under-minimum age:** Do not persist an underage status. If a user
    declares an age below the minimum, offer a correction/reconfirmation
    for a possible input mistake; if they confirm they are below the
    minimum, deny access and do not store an underage profile flag.
5.  **Ad placements:** Ads may be considered between stories or after
    story completion, never as an interruption during active reading or
    narration.
6.  **Restarting a story:** Preserve existing progress until the user
    explicitly confirms replacing/resetting it.
7.  **Story completion:** Show a completion screen with Replay and
    Return to Library actions.

Additional standing decisions:

-   No background playback is approved. Pause playback when the app
    leaves the active reading experience.
-   Phase 6 uses a simple, stable 2D page presentation.
    Physical-book/page-turn effects belong to Phase 7. Do not introduce
    3D, perspective, or `rotateY` page-turn effects in Phase 6.
-   Reader/Audio settings were intentionally deferred from Phase 4/5
    until they have real functional consumers in Phase 6.
-   Preserve existing preference values and backward compatibility. Do
    not reset or overwrite legacy settings.
-   Do not add new Firestore preference writes for settings that have no
    functional consumer.
-   The user expects functional settings to include Auto Turn, SFX,
    narration volume, and text scale only when the Reader/Audio engine
    actually consumes and applies them.
-   Respect the existing preference schema and defaults after inspecting
    them. Do not invent defaults where the project already defines them.

## 4.5 Age and content model: launch from 13+

The latest user decision supersedes the earlier minimum-age-16 launch
proposal.

At launch, StoryMotion's internal age bands are:

-   `AGE_13_15`
-   `AGE_16_17`
-   `AGE_18_PLUS`

The content access rule is:

-   A user may access content rated for their own age band and lower
    bands.
-   A user must not see content rated for a higher band.
-   A `AGE_13_15` user may access 13--15 content.
-   A `AGE_16_17` user may access 13--15 and 16--17 content.
-   A `AGE_18_PLUS` user may access all three bands.
-   No under-13 account access is part of this launch scope.

Use one StoryMotion app and one shared catalog architecture. Do not
create separate apps or duplicate story catalogs for each age band.

Content classification must be explicit and fail closed:

-   Every published story must have a valid minimum age/content band.
-   Missing, malformed, unknown, or unsupported age classification must
    not default to the least restrictive category.
-   Do not expose ineligible story titles, descriptions, covers, search
    results, categories, recommendations, or detail metadata through the
    normal app experience.
-   Re-check eligibility before preparing a story session, not only when
    rendering Library cards.
-   Clear or invalidate age-scoped caches when the user's age category
    changes.
-   Keep age classification separate from content descriptors such as
    violence, language, frightening themes, substance use, or sexual
    content. Do not assume one age band alone communicates every content
    risk.
-   Define and document content-rating authoring and review rules for
    Studio; do not fabricate ratings.

### Age declaration, privacy, and limits

-   The user prefers a simple self-declared age flow, no
    identity-verification provider, and no collection/storage of full
    date of birth.
-   Persist only the minimum necessary age-band information, not full
    DOB or exact age.
-   Do not store an underage status for users who confirm they are below
    13.
-   If the user declares below 13, show a neutral
    correction/reconfirmation step. If they confirm under 13, deny
    access and return/exit safely.
-   A self-declared age is not age verification. It cannot detect
    deliberate misrepresentation. Do not claim otherwise.
-   Do not add biometric, government-ID, face estimation, third-party
    identity verification, or additional personal-data collection.
-   A stored age band cannot automatically reveal the user's 18th
    birthday if DOB is not stored. Do not pretend that it can. Provide a
    transparent, low-friction user-initiated age-category
    update/reconfirmation path and document this limitation.
-   If a scheduled or periodic reconfirmation is proposed, do not invent
    its cadence. Present the privacy/UX trade-off for approval first.
-   The age gate is an eligibility and policy UX control, not DRM.
    Public CDN assets remain directly addressable if their URLs are
    known.
-   Do not claim strong protection against deliberate age falsification
    without a trusted age-assurance mechanism.

### Critical separation of age concepts

Keep these concepts distinct in code, documentation, tests, and Play
release notes:

1.  StoryMotion self-declared age band.
2.  Story content minimum age / content rating.
3.  Google Play Console target audience.
4.  Legal age of majority / child definition in a user's jurisdiction.
5.  Ad SDK age-restricted treatment and privacy/consent status.

Do not infer one from another. Do not claim the app's Play Console
target audience has been configured. Do not change Play Console
settings.

Google Play currently warns that its 13--15 and 16--17 age groups may be
considered to include children in some locales, and that target audience
must reflect the app's actual design and content. A neutral age gate or
hidden child content does not automatically remove Families-policy
obligations if the app is actually designed for children. The executor
must re-check the current official policies at implementation time and
produce a written compliance assessment.

# 5. Previous Audit Baseline: Findings to Re-Verify

The following are not automatically confirmed current defects. They are
findings or risks from the latest prior static source review. Re-open
the current code and determine whether each issue remains, was fixed, or
was never a defect. Do not blindly apply an old recommendation.

## 5.1 Progress snapshot/cache correctness

Previously observed in `UserDataRepository.kt`:

-   `fetchProgressSnapshot()` appeared capped at 200 documents.
-   A cached progress map could be treated as authoritative even when
    the requested story was absent from the cached map.
-   A cache miss could therefore be confused with "no progress" instead
    of triggering a direct document lookup.
-   `saveProgress()` might not update or invalidate the cached snapshot.
-   Error handling may return an empty list, which risks conflating a
    failed read with a genuinely empty collection.

Required audit:

-   Distinguish `NotFound`, `LoadError`, and successful progress
    retrieval.
-   A cache miss for one story must not be treated as definitive absence
    unless the cache is known complete for that query scope.
-   Verify cache update/invalidation after create, update, delete,
    sign-out, account switch, and session closure.
-   Define behavior for more than 200 progress records without unbounded
    reads.
-   Use direct document lookup or bounded pagination where appropriate.
-   Ensure a failed network request never silently renders "not started"
    as if it were confirmed data.
-   Add tests for cache hit, cache miss, stale cache, read failure,
    account switch, and large collections.

## 5.2 Favorites, ratings, and progress collection limits

Previously observed collection listeners/queries appeared to cap user
subcollections at 200 documents.

Audit each collection independently:

-   Favorites.
-   Ratings.
-   Reading progress.

A limit is not inherently wrong; it is unsafe when the UI presents a
partial collection as complete. Determine the actual UI need and use
bounded pagination, targeted lookup, aggregation, or a clearly scoped
subset. Do not replace a bounded query with an unbounded listener or
unbounded load.

Test behavior above the current cap and document whether the UI is
complete, paginated, or intentionally limited.

## 5.3 Library request lifecycle and pagination

Previously observed in `LibraryViewModel.kt`:

-   `catalogEpoch` appeared to prevent stale results from being applied,
    but did not necessarily cancel obsolete network/database work.
-   Refresh may rebuild pagination and discard already loaded
    records/state.
-   Search/category/sort/refresh and Load More concurrency need
    additional verification.

Audit and ensure:

-   Real cancellation of obsolete requests where supported, not merely
    ignoring stale results.
-   In-flight request deduplication.
-   A single bounded Load More operation at a time.
-   Correct cancellation when filters or query inputs change.
-   Stable cursor and loaded records when appropriate.
-   Cursor reset only when the underlying query semantics change.
-   Refresh behavior is explicit and does not accidentally duplicate or
    lose records.
-   Preserve user-visible Library state during ReaderEntryGate
    cancellation.
-   Instrument request counts and latency without logging personal data.

## 5.4 Deferred preferences still written during profile initialization

Previously observed `ensureUserProfileInitialized()` behavior appeared
to write default values for fields such as:

-   `autoTurn`
-   `narrationVolume`
-   `sfxEnabled`
-   `textScale`

The Firestore rules/blueprint also appeared to require a preferences
map.

This conflicts with the earlier decision to defer Reader/Audio
preferences until Phase 6 consumers exist. Re-evaluate the current
implementation and decide whether the stored defaults are a deliberate
schema-staging requirement or an unnecessary write.

Requirements:

-   Do not delete, reset, overwrite, or migrate existing user preference
    values without approval.
-   Do not add new writes for non-functional settings.
-   If defaults must remain for schema compatibility, document why,
    measure the write impact, and ensure the Reader/Audio engine
    actually consumes them in Phase 6.
-   Avoid rewriting the whole preferences map when only one field
    changes.
-   Update only changed fields and preserve unknown/legacy fields.
-   Never write on every recomposition or playback tick.

## 5.5 Legacy duplicate Studio/admin HTML file

Previously observed:

-   Root `admin.html` appeared to be the current canonical Schema v2/v3
    authoring tool.
-   `public/assets/aistudio/admin_01653fc0.html` appeared older and
    lacked current validation/authorization behavior.
-   It contained legacy GitHub Token/Firebase paths.
-   `firebase.json` did not appear to configure Hosting, so
    deployment/usage of the duplicate was not established.

Required audit:

-   Search every repository reference, build script, deployment config,
    documentation, link, and external integration that may use the old
    file.
-   Determine whether it is a stale duplicate, an active asset, or an
    externally referenced tool.
-   Do not delete it merely because it looks old.
-   If it is unused, propose archive/removal with dependency evidence;
    if it is active, reconcile it safely.
-   Do not expose or preserve embedded secrets.
-   Do not publish a new Studio deployment.

## 5.6 Prior test claims and missing evidence

A prior AI-generated report claimed successful results including:

-   Schema tests: 14/14.
-   Studio tests: 17/17.
-   Firestore Rules emulator tests: 7/7.
-   Android tests: 39/39.
-   Build/lint success.

These claims were not independently tied to a verifiable latest-commit
CI run during the previous review. The prior connector lookup for
workflow runs associated with Android commit `f27e365...` returned no
runs. This does not prove tests were never run locally; it means the
current report must not treat the claims as current verified evidence.

Required actions:

-   Locate actual test sources, commands, test reports, and CI
    workflows.
-   Run the relevant tests against the current source state.
-   Add or repair CI workflows if appropriate and permitted.
-   Ensure tests run on pull requests and relevant branches.
-   Publish actual workflow URLs/log artifacts in the final report.
-   If local execution is unavailable, clearly state that and do not
    mark the requirement verified.
-   Reconcile any mismatch between claimed test counts and actual
    discovered test cases.

## 5.7 Schema v1 playback compatibility

Previously observed schema normalization:

-   Schema v1 can contain per-page `audio_clip` assets.
-   Schema v2/v3 use a unified top-level narration asset.
-   `NormalizedPage.audioClipPath` is documented as legacy Schema v1
    only.
-   A normalized v1 story may have no top-level narration asset while
    still having page audio clips.

The Phase 6 player must never receive a null narration source and
silently behave as if the story has valid continuous narration.

Required audit and decision:

-   Inspect the real v1 manifest structures, timing metadata, audio
    clips, parser, and temporary bundle.
-   Determine whether a global timeline can be derived accurately from
    v1 page clips.
-   Verify page clip duration, page start/end times, gaps, overlaps,
    word timestamps, trim metadata, and boundary behavior.
-   Build tests using real, representative v1 fixtures.
-   Measure synchronization drift against known audio/timing references.
-   Support v1 fully only if timing accuracy is demonstrated.
-   If accurate synchronization cannot be proven, explicitly classify v1
    playback as unsupported/deferred with a clear user-facing error or
    migration requirement. Do not silently degrade, fabricate offsets,
    or mislabel it as fully supported.
-   Preserve v1 parsing if required by the catalog even when playback
    cannot safely proceed.

## 5.8 Documentation contradiction

Older documents described remote streaming without persistent local
media. The later approved architecture requires the full required story
bundle to be downloaded and verified into a temporary session directory
before Reader entry.

The later session-cache architecture supersedes older conflicting
documentation. Reconcile documentation and tests to the current approved
architecture. Do not revert to streaming-only or permanent local media.

## 5.9 Age-policy transition

Earlier plans used a minimum age of 16. That is superseded by the latest
user decision to launch at 13+ with the three bands in Section 4.5.

Re-check all:

-   Age gate UI and navigation.
-   Stored user profile model.
-   Firestore rules and user data write permissions.
-   Catalog queries and cache keys.
-   Story details and session preparation.
-   Recommendations/search.
-   Ad treatment and consent.
-   Tests and documentation.

Do not leave mixed `16+` assumptions in code or documentation.

## 5.10 CDN validation and Schema v3 status

The last review suggested that the CDN host/path allowlist and redirect
validation had improved. Re-verify the current implementation with
adversarial tests.

Test:

-   Approved raw-content host and approved repository/path.
-   Wrong repository.
-   Wrong branch.
-   Wrong path.
-   Encoded path traversal.
-   Host lookalikes and subdomain tricks.
-   Redirect to an unapproved host.
-   Multiple redirects.
-   HTTP downgrade.
-   URL user-info and port variations.
-   Malformed URLs and unexpected schemes.
-   Manifest path traversal and asset path traversal.
-   Oversized manifest, excessive asset count, invalid MIME type,
    invalid sizes, malformed SHA-256.
-   Hash mismatch, size mismatch, truncated downloads, and interrupted
    downloads.

## 5.11 Current static source review notes

The previous review found improvements that should be preserved if still
valid:

-   CDN allowlist narrowed to approved repository/path and redirects
    revalidated.
-   Library discovery UI was more honest about searching only loaded
    catalog records rather than claiming global search.
-   Library progress reads moved toward bounded one-time snapshots
    rather than unnecessary full live listeners.
-   Story Details appeared to use story-specific progress retrieval.
-   `StorySessionManager` appeared to register active session IDs at
    creation.
-   Root `admin.html` appeared to use the newer query flow.
-   Schema v3 explicitly excluded page-level audio clips.

Do not regress these improvements.

# 6. Mandatory Database, Data-Flow, and Cost Architecture

Database performance and operating cost are core requirements, not
optional polish. The implementation must be measurable from the
beginning.

## 6.1 Architecture boundaries

-   Keep Firestore SDK usage isolated behind repository/data-source
    boundaries.
-   UI composables and ViewModels must not directly issue Firestore
    queries or construct Firestore-specific query semantics.
-   Use interfaces and replaceable data-source boundaries where they
    provide real value.
-   Do not over-engineer a generic multi-provider framework without a
    current use case.
-   Keep domain models independent of Firestore document snapshots where
    practical.
-   Define ownership of cache, pagination, request cancellation, and
    lifecycle.

## 6.2 Read strategy

For every user journey and repository operation, document:

-   Exact collection/document path.
-   Query predicates.
-   Ordering and cursor semantics.
-   Page size and upper bounds.
-   Expected number of document reads.
-   Whether it is a one-time read, listener, direct document lookup,
    aggregation, or cache hit.
-   Cache policy and freshness.
-   Failure/retry behavior.
-   Required composite indexes and their rationale.
-   Security Rules constraints that the query must satisfy.

Mandatory principles:

-   Use document-snapshot cursors, deterministic ordering, and
    `startAfter(lastDocumentSnapshot)` for pagination.
-   Never use offsets.
-   Use bounded page sizes.
-   Avoid N+1 reads.
-   Fetch only fields/data actually required where supported.
-   Debounce search and cancel obsolete work.
-   Deduplicate identical in-flight requests.
-   Apply explicit concurrency limits.
-   Avoid real-time listeners when one-time reads or targeted listeners
    are sufficient.
-   Avoid unbounded collection listeners.
-   Do not mistake a page-size cap for a complete collection.
-   Define behavior for records added, deleted, or modified between page
    requests.
-   Prevent duplicates and missing records across pages.
-   Handle empty pages, deleted cursor documents, retry, concurrent Load
    More, and network failure.
-   Preserve Recently Added semantics using a valid `createdAt` field.
-   Preserve Top Rated semantics using valid rating data and a
    defensible aggregation strategy.
-   Document that document-ID ordering is not equivalent to Recently
    Added or Top Rated.
-   If a required query/index cannot be supported safely, document the
    exact blocker and do not silently return incorrectly sorted data.
-   Do not deploy production indexes without explicit approval.

## 6.3 Write strategy

-   Write only changed fields.
-   Avoid full-document rewrites when a small field update is
    sufficient.
-   Use idempotent operations where retries are possible.
-   Use transactions/batches only when justified by consistency
    requirements.
-   Avoid duplicate writes caused by lifecycle events, recomposition,
    repeated callbacks, or multiple ViewModels.
-   Avoid high-frequency progress writes during playback.
-   Define progress checkpoints and save boundaries.
-   Ensure sign-out/account switching cannot write one user's data under
    another user's identity.
-   Use bounded retries with exponential backoff and jitter where
    appropriate.
-   Do not retry permanent permission/validation errors indefinitely.
-   Do not add dual writes or migration writes without an explicit
    migration plan and approval.

## 6.4 Cache policy

Document:

-   Cache key and scope.
-   Maximum size / boundedness.
-   Freshness and invalidation.
-   Account switch and sign-out behavior.
-   Age-band scoping and invalidation.
-   Query/filter/sort scoping.
-   Whether cached data can be treated as complete.
-   How a cache miss differs from a confirmed absence.
-   How a failed request differs from a valid empty result.

Do not allow an age-ineligible story to remain visible from a stale
cache after age-band change.

## 6.5 Measurement and cost

Add privacy-safe instrumentation or test instrumentation for:

-   Firestore document reads per journey.
-   Writes per journey.
-   Requests per screen.
-   Duplicate and cancelled requests.
-   Page sizes and number of pages.
-   Query latency.
-   Cache hit/miss.
-   Retry/failure rates.
-   Temporary bytes downloaded.
-   Download duration and integrity failures.
-   Peak memory and buffer bounds.
-   Player initialization/release counts.
-   Progress writes per story session.
-   Ad requests per eligible placement.

Never log email, full DOB, raw auth tokens, story content, private media
URLs with credentials, or sensitive personal information.

Report measured values separately from estimates. Use realistic
load/stress scenarios, not only a single happy-path emulator test.

Use current official Firestore documentation as the baseline and
re-check it at execution time: -
https://firebase.google.com/docs/firestore/best-practices -
https://firebase.google.com/docs/firestore/query-data/query-cursors -
https://firebase.google.com/docs/firestore/security/rules-query -
https://firebase.google.com/docs/firestore/pricing

# 7. Security, Privacy, and Data Integrity Requirements

## 7.1 Firestore access model

Preserve the intended security model:

-   Ordinary users may read only published story content they are
    eligible to access.
-   Ordinary users may write only their own ratings, progress, and
    favorites, subject to strict schema validation.
-   Ordinary users must not create, edit, publish, or delete story
    catalog content.
-   Ordinary users must not read or modify another user's private data.
-   Admin/publisher operations must remain restricted to the approved
    publisher identity and verified authorization.
-   `/admins/{uid}` must not accidentally become an authorization bypass
    if it is intended only for diagnostics.
-   Default-deny behavior must remain in place.

Review rules for create, update, delete, get, and list separately.
Verify every collection and subcollection, including nested paths and
collection-group queries.

Remember: Firestore Security Rules are not filters. A query must be
constrained so that its potential result set satisfies the rules. Test
query/rule combinations in the Firestore emulator.

Do not deploy production rules or change production Firebase
configuration.

## 7.2 Age-gated catalog security

The implementation must distinguish UI filtering from actual data access
control.

-   Do not rely solely on client-side filtering if Firestore can return
    ineligible metadata.
-   Design queries and Rules so that ineligible catalog records are not
    returned by normal app queries.
-   Confirm that query constraints satisfy Firestore Rules; rules do not
    silently filter documents.
-   Evaluate the trust boundary carefully: a self-declared age stored in
    a user-writable profile can be deliberately falsified. Do not
    represent this as a tamper-proof authorization mechanism.
-   If stronger server-authoritative enforcement requires Cloud
    Functions, custom claims, signed URLs, a paid service, or extra
    personal data, document the options and cost, and request approval
    before introducing them.
-   Public raw GitHub URLs are not protected by Firestore Rules. Do not
    claim age-gated catalog queries prevent direct retrieval of public
    media assets.

## 7.3 Authentication and account lifecycle

Test:

-   New account initialization.
-   Existing account with missing optional fields.
-   Sign-in and sign-out.
-   Account switching.
-   Expired/invalid session.
-   Auth failure and network failure.
-   Concurrent profile initialization.
-   Profile initialization transaction retries.
-   User-data cache isolation.
-   No data leakage across users.

Do not store passwords, private credentials, or unnecessary personal
data.

## 7.4 Android application hardening

Review:

-   Release minification and R8 configuration.
-   Debug/release separation.
-   Secret and signing configuration.
-   Exported components and intent filters.
-   Network security configuration.
-   Cleartext traffic policy.
-   WebView usage, if any.
-   File-provider and temporary-file exposure.
-   Logs and crash reporting for sensitive data.
-   Dependency vulnerabilities and outdated SDKs.
-   Backup behavior for sensitive or temporary story media.
-   Permission minimization.

R8 and obfuscation are practical friction, not absolute
anti-reverse-engineering protection. Do not claim otherwise. Do not add
intrusive anti-tamper SDKs without approval.

# 8. Phase 4/5 Remediation and Readiness Work

Before Phase 6, verify the complete Phase 4/5 user journey:

**Onboarding → Authentication → Hub/Library → Discovery/Search/Filters →
Story Details → ReaderEntryGate → Bundle Download → Integrity
Verification → Reader-Ready Session**

The Reader itself is Phase 6 and must not be treated as already
delivered by Phase 4/5.

## 8.1 Library and Discovery

Verify:

-   Search, category, filters, favorites, sort, and refresh.
-   Clear distinction between loaded subset search and global catalog
    search.
-   No false claim that a loaded-page search covers the entire catalog.
-   Stable pagination and deterministic ordering.
-   No duplicate records across pages.
-   Correct loading, empty, retry, and error states.
-   No unnecessary listeners or repeated requests.
-   Progress/favorite indicators do not falsely report missing data.
-   State preservation when ReaderEntryGate closes or connectivity
    fails.

## 8.2 Story Details

Verify:

-   Correct story metadata.
-   Correct age eligibility.
-   Correct progress lookup for the selected story.
-   No leakage of higher-age content.
-   No N+1 queries.
-   No duplicate reads caused by recomposition or navigation.
-   Correct handling of unpublished, missing, malformed, or inaccessible
    stories.
-   No fake ratings or metadata.

## 8.3 ReaderEntryGate and temporary bundle

Verify:

-   Gate is the only valid path to a prepared Reader session.
-   All required assets are enumerated before download.
-   Download is bounded and concurrency-limited.
-   Size and SHA-256 validation is performed before Reader entry.
-   MIME/format validation is appropriate.
-   Atomic file handling prevents partially written assets being treated
    as ready.
-   Cancellation releases resources.
-   Connectivity loss follows Section 4.2.
-   Cache eviction/missing temporary file behavior is safe.
-   Active sessions are protected from unrelated cleanup.
-   No story media is written to durable storage.
-   Reader cannot open an incomplete or partially verified bundle.

## 8.4 Schema v1/v2/v3 and Studio

Verify end-to-end parity between:

-   Android manifest parser and normalized domain model.
-   CDN manifest schema and actual story inventory.
-   Root `admin.html` authoring, validation, and serialization.
-   Tests and documentation.

Check v1/v2/v3 fixtures for valid, invalid, edge, and malicious input.
Confirm all required v3 assets have `sha256` and `sizeBytes`.

Do not edit live CDN story versions `v001`/`v002`. New test fixtures
must be isolated and clearly identified as non-production.

# 9. Phase 6 --- Reader and Audio Engine

Implement only after the Phase 4/5 gate is passed and explicitly
approved.

## 9.1 Reader architecture and lifecycle

Deliver a maintainable Reader experience that:

-   Opens only with a valid, fully prepared, integrity-verified
    temporary story session.
-   Uses the existing normalized story model where appropriate.
-   Keeps UI state separate from playback engine state.
-   Has one clear owner for player creation, playback state, and
    release.
-   Does not create duplicate players during recomposition,
    configuration changes, or navigation.
-   Handles Activity/Compose lifecycle safely.
-   Pauses when the app leaves the active reading experience.
-   Does not continue background playback.
-   Releases player, audio resources, SFX resources, and temporary
    session resources at the correct lifecycle boundary.
-   Does not prematurely delete the session during rotation or ordinary
    UI recomposition.
-   Handles process death and missing cache files safely without
    pretending the story can be read offline.
-   Presents clear loading, buffering, preparing, playing, paused,
    completed, and error states where those states are genuinely
    supported.
-   Prevents accidental double taps or repeated actions from causing
    duplicate playback or writes.

## 9.2 Page presentation

-   Use a stable 2D illustrated-page layout.
-   Display the correct page image and any approved secondary image
    behavior.
-   Support text scale where the existing story content model and UI
    support it.
-   Keep page navigation predictable.
-   Do not implement Phase 7 physical page-turn effects.
-   Do not add 3D/perspective transforms or `rotateY`.
-   Preserve accessibility: readable text, semantic controls, content
    descriptions, touch targets, and scalable UI.
-   Avoid unnecessary image re-decoding, duplicate image requests, and
    unbounded bitmap memory.

## 9.3 Narration and global timeline

The engine must correctly map narration time to:

-   Current page.
-   Current word or phrase where word timing exists.
-   Page start/end.
-   Secondary image swap timing where defined.
-   SFX event timing.
-   Story completion.

Requirements:

-   Use monotonic player position as the playback time source.
-   Avoid accumulating timing drift from chained timers or UI
    recompositions.
-   Handle seek, pause/resume, buffering, playback speed changes if
    supported, and discontinuities.
-   Define exact boundary behavior at page transitions.
-   Avoid stale callbacks updating the wrong page/session.
-   Avoid replaying SFX incorrectly after seeks or page navigation.
-   Handle gaps, overlaps, missing timing data, malformed timestamps,
    and out-of-range events deterministically.
-   Never display word highlighting as synchronized if timing evidence
    is insufficient.
-   Keep UI updates appropriately throttled; do not cause Firestore
    writes on every playback tick.

Use the current supported Android media playback stack after inspecting
project dependencies and official documentation. Do not hardcode a
dependency version from an old tutorial. Confirm compatibility with the
app's SDK and build configuration.

## 9.4 Schema v1, v2, and v3 playback

### Schema v1

-   Investigate per-page audio clips.
-   Determine whether the clips can form an accurate story-level
    timeline.
-   Verify audio durations and page timing offsets using actual
    files/fixtures.
-   Demonstrate synchronization accuracy through repeatable tests.
-   Do not infer a continuous global narration timeline unless the
    metadata and actual audio prove it.
-   If accurate full support cannot be proven, block playback for v1
    with a clear explanation or documented migration path. Do not
    silently play the wrong clip, pass null narration to the player, or
    fabricate timeline offsets.

### Schema v2 and v3

-   Use the top-level narration model.
-   Respect schema-specific validation and asset requirements.
-   Schema v3 requires full per-asset SHA-256 and size metadata.
-   Do not interpret page-level `audioClip` as valid in v2/v3.
-   Reject unsupported schema versions and malformed required fields
    safely.
-   Keep parser compatibility separate from playback capability.

Create a compatibility matrix with each schema version, asset structure,
integrity level, timeline source, supported playback features, and test
evidence.

## 9.5 Auto Turn behavior

-   Auto Turn is disabled by default.
-   With Auto Turn disabled, narration stops at the end of the current
    page and the page does not advance automatically.
-   The user must explicitly move to the next page.
-   On manual next-page action, resume or start narration at the correct
    timeline position for that page, according to the actual
    schema/timeline model.
-   No automatic page advancement may occur while the setting is off.
-   Persist the setting only through the existing preference
    architecture and only when it has a real functional consumer.
-   Test the final page, page boundaries, manual next/previous,
    pause/resume, and repeated taps.

If any existing story schema makes "stop at page end" ambiguous,
document the actual timing semantics and request clarification rather
than guessing.

## 9.6 Audio controls and preferences

Implement the settings only when fully wired to actual behavior:

-   Narration volume.
-   SFX enable/disable.
-   SFX volume or gain if supported by the current approved preference
    model.
-   Text scale.
-   Auto Turn.

Requirements:

-   Read existing values without resetting them.
-   Persist only changed values.
-   Avoid writing defaults on every app start.
-   Avoid writing during recomposition or high-frequency playback
    callbacks.
-   Validate values and clamp them to safe supported ranges.
-   Explain the user-visible meaning of each control.
-   Ensure volume settings affect the intended audio stream
    independently.
-   Preserve legacy fields and backward compatibility.
-   Do not invent a new preference schema without a migration plan.

If an existing approved SFX gain range includes values up to `2.0`,
verify the player/mixer implementation can apply it without clipping or
distortion. Do not assume the UI slider range alone proves the audio
output is correct.

## 9.7 Sound effects

-   Schedule SFX against the story timeline.
-   Support overlapping events only where the story data and audio
    design require it.
-   Prevent duplicate playback after seek, pause/resume, page
    transition, replay, or lifecycle recreation.
-   Handle missing/corrupt SFX files safely.
-   Bound the number of active SFX voices/resources.
-   Apply per-event gain and global SFX settings consistently.
-   Prevent clipping and excessive loudness.
-   Ensure SFX do not continue after player/session release.
-   Test overlapping SFX, event boundaries, seeking across events,
    disabled SFX, and repeated playback.

## 9.8 Audio focus, interruptions, and device behavior

Test and implement sensible behavior for:

-   Incoming phone call or audio interruption.
-   Another app taking audio focus.
-   Headphone/Bluetooth disconnect.
-   Audio route change.
-   User pause/resume.
-   App backgrounding and foregrounding.
-   Activity recreation.
-   Process recreation.
-   Player error.
-   Corrupt or missing audio.
-   Network loss after the session is prepared (subject to the explicit
    product clarification in Section 4.2).

No background playback or persistent playback service is approved. Do
not add a foreground service or media notification that implies
background playback.

## 9.9 Progress and restart semantics

-   Persist meaningful progress checkpoints, not every playback position
    update.
-   Save on appropriate events such as page completion, explicit
    pause/exit, and story completion.
-   Make writes idempotent and bounded.
-   Handle process death and unexpected termination without corrupting
    prior progress.
-   When the user restarts a story, preserve existing progress until the
    user explicitly confirms replacement/reset.
-   If the user cancels confirmation, preserve progress unchanged.
-   Do not overwrite progress before confirmation.
-   Prevent old asynchronous writes from overwriting newer progress.
-   Scope progress to the authenticated user and story/version
    correctly.
-   Define whether progress is version-specific or story-wide based on
    the existing data model; do not silently change semantics.

## 9.10 Story completion and replay

At successful completion:

-   Show a completion screen.
-   Provide Replay.
-   Provide Return to Library.
-   Save completion progress exactly once.
-   Prevent repeated completion callbacks from producing duplicate
    writes or repeated ads.
-   Replay must follow the approved restart/progress confirmation rule.
-   Returning to Library must clean up Reader/player resources and the
    temporary session according to lifecycle policy.
-   Preserve Library state where possible.

# 10. Phase 6 --- Age Eligibility and Content Filtering

Implement the three-band model from Section 4.5 without mixing it with
Google Play target-audience declarations.

## 10.1 Age gate UX

-   The age gate must be clear, neutral, accessible, and not
    manipulative.
-   Ask for the minimum information needed to determine the user's
    selected band.
-   Do not request full date of birth.
-   Do not collect identity documents, biometric data, or
    verification-provider data.
-   If a user selects under 13, allow one clear
    correction/reconfirmation for a possible mistake.
-   If the user confirms under 13, deny access and do not persist an
    underage profile status.
-   If the user is eligible, persist only the age band needed by the
    product.
-   Provide an age-category update path.
-   Require explicit reconfirmation before changing a stored teen band
    to `AGE_18_PLUS`.
-   Do not auto-upgrade a user based on elapsed time; without DOB, the
    app cannot know when the user turns 18.
-   Do not treat a self-declaration as proof of actual age.

## 10.2 Content eligibility enforcement

Ensure eligibility is applied consistently to:

-   Library.
-   Discovery.
-   Search.
-   Category lists.
-   Favorites.
-   Ratings and progress displays where story metadata is exposed.
-   Story Details.
-   Recommendations.
-   ReaderEntryGate.
-   Session preparation.
-   Any direct story lookup path.

A user must not see higher-band story metadata through a normal query or
stale cache.

Review Firestore query/rules design carefully. Rules are not filters. A
query that can return disallowed documents may be rejected; it must not
rely on the client to discard those records after downloading them.

If the current Firestore model cannot safely express the intended query
and access boundary, present a precise design proposal with index,
rules, read-cost, and migration implications. Do not deploy production
changes.

## 10.3 Age transition and cache invalidation

-   Changing age band must invalidate age-scoped catalog and detail
    caches.
-   Re-run the eligibility check before preparing a session.
-   If a user downgrades their band, remove higher-band metadata from
    the active UI state immediately.
-   If a user upgrades to adult, require explicit reconfirmation.
-   Do not claim automatic 18th-birthday detection.
-   Do not retain an old higher-age cache across account changes or age
    changes.

# 11. Phase 6 --- AdMob, GMA Next-Gen, and UMP

Ad integration must be policy-aware and must not be initialized or
request ads before the app has determined the applicable age treatment
and consent state.

## 11.1 Current SDK research

At the time of this brief, Google announced GMA Next-Gen SDK as the
preferred Android SDK in July 2026 and described the legacy Android SDK
as legacy. Verify the latest official recommendation, supported APIs,
migration notes, and dependency versions at implementation time.

Official documentation to re-check:

-   GMA Next-Gen quick start:
    https://developers.google.com/admob/android/next-gen/quick-start
-   Age targeting:
    https://developers.google.com/admob/android/next-gen/targeting
-   UMP privacy:
    https://developers.google.com/admob/android/next-gen/privacy
-   Google Play target audience:
    https://support.google.com/googleplay/android-developer/answer/9867159
-   Google Play Families policy:
    https://support.google.com/googleplay/android-developer/answer/9893335

Do not use a deprecated or legacy API solely because an old example
compiles.

## 11.2 Age treatment

Verify the current SDK's supported age-treatment enum and exact
behavior.

The current documented GMA Next-Gen model includes child, teen, and
unspecified age treatments. The likely mapping for this product is:

-   `AGE_13_15` → teen treatment, subject to current SDK and
    legal/policy review.
-   `AGE_16_17` → teen treatment, subject to current SDK and
    legal/policy review.
-   `AGE_18_PLUS` → unspecified/adult treatment only if the current SDK
    documentation confirms this is the correct adult representation.
-   Unknown age → do not request ads.
-   Under-13 → no app access and no ad requests.

Do not invent an `ADULT` enum if the SDK does not provide one. Do not
map a minor to unspecified merely to obtain more ad inventory.

## 11.3 Initialization order and consent

-   Determine the user's eligible age band and applicable age treatment
    before initializing the ads SDK or requesting ads.
-   Configure the required age treatment before initialization/ad
    loading.
-   Request updated UMP consent information on every app launch as
    required by current official documentation.
-   Load/show required consent forms.
-   Check `canRequestAds()` before any ad request.
-   Prevent duplicate ad requests if consent callbacks and cached
    consent state both permit requests.
-   Provide the required privacy-options entry point when the SDK
    reports it is required.
-   Fail safely: if age is unknown, treatment cannot be applied, consent
    is unavailable, or policy state is unclear, do not request an ad.
-   Do not initialize ad SDKs before age/consent configuration if they
    may preload ads.
-   Do not log consent strings or sensitive privacy state.

## 11.4 Ad placement rules

The user-approved placements are:

-   Between stories.
-   After story completion.

Never place ads:

-   During active narration.
-   In the middle of a page.
-   On page-turn/navigation actions.
-   In a way that interrupts or obscures reading.
-   On the initial age gate.
-   Before the user has passed required age and consent checks.

Do not assume a specific ad format (interstitial, native, banner,
rewarded) without evaluating policy, user experience, and the approved
placement. Recommend the least disruptive compliant option and explain
the trade-off.

## 11.5 Production ad safety

-   No production AdMob App ID or ad-unit IDs have been approved.
-   Use official test IDs only in debug/test configurations.
-   Never serve live ads during development tests.
-   Do not add real production ad IDs, publish ad placements, or change
    AdMob account settings without explicit approval.
-   Keep ad loading behind a safe configuration gate.
-   Ensure no ad request occurs for unknown/underage users or when
    consent is not sufficient.
-   Verify the exact Families-policy requirements if Google Play
    determines that any target audience includes children in a relevant
    locale.
-   Do not assume the app is exempt from Families requirements simply
    because the minimum age is 13.

# 12. Testing Strategy --- Repeat Until Verified

Testing is a mandatory engineering activity, not a final checkbox. After
every meaningful implementation batch, run the relevant tests, inspect
failures, fix root causes, and rerun. Continue until the acceptance
criteria pass or a genuine external blocker is documented.

## 12.1 Test pyramid

Use the appropriate combination of:

-   Pure unit tests.
-   Parser/schema tests.
-   Repository/data-source tests.
-   Firestore emulator Rules tests.
-   Query/pagination integration tests.
-   Android instrumented tests.
-   Compose UI tests.
-   Media/player tests using controlled fixtures.
-   Asset integrity tests.
-   CDN/Studio validation tests.
-   Security/adversarial tests.
-   Performance/load tests.
-   Manual physical-device tests where hardware behavior is essential.

Do not replace tests with screenshots or manual claims. Do not rely
exclusively on mocks for critical Firestore, media, or lifecycle
behavior.

## 12.2 Required Phase 4/5 regression tests

At minimum, test:

### Catalog and pagination

-   Initial load.
-   Multiple pages.
-   Empty page.
-   Duplicate prevention.
-   Deterministic cursor behavior.
-   Search debounce.
-   Search cancellation.
-   Category/filter changes.
-   Sort changes.
-   Refresh.
-   Concurrent Load More.
-   Network failure and retry.
-   Record insert/delete/update between pages.
-   More than 200 user records.
-   Correct Recently Added and Top Rated semantics.
-   Index missing/error behavior.
-   No false "global search" claim.

### User data and progress

-   New user profile initialization.
-   Existing profile initialization.
-   Concurrent initialization.
-   Progress cache hit/miss/stale.
-   Direct story progress lookup.
-   Confirmed absence vs network failure.
-   Cache update after write.
-   Account switching.
-   Sign-out cleanup.
-   Favorites/ratings/progress above current caps.
-   No cross-user data leakage.
-   No unnecessary writes.

### ReaderEntryGate and session cache

-   Complete bundle preparation.
-   Required asset validation.
-   SHA-256 mismatch.
-   Size mismatch.
-   MIME mismatch.
-   Redirect to unapproved host.
-   Wrong repository/path/branch.
-   Malformed manifest.
-   Missing asset.
-   Truncated response.
-   Cancellation.
-   Connectivity loss during preparation.
-   OS cache eviction.
-   Rotation/recomposition.
-   Concurrent session creation.
-   Cleanup of incomplete session.
-   Preservation of unrelated active session.
-   No permanent media storage.
-   No Reader entry before full verification.

### Schema and Studio

-   Valid and invalid v1/v2/v3 fixtures.
-   Unknown schema version.
-   Missing required fields.
-   Invalid timing.
-   Invalid path.
-   Invalid hash/size.
-   v3 full asset integrity requirements.
-   Studio authoring and serialization parity.
-   Legacy v1 page audio compatibility behavior.
-   No changes to production CDN v001/v002.

## 12.3 Required Phase 6 audio tests

-   Player creation exactly once per active Reader session.
-   Player release exactly once at teardown.
-   Narration play/pause/resume.
-   Page boundary stop with Auto Turn disabled.
-   Manual next/previous page.
-   Correct seek position.
-   Word highlighting timing.
-   Page and image synchronization.
-   SFX event scheduling.
-   SFX overlap and gain.
-   SFX disabled.
-   Seek across SFX events without duplicates.
-   Audio focus loss/gain.
-   Phone-call interruption.
-   Headphone/Bluetooth disconnect.
-   Audio route changes.
-   App backgrounding pauses playback.
-   Foreground return does not silently restart if not requested.
-   Player error and corrupt media.
-   Missing cache file.
-   Process death/recreation.
-   Replay.
-   Completion callback idempotency.
-   Final page behavior.
-   Story restart confirmation.
-   Progress save throttling and idempotency.
-   No background playback.
-   No audio resources leaking after Reader exit.

## 12.4 Required age and catalog tests

Test all three age bands and every relevant entry point:

  Declared band   Allowed content           Must be hidden
  --------------- ------------------------- ---------------------
  `AGE_13_15`     13--15                    16--17 and 18+
  `AGE_16_17`     13--15 and 16--17         18+
  `AGE_18_PLUS`   13--15, 16--17, and 18+   None of these bands

Also test:

-   Unknown age.
-   Under-13 declaration.
-   Under-13 correction/reconfirmation.
-   Confirmed under-13 denial.
-   No persisted underage status.
-   No DOB storage.
-   Teen-to-adult reconfirmation.
-   Manual age-band update.
-   Cache invalidation on age change.
-   Account switching.
-   Ineligible story direct lookup.
-   Ineligible story ReaderEntryGate attempt.
-   Missing/invalid content rating.
-   Firestore Rules query rejection for unconstrained queries.
-   Deliberate self-declaration falsification limitation documented
    honestly.

## 12.5 Required AdMob/UMP tests

-   No SDK initialization before age treatment is set.
-   No ad request for unknown age.
-   No ad request for under-13.
-   Correct teen treatment for teen bands, subject to current official
    SDK API.
-   Correct adult/unspecified treatment for adult band.
-   UMP consent info refresh on every app launch.
-   Consent form display when required.
-   `canRequestAds()` gating.
-   No duplicate requests from multiple callbacks.
-   Privacy options entry point when required.
-   No ads during Reader narration.
-   Ad only at approved transition/completion placements.
-   Test ad IDs only in debug/test builds.
-   No production ad ID in source control.

## 12.6 Test execution discipline

For every test batch:

1.  Record the exact command and environment.
2.  Run the test.
3.  Capture the real exit code and output.
4.  Identify all failures.
5.  Fix root causes.
6.  Re-run the failed test and the relevant regression suite.
7.  Run the full relevant suite after the final change.
8.  Link the test report or CI run.
9.  Mark requirements verified only when the evidence exists.

Do not stop after the first successful build. A build is not proof of
correct behavior.

# 13. Performance, Stability, and Resource Budgets

Define and verify reasonable project-specific budgets for:

-   Maximum concurrent asset downloads.
-   Maximum in-memory download buffer.
-   Maximum decoded page image memory.
-   Maximum active SFX voices.
-   Maximum number of in-flight catalog requests.
-   Maximum number of progress writes per reading session.
-   Maximum number of Firestore reads per common screen/journey.
-   Maximum time to prepare a typical story bundle under a documented
    network profile.
-   Player initialization and teardown latency.
-   UI frame stability during playback and page changes.

Do not invent arbitrary numeric thresholds without inspecting actual
assets/devices and product needs. Propose measurable thresholds, explain
the basis, and record whether each value is measured or a provisional
engineering budget.

Test on:

-   A representative low-memory Android device/emulator.
-   A typical modern Android device/emulator.
-   Slow/intermittent network.
-   Large valid story bundle.
-   Corrupt/oversized asset.
-   Repeated navigation and repeated session creation.
-   Long narration playback.
-   Rotation and app background/foreground cycles.

Record peak memory, transferred bytes, read/write counts, latency,
failure rates, and resource release behavior.

# 14. Documentation Deliverables

Update or create concise, accurate documents in the appropriate
repository:

1.  `PHASE_4_5_AUDIT.md` --- findings, status, evidence, remediation,
    and gate result.
2.  `DATABASE_READ_WRITE_STRATEGY.md` --- query/write/cache policies,
    read budgets, index rationale, retry/concurrency, and cost
    measurements.
3.  `SCHEMA_COMPATIBILITY.md` --- v1/v2/v3 parsing, integrity coverage,
    playback capability, and known limitations.
4.  `AGE_AND_CONTENT_POLICY.md` --- age bands, content classification,
    access rules, self-declaration limits, Play Console distinction, and
    cache invalidation.
5.  `PHASE_6_ARCHITECTURE.md` --- Reader/Audio/Progress/Ad architecture,
    lifecycle, data flow, and error states.
6.  `PHASE_6_TEST_REPORT.md` --- exact tests, commands, results,
    environments, and remaining blockers.
7.  `SECURITY_REVIEW.md` --- threat model, Firestore Rules, CDN
    validation, privacy, secrets, and residual risks.
8.  `CHANGELOG.md` or the project's existing release notes --- concise
    user-relevant changes only.

Do not create redundant documents if an equivalent maintained document
already exists. Prefer updating the canonical document and linking
related evidence.

# 15. GitHub Delivery and Repository Hygiene

The user wants completed work added to the associated GitHub projects
where technically possible.

## 15.1 Branch and PR workflow

-   Re-fetch the latest default branch and commit SHA before editing.
-   Check for uncommitted or unrelated changes in the working
    environment.
-   Never overwrite user work.
-   Create a focused feature/remediation branch for each repository that
    needs changes.
-   Keep Android app changes in `Mina990/StoryMotionCode`.
-   Change `Mina990/storymotion-cdn` only if a real CDN
    schema/tooling/documentation/test change is required.
-   Do not modify production story versions `v001` or `v002`.
-   Commit coherent, reviewable units with clear messages.
-   Push branches and open pull requests if the connected GitHub
    permissions allow it.
-   Include summary, motivation, risk, test evidence, screenshots/logs
    where appropriate, and deployment exclusions in each PR.
-   Do not merge PRs.
-   Do not push directly to `main` unless the user separately and
    explicitly authorizes it.
-   If GitHub write access is unavailable, provide exact patch files,
    branch/commit instructions, and the reason the upload could not be
    completed.
-   Never claim a commit or PR exists until GitHub confirms it.

## 15.2 Cross-repository consistency

If both repositories change:

-   Keep schema and authoring changes compatible with Android parsing.
-   Use explicit versioning and migration notes.
-   Do not publish CDN content as a side effect of code changes.
-   Ensure Android can safely handle the old production CDN content.
-   Keep test fixtures separate from production assets.
-   Provide a cross-repository change matrix listing commit SHA and PR
    URL for each repository.

## 15.3 CI

Where appropriate, add or repair GitHub Actions to run:

-   Android build.
-   Unit tests.
-   Lint/static checks.
-   Schema/Studio tests.
-   Firestore Rules emulator tests.
-   Relevant integration tests.

Do not add workflows that require production secrets for ordinary
validation. Use safe test configuration and emulator-only resources. Do
not expose secrets in CI logs.

# 16. Explicitly Prohibited Actions Without Separate Approval

Do not:

-   Deploy Firestore Rules to production.
-   Deploy or create production Firestore indexes.
-   Change Firebase project/database configuration.
-   Mutate or migrate production Firestore data.
-   Change publisher UID/email authorization.
-   Publish or modify CDN production stories.
-   Modify CDN `v001` or `v002`.
-   Deploy or publish Studio/Hosting changes.
-   Add production AdMob App IDs or ad-unit IDs.
-   Change AdMob account settings or publish real ad placements.
-   Add paid cloud services, paid SDKs, or paid APIs.
-   Add third-party age verification or collect DOB/identity documents.
-   Merge pull requests.
-   Delete legacy files/data without dependency evidence and approval.
-   Change signing configuration or rotate keys.
-   Claim public CDN URLs are DRM.
-   Claim self-declared age is verified.
-   Claim a phase is complete without evidence and user acceptance.

# 17. Acceptance Criteria

## 17.1 Phase 4/5 gate

Phase 4/5 may be recommended for acceptance only when:

-   All critical/high findings are resolved or explicitly blocked with
    user approval.
-   The complete Library → Details → Gate → verified temporary session
    journey works.
-   Pagination and user-data correctness are tested.
-   No known false-empty progress/cache defect remains.
-   No pre-existing unauthorized story or private-user metadata exposure remains. The new three-band age-eligibility feature itself is a Phase 6 deliverable and must be audited and accepted under Section 17.2, not used as a circular Phase 4/5 prerequisite.
-   CDN allowlist and redirect validation pass adversarial tests.
-   v3 integrity rules are enforced.
-   Temporary media lifecycle and cleanup pass.
-   No permanent story media is stored.
-   Firestore Rules emulator tests pass for ordinary user and publisher
    boundaries.
-   The canonical Studio tool and schema tests pass.
-   Build, lint, unit, and relevant instrumented tests pass.
-   Test evidence is linked and reproducible.
-   The user receives the gate report and explicitly accepts Phase 4/5.

If any critical requirement cannot be verified, do not mark the phase
accepted.

## 17.2 Phase 6 gate

Phase 6 may be recommended for acceptance only when:

-   Reader opens only from a valid prepared session.
-   Player lifecycle is leak-free and stable.
-   Audio timing and page synchronization are proven for every schema
    version claimed as supported.
-   Schema v1 is either accurately supported or explicitly not supported
    for playback with a clear reason.
-   Auto Turn is off by default and stops playback at page end.
-   SFX timing, overlap, gain, and disable behavior pass.
-   Audio interruptions and foreground-only playback behave correctly.
-   Progress is saved efficiently and accurately.
-   Restart confirmation preserves prior progress until confirmation.
-   Completion, replay, and Library return behavior pass.
-   Age gate uses 13--15, 16--17, and 18+ bands.
-   Content eligibility is consistent across all app entry points and
    cache states.
-   No DOB or unnecessary personal data is stored.
-   Self-declaration limitations are documented honestly.
-   Ad age treatment and UMP flow follow current official requirements.
-   No production ad IDs or live ads are present.
-   No ads interrupt active reading/narration.
-   Firestore read/write cost measurements and performance budgets are
    documented.
-   Security review has no unresolved critical/high finding.
-   Full relevant test suite passes with evidence.
-   GitHub PRs contain the tested changes and reports.
-   The user explicitly accepts Phase 6.

# 18. Required Final Report Format

At the end, provide a structured report in this order:

1.  **Executive summary** --- what was actually completed and what
    remains.
2.  **Repository baseline** --- exact starting and ending commit SHAs
    for each repository.
3.  **Phase status ledger** --- Phase 1 through Phase 6, with
    evidence-based status; do not imply earlier phases were accepted if
    they were not.
4.  **Prior findings reconciliation** --- each finding from Section 5
    marked fixed, still open, not reproducible, or blocked, with
    evidence.
5.  **New findings** --- severity, root cause, impact, exact location,
    and remediation.
6.  **Architecture summary** --- Reader, Audio, Age, AdMob, data flow,
    cache, and security.
7.  **Database cost/performance report** --- measured reads/writes,
    query counts, cache hit rates, latency, bytes, memory, and estimates
    clearly separated.
8.  **Test matrix** --- test name, command, environment, result,
    evidence link, and any skipped tests with reason.
9.  **Security/privacy review** --- confirmed protections and residual
    risks.
10. **Schema compatibility matrix** --- v1/v2/v3 support and evidence.
11. **GitHub delivery** --- repository, branch, commit SHA, PR URL, CI
    status.
12. **Production changes not performed** --- explicitly list the
    Firebase/CDN/AdMob actions intentionally not taken.
13. **Known limitations and decisions needed** --- no hidden blockers.
14. **Acceptance recommendation** --- recommend accept/reject/blocked
    for each phase, with reasons.

Do not use vague statements such as "everything works," "fully
optimized," "secure," or "production-ready" without evidence and a
defined scope.

# 19. Official Documentation to Re-Check at Execution Time

Use current official documentation, not old blog posts or unmaintained
snippets. Confirm version numbers and API behavior at the time of
implementation.

-   Google Play target audience and app content:
    https://support.google.com/googleplay/android-developer/answer/9867159
-   Google Play Families Policy:
    https://support.google.com/googleplay/android-developer/answer/9893335
-   GMA Next-Gen Android quick start:
    https://developers.google.com/admob/android/next-gen/quick-start
-   GMA Next-Gen age targeting:
    https://developers.google.com/admob/android/next-gen/targeting
-   GMA Next-Gen UMP/privacy:
    https://developers.google.com/admob/android/next-gen/privacy
-   Firestore best practices:
    https://firebase.google.com/docs/firestore/best-practices
-   Firestore query cursors:
    https://firebase.google.com/docs/firestore/query-data/query-cursors
-   Firestore Rules and query constraints:
    https://firebase.google.com/docs/firestore/security/rules-query
-   Firestore pricing:
    https://firebase.google.com/docs/firestore/pricing
-   AndroidX Media3 documentation:
    https://developer.android.com/media/media3

If official guidance conflicts with this brief or with an existing
product decision, document the exact conflict and ask the user before
making a material product, privacy, security, or production change.

------------------------------------------------------------------------

# 20. Final Operating Instruction

Work methodically. Inspect before editing. Record evidence. Fix root
causes. Test repeatedly. Re-test regressions after every meaningful
change. Keep database reads/writes bounded and measurable. Preserve all
approved product decisions and existing user data. Do not invent test
results or claim unsupported compliance.

The most important rule is this:

**A requirement is complete only when the implementation exists, the
relevant tests have actually passed, the evidence is recorded, the
regression risk is addressed, and the user has accepted the phase.**

Do not advance beyond the approved phase boundary. Do not merge or
deploy production changes without explicit authorization.
