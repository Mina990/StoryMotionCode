# StoryMotion Manifest Schema Compatibility (v1, v2, v3)

**Runtime Parser:** `com.storymotion.app.model.StoryManifestCompatParser` (`StoryManifestCompat.kt`)  
**Authoring/CI Validator:** `schema/validate-story-bundle.mjs` + `schema/story-manifest-v3.schema.json` + `schema/story-manifest-v2.schema.json`  
**Production Rule:** Existing CDN bundles (`stories/lighthouse_signal/versions/v001` & `v002`) remain untouched.

---

## 1. Schema Matrix

| Property | Schema v1 (Legacy `story.json`) | Schema v2 (`schemaVersion: 2`) | Schema v3 (`schemaVersion: 3`) |
|---|---|---|---|
| **ManifestClassification** | `ValidLegacyV1` | `ValidSchemaV2` | `ValidSchemaV3` |
| **IntegrityCoverage** | `UNHASHED_V1_LEGACY` (per-asset hashes/sizes absent) | `PARTIAL_V2_LEGACY` (`cover`, `narration`, and `sfx` have `sha256`; `narration`/`cover` have `sizeBytes`; page images are plain path strings) | `FULL_PER_ASSET_SHA256` (every asset requires `file`, 64-hex `sha256`, positive `sizeBytes`, matching `mimeType`, explicit `role`) |
| **Narration Model** | Per-page `audio_clip` (`AssetRole.PAGE_AUDIO_CLIP`); top-level `narrationAsset == null` | Unified top-level `narration` (`AssetRole.NARRATION`); per-page audio rejected | Unified top-level `narration` (`AssetRole.NARRATION`); parser explicitly rejects per-page `audioClip` / `audio_clip` & `page_audio_clip` role |
| **Page Images** | `primary_image`, optional `secondary_image` + `swap_at_ms` | `primaryImage`, optional `secondaryImage` + `swapAtMs` | Structured descriptors with `role` (`page_primary_image` / `page_secondary_image`), `sha256`, `sizeBytes`, `mimeType` |
| **SFX Events** | Word-level `sfx` string ID or relative audio path | Word-level `sfx` + optional top-level `sfxEvents` (`offsetMs`, `onsetTrimMs`, `gain`) | Word-level `sfx` + optional `sfxEvents` with full `sizeBytes`, `mimeType`, `role: "sfx"` |
| **Progress & Size Reporting** | `hasCompleteExpectedSize == false`; UI reports downloaded actual bytes without fabricating total % | `hasCompleteExpectedSize == false` (`sizedAssetCount / totalAssetCount` shown honestly) | `hasCompleteExpectedSize == true` (`knownExpectedBytes` verified per asset and `Content-Length`) |

---

## 2. Fail-Closed Enforcement in `StoryManifestCompatParser` & `StorySessionManager`

1. **Path Safety:** All relative paths must satisfy `SAFE_REL_PATH_REGEX` (`^(?!\/)(?!.*\.\.)[a-zA-Z0-9_\-/]+\.[a-zA-Z0-9]+$`), rejecting `..`, backslashes, URL-encoded segments, or root-relative paths.
2. **Extension ↔ MIME Consistency (v3):** `StoryManifestCompatParser` enforces exact matching between file extension and declared `mimeType` for images (`webp`, `png`, `jpg`, `jpeg`) and audio (`mp3`, `m4a`, `aac`, `ogg`, `wav`), plus `MediaFormatSniffer` magic-byte verification after download.
3. **Self-Contained Schema v3:** `schema/story-manifest-v3.schema.json` inlines `#/definitions/timingProvenance` and has zero remote `$ref` URLs.
4. **Canonical Multi-Clip Legacy Support:** `StoryManifestCompatTest` verifies multi-page Schema v1 bundles with per-page `audio_clip` and `swap_at_ms` parse with `narrationAsset == null` and `IntegrityCoverage.UNHASHED_V1_LEGACY`. Note that actual Stage 2 multi-clip sequential audio playback is deferred to Phase 6.
5. **Fail-Closed Verification & Reader-Entry Streaming Re-Verification (`Ready -> Active`):** The Entry Gate verifies required files and leftover `.part` status off the Main thread via `verifySessionFilesOnIo` (`PartScanResult`, failing closed on enumeration/inspection errors) **without** promoting a `Ready` session to `Active`. When the future Phase 6 Reader activates a `Ready` session (`Ready -> Active`), `StorySessionManager` recomputes SHA-256 via cancellation-aware `16 KiB` streaming reads off the main thread for every required asset alongside NOFOLLOW regular-file checks, size verification (`expectedSizeBytes` and recorded download size), and `MediaFormatSniffer` magic-byte checks. Expected-hash re-verification applies strictly where checksums exist, accurately preserving `IntegrityCoverage` distinctions (`UNHASHED_V1_LEGACY`, `PARTIAL_V2_LEGACY`, `FULL_PER_ASSET_SHA256`). Already-`Active` sessions use a fast presence check path (safe for rotation and offline continuation).
