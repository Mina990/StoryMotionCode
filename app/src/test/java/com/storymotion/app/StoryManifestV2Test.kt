package com.storymotion.app

import com.storymotion.app.model.ManifestWord
import com.storymotion.app.model.StoryManifestParser
import com.storymotion.app.model.StoryManifestValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryManifestV2Test {

    @Test
    fun parsesValidEnglishManifestV2WithSfx() {
        val json = """
            {
              "schemaVersion": 2,
              "storyId": "clockmaker_lanterne",
              "version": 1,
              "title": "The Clockmaker's Lantern",
              "language": "en",
              "totalDurationMs": 8400,
              "narration": {
                "file": "narration.mp3",
                "sha256": "a1b2c3d4e5f60718293a4b5c6d7e8f90112233445566778899aabbccddeeff00",
                "sizeBytes": 134400
              },
              "cover": {
                "file": "cover.webp",
                "sha256": "b1c2d3e4f5061728394a5b6c7d8e9f00112233445566778899aabbccddeeff11",
                "sizeBytes": 48200,
                "width": 700,
                "height": 1000
              },
              "pages": [
                {
                  "pageNumber": 1,
                  "startTimeMs": 0,
                  "endTimeMs": 4200,
                  "primaryImage": "images/page_001_a.webp",
                  "secondaryImage": "images/page_001_b.webp",
                  "swapAtMs": 2100,
                  "words": [
                    { "text": "At", "startMs": 0, "endMs": 320 },
                    {
                      "text": "dusk,",
                      "startMs": 320,
                      "endMs": 850,
                      "sfx": {
                        "id": "chime",
                        "file": "sfx/chime.mp3",
                        "sha256": "c1d2e3f405162738495a6b7c8d9e0f112233445566778899aabbccddeeff2233"
                      }
                    }
                  ]
                },
                {
                  "pageNumber": 2,
                  "startTimeMs": 4200,
                  "endTimeMs": 8400,
                  "primaryImage": "images/page_002_a.webp",
                  "words": [
                    { "text": "Every", "startMs": 4200, "endMs": 4900 }
                  ]
                }
              ]
            }
        """.trimIndent()

        val result = StoryManifestParser.parse(json)
        assertTrue(result.isSuccess)
        val manifest = result.getOrThrow()
        assertEquals("clockmaker_lanterne", manifest.storyId)
        assertEquals(2, manifest.pages.size)
        assertEquals(2100L, manifest.pages.first().swapAtMs)
        assertEquals("chime", manifest.pages.first().words[1].sfx?.id)
    }

    @Test
    fun parsesValidArabicRtlManifestV2() {
        val json = """
            {
              "schemaVersion": 2,
              "storyId": "qamar_al_bahr",
              "version": 1,
              "title": "قمر البحر",
              "language": "ar",
              "totalDurationMs": 5200,
              "narration": {
                "file": "narration.mp3",
                "sha256": "d1e2f30415263748596a7b8c9d0e1f2233445566778899aabbccddeeff445566",
                "sizeBytes": 83200
              },
              "cover": {
                "file": "cover.webp",
                "sha256": "e1f2031425364758697a8b9c0d1e2f33445566778899aabbccddeeff55667788",
                "sizeBytes": 42100,
                "width": 700,
                "height": 1000
              },
              "pages": [
                {
                  "pageNumber": 1,
                  "startTimeMs": 0,
                  "endTimeMs": 5200,
                  "primaryImage": "images/page_001_a.webp",
                  "words": [
                    { "text": "أَبْحَرَ", "startMs": 0, "endMs": 950 },
                    { "text": "القَمَرُ", "startMs": 950, "endMs": 1900 }
                  ]
                }
              ]
            }
        """.trimIndent()

        val result = StoryManifestParser.parse(json)
        assertTrue(result.isSuccess)
        assertEquals("ar", result.getOrThrow().language)
    }

    @Test
    fun rejectsOverlappingPagesAndSchemaV1() {
        val invalidJson = """
            {
              "schemaVersion": 1,
              "storyId": "bad",
              "version": 1,
              "title": "Bad",
              "language": "en",
              "totalDurationMs": 2000,
              "narration": {
                "file": "narration.mp3",
                "sha256": "a1b2c3d4e5f60718293a4b5c6d7e8f90112233445566778899aabbccddeeff00",
                "sizeBytes": 1000
              },
              "cover": {
                "file": "cover.webp",
                "sha256": "b1c2d3e4f5061728394a5b6c7d8e9f00112233445566778899aabbccddeeff11",
                "sizeBytes": 1000,
                "width": 700,
                "height": 1000
              },
              "pages": [
                {
                  "pageNumber": 1,
                  "startTimeMs": 0,
                  "endTimeMs": 1500,
                  "primaryImage": "images/p1.webp",
                  "words": [{ "text": "Hi", "startMs": 0, "endMs": 1500 }]
                },
                {
                  "pageNumber": 2,
                  "startTimeMs": 1000,
                  "endTimeMs": 2000,
                  "primaryImage": "images/p2.webp",
                  "words": [{ "text": "There", "startMs": 1000, "endMs": 2000 }]
                }
              ]
            }
        """.trimIndent()

        assertTrue(StoryManifestParser.parse(invalidJson).isFailure)
    }

    @Test
    fun rejectsInvalidAssetReferencesAndMissingSecondaryImageForSwap() {
        val invalidJson = """
            {
              "schemaVersion": 2,
              "storyId": "bad_refs",
              "version": 1,
              "title": "Bad Asset Refs",
              "language": "en",
              "totalDurationMs": 2000,
              "narration": {
                "file": "../narration.mp3",
                "sha256": "a1b2c3d4e5f60718293a4b5c6d7e8f90112233445566778899aabbccddeeff00",
                "sizeBytes": 1000
              },
              "cover": {
                "file": "cover.webp",
                "sha256": "b1c2d3e4f5061728394a5b6c7d8e9f00112233445566778899aabbccddeeff11",
                "sizeBytes": 1000,
                "width": 700,
                "height": 1000
              },
              "pages": [
                {
                  "pageNumber": 1,
                  "startTimeMs": 0,
                  "endTimeMs": 2000,
                  "primaryImage": "images/p1.webp",
                  "swapAtMs": 1000,
                  "words": [
                    {
                      "text": "Hi",
                      "startMs": 0,
                      "endMs": 2500,
                      "sfx": {
                        "id": "BAD ID",
                        "file": "wrong/chime.mp3",
                        "sha256": "short"
                      }
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        assertTrue(StoryManifestParser.parse(invalidJson).isFailure)
    }

    @Test
    fun parsesAndValidatesHybridSfxEventsAndTimingProvenance() {
        val page1Fingerprint = StoryManifestValidator.computePageTimingFingerprint(
            algorithmVersion = "sm-provenance-v1",
            narrationSha256 = "a1b2c3d4e5f60718293a4b5c6d7e8f90112233445566778899aabbccddeeff00",
            pageNumber = 1,
            pageStartMs = 0L,
            pageEndMs = 8400L,
            words = listOf(
                ManifestWord(text = "The", startMs = 0L, endMs = 400L),
                ManifestWord(text = "wind", startMs = 400L, endMs = 1200L)
            )
        )
        val json = """
            {
              "schemaVersion": 2,
              "storyId": "lighthouse_signal",
              "version": 3,
              "title": "The Signal at Blackrock",
              "language": "en",
              "totalDurationMs": 8400,
              "narration": {
                "file": "narration.mp3",
                "sha256": "a1b2c3d4e5f60718293a4b5c6d7e8f90112233445566778899aabbccddeeff00",
                "sizeBytes": 134400
              },
              "cover": {
                "file": "cover.webp",
                "sha256": "b1c2d3e4f5061728394a5b6c7d8e9f00112233445566778899aabbccddeeff11",
                "sizeBytes": 48200,
                "width": 700,
                "height": 1000
              },
              "pages": [
                {
                  "pageNumber": 1,
                  "startTimeMs": 0,
                  "endTimeMs": 8400,
                  "primaryImage": "images/page_001_a.webp",
                  "words": [
                    { "text": "The", "startMs": 0, "endMs": 400 },
                    {
                      "text": "wind",
                      "startMs": 400,
                      "endMs": 1200,
                      "sfx": {
                        "id": "wind",
                        "file": "sfx/wind.wav",
                        "sha256": "c1d2e3f405162738495a6b7c8d9e0f112233445566778899aabbccddeeff2233",
                        "offsetMs": -250,
                        "onsetTrimMs": 35,
                        "gain": 0.9
                      }
                    }
                  ]
                }
              ],
              "sfxEvents": [
                {
                  "eventId": "evt_1_door",
                  "id": "door_creak",
                  "file": "sfx/door_creak.wav",
                  "sha256": "d1d2e3f405162738495a6b7c8d9e0f112233445566778899aabbccddeeff2233",
                  "startMs": 4200,
                  "onsetTrimMs": 20,
                  "gain": 1.0,
                  "pageNumber": 1
                }
              ],
              "timingProvenance": {
                "schemaVersion": 1,
                "algorithmVersion": "sm-provenance-v1",
                "narrationSha256": "a1b2c3d4e5f60718293a4b5c6d7e8f90112233445566778899aabbccddeeff00",
                "pages": [
                  {
                    "pageNumber": 1,
                    "status": "APPROVED",
                    "method": "manual_word_editor",
                    "algorithmVersion": "sm-provenance-v1",
                    "sourceFingerprint": "$page1Fingerprint",
                    "approvedAt": "2026-11-29T15:00:00Z",
                    "approvedBy": "PHA14vbeWyQHeUWPArrnNoDTBYq1"
                  }
                ]
              }
            }
        """.trimIndent()

        val result = StoryManifestParser.parse(json)
        assertTrue("Expected manifest to parse: ${result.exceptionOrNull()?.message}", result.isSuccess)
        val manifest = result.getOrThrow()
        assertEquals(-250L, manifest.pages.first().words[1].sfx?.offsetMs)
        assertEquals(0.9, manifest.pages.first().words[1].sfx?.gain)
        assertEquals("evt_1_door", manifest.sfxEvents?.first()?.eventId)
        assertEquals("APPROVED", manifest.timingProvenance?.pages?.first()?.status)
    }

    @Test
    fun rejectsEstimatedTimingProvenanceAndDuplicateSfxEventId() {
        val invalidJson = """
            {
              "schemaVersion": 2,
              "storyId": "bad_prov",
              "version": 1,
              "title": "Bad Provenance",
              "language": "en",
              "totalDurationMs": 2000,
              "narration": {
                "file": "narration.mp3",
                "sha256": "a1b2c3d4e5f60718293a4b5c6d7e8f90112233445566778899aabbccddeeff00",
                "sizeBytes": 1000
              },
              "cover": {
                "file": "cover.webp",
                "sha256": "b1c2d3e4f5061728394a5b6c7d8e9f00112233445566778899aabbccddeeff11",
                "sizeBytes": 1000,
                "width": 700,
                "height": 1000
              },
              "pages": [
                {
                  "pageNumber": 1,
                  "startTimeMs": 0,
                  "endTimeMs": 2000,
                  "primaryImage": "images/p1.webp",
                  "words": [{ "text": "Hi", "startMs": 0, "endMs": 2000 }]
                }
              ],
              "sfxEvents": [
                { "eventId": "dup", "id": "wind", "file": "sfx/wind.wav", "sha256": "c1d2e3f405162738495a6b7c8d9e0f112233445566778899aabbccddeeff2233", "startMs": 100 },
                { "eventId": "dup", "id": "wind", "file": "sfx/wind.wav", "sha256": "c1d2e3f405162738495a6b7c8d9e0f112233445566778899aabbccddeeff2233", "startMs": 500 }
              ],
              "timingProvenance": {
                "schemaVersion": 1,
                "algorithmVersion": "sm-provenance-v1",
                "narrationSha256": "a1b2c3d4e5f60718293a4b5c6d7e8f90112233445566778899aabbccddeeff00",
                "pages": [
                  {
                    "pageNumber": 1,
                    "status": "ESTIMATED",
                    "method": "weighted_estimate",
                    "algorithmVersion": "sm-provenance-v1",
                    "sourceFingerprint": "e1d2e3f405162738495a6b7c8d9e0f112233445566778899aabbccddeeff2233",
                    "approvedAt": "2026-11-29T15:00:00Z"
                  }
                ]
              }
            }
        """.trimIndent()

        assertTrue(StoryManifestParser.parse(invalidJson).isFailure)
    }

    @Test
    fun rejectsWordVsTimelineEventIdCollisionAndTamperedFingerprintOrUnsupportedAlgorithm() {
        val narSha = "a1b2c3d4e5f60718293a4b5c6d7e8f90112233445566778899aabbccddeeff00"
        val validFp = StoryManifestValidator.computePageTimingFingerprint(
            algorithmVersion = "sm-provenance-v1",
            narrationSha256 = narSha,
            pageNumber = 1,
            pageStartMs = 0L,
            pageEndMs = 2000L,
            words = listOf(
                ManifestWord(text = "The", startMs = 0L, endMs = 500L),
                ManifestWord(text = "wind", startMs = 500L, endMs = 2000L)
            )
        )
        val collidingJson = """
            {
              "schemaVersion": 2,
              "storyId": "collision_test",
              "version": 1,
              "title": "Collision Test",
              "language": "en",
              "totalDurationMs": 2000,
              "narration": { "file": "narration.mp3", "sha256": "$narSha", "sizeBytes": 1000 },
              "cover": { "file": "cover.webp", "sha256": "${"b".repeat(64)}", "sizeBytes": 1000, "width": 700, "height": 1000 },
              "pages": [
                {
                  "pageNumber": 1,
                  "startTimeMs": 0,
                  "endTimeMs": 2000,
                  "primaryImage": "images/p1.webp",
                  "words": [
                    { "text": "The", "startMs": 0, "endMs": 500 },
                    {
                      "text": "wind",
                      "startMs": 500,
                      "endMs": 1990,
                      "sfx": { "id": "wind", "file": "sfx/wind.wav", "sha256": "${"c".repeat(64)}" }
                    }
                  ]
                }
              ],
              "sfxEvents": [
                { "eventId": "w_p1_w1_wind", "id": "wind", "file": "sfx/wind.wav", "sha256": "${"c".repeat(64)}", "startMs": 200 }
              ],
              "timingProvenance": {
                "schemaVersion": 1,
                "algorithmVersion": "sm-provenance-v99",
                "narrationSha256": "$narSha",
                "pages": [
                  {
                    "pageNumber": 1,
                    "status": "APPROVED",
                    "method": "manual_word_editor",
                    "algorithmVersion": "sm-provenance-v1",
                    "sourceFingerprint": "$validFp",
                    "approvedAt": "2026-11-29T15:00:00Z"
                  }
                ]
              }
            }
        """.trimIndent()

        val err = StoryManifestParser.parse(collidingJson).exceptionOrNull()?.message.orEmpty()
        assertTrue(err, err.contains("collides with generated word-anchored SFX eventId"))
        assertTrue(err, err.contains("not supported"))
        assertTrue(err, err.contains("sourceFingerprint mismatch"))
    }
}
