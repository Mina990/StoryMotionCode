# StoryMotion — Consolidated Technical Review, New Findings & Roadmap Discussion
## Post-v002 Studio Testing — Architecture, Timing Integrity, Audio Synchronization, Security and Release Readiness

I would like to continue our previous StoryMotion technical review and roadmap discussion, incorporating the latest real-world Studio testing results and the additional issues identified during source-code and manifest inspection.

This is a technical discussion and assessment, not an implementation request.

I am not asking for a ready-made code solution or a predetermined implementation. I would like your independent technical assessment of the observations below, the possible causes, and the available solution approaches.

Please examine the actual current repository state, challenge any incorrect assumptions, and discuss the trade-offs before reaching a recommendation.

I would prefer to keep this stage focused on investigation, architecture, risks, options and acceptance criteria. No source modifications, production deployments, Firebase changes, CDN uploads or new story publications are being requested at this stage.

---

# 1. Project Context and Existing Decisions

StoryMotion consists of:

- An Android application for illustrated interactive audio stories.
- A standalone local web-based authoring and publishing Studio (`admin.html`).
- Firebase Authentication and Firestore for publisher authorization and story catalog metadata.
- GitHub static bundle delivery through the separate `storymotion-cdn` repository.
- A shared Story JSON Schema v2 contract between the Studio and Android application.

Repositories:

- Android and Studio source: `https://github.com/Mina990/StoryMotionCode`
- Story CDN: `https://github.com/Mina990/storymotion-cdn`

The latest source baseline previously verified on `main` was:

`0f85281606be03bdd11c4ac3228395eca2244160`

The current Studio is using the named Firestore database:

`ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3`

Firebase project:

`storymotion-1d8cb`

## Publisher authorization policy

The sole authorized publisher is:

- UID: `<CONFIGURED_PUBLISHER_UID>`
- Email: `<CONFIGURED_PUBLISHER_EMAIL>`
- `email_verified` must be `true`.

The fixed UID, verified email and verified token claims are the authoritative authorization conditions.

The `/admins/{uid}` document is only optional diagnostic information. It must not independently grant or deny publisher authorization.

Ordinary users must not gain administrative privileges through Firestore document contents.

## Previously agreed product and technical constraints

These decisions remain important and should not be weakened:

- Stories are online-only.
- No permanent local storage of story media and no offline story playback.
- Temporary in-memory buffering and decoding during an active playback or preview session are acceptable.
- No paid services or paid dependencies without explicit approval.
- No advertisements, subscriptions or monetization features without explicit approval.
- Animations are strictly 2D. No 3D, perspective effects or `rotateY`.
- Ordinary users may only access published stories and their own profile, favorites, progress and ratings.
- No cross-user access to private data.
- One rating from 1–10 per user per story.
- Aggregate rating changes must be validated and handled atomically, not directly edited by ordinary clients.
- Production Firestore rules must not be changed or deployed without explicit owner approval.
- Existing immutable story versions must remain available. A correction should produce a new version rather than overwrite an old release.

The previous roadmap also established a dependency gate: Android Phase 4 and subsequent implementation should not be treated as ready until the Studio and publishing workflow have passed the agreed acceptance criteria.

---

# 2. Latest Manual Testing Results

The Studio was downloaded from the current `main` branch and run locally through an HTTP server.

The owner manually tested the following:

| Area | Observed result |
|---|---|
| Firebase connection | Successful |
| Authorized publisher verification | Successful |
| Catalog loading | Successful |
| Read-only fallback banner | Not displayed |
| Story card | Loaded correctly |
| Cover thumbnail | Displayed correctly |
| Edit existing story | Loaded successfully |
| Three story pages | Loaded with their images and text |
| Individual page audio | All three page audio files played |
| Live preview | Initially appeared frozen, then worked after the story was reopened |
| SFX synchronization | Still reported as inaccurate |
| Publishing v002 | Completed successfully |

The initial preview problem may have been caused by unstable internet connectivity. The owner later reported that the preview worked after reopening the story and that all the expected elements functioned.

However, the exact cause of the initial failure has not been established. It would be premature to consider preview reliability fully verified.

The sound-effect timing issue remains unresolved.

## Latest successful v002 publishing log

The owner supplied the following result:

- Publisher verification succeeded twice.
- Existing files in `stories/lighthouse_signal/` were detected and were not re-uploaded.
- `manifest.json` passed Schema v2 validation.
- An atomic GitHub commit was created, with commit prefix `982f4e99`.
- One file was uploaded, approximately 6.9 KB.
- Eight unchanged blobs were reused.
- Firestore metadata was updated successfully.
- The published version became `v002`.

This confirms that the publishing pipeline completed. It does not prove that the word timings or sound-effect timings are acoustically correct.

The successful publication should therefore not be treated as acceptance of the audio synchronization behavior.

---

# 3. Important New Manifest Comparison

I inspected the actual published manifests for:

- `stories/lighthouse_signal/versions/v001/manifest.json`
- `stories/lighthouse_signal/versions/v002/manifest.json`

The two versions have the same:

- Total duration: `28,839 ms`
- Narration file and SHA-256 hash
- Page boundaries
- Word text and word start/end times
- SFX identifiers
- SFX file paths and hashes
- Word anchors associated with each SFX

The page boundaries are:

| Page | Start | End |
|---|---:|---:|
| 1 | 0 ms | 8,849 ms |
| 2 | 8,849 ms | 19,041 ms |
| 3 | 19,041 ms | 28,839 ms |

The current SFX anchors in v002 are:

| Page | SFX | Associated word | Trigger timestamp |
|---|---|---|---:|
| 1 | `wind` | `wind` | 296 ms |
| 2 | `footsteps` | `steady` | 14,432 ms |
| 3 | `door_creak` | `door` | 21,312 ms |

These timestamps are the corresponding word start times.

The important observation is that v002 did not contain any actual timing correction relative to v001. The new version was successfully published, but its timing data remained unchanged.

This raises an important question:

**Are we currently treating the beginning of a word as the correct SFX trigger point, even when the sound effect may need to start before, during, or after that word?**

The correct trigger point should be determined by the intended audible result, not simply by the existence of a word anchor.

---

# 4. New Technical Findings: Sound-Effect Timing and Playback

I noticed several areas in the current `admin.html` implementation that may explain the reported timing inaccuracies.

These are observations for review, not assumptions that every one of them is necessarily the root cause.

## A. SFX events are currently attached to word entries

The current Schema v2 representation places an SFX descriptor inside a word object.

The relevant functions include:

- `parseWordsWithSfx`
- `getEffectivePageWords`
- `buildBundleDraftAndAssets`
- `validateManifestV2`
- `window.openLivePreview`
- `renderSimFrame`
- `window.playSynthSfx`
- `resolveSfxAssetsForBuild`

During preview, the SFX is triggered when its associated word becomes active.

This is straightforward for simple effects that should begin exactly with a word. It may be insufficient for sound design requiring independent timing.

For example:

- Wind may need to begin slightly before the narrator says "wind".
- Footsteps may need to begin before the word "steady" and continue across several words.
- A door creak may need to begin after the word "door", or at a particular point during the narration.

Attaching an effect to a word does not necessarily describe its intended audible start, duration, offset or behavior.

### Possible modeling approaches

I would like your opinion on the following alternatives:

**Option A — Word anchor with an adjustable offset**

Keep the current word association but allow a positive or negative timing offset relative to the word's start.

This may preserve a simple authoring workflow while providing more precise control.

**Option B — Independent SFX event timeline**

Represent sound effects as independent events with their own absolute narration timestamp and playback properties.

This would make it possible to schedule effects independently of individual words and potentially support multiple simultaneous events.

It may require more schema and editor complexity.

**Option C — Hybrid model**

Retain word anchors as convenient authoring references, while allowing a separate explicit event timestamp or offset to determine actual playback.

This may provide backward compatibility and additional control.

Which approach would provide the best balance between authoring simplicity, timing precision, future Android playback and schema stability?

Please also consider how older v1 and v2 story manifests would be interpreted if a more precise event model were introduced.

## B. Remote SFX playback may introduce variable latency

In the current playback path, `playSynthSfx` uses a new `Audio` object for a remote SFX URL when a remote descriptor is available.

The playback request is made when the event is triggered.

This creates a possible delay between the intended timestamp and the actual audible sound.

Potential factors include:

- Network latency.
- Asset loading and decoding.
- Browser buffering.
- Browser scheduling.
- Audio device output latency.
- The audio file itself containing leading silence before its audible content.

The current path does not appear to use a shared preloaded and decoded SFX buffer for all remote effects.

I would like to discuss these alternatives:

**Option A — Preload remote audio**

Load the SFX assets when the user enters preview mode, then play them from prepared audio objects.

This may improve responsiveness but may not guarantee highly precise synchronization.

**Option B — Preload and decode into AudioBuffers**

Fetch each required effect, decode it once and retain it in a temporary in-memory cache.

Effects could then be scheduled using the Web Audio API rather than starting a new remote media load at the trigger moment.

This may offer better timing precision.

**Option C — Unified audio scheduling**

Use a common audio clock for the narration and the sound effects.

This could provide the strongest synchronization model, but it may require more substantial changes to playback controls, seeking, pausing and resuming.

What are the trade-offs between these approaches, especially when the application must remain online-only and avoid permanent local story-media storage?

Temporary in-memory caching during a preview or playback session is acceptable under the existing product policy.

## C. Two different audio timing systems may be involved

The current preview uses the narration media element's `currentTime` to determine the current word and page.

The sound effects may use either:

- Remote HTML audio playback through a new `Audio` object.
- Synthesized effects scheduled through an `AudioContext`.

This means that the narration timeline and the actual SFX playback mechanism may not share one scheduling clock.

There may be small or variable timing differences between them.

I would like your assessment of whether a single timing authority is preferable.

Some relevant considerations:

- How to maintain synchronization between narration and SFX.
- How to handle pause and resume.
- How to handle seeking forward or backward.
- How to handle page replay.
- How to avoid duplicate SFX triggers.
- How to handle browser tab suspension and AudioContext suspension.
- How to handle playback-rate changes if supported.
- How to prevent effects from being triggered after the associated event has already passed.

## D. Seeking and replay behavior deserve attention

The preview currently tracks the last active word and the last SFX trigger key.

This may affect whether an effect is replayed when the owner:

- Seeks backward.
- Replays the same page.
- Seeks across an SFX event.
- Pauses and resumes around an event.
- Re-enters the same timeline position.

I would like this behavior examined carefully.

A correct scheduler should have explicit and predictable behavior for normal playback, seeking, replay, repeated events and page transitions.

It should not unexpectedly suppress an event or play it more than once during ordinary playback.

## E. Audio-file onset versus event timestamp

There is another distinction worth investigating.

A WAV file can have leading silence or a gradual attack.

Even if the file starts at exactly the intended timestamp, the audible effect may appear later.

Therefore, it may be necessary to distinguish:

- The event trigger timestamp.
- The file playback start.
- The actual audible onset inside the file.
- Any intentional design offset.

Would analyzing the actual SFX waveform or providing an adjustable onset offset be more appropriate?

This distinction is important because changing a word timestamp may not correct an effect whose audio file itself contains leading silence.

## F. Structural Schema validation is not acoustic validation

The current `validateManifestV2` checks SFX descriptor properties such as:

- SFX ID.
- Relative file path.
- File extension.
- SHA-256 format.

It also validates word and page timing ranges and ordering.

Those checks are valuable, but they do not demonstrate that the effect is synchronized with the intended moment in the narration.

This distinction should remain explicit:

**A structurally valid manifest is not necessarily an acoustically synchronized story.**

I would like your view on whether the Studio needs an additional audio synchronization validation layer, distinct from Schema v2 structural validation.

---

# 5. New Finding: Timing Provenance and the Publication Gate

This may be one of the most important issues discovered during the review.

The current `computeWeightedWords` function estimates word durations using factors such as:

- Word character count.
- Punctuation.
- Page duration.
- Relative weighting.

This is a useful estimation method for a preliminary preview, but it is not a real forced alignment process.

The publication gate correctly distinguishes between:

- `ESTIMATED`
- `IMPORTED`
- `APPROVED`

The intended policy is that estimated timings are for preview only, while imported or manually approved timings can be considered for publication.

However, I noticed the following behavior when loading an existing Schema v2 story for editing:

`window.editStory` calls `setPageTimingStatus` using `TIMING_STATUS.IMPORTED` for the loaded manifest words.

This appears to classify all loaded manifest timings as Imported, regardless of how those timings were originally produced.

The current manifest also does not appear to preserve reliable provenance indicating whether word timings were:

- Automatically estimated.
- Imported from an alignment source.
- Manually reviewed and approved.

This raises a significant concern.

The initial publishing attempt was blocked because the pages were marked Estimated. Later, v002 passed validation. The current code path raises the possibility that reopening a previously published manifest may have changed the page status to Imported even though the underlying word timestamps were not independently verified.

I do not want to assume that this was necessarily the exact path taken during the latest publication. I would like you to verify it against the actual code and available test history.

### Questions to discuss

1. Should an existing manifest be trusted as Imported merely because it contains word timestamps?
2. Should the provenance of timing data be represented explicitly?
3. Should the source narration hash be associated with imported timing data?
4. Should changing narration, page boundaries or text invalidate previously approved timings?
5. How should an owner distinguish automatically generated estimates from real alignment data?
6. What evidence should be required before a page is considered approved?

### Possible solutions

- Store explicit timing provenance in the manifest or associated authoring metadata.
- Associate approved timing data with a fingerprint of the narration and word sequence.
- Preserve approval status only when the underlying source remains unchanged.
- Require renewed review when narration or text changes.
- Distinguish structural validity from timing provenance and human verification.

Please compare the compatibility and migration implications of these approaches.

The important objective is to prevent an estimated timeline from silently becoming an approved or imported timeline simply because a story was reopened.

---

# 6. Live Preview Reliability

The owner initially experienced a preview that showed the first image and words but did not appear to advance or play audio.

Manual movement of the seek bar changed the visible words.

The preview later worked after reopening the story. The owner suspects the original failure was related to unstable internet connectivity.

I also noticed that `openLivePreview` performs asynchronous manifest and asset preparation before calling `player.play()`.

The return value of the play request is not visibly handled as a completed success/failure operation.

This may be relevant to browser autoplay restrictions or delayed asset loading, although it has not been established as the cause of the observed problem.

Possible reliability considerations include:

- Waiting for narration readiness before starting preview.
- Handling rejected `play()` promises.
- Distinguishing loading, ready, playing, paused and failed states.
- Showing useful feedback when remote assets cannot be retrieved.
- Supporting retry after network interruption.
- Avoiding a preview UI that appears to be playing when the audio has actually stopped.
- Avoiding an indefinitely frozen state if a request fails.
- Cleaning up scheduled audio and animation frames when the preview is closed.

Would an explicit preview readiness phase be more reliable than starting playback immediately after asynchronous preparation?

Please consider both a simple improvement to the current architecture and a more robust alternative.

---

# 7. Other Outstanding Findings from the Previous Review

These issues are not all directly related to SFX synchronization, but they remain relevant to the next Studio stabilization pass.

## A. Firebase project configuration guard

The current `initFirebaseFromInput` behavior appears to warn when the supplied `projectId` differs from the expected project but continues booting Firebase.

The stored configuration used during page initialization also deserves the same scrutiny.

This may allow the Studio to connect to an unintended Firebase project.

Possible approaches include:

- A strict project allow-list that prevents booting.
- A separate explicit development configuration.
- Clear identification of the active Firebase project and database.

What approach best prevents accidental production or wrong-project operations?

## B. Strict publisher token claims

The previous review identified a potential fallback in `decodeJwtClaimsSafe` where the UID obtained from the Firebase user object may be used when a token UID claim is unavailable.

The security policy requires strict verification of the authoritative claims.

I would like an assessment of whether missing claims should cause authorization to fail closed rather than relying on a fallback value.

The fixed UID, verified email and `email_verified == true` must remain authoritative.

## C. Firestore admin-document read policy

The previous rules review identified that `/admins/{adminUid}` may allow a signed-in user to read their own document.

This appears inconsistent with the agreed ordinary-reader policy.

Please consider whether this diagnostic document should be readable only by the authorized publisher, while continuing to ensure that it cannot independently grant or revoke authorization.

No production rules deployment is authorized as part of this discussion.

## D. Catalog failure and mutation locks

The catalog loading failure path deserves another review.

In particular, it may be unsafe for mutation controls to become enabled when the catalog state is unknown because loading failed.

The safer behavior may be to preserve a locked or unavailable state until a successful catalog refresh.

Please consider the user experience as well as the security implications.

## E. Catalog pagination completeness

The catalog loader uses paginated queries with a maximum page count.

There is a potential edge case when the maximum number of pages is reached and the final page is full.

The current behavior may return the collected results without clearly indicating that more documents may exist.

Potential solutions include explicit truncation reporting, a pagination continuation mechanism or an error state that prevents treating a partial result as a complete catalog.

The normal catalog and read-only fallback paths should both be considered.

## F. Incomplete and probe-record cleanup

The current Studio contains a cleanup path for incomplete records that can perform a Firestore DELETE after confirmation.

The current closure and verification scope requires incomplete and probe records to remain untouched.

Please discuss whether this cleanup functionality should remain disabled or be separated into a distinct owner-approved maintenance workflow.

No document deletion is authorized.

## G. Rating display semantics

The current catalog display may label a story as `New` when its rating count is zero.

A story with zero ratings is more accurately described as `Unrated`.

If `New` is retained, it should have a distinct and defensible meaning, such as a defined publication-age threshold.

Please consider whether separating these two states would improve the catalog.

## H. Session and unauthorized-user state

Please review what happens to the previously loaded catalog and mutation controls when:

- The user logs out.
- The user switches accounts.
- Publisher verification fails.
- Firebase connectivity is lost.
- The publisher token becomes invalid.

A previously authorized session should not leave stale catalog data or active mutation controls visible after authorization is lost.

---

# 8. Sound-Effect Authoring and Production Workflow

The existing decision regarding SFX authoring remains:

**Synthesized Web Audio SFX should be rendered to WAV files for publishing, with optional custom SFX file uploads.**

This preserves the original Studio's ability to generate effects while satisfying Schema v2's requirement for actual audio files and SHA-256 metadata.

I do not want the solution to regress to a schema that only stores symbolic tags without an actual published sound asset.

However, I would like to discuss improvements to the authoring workflow:

- Preview each SFX independently.
- Preview the SFX in its actual narration context.
- Adjust the event time or offset.
- Adjust volume independently from narration.
- Support overlapping effects when intentional.
- Identify clipping or excessive loudness.
- Detect invalid or unavailable audio files.
- Validate asset integrity before publishing.
- Preserve custom and synthesized SFX descriptors when editing an existing story.
- Avoid unnecessary re-uploading of unchanged assets.
- Make the intended trigger moment visually clear on the narration timeline.

A waveform-based event editor may be appropriate, but I would like your assessment of whether its complexity is justified compared with a simpler event-offset editor.

---

# 9. Proposed Roadmap — Discussion and Dependency Review

I would like to retain the dependency-aware roadmap while reconsidering the order and acceptance gates in light of the new findings.

## Stage 0 — Baseline and reproducibility

Questions:

- What is the exact current state of both repositories?
- Which changes are actually on `main`?
- Which changes exist only on development branches?
- Are the current tests reproducible?
- Are the actual production manifests consistent with the source-controlled schema?

The `fix/admin-catalog-list-fallback-2026-11-29` branch was previously found to be diverged from the current `main` branch. It should not be assumed safe to merge or cherry-pick without reviewing its complete history.

The previously inspected source commit did not have independently verified combined CI status results. Report actual test evidence rather than assuming that a repository change has passed CI.

## Stage 1 — Studio correctness and production safety

This stage may need to cover:

- Publisher authorization and project identity.
- Firestore rules and Emulator authorization tests.
- Catalog completeness and read-only fallback.
- Mutation locking and session cleanup.
- Safe handling of incomplete records.
- Correct timing provenance.
- Word timing validation.
- SFX event timing.
- Reliable preview playback.
- Asset integrity and error recovery.

I would like you to assess whether audio synchronization should be treated as a separate critical substage rather than grouped with ordinary Studio UI fixes.

## Stage 2 — StoryMotion Studio acceptance

The Studio should be assessed as a complete authoring and publishing environment, not simply as a page that can successfully upload a manifest.

The full workflow should be evaluated:

Story creation or import → asset preparation → word timing → SFX timing → preview → validation → immutable GitHub version commit → Firestore metadata update → catalog reload → edit existing story → create a new version.

Failure and retry behavior are equally important.

A successful GitHub commit followed by a failed Firestore update should remain recoverable without uploading the entire bundle again.

The distinction between successful structural validation and successful media synchronization must remain clear.

## Stage 3 — Android foundation and integration readiness

The Android application should use the same approved Story JSON Schema v2 contract.

Please consider:

- Authentication and ordinary-user authorization.
- Published-story catalog loading.
- Story manifest parsing and validation.
- Image and narration loading.
- Audio and SFX synchronization.
- Page transitions.
- Playback controls.
- Network failure and retry handling.
- Session-only media buffering.
- Memory and lifecycle management.

The Android player should not introduce permanent story-media storage or offline story playback.

The Studio's playback model and Android's playback model should be conceptually consistent. Their implementations do not necessarily need to be identical, but the event timeline and synchronization rules should be shared.

Android Phase 4 should remain gated until the Studio acceptance criteria are met.

## Stage 4 and subsequent Android phases

Please review the existing approved roadmap rather than inventing new functionality or changing product scope.

The dependencies between the Studio, schema, publishing pipeline and Android player should determine the actual order.

Please identify which later phases can safely proceed in parallel and which depend on a verified Studio release.

---

# 10. Testing and Acceptance Criteria to Discuss

I would like the proposed plan to include measurable tests rather than relying only on successful manual operation.

## A. SFX synchronization tests

- Test all current SFX IDs: `wind`, `footsteps`, and `door_creak`.
- Compare intended event timestamps with actual audible onset.
- Verify any event offset behavior.
- Test files with leading silence.
- Test multiple simultaneous effects if supported.
- Test pause/resume.
- Test seeking backward and forward.
- Test replay of the same page.
- Test rapid repeated playback.
- Test that an effect is not silently skipped or duplicated.
- Measure timing error against an agreed tolerance.

Please recommend an appropriate measurable timing tolerance and explain the practical trade-offs.

## B. Network and asset-readiness tests

- Normal stable connection.
- Slow connection.
- Temporary connection loss.
- CDN request failure.
- Missing asset.
- Invalid audio file.
- Hash mismatch.
- Recovery after connectivity returns.
- Reopening an interrupted preview.

The preview should report whether it is buffering, ready or unable to load a particular asset.

## C. Audio-engine lifecycle tests

- AudioContext initially suspended.
- Resume after a user gesture.
- Browser autoplay rejection.
- Pause and resume.
- Tab backgrounding and returning.
- Repeated preview opening and closing.
- Cleanup of AudioBuffer sources and object URLs.
- No audio continuing after the preview is closed.

## D. Timing provenance tests

- Estimated timing remains Estimated after reopening.
- Imported timing remains Imported only when its source and alignment are valid.
- Approved timing is invalidated when relevant source content changes.
- Editing the narration or page boundaries triggers the appropriate review state.
- Schema validation cannot independently convert unverified timings into approved timings.

## E. Publishing tests

- New story publication.
- New immutable version of an existing story.
- Reuse of unchanged assets.
- Upload of changed assets only.
- Firestore failure after a successful CDN commit.
- Retry Firestore without repeating the CDN upload.
- Catalog reload.
- Editing the published version.
- Correct version increment.
- No accidental modification of old versions.

No test should require modifying the existing published `v001` or `v002` bundles.

A synthetic or dedicated test story is preferable for controlled testing of new event-timing behavior.

---

# 11. Production and Change-Control Boundaries

For this review, the following boundaries remain important:

- No production Firestore rules changes.
- No production Firestore document deletion.
- No cleanup of existing incomplete or probe records.
- No production CDN overwrite.
- No new production story version.
- No change to the sole publisher UID, email or verification policy.
- No weakening of schema validation or authorization.
- No permanent offline story media.
- No paid service or dependency without approval.
- No implementation of Android Phase 4 before Studio acceptance.
- No modification to the existing published `v001` and `v002` versions.

Any future implementation should be isolated in an appropriately reviewed development branch and supported by reproducible tests.

A later production release should only be considered after its proposed changes and acceptance evidence have been reviewed.

---

# 12. What I Would Like to Receive From This Discussion

Please structure your response as a technical discussion rather than a patch plan with predetermined implementation details.

I would like the following:

### 1. Independent assessment

Which observations are confirmed by the current source and manifests?

Which are plausible explanations but still require reproduction?

Are there any incorrect assumptions in my assessment?

### 2. Root-cause ranking

Rank the most consequential issues by:

- Security impact.
- Data integrity impact.
- Audio correctness.
- Publishing reliability.
- User experience.
- Future Android compatibility.

Please distinguish critical defects from improvements.

### 3. Alternative solutions

For each major issue, present reasonable alternatives and discuss:

- Advantages.
- Disadvantages.
- Technical complexity.
- Compatibility with existing published versions.
- Maintenance cost.
- Risks of introducing new problems.

In particular, I would like a detailed comparison of the SFX timing models and audio playback approaches.

### 4. Your technical recommendation

Explain which approach you consider the strongest overall and why.

However, please distinguish your recommendation from an approved project decision. I want to review the reasoning before choosing.

### 5. Revised dependency-aware roadmap

Show the proposed stages, dependencies, blockers and acceptance gates.

Please explain whether the new audio synchronization findings change the previous roadmap or only add a critical substage.

### 6. Verification evidence

Whenever possible, identify the exact file and function supporting each finding.

Please distinguish:

- Verified source-code behavior.
- Verified published manifest data.
- Owner-reported manual test results.
- Unverified hypotheses.

Do not treat Schema v2 validation or a successful GitHub commit as proof of correct audio synchronization.

### 7. Decisions requiring owner approval

Conclude with the architectural and product decisions that need my review.

Do not make those decisions on my behalf.

---

## Final Context

The most important objective is not merely to make StoryMotion publish stories successfully.

The goal is a reliable and maintainable authoring system in which:

- Story content is correct.
- Word timing is genuinely verified.
- Sound effects occur at the intended audible moments.
- Preview behavior is reliable under realistic network conditions.
- Published versions are immutable.
- Firestore authorization remains strict.
- The Android app consumes the same trusted content contract.
- The product remains online-only and free of unapproved paid dependencies.

I would rather identify and resolve the underlying architectural weaknesses now than add superficial fixes that make the current test story appear correct while leaving the same defects in the publishing pipeline or Android player.

Please treat this as an open technical review and propose the strongest path forward, including any concerns or alternatives that I may have overlooked.