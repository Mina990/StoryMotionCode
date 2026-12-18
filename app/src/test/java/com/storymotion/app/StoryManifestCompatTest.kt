package com.storymotion.app

import com.storymotion.app.model.AssetRole
import com.storymotion.app.model.IntegrityCoverage
import com.storymotion.app.model.ManifestClassification
import com.storymotion.app.model.StoryManifestCompatParser
import com.storymotion.app.model.StorySummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryManifestCompatTest {

    private val shaA = "a".repeat(64)
    private val shaB = "b".repeat(64)
    private val shaC = "c".repeat(64)
    private val shaD = "d".repeat(64)

    @Test
    fun `parses legacy schema v1 story json honestly as UNHASHED_V1_LEGACY`() {
        val legacyJson = """
            {
              "pages": [
                {
                  "page_number": 1,
                  "start_ms": 0,
                  "end_ms": 4000,
                  "audio_clip": "audio/page_01.mp3",
                  "primary_image": "images/page_01.jpg",
                  "words": [
                    { "text": "The", "start_ms": 0, "end_ms": 300 },
                    { "text": "beacon", "start_ms": 300, "end_ms": 900, "sfx": "foghorn" }
                  ]
                },
                {
                  "page_number": 2,
                  "start_ms": 4000,
                  "end_ms": 8000,
                  "audio_clip": "audio/page_02.mp3",
                  "primary_image": "images/page_02.jpg",
                  "secondary_image": "images/page_02_b.jpg",
                  "swap_at_ms": 6000,
                  "words": [
                    { "text": "glowed.", "start_ms": 4000, "end_ms": 4900 }
                  ]
                }
              ]
            }
        """.trimIndent()

        val summary = StorySummary(
            id = "lighthouse_signal",
            title = "The Signal at Blackrock",
            language = "en",
            version = 1L
        )
        val result = StoryManifestCompatParser.parseAndClassify(legacyJson, summary)
        assertTrue(result is ManifestClassification.ValidLegacyV1)
        val normalized = result.normalizedOrNull!!
        assertEquals(1, normalized.schemaVersion)
        assertEquals(IntegrityCoverage.UNHASHED_V1_LEGACY, normalized.integrityCoverage)
        assertEquals(2, normalized.pages.size)
        assertEquals(5, normalized.requiredAssets.count {
            it.role in setOf(AssetRole.PAGE_PRIMARY_IMAGE, AssetRole.PAGE_SECONDARY_IMAGE, AssetRole.PAGE_AUDIO_CLIP)
        })
        assertFalse(normalized.timingProvenanceVerified)
        assertEquals("foghorn", normalized.sfxEvents.single().sfxId)
    }

    @Test
    fun `parses schema v2 manifest as PARTIAL_V2_LEGACY preserving cover narration sfx sha256 and gain`() {
        val v2Json = """
            {
              "schemaVersion": 2,
              "storyId": "lighthouse_signal",
              "version": 2,
              "title": "The Signal at Blackrock",
              "language": "en",
              "totalDurationMs": 5000,
              "narration": { "file": "narration.mp3", "sha256": "$shaA", "sizeBytes": 12000 },
              "cover": { "file": "cover.jpg", "sha256": "$shaB", "sizeBytes": 8000, "width": 700, "height": 1000 },
              "pages": [
                {
                  "pageNumber": 1,
                  "startTimeMs": 0,
                  "endTimeMs": 5000,
                  "primaryImage": "images/page_001.jpg",
                  "words": [
                    {
                      "text": "Bell",
                      "startMs": 100,
                      "endMs": 600,
                      "sfx": {
                        "id": "bell",
                        "file": "sfx/bell.wav",
                        "sha256": "$shaC",
                        "offsetMs": -50,
                        "onsetTrimMs": 20,
                        "gain": 1.75
                      }
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val result = StoryManifestCompatParser.parseAndClassify(v2Json)
        assertTrue(result is ManifestClassification.ValidSchemaV2)
        val normalized = result.normalizedOrNull!!
        assertEquals(IntegrityCoverage.PARTIAL_V2_LEGACY, normalized.integrityCoverage)
        assertEquals(shaA, normalized.narrationAsset?.expectedSha256)
        assertEquals(12000L, normalized.narrationAsset?.expectedSizeBytes)
        val pageAsset = normalized.requiredAssets.first { it.role == AssetRole.PAGE_PRIMARY_IMAGE }
        assertEquals(null, pageAsset.expectedSha256)
        assertEquals(1.75, normalized.sfxEvents.single().gain, 0.0001)
        assertEquals(50L, normalized.sfxEvents.single().triggerMs)
    }

    @Test
    fun `parses valid schema v3 as FULL_PER_ASSET_SHA256 and rejects missing asset descriptors`() {
        val validV3 = """
            {
              "schemaVersion": 3,
              "storyId": "moonlight_boat",
              "version": 1,
              "title": "Moonlight Boat",
              "language": "en",
              "totalDurationMs": 4000,
              "narration": {
                "file": "narration.mp3",
                "sha256": "$shaA",
                "sizeBytes": 5000,
                "mimeType": "audio/mpeg",
                "role": "narration"
              },
              "cover": {
                "file": "cover.webp",
                "sha256": "$shaB",
                "sizeBytes": 3000,
                "mimeType": "image/webp",
                "role": "cover",
                "width": 700,
                "height": 1000
              },
              "pages": [
                {
                  "pageNumber": 1,
                  "startTimeMs": 0,
                  "endTimeMs": 4000,
                  "primaryImage": {
                    "file": "images/page_001.webp",
                    "sha256": "$shaC",
                    "sizeBytes": 4000,
                    "mimeType": "image/webp",
                    "role": "page_primary_image"
                  },
                  "words": [
                    { "text": "Sail", "startMs": 0, "endMs": 800 }
                  ]
                }
              ],
              "sfxEvents": [
                {
                  "eventId": "evt_WaveChime",
                  "id": "wave",
                  "file": "sfx/wave.wav",
                  "sha256": "$shaD",
                  "sizeBytes": 2048,
                  "mimeType": "audio/wav",
                  "role": "sfx",
                  "startMs": 500,
                  "gain": 1.4,
                  "pageNumber": 1
                }
              ]
            }
        """.trimIndent()

        val validResult = StoryManifestCompatParser.parseAndClassify(validV3)
        assertTrue(validResult is ManifestClassification.ValidSchemaV3)
        val norm = validResult.normalizedOrNull!!
        assertEquals(IntegrityCoverage.FULL_PER_ASSET_SHA256, norm.integrityCoverage)
        assertTrue(norm.hasCompleteExpectedSize)
        assertEquals(14048L, norm.knownExpectedBytes)
        assertTrue(norm.requiredAssets.all { !it.expectedSha256.isNullOrBlank() && (it.expectedSizeBytes ?: 0L) > 0L })

        val missingHashV3 = validV3.replace("\"sha256\": \"$shaC\",", "\"sha256\": \"short\",")
        val invalidResult = StoryManifestCompatParser.parseAndClassify(missingHashV3)
        assertTrue(invalidResult is ManifestClassification.InvalidAssetMetadata)

        val wrongRoleV3 = validV3.replace("\"role\": \"page_primary_image\"", "\"role\": \"cover\"")
        val wrongRoleRes = StoryManifestCompatParser.parseAndClassify(wrongRoleV3)
        assertTrue(wrongRoleRes is ManifestClassification.InvalidAssetMetadata)

        val missingRoleV3 = validV3.replace("\"role\": \"narration\"", "")
            .replace("\"mimeType\": \"audio/mpeg\",", "\"mimeType\": \"audio/mpeg\"")
        val missingRoleRes = StoryManifestCompatParser.parseAndClassify(missingRoleV3)
        assertTrue(missingRoleRes is ManifestClassification.InvalidAssetMetadata)

        val mimeMismatchV3 = validV3.replace("\"mimeType\": \"image/webp\"", "\"mimeType\": \"image/jpeg\"")
        val mimeMismatchRes = StoryManifestCompatParser.parseAndClassify(mimeMismatchV3)
        assertTrue(mimeMismatchRes is ManifestClassification.InvalidAssetMetadata)
    }

    @Test
    fun `rejects unsupported schema version and path traversal`() {
        val unsupported = """{"schemaVersion": 99, "pages": []}"""
        val unsupportedRes = StoryManifestCompatParser.parseAndClassify(unsupported)
        assertTrue(unsupportedRes is ManifestClassification.UnsupportedSchema)

        val traversalV1 = """
            {
              "pages": [
                {
                  "page_number": 1,
                  "start_ms": 0,
                  "end_ms": 1000,
                  "audio_clip": "../secret.mp3",
                  "primary_image": "images/p1.jpg",
                  "words": [{ "text": "Hi", "start_ms": 0, "end_ms": 1000 }]
                }
              ]
            }
        """.trimIndent()
        val traversalRes = StoryManifestCompatParser.parseAndClassify(traversalV1)
        assertTrue(traversalRes is ManifestClassification.InvalidAssetMetadata)
    }

    @Test
    fun `schema v3 never emits PAGE_AUDIO_CLIP and rejects per-page audioClip fields`() {
        val validV3 = """
            {
              "schemaVersion": 3,
              "storyId": "moon_lantern",
              "version": 1,
              "title": "Moon Lantern",
              "language": "en",
              "totalDurationMs": 2000,
              "narration": {
                "file": "narration.mp3",
                "sha256": "$shaA",
                "sizeBytes": 5000,
                "mimeType": "audio/mpeg",
                "role": "narration"
              },
              "cover": {
                "file": "cover.webp",
                "sha256": "$shaB",
                "sizeBytes": 3000,
                "mimeType": "image/webp",
                "role": "cover",
                "width": 700,
                "height": 1000
              },
              "pages": [
                {
                  "pageNumber": 1,
                  "startTimeMs": 0,
                  "endTimeMs": 2000,
                  "primaryImage": {
                    "file": "images/page_001.webp",
                    "sha256": "$shaC",
                    "sizeBytes": 4000,
                    "mimeType": "image/webp",
                    "role": "page_primary_image"
                  },
                  "words": [{ "text": "Sail", "startMs": 0, "endMs": 800 }]
                }
              ]
            }
        """.trimIndent()

        val valid = StoryManifestCompatParser.parseAndClassify(validV3)
        assertTrue(valid is ManifestClassification.ValidSchemaV3)
        val normalized = valid.normalizedOrNull!!
        assertTrue(normalized.pages.all { it.audioClipPath == null })
        assertFalse(normalized.requiredAssets.any { it.role == AssetRole.PAGE_AUDIO_CLIP })

        val rogueAudioClip = validV3.replace(
            "\"words\": [{ \"text\": \"Sail\", \"startMs\": 0, \"endMs\": 800 }]",
            "\"audioClip\": \"audio/page_001.mp3\", \"words\": [{ \"text\": \"Sail\", \"startMs\": 0, \"endMs\": 800 }]"
        )
        val rejectedField = StoryManifestCompatParser.parseAndClassify(rogueAudioClip)
        assertTrue(rejectedField is ManifestClassification.InvalidManifest)

        val rogueRole = validV3.replace("\"role\": \"narration\"", "\"role\": \"page_audio_clip\"")
        val rejectedRole = StoryManifestCompatParser.parseAndClassify(rogueRole)
        assertTrue(rejectedRole is ManifestClassification.InvalidAssetMetadata)
    }

    @Test
    fun `parses multi-clip lighthouse_signal style v1 manifest with swap_at_ms and unified narrationAsset null`() {
        val multiClipV1 = """
            {
              "pages": [
                {
                  "page_number": 1,
                  "start_ms": 0,
                  "end_ms": 3000,
                  "audio_clip": "audio/page_001.mp3",
                  "primary_image": "images/page_001_a.webp",
                  "words": [{ "text": "Fog", "start_ms": 0, "end_ms": 600 }]
                },
                {
                  "page_number": 2,
                  "start_ms": 3000,
                  "end_ms": 6500,
                  "audio_clip": "audio/page_002.mp3",
                  "primary_image": "images/page_002_a.webp",
                  "secondary_image": "images/page_002_b.webp",
                  "swap_at_ms": 4800,
                  "words": [{ "text": "Lantern", "start_ms": 3000, "end_ms": 3900 }]
                },
                {
                  "page_number": 3,
                  "start_ms": 6500,
                  "end_ms": 9200,
                  "audio_clip": "audio/page_003.mp3",
                  "primary_image": "images/page_003_a.webp",
                  "words": [{ "text": "Harbor", "start_ms": 6500, "end_ms": 7400 }]
                }
              ]
            }
        """.trimIndent()

        val result = StoryManifestCompatParser.parseAndClassify(
            multiClipV1,
            StorySummary(id = "lighthouse_signal", title = "The Signal at Blackrock", version = 1L)
        )
        assertTrue(result is ManifestClassification.ValidLegacyV1)
        val norm = result.normalizedOrNull!!
        assertEquals(3, norm.pages.size)
        assertEquals(null, norm.narrationAsset)
        assertEquals(9200L, norm.totalDurationMs)
        assertEquals(4800L, norm.pages[1].swapAtMs)
        assertEquals(
            listOf("audio/page_001.mp3", "audio/page_002.mp3", "audio/page_003.mp3"),
            norm.pages.map { it.audioClipPath }
        )
        assertEquals(
            3,
            norm.requiredAssets.count { it.role == AssetRole.PAGE_AUDIO_CLIP }
        )
    }

    @Test
    fun `legacy v1 accepts valid sfx ID and safe relative sfx file path while currently ignoring invalid non-empty sfx string`() {
        val summary = StorySummary(
            id = "legacy_sfx_probe",
            title = "Legacy SFX Probe",
            language = "en",
            version = 1L
        )

        // 1. Valid SFX ID + Valid safe relative SFX path
        val validPathAndIdJson = """
            {
              "pages": [
                {
                  "page_number": 1,
                  "start_ms": 0,
                  "end_ms": 3000,
                  "audio_clip": "page_1_audio.wav",
                  "primary_image": "page_1.jpg",
                  "words": [
                    { "text": "Wind", "start_ms": 0, "end_ms": 900, "sfx": "wind" },
                    { "text": "Creak", "start_ms": 900, "end_ms": 1800, "sfx": "sfx/door_creak.wav" }
                  ]
                }
              ]
            }
        """.trimIndent()
        val validRes = StoryManifestCompatParser.parseAndClassify(validPathAndIdJson, summary)
        assertTrue(validRes is ManifestClassification.ValidLegacyV1)
        val validNorm = validRes.normalizedOrNull!!
        assertEquals(2, validNorm.sfxEvents.size)
        assertEquals("wind", validNorm.sfxEvents[0].sfxId)
        assertEquals("", validNorm.sfxEvents[0].file)
        assertEquals("sfx/door_creak.wav", validNorm.sfxEvents[1].sfxId)
        assertEquals("sfx/door_creak.wav", validNorm.sfxEvents[1].file)
        assertTrue(
            validNorm.requiredAssets.any {
                it.role == AssetRole.SFX && it.relativePath == "sfx/door_creak.wav"
            }
        )

        // 2. Observed Stage C1 discrepancy: non-empty invalid v1 SFX strings are silently ignored on Android
        // (no else-branch error in parseLegacyV1), whereas the Node validator rejects them.
        val invalidSfxJson = """
            {
              "pages": [
                {
                  "page_number": 1,
                  "start_ms": 0,
                  "end_ms": 3000,
                  "audio_clip": "page_1_audio.wav",
                  "primary_image": "page_1.jpg",
                  "words": [
                    { "text": "Bad1", "start_ms": 0, "end_ms": 900, "sfx": "../escape.wav" },
                    { "text": "Bad2", "start_ms": 900, "end_ms": 1800, "sfx": "Invalid Sound!" }
                  ]
                }
              ]
            }
        """.trimIndent()
        val observedInvalidRes = StoryManifestCompatParser.parseAndClassify(invalidSfxJson, summary)
        assertTrue(
            "Observed Android behavior: parseLegacyV1 returns ValidLegacyV1 and drops unrecognized SFX",
            observedInvalidRes is ManifestClassification.ValidLegacyV1
        )
        val observedNorm = observedInvalidRes.normalizedOrNull!!
        assertTrue(observedNorm.sfxEvents.isEmpty())
        assertFalse(observedNorm.requiredAssets.any { it.role == AssetRole.SFX })
    }
}
