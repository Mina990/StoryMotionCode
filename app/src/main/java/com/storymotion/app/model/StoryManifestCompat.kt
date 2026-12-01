package com.storymotion.app.model

import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.util.Locale
import kotlin.math.abs

enum class IntegrityCoverage {
    FULL_PER_ASSET_SHA256,
    PARTIAL_V2_LEGACY,
    UNHASHED_V1_LEGACY
}

/**
 * Normalized asset role across manifest schema versions.
 *
 * [PAGE_AUDIO_CLIP] applies exclusively to legacy Schema v1 (`story.json`) manifests that use
 * per-page `audio_clip` files. Schema v2 and v3 use unified top-level `narration` only and do
 * not define or support `page_audio_clip`.
 */
enum class AssetRole {
    COVER,
    NARRATION,
    PAGE_PRIMARY_IMAGE,
    PAGE_SECONDARY_IMAGE,
    PAGE_AUDIO_CLIP,
    SFX
}

data class VerifiedAssetRequirement(
    val key: String,
    val role: AssetRole,
    val relativePath: String,
    val expectedSha256: String?,
    val expectedSizeBytes: Long?,
    val expectedMimeType: String? = null,
    val pageNumber: Int? = null,
    val sfxId: String? = null
)

data class NormalizedWord(
    val text: String,
    val startMs: Long,
    val endMs: Long
)

data class NormalizedPage(
    val pageNumber: Int,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val primaryImagePath: String,
    val secondaryImagePath: String?,
    val swapAtMs: Long?,
    /** Non-null only for legacy Schema v1 manifests; always null for Schema v2 and v3. */
    val audioClipPath: String?,
    val words: List<NormalizedWord>
)

data class NormalizedSfxEvent(
    val eventId: String,
    val sfxId: String,
    val file: String,
    val sha256: String?,
    val sizeBytes: Long?,
    val triggerMs: Long,
    val onsetTrimMs: Long,
    val gain: Double,
    val pageNumber: Int?,
    val source: String
)

data class NormalizedStoryManifest(
    val schemaVersion: Int,
    val storyId: String,
    val version: Int,
    val title: String,
    val language: String,
    val totalDurationMs: Long,
    val integrityCoverage: IntegrityCoverage,
    val coverAsset: VerifiedAssetRequirement?,
    val narrationAsset: VerifiedAssetRequirement?,
    val pages: List<NormalizedPage>,
    val sfxEvents: List<NormalizedSfxEvent>,
    val timingProvenanceVerified: Boolean,
    val requiredAssets: List<VerifiedAssetRequirement>
) {
    val totalAssetCount: Int get() = requiredAssets.size
    val sizedAssetCount: Int get() = requiredAssets.count { (it.expectedSizeBytes ?: 0L) > 0L }
    val knownExpectedBytes: Long?
        get() = requiredAssets.mapNotNull { it.expectedSizeBytes?.takeIf { s -> s > 0L } }
            .sum()
            .takeIf { it > 0L }
    val hasCompleteExpectedSize: Boolean
        get() = totalAssetCount > 0 && sizedAssetCount == totalAssetCount && knownExpectedBytes != null
}

sealed interface ManifestClassification {
    data class ValidLegacyV1(val manifest: NormalizedStoryManifest) : ManifestClassification
    data class ValidSchemaV2(val manifest: NormalizedStoryManifest) : ManifestClassification
    data class ValidSchemaV3(val manifest: NormalizedStoryManifest) : ManifestClassification
    data class UnsupportedSchema(val schemaVersion: Int, val reason: String) : ManifestClassification
    data class InvalidManifest(val errors: List<String>) : ManifestClassification
    data class InvalidAssetMetadata(val errors: List<String>) : ManifestClassification

    val normalizedOrNull: NormalizedStoryManifest?
        get() = when (this) {
            is ValidLegacyV1 -> manifest
            is ValidSchemaV2 -> manifest
            is ValidSchemaV3 -> manifest
            else -> null
        }
}

// --- Legacy Schema v1 (snake_case story.json) ---
@JsonClass(generateAdapter = true)
data class StoryManifestV1(
    val schemaVersion: Int? = null,
    val pages: List<ManifestV1Page> = emptyList()
)

@JsonClass(generateAdapter = true)
data class ManifestV1Page(
    val page_number: Int,
    val start_ms: Long,
    val end_ms: Long,
    val audio_clip: String? = null,
    val primary_image: String,
    val secondary_image: String? = null,
    val swap_at_ms: Long? = null,
    val words: List<ManifestV1Word> = emptyList()
)

@JsonClass(generateAdapter = true)
data class ManifestV1Word(
    val text: String,
    val start_ms: Long,
    val end_ms: Long,
    val sfx: String? = null
)

// --- Schema v3 (Full Per-Asset Integrity Contract) ---
@JsonClass(generateAdapter = true)
data class StoryManifestV3(
    val schemaVersion: Int,
    val storyId: String,
    val version: Int,
    val title: String,
    val language: String,
    val totalDurationMs: Long,
    val narration: ManifestV3AssetDescriptor,
    val cover: ManifestV3CoverDescriptor,
    val pages: List<ManifestV3Page>,
    val sfxEvents: List<ManifestV3SfxEvent>? = null,
    val timingProvenance: ManifestTimingProvenance? = null
)

@JsonClass(generateAdapter = true)
data class ManifestV3AssetDescriptor(
    val file: String,
    val sha256: String,
    val sizeBytes: Long,
    val mimeType: String,
    val role: String? = null
)

@JsonClass(generateAdapter = true)
data class ManifestV3CoverDescriptor(
    val file: String,
    val sha256: String,
    val sizeBytes: Long,
    val mimeType: String,
    val role: String? = null,
    val width: Int,
    val height: Int
)

@JsonClass(generateAdapter = true)
data class ManifestV3Page(
    val pageNumber: Int,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val primaryImage: ManifestV3AssetDescriptor,
    val secondaryImage: ManifestV3AssetDescriptor? = null,
    val swapAtMs: Long? = null,
    val words: List<ManifestV3Word>
)

@JsonClass(generateAdapter = true)
data class ManifestV3Word(
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val sfx: ManifestV3Sfx? = null
)

@JsonClass(generateAdapter = true)
data class ManifestV3Sfx(
    val id: String,
    val file: String,
    val sha256: String,
    val sizeBytes: Long,
    val mimeType: String,
    val role: String? = null,
    val offsetMs: Long? = null,
    val onsetTrimMs: Long? = null,
    val gain: Double? = null
)

@JsonClass(generateAdapter = true)
data class ManifestV3SfxEvent(
    val eventId: String,
    val id: String,
    val file: String,
    val sha256: String,
    val sizeBytes: Long,
    val mimeType: String,
    val role: String? = null,
    val startMs: Long,
    val onsetTrimMs: Long? = null,
    val gain: Double? = null,
    val pageNumber: Int? = null
)

object StoryManifestCompatParser {
    private val moshi: Moshi by lazy {
        Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
    }

    private val v1Adapter by lazy { moshi.adapter(StoryManifestV1::class.java) }
    private val v2Adapter by lazy { moshi.adapter(StoryManifestV2::class.java) }
    private val v3Adapter by lazy { moshi.adapter(StoryManifestV3::class.java) }
    private val rawMapAdapter by lazy {
        val type = Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
        moshi.adapter<Map<String, Any?>>(type)
    }

    private val SLUG_REGEX = Regex("^[a-z0-9]+(?:_[a-z0-9]+)*$")
    private val SFX_ID_REGEX = Regex("^[a-z0-9_\\-]+$")
    private val EVENT_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]+$")
    private val SHA256_REGEX = Regex("^[a-f0-9]{64}$")
    private val SAFE_REL_PATH_REGEX = Regex("^(?!\\/)(?!.*\\.\\.)[a-zA-Z0-9_\\-/]+\\.[a-zA-Z0-9]+$")
    private val AUDIO_EXT_REGEX = Regex(".*\\.(mp3|m4a|ogg|aac)$", RegexOption.IGNORE_CASE)
    private val V1_CLIP_EXT_REGEX = Regex(".*\\.(mp3|m4a|ogg|aac|wav)$", RegexOption.IGNORE_CASE)
    private val SFX_EXT_REGEX = Regex(".*\\.(mp3|ogg|wav|m4a)$", RegexOption.IGNORE_CASE)
    private val IMAGE_EXT_REGEX = Regex(".*\\.(webp|png|jpg|jpeg)$", RegexOption.IGNORE_CASE)
    private val SUPPORTED_LANGUAGES = setOf("en", "ar")
    private val SUPPORTED_ALGORITHM_VERSIONS = setOf("sm-provenance-v1")
    private val VERIFIED_PROVENANCE_METHODS = setOf("imported_json", "manual_word_editor", "interactive_tapper")

    private val IMAGE_MIME_BY_EXT = mapOf(
        "webp" to setOf("image/webp"),
        "png" to setOf("image/png"),
        "jpg" to setOf("image/jpeg"),
        "jpeg" to setOf("image/jpeg")
    )
    private val AUDIO_MIME_BY_EXT = mapOf(
        "mp3" to setOf("audio/mpeg"),
        "m4a" to setOf("audio/mp4"),
        "aac" to setOf("audio/aac"),
        "ogg" to setOf("audio/ogg"),
        "wav" to setOf("audio/wav", "audio/x-wav")
    )

    fun parseAndClassify(
        json: String,
        fallbackCatalogStory: StorySummary? = null
    ): ManifestClassification {
        val rootMap = try {
            rawMapAdapter.fromJson(json)
        } catch (e: Exception) {
            return ManifestClassification.InvalidManifest(
                listOf("Malformed manifest JSON: ${e.message ?: "parse error"}")
            )
        } ?: return ManifestClassification.InvalidManifest(listOf("Empty manifest JSON."))

        val rawSchema = rootMap["schemaVersion"]
        val detectedSchema = when {
            rawSchema is Number -> {
                val asDouble = rawSchema.toDouble()
                val asInt = rawSchema.toInt()
                if (asDouble == asInt.toDouble()) asInt else -1
            }
            rawSchema == null && rootMap.containsKey("pages") -> 1
            else -> -1
        }

        return when (detectedSchema) {
            1 -> parseLegacyV1(json, fallbackCatalogStory)
            2 -> parseV2(json)
            3 -> parseV3(json, rootMap)
            else -> ManifestClassification.UnsupportedSchema(
                schemaVersion = detectedSchema,
                reason = "Unsupported manifest schemaVersion=$detectedSchema. Supported versions: 1, 2, 3."
            )
        }
    }

    private fun parseLegacyV1(
        json: String,
        catalogFallback: StorySummary?
    ): ManifestClassification {
        val parsed = try {
            v1Adapter.fromJson(json)
        } catch (e: Exception) {
            return ManifestClassification.InvalidManifest(
                listOf("Invalid Schema v1 JSON: ${e.message ?: "parse failure"}")
            )
        } ?: return ManifestClassification.InvalidManifest(listOf("Empty Schema v1 manifest JSON."))

        if (parsed.pages.isEmpty()) {
            return ManifestClassification.InvalidManifest(listOf("Schema v1 manifest has no pages."))
        }

        val errors = mutableListOf<String>()
        val assetErrors = mutableListOf<String>()
        val requiredAssets = mutableListOf<VerifiedAssetRequirement>()
        val normalizedPages = mutableListOf<NormalizedPage>()
        val sfxEvents = mutableListOf<NormalizedSfxEvent>()

        var prevPageEnd = 0L
        parsed.pages.forEachIndexed { index, page ->
            val expectedNum = index + 1
            if (page.page_number != expectedNum) {
                errors += "v1 page_number at index $index must be $expectedNum"
            }
            if (page.start_ms < 0L || page.end_ms <= page.start_ms) {
                errors += "v1 page $expectedNum invalid time range"
            }
            if (index > 0 && page.start_ms < prevPageEnd) {
                errors += "v1 page $expectedNum overlaps previous page"
            }
            prevPageEnd = page.end_ms

            if (!isSafeRelativePath(page.primary_image) || !IMAGE_EXT_REGEX.matches(page.primary_image)) {
                assetErrors += "v1 page $expectedNum primary_image has unsafe or unsupported path '${page.primary_image}'"
            } else {
                requiredAssets += VerifiedAssetRequirement(
                    key = "page_${expectedNum}_primary",
                    role = AssetRole.PAGE_PRIMARY_IMAGE,
                    relativePath = page.primary_image,
                    expectedSha256 = null,
                    expectedSizeBytes = null,
                    pageNumber = expectedNum
                )
            }

            page.secondary_image?.let { sec ->
                if (!isSafeRelativePath(sec) || !IMAGE_EXT_REGEX.matches(sec)) {
                    assetErrors += "v1 page $expectedNum secondary_image has unsafe or unsupported path '$sec'"
                } else {
                    requiredAssets += VerifiedAssetRequirement(
                        key = "page_${expectedNum}_secondary",
                        role = AssetRole.PAGE_SECONDARY_IMAGE,
                        relativePath = sec,
                        expectedSha256 = null,
                        expectedSizeBytes = null,
                        pageNumber = expectedNum
                    )
                }
            }

            if (page.swap_at_ms != null) {
                if (page.secondary_image == null) {
                    errors += "v1 page $expectedNum swap_at_ms requires secondary_image"
                }
                if (page.swap_at_ms < page.start_ms || page.swap_at_ms > page.end_ms) {
                    errors += "v1 page $expectedNum swap_at_ms outside page range"
                }
            }

            val clip = page.audio_clip?.trim()?.takeIf { it.isNotEmpty() }
            if (clip == null || !isSafeRelativePath(clip) || !V1_CLIP_EXT_REGEX.matches(clip)) {
                assetErrors += "v1 page $expectedNum audio_clip is missing or invalid"
            } else {
                requiredAssets += VerifiedAssetRequirement(
                    key = "page_${expectedNum}_audio",
                    role = AssetRole.PAGE_AUDIO_CLIP,
                    relativePath = clip,
                    expectedSha256 = null,
                    expectedSizeBytes = null,
                    pageNumber = expectedNum
                )
            }

            if (page.words.isEmpty()) {
                errors += "v1 page $expectedNum must contain at least one word"
            } else {
                var prevWordEnd = page.start_ms
                page.words.forEachIndexed { wIndex, w ->
                    if (w.text.isBlank() || w.text.length > 120) {
                        errors += "v1 page $expectedNum word $wIndex has invalid text"
                    }
                    if (w.start_ms < 0L || w.end_ms <= w.start_ms) {
                        errors += "v1 page $expectedNum word $wIndex has invalid time range"
                    }
                    if (w.start_ms < page.start_ms || w.end_ms > page.end_ms) {
                        errors += "v1 page $expectedNum word $wIndex outside page bounds"
                    }
                    if (w.start_ms < prevWordEnd) {
                        errors += "v1 page $expectedNum word $wIndex overlaps previous word"
                    }
                    prevWordEnd = w.end_ms

                    w.sfx?.trim()?.takeIf { it.isNotEmpty() }?.let { rawSfx ->
                        if (SFX_ID_REGEX.matches(rawSfx)) {
                            sfxEvents += NormalizedSfxEvent(
                                eventId = StoryManifestValidator.wordSfxEventId(expectedNum, wIndex, rawSfx),
                                sfxId = rawSfx,
                                file = "",
                                sha256 = null,
                                sizeBytes = null,
                                triggerMs = w.start_ms,
                                onsetTrimMs = 0L,
                                gain = 1.0,
                                pageNumber = expectedNum,
                                source = "legacy_v1_word"
                            )
                        } else if (isSafeRelativePath(rawSfx) && SFX_EXT_REGEX.matches(rawSfx)) {
                            requiredAssets += VerifiedAssetRequirement(
                                key = "sfx_$rawSfx",
                                role = AssetRole.SFX,
                                relativePath = rawSfx,
                                expectedSha256 = null,
                                expectedSizeBytes = null,
                                sfxId = rawSfx
                            )
                            sfxEvents += NormalizedSfxEvent(
                                eventId = StoryManifestValidator.wordSfxEventId(expectedNum, wIndex, "clip_$wIndex"),
                                sfxId = rawSfx,
                                file = rawSfx,
                                sha256 = null,
                                sizeBytes = null,
                                triggerMs = w.start_ms,
                                onsetTrimMs = 0L,
                                gain = 1.0,
                                pageNumber = expectedNum,
                                source = "legacy_v1_word"
                            )
                        }
                    }
                }
            }

            normalizedPages += NormalizedPage(
                pageNumber = page.page_number,
                startTimeMs = page.start_ms,
                endTimeMs = page.end_ms,
                primaryImagePath = page.primary_image,
                secondaryImagePath = page.secondary_image,
                swapAtMs = page.swap_at_ms,
                audioClipPath = clip,
                words = page.words.map { NormalizedWord(it.text, it.start_ms, it.end_ms) }
            )
        }

        if (errors.isNotEmpty()) return ManifestClassification.InvalidManifest(errors)
        if (assetErrors.isNotEmpty()) return ManifestClassification.InvalidAssetMetadata(assetErrors)

        val dedupedAssets = deduplicateRequirements(requiredAssets)
        val normalized = NormalizedStoryManifest(
            schemaVersion = 1,
            storyId = catalogFallback?.id ?: "legacy_story",
            version = (catalogFallback?.version ?: 1L).toInt().coerceAtLeast(1),
            title = catalogFallback?.title?.ifBlank { "Untitled Legacy Story" } ?: "Untitled Legacy Story",
            language = catalogFallback?.language?.takeIf { it in SUPPORTED_LANGUAGES } ?: "en",
            totalDurationMs = normalizedPages.last().endTimeMs,
            integrityCoverage = IntegrityCoverage.UNHASHED_V1_LEGACY,
            coverAsset = null,
            narrationAsset = null,
            pages = normalizedPages,
            sfxEvents = sfxEvents.sortedWith(compareBy<NormalizedSfxEvent> { it.triggerMs }.thenBy { it.eventId }),
            timingProvenanceVerified = false,
            requiredAssets = dedupedAssets
        )
        return ManifestClassification.ValidLegacyV1(normalized)
    }

    private fun parseV2(json: String): ManifestClassification {
        val parsed = try {
            v2Adapter.fromJson(json)
        } catch (e: Exception) {
            return ManifestClassification.InvalidManifest(
                listOf("Invalid Schema v2 JSON: ${e.message ?: "parse failure"}")
            )
        } ?: return ManifestClassification.InvalidManifest(listOf("Empty Schema v2 manifest JSON."))

        val errors = StoryManifestValidator.validate(parsed)
        if (errors.isNotEmpty()) {
            val assetSpecific = errors.filter {
                it.contains("file") || it.contains("sha256") || it.contains("sizeBytes") ||
                    it.contains("Image") || it.contains("sfx descriptor") || it.contains("cover dimensions")
            }
            return if (assetSpecific.size == errors.size) {
                ManifestClassification.InvalidAssetMetadata(errors)
            } else {
                ManifestClassification.InvalidManifest(errors)
            }
        }

        val coverReq = VerifiedAssetRequirement(
            key = "cover",
            role = AssetRole.COVER,
            relativePath = parsed.cover.file,
            expectedSha256 = parsed.cover.sha256.lowercase(Locale.US),
            expectedSizeBytes = parsed.cover.sizeBytes
        )
        val narrationReq = VerifiedAssetRequirement(
            key = "narration",
            role = AssetRole.NARRATION,
            relativePath = parsed.narration.file,
            expectedSha256 = parsed.narration.sha256.lowercase(Locale.US),
            expectedSizeBytes = parsed.narration.sizeBytes
        )

        val assets = mutableListOf(coverReq, narrationReq)
        val normalizedSfx = mutableListOf<NormalizedSfxEvent>()
        val normalizedPages = parsed.pages.map { page ->
            assets += VerifiedAssetRequirement(
                key = "page_${page.pageNumber}_primary",
                role = AssetRole.PAGE_PRIMARY_IMAGE,
                relativePath = page.primaryImage,
                expectedSha256 = null,
                expectedSizeBytes = null,
                pageNumber = page.pageNumber
            )
            page.secondaryImage?.let { sec ->
                assets += VerifiedAssetRequirement(
                    key = "page_${page.pageNumber}_secondary",
                    role = AssetRole.PAGE_SECONDARY_IMAGE,
                    relativePath = sec,
                    expectedSha256 = null,
                    expectedSizeBytes = null,
                    pageNumber = page.pageNumber
                )
            }
            page.words.forEachIndexed { wIdx, w ->
                w.sfx?.let { sfx ->
                    assets += VerifiedAssetRequirement(
                        key = "sfx_${sfx.file}",
                        role = AssetRole.SFX,
                        relativePath = sfx.file,
                        expectedSha256 = sfx.sha256.lowercase(Locale.US),
                        expectedSizeBytes = null,
                        sfxId = sfx.id
                    )
                    normalizedSfx += NormalizedSfxEvent(
                        eventId = StoryManifestValidator.wordSfxEventId(page.pageNumber, wIdx, sfx.id),
                        sfxId = sfx.id,
                        file = sfx.file,
                        sha256 = sfx.sha256.lowercase(Locale.US),
                        sizeBytes = null,
                        triggerMs = (w.startMs + (sfx.offsetMs ?: 0L)).coerceAtLeast(0L),
                        onsetTrimMs = sfx.onsetTrimMs ?: 0L,
                        gain = sfx.gain ?: 1.0,
                        pageNumber = page.pageNumber,
                        source = "word_sfx"
                    )
                }
            }
            NormalizedPage(
                pageNumber = page.pageNumber,
                startTimeMs = page.startTimeMs,
                endTimeMs = page.endTimeMs,
                primaryImagePath = page.primaryImage,
                secondaryImagePath = page.secondaryImage,
                swapAtMs = page.swapAtMs,
                audioClipPath = null,
                words = page.words.map { NormalizedWord(it.text, it.startMs, it.endMs) }
            )
        }

        parsed.sfxEvents?.forEach { evt ->
            assets += VerifiedAssetRequirement(
                key = "sfx_${evt.file}",
                role = AssetRole.SFX,
                relativePath = evt.file,
                expectedSha256 = evt.sha256.lowercase(Locale.US),
                expectedSizeBytes = null,
                sfxId = evt.id
            )
            normalizedSfx += NormalizedSfxEvent(
                eventId = evt.eventId,
                sfxId = evt.id,
                file = evt.file,
                sha256 = evt.sha256.lowercase(Locale.US),
                sizeBytes = null,
                triggerMs = evt.startMs,
                onsetTrimMs = evt.onsetTrimMs ?: 0L,
                gain = evt.gain ?: 1.0,
                pageNumber = evt.pageNumber,
                source = "sfx_event"
            )
        }

        val normalized = NormalizedStoryManifest(
            schemaVersion = 2,
            storyId = parsed.storyId,
            version = parsed.version,
            title = parsed.title,
            language = parsed.language,
            totalDurationMs = parsed.totalDurationMs,
            integrityCoverage = IntegrityCoverage.PARTIAL_V2_LEGACY,
            coverAsset = coverReq,
            narrationAsset = narrationReq,
            pages = normalizedPages,
            sfxEvents = normalizedSfx.sortedWith(compareBy<NormalizedSfxEvent> { it.triggerMs }.thenBy { it.eventId }),
            timingProvenanceVerified = parsed.timingProvenance != null,
            requiredAssets = deduplicateRequirements(assets)
        )
        return ManifestClassification.ValidSchemaV2(normalized)
    }

    private fun parseV3(json: String, rootMap: Map<String, Any?>): ManifestClassification {
        val rawPages = rootMap["pages"] as? List<*>
        rawPages?.forEachIndexed { idx, rawPage ->
            val pageMap = rawPage as? Map<*, *> ?: return@forEachIndexed
            if (pageMap.containsKey("audioClip") || pageMap.containsKey("audio_clip")) {
                return ManifestClassification.InvalidManifest(
                    listOf("Schema v3 page ${idx + 1} must not define per-page audioClip/audio_clip (Schema v3 uses top-level narration only).")
                )
            }
        }

        val parsed = try {
            v3Adapter.fromJson(json)
        } catch (e: Exception) {
            return ManifestClassification.InvalidAssetMetadata(
                listOf("Invalid Schema v3 JSON or missing required per-asset descriptor: ${e.message ?: "parse failure"}")
            )
        } ?: return ManifestClassification.InvalidManifest(listOf("Empty Schema v3 manifest JSON."))

        val manifestErrors = mutableListOf<String>()
        val assetErrors = mutableListOf<String>()

        if (parsed.schemaVersion != 3) {
            manifestErrors += "schemaVersion must be 3 (got ${parsed.schemaVersion})"
        }
        if (parsed.storyId.length !in 2..64 || !SLUG_REGEX.matches(parsed.storyId)) {
            manifestErrors += "storyId must be a valid snake_case slug (2..64 chars)"
        }
        if (parsed.version < 1) manifestErrors += "version must be >= 1"
        if (parsed.title.isBlank() || parsed.title.length > 120) {
            manifestErrors += "title must be 1..120 non-blank characters"
        }
        if (parsed.language !in SUPPORTED_LANGUAGES) manifestErrors += "language must be 'en' or 'ar'"
        if (parsed.totalDurationMs <= 0L) manifestErrors += "totalDurationMs must be > 0"

        // Validate full integrity descriptors on narration and cover (including required role & extension-MIME agreement)
        validateAudioAsset(
            label = "narration",
            file = parsed.narration.file,
            sha256 = parsed.narration.sha256,
            sizeBytes = parsed.narration.sizeBytes,
            mimeType = parsed.narration.mimeType,
            role = parsed.narration.role,
            expectedRole = "narration",
            extRegex = AUDIO_EXT_REGEX,
            errors = assetErrors
        )
        validateImageAsset(
            label = "cover",
            file = parsed.cover.file,
            sha256 = parsed.cover.sha256,
            sizeBytes = parsed.cover.sizeBytes,
            mimeType = parsed.cover.mimeType,
            role = parsed.cover.role,
            expectedRole = "cover",
            width = parsed.cover.width,
            height = parsed.cover.height,
            requireImagesSubdir = false,
            errors = assetErrors
        )

        if (parsed.pages.isEmpty()) {
            manifestErrors += "pages must not be empty"
            return ManifestClassification.InvalidManifest(manifestErrors + assetErrors)
        }

        val wordEventIds = mutableSetOf<String>()
        val allAssets = mutableListOf(
            VerifiedAssetRequirement(
                key = "cover",
                role = AssetRole.COVER,
                relativePath = parsed.cover.file,
                expectedSha256 = parsed.cover.sha256.lowercase(Locale.US),
                expectedSizeBytes = parsed.cover.sizeBytes,
                expectedMimeType = parsed.cover.mimeType.lowercase(Locale.US)
            ),
            VerifiedAssetRequirement(
                key = "narration",
                role = AssetRole.NARRATION,
                relativePath = parsed.narration.file,
                expectedSha256 = parsed.narration.sha256.lowercase(Locale.US),
                expectedSizeBytes = parsed.narration.sizeBytes,
                expectedMimeType = parsed.narration.mimeType.lowercase(Locale.US)
            )
        )
        val normalizedSfx = mutableListOf<NormalizedSfxEvent>()

        var prevPageEnd = 0L
        val normalizedPages = parsed.pages.mapIndexed { index, page ->
            val expectedNum = index + 1
            if (page.pageNumber != expectedNum) manifestErrors += "pageNumber at index $index must be $expectedNum"
            if (page.startTimeMs < 0L || page.endTimeMs <= page.startTimeMs) {
                manifestErrors += "Page $expectedNum invalid time range"
            }
            if (index > 0 && page.startTimeMs < prevPageEnd) {
                manifestErrors += "Page $expectedNum overlaps previous page"
            }
            prevPageEnd = page.endTimeMs

            validateImageAsset(
                label = "Page $expectedNum primaryImage",
                file = page.primaryImage.file,
                sha256 = page.primaryImage.sha256,
                sizeBytes = page.primaryImage.sizeBytes,
                mimeType = page.primaryImage.mimeType,
                role = page.primaryImage.role,
                expectedRole = "page_primary_image",
                width = 100,
                height = 100,
                requireImagesSubdir = true,
                errors = assetErrors
            )
            allAssets += VerifiedAssetRequirement(
                key = "page_${expectedNum}_primary",
                role = AssetRole.PAGE_PRIMARY_IMAGE,
                relativePath = page.primaryImage.file,
                expectedSha256 = page.primaryImage.sha256.lowercase(Locale.US),
                expectedSizeBytes = page.primaryImage.sizeBytes,
                expectedMimeType = page.primaryImage.mimeType.lowercase(Locale.US),
                pageNumber = expectedNum
            )

            page.secondaryImage?.let { sec ->
                validateImageAsset(
                    label = "Page $expectedNum secondaryImage",
                    file = sec.file,
                    sha256 = sec.sha256,
                    sizeBytes = sec.sizeBytes,
                    mimeType = sec.mimeType,
                    role = sec.role,
                    expectedRole = "page_secondary_image",
                    width = 100,
                    height = 100,
                    requireImagesSubdir = true,
                    errors = assetErrors
                )
                allAssets += VerifiedAssetRequirement(
                    key = "page_${expectedNum}_secondary",
                    role = AssetRole.PAGE_SECONDARY_IMAGE,
                    relativePath = sec.file,
                    expectedSha256 = sec.sha256.lowercase(Locale.US),
                    expectedSizeBytes = sec.sizeBytes,
                    expectedMimeType = sec.mimeType.lowercase(Locale.US),
                    pageNumber = expectedNum
                )
            }

            if (page.swapAtMs != null) {
                if (page.secondaryImage == null) manifestErrors += "Page $expectedNum swapAtMs requires secondaryImage"
                if (page.swapAtMs < page.startTimeMs || page.swapAtMs > page.endTimeMs) {
                    manifestErrors += "Page $expectedNum swapAtMs outside page bounds"
                }
            }

            if (page.words.isEmpty()) {
                manifestErrors += "Page $expectedNum must contain at least one word"
            } else {
                var prevWordEnd = page.startTimeMs
                page.words.forEachIndexed { wIdx, w ->
                    if (w.text.isBlank() || w.text.length > 120) manifestErrors += "Page $expectedNum word $wIdx invalid text"
                    if (w.startMs < 0L || w.endMs <= w.startMs) manifestErrors += "Page $expectedNum word $wIdx invalid range"
                    if (w.startMs < page.startTimeMs || w.endMs > page.endTimeMs) {
                        manifestErrors += "Page $expectedNum word $wIdx outside page bounds"
                    }
                    if (w.startMs < prevWordEnd) manifestErrors += "Page $expectedNum word $wIdx overlaps previous word"
                    prevWordEnd = w.endMs

                    w.sfx?.let { sfx ->
                        if (sfx.id.length !in 1..64 || !SFX_ID_REGEX.matches(sfx.id)) {
                            assetErrors += "Page $expectedNum word $wIdx invalid sfx id"
                        }
                        if (!sfx.file.startsWith("sfx/")) {
                            assetErrors += "Page $expectedNum word $wIdx sfx.file must start with sfx/"
                        }
                        validateAudioAsset(
                            label = "Page $expectedNum word $wIdx sfx",
                            file = sfx.file,
                            sha256 = sfx.sha256,
                            sizeBytes = sfx.sizeBytes,
                            mimeType = sfx.mimeType,
                            role = sfx.role,
                            expectedRole = "sfx",
                            extRegex = SFX_EXT_REGEX,
                            errors = assetErrors
                        )
                        val evtId = StoryManifestValidator.wordSfxEventId(expectedNum, wIdx, sfx.id)
                        wordEventIds += evtId
                        sfx.offsetMs?.let { off ->
                            if (off !in -60_000L..60_000L) manifestErrors += "Page $expectedNum word $wIdx offsetMs out of range"
                            else if (w.startMs + off !in 0L..parsed.totalDurationMs) {
                                manifestErrors += "Page $expectedNum word $wIdx sfx triggerMs outside story duration"
                            }
                        }
                        sfx.onsetTrimMs?.let { trim ->
                            if (trim !in 0L..30_000L) manifestErrors += "Page $expectedNum word $wIdx onsetTrimMs out of range"
                        }
                        sfx.gain?.let { g ->
                            if (!g.isFinite() || g !in 0.0..2.0) manifestErrors += "Page $expectedNum word $wIdx gain out of range"
                        }
                        allAssets += VerifiedAssetRequirement(
                            key = "sfx_${sfx.file}",
                            role = AssetRole.SFX,
                            relativePath = sfx.file,
                            expectedSha256 = sfx.sha256.lowercase(Locale.US),
                            expectedSizeBytes = sfx.sizeBytes,
                            expectedMimeType = sfx.mimeType.lowercase(Locale.US),
                            sfxId = sfx.id
                        )
                        normalizedSfx += NormalizedSfxEvent(
                            eventId = evtId,
                            sfxId = sfx.id,
                            file = sfx.file,
                            sha256 = sfx.sha256.lowercase(Locale.US),
                            sizeBytes = sfx.sizeBytes,
                            triggerMs = (w.startMs + (sfx.offsetMs ?: 0L)).coerceAtLeast(0L),
                            onsetTrimMs = sfx.onsetTrimMs ?: 0L,
                            gain = sfx.gain ?: 1.0,
                            pageNumber = expectedNum,
                            source = "word_sfx"
                        )
                    }
                }
            }

            NormalizedPage(
                pageNumber = page.pageNumber,
                startTimeMs = page.startTimeMs,
                endTimeMs = page.endTimeMs,
                primaryImagePath = page.primaryImage.file,
                secondaryImagePath = page.secondaryImage?.file,
                swapAtMs = page.swapAtMs,
                audioClipPath = null,
                words = page.words.map { NormalizedWord(it.text, it.startMs, it.endMs) }
            )
        }

        if (abs(parsed.totalDurationMs - parsed.pages.last().endTimeMs) > 1500L) {
            manifestErrors += "totalDurationMs diverges from final page endTimeMs"
        }

        parsed.sfxEvents?.let { events ->
            val seenIds = wordEventIds.toMutableSet()
            events.forEachIndexed { eIdx, evt ->
                if (evt.eventId.isBlank() || evt.eventId.length > 96 || !EVENT_ID_REGEX.matches(evt.eventId)) {
                    manifestErrors += "sfxEvents[$eIdx] invalid eventId"
                } else if (evt.eventId in wordEventIds) {
                    manifestErrors += "sfxEvents[$eIdx] collides with word-anchored SFX eventId"
                } else if (!seenIds.add(evt.eventId)) {
                    manifestErrors += "sfxEvents[$eIdx] duplicates eventId"
                }
                if (evt.id.length !in 1..64 || !SFX_ID_REGEX.matches(evt.id) || !evt.file.startsWith("sfx/")) {
                    assetErrors += "sfxEvents[$eIdx] invalid sfx descriptor"
                }
                validateAudioAsset(
                    label = "sfxEvents[$eIdx]",
                    file = evt.file,
                    sha256 = evt.sha256,
                    sizeBytes = evt.sizeBytes,
                    mimeType = evt.mimeType,
                    role = evt.role,
                    expectedRole = "sfx",
                    extRegex = SFX_EXT_REGEX,
                    errors = assetErrors
                )
                if (evt.startMs < 0L || evt.startMs > parsed.totalDurationMs) manifestErrors += "sfxEvents[$eIdx] startMs out of range"
                evt.onsetTrimMs?.let { if (it !in 0L..30_000L) manifestErrors += "sfxEvents[$eIdx] onsetTrimMs out of range" }
                evt.gain?.let { if (!it.isFinite() || it !in 0.0..2.0) manifestErrors += "sfxEvents[$eIdx] gain out of range" }
                evt.pageNumber?.let { if (it !in 1..parsed.pages.size) manifestErrors += "sfxEvents[$eIdx] invalid pageNumber" }
                allAssets += VerifiedAssetRequirement(
                    key = "sfx_${evt.file}",
                    role = AssetRole.SFX,
                    relativePath = evt.file,
                    expectedSha256 = evt.sha256.lowercase(Locale.US),
                    expectedSizeBytes = evt.sizeBytes,
                    expectedMimeType = evt.mimeType.lowercase(Locale.US),
                    sfxId = evt.id
                )
                normalizedSfx += NormalizedSfxEvent(
                    eventId = evt.eventId,
                    sfxId = evt.id,
                    file = evt.file,
                    sha256 = evt.sha256.lowercase(Locale.US),
                    sizeBytes = evt.sizeBytes,
                    triggerMs = evt.startMs,
                    onsetTrimMs = evt.onsetTrimMs ?: 0L,
                    gain = evt.gain ?: 1.0,
                    pageNumber = evt.pageNumber,
                    source = "sfx_event"
                )
            }
        }

        parsed.timingProvenance?.let { tp ->
            if (tp.schemaVersion != 1) manifestErrors += "timingProvenance.schemaVersion must be 1"
            if (tp.algorithmVersion !in SUPPORTED_ALGORITHM_VERSIONS) {
                manifestErrors += "timingProvenance.algorithmVersion '${tp.algorithmVersion}' is not supported"
            }
            if (!SHA256_REGEX.matches(tp.narrationSha256) || tp.narrationSha256 != parsed.narration.sha256) {
                manifestErrors += "timingProvenance.narrationSha256 mismatch"
            }
            if (tp.pages.size != parsed.pages.size) {
                manifestErrors += "timingProvenance.pages size mismatch"
            } else {
                tp.pages.forEachIndexed { idx, pp ->
                    val page = parsed.pages[idx]
                    val expectedNum = idx + 1
                    if (pp.pageNumber != expectedNum) manifestErrors += "timingProvenance.pages[$idx] pageNumber mismatch"
                    if (pp.status !in setOf("IMPORTED", "APPROVED")) manifestErrors += "timingProvenance.pages[$idx] invalid status"
                    if (pp.method !in VERIFIED_PROVENANCE_METHODS) manifestErrors += "timingProvenance.pages[$idx] untrusted method"
                    if (pp.algorithmVersion !in SUPPORTED_ALGORITHM_VERSIONS || pp.algorithmVersion != tp.algorithmVersion) {
                        manifestErrors += "timingProvenance.pages[$idx] algorithmVersion mismatch"
                    }
                    val fp = StoryManifestValidator.computePageTimingFingerprint(
                        algorithmVersion = pp.algorithmVersion,
                        narrationSha256 = tp.narrationSha256,
                        pageNumber = expectedNum,
                        pageStartMs = page.startTimeMs,
                        pageEndMs = page.endTimeMs,
                        words = page.words.map { ManifestWord(it.text, it.startMs, it.endMs) }
                    )
                    if (!SHA256_REGEX.matches(pp.sourceFingerprint) || pp.sourceFingerprint != fp) {
                        manifestErrors += "timingProvenance.pages[$idx] sourceFingerprint mismatch"
                    }
                    if (pp.approvedAt.length < 10) manifestErrors += "timingProvenance.pages[$idx] approvedAt invalid"
                }
            }
        }

        if (manifestErrors.isNotEmpty()) {
            return ManifestClassification.InvalidManifest(manifestErrors + assetErrors)
        }
        if (assetErrors.isNotEmpty()) {
            return ManifestClassification.InvalidAssetMetadata(assetErrors)
        }

        // Check consistent sha256/sizeBytes if same relativePath is referenced multiple times
        val deduped = mutableMapOf<String, VerifiedAssetRequirement>()
        for (req in allAssets) {
            val prev = deduped[req.relativePath]
            if (prev != null && (prev.expectedSha256 != req.expectedSha256 || prev.expectedSizeBytes != req.expectedSizeBytes)) {
                return ManifestClassification.InvalidAssetMetadata(
                    listOf("Conflicting integrity metadata for repeated asset '${req.relativePath}'")
                )
            }
            deduped.putIfAbsent(req.relativePath, req)
        }

        val normalized = NormalizedStoryManifest(
            schemaVersion = 3,
            storyId = parsed.storyId,
            version = parsed.version,
            title = parsed.title,
            language = parsed.language,
            totalDurationMs = parsed.totalDurationMs,
            integrityCoverage = IntegrityCoverage.FULL_PER_ASSET_SHA256,
            coverAsset = deduped[parsed.cover.file],
            narrationAsset = deduped[parsed.narration.file],
            pages = normalizedPages,
            sfxEvents = normalizedSfx.sortedWith(compareBy<NormalizedSfxEvent> { it.triggerMs }.thenBy { it.eventId }),
            timingProvenanceVerified = parsed.timingProvenance != null,
            requiredAssets = deduped.values.toList()
        )
        return ManifestClassification.ValidSchemaV3(normalized)
    }

    private fun validateImageAsset(
        label: String,
        file: String,
        sha256: String,
        sizeBytes: Long,
        mimeType: String,
        role: String?,
        expectedRole: String,
        width: Int,
        height: Int,
        requireImagesSubdir: Boolean,
        errors: MutableList<String>
    ) {
        if (!isSafeRelativePath(file) || !IMAGE_EXT_REGEX.matches(file)) {
            errors += "$label file '$file' must be a safe relative image path"
        }
        if (requireImagesSubdir && !file.startsWith("images/")) {
            errors += "$label file '$file' must reside under images/"
        }
        if (!SHA256_REGEX.matches(sha256)) {
            errors += "$label sha256 must be 64 lowercase hex chars"
        }
        if (sizeBytes <= 0L) {
            errors += "$label sizeBytes must be > 0"
        }
        val ext = file.substringAfterLast('.', "").lowercase(Locale.US)
        val allowedMimes = IMAGE_MIME_BY_EXT[ext].orEmpty()
        if (allowedMimes.isEmpty() || mimeType.lowercase(Locale.US) !in allowedMimes) {
            errors += "$label mimeType '$mimeType' is invalid or disagrees with file extension '.$ext'"
        }
        if (role != expectedRole) {
            errors += "$label role must be '$expectedRole' (got '${role ?: "missing"}')"
        }
        if (width < 100 || height < 100) {
            errors += "$label dimensions must be >= 100x100"
        }
    }

    private fun validateAudioAsset(
        label: String,
        file: String,
        sha256: String,
        sizeBytes: Long,
        mimeType: String,
        role: String?,
        expectedRole: String,
        extRegex: Regex,
        errors: MutableList<String>
    ) {
        if (!isSafeRelativePath(file) || !extRegex.matches(file)) {
            errors += "$label file '$file' must be a safe relative audio path"
        }
        if (!SHA256_REGEX.matches(sha256)) {
            errors += "$label sha256 must be 64 lowercase hex chars"
        }
        if (sizeBytes <= 0L) {
            errors += "$label sizeBytes must be > 0"
        }
        val ext = file.substringAfterLast('.', "").lowercase(Locale.US)
        val allowedMimes = AUDIO_MIME_BY_EXT[ext].orEmpty()
        if (allowedMimes.isEmpty() || mimeType.lowercase(Locale.US) !in allowedMimes) {
            errors += "$label mimeType '$mimeType' is invalid or disagrees with file extension '.$ext'"
        }
        if (role != expectedRole) {
            errors += "$label role must be '$expectedRole' (got '${role ?: "missing"}')"
        }
    }

    private fun deduplicateRequirements(list: List<VerifiedAssetRequirement>): List<VerifiedAssetRequirement> {
        val map = LinkedHashMap<String, VerifiedAssetRequirement>()
        list.forEach { req ->
            map.putIfAbsent(req.relativePath, req)
        }
        return map.values.toList()
    }

    private fun isSafeRelativePath(path: String): Boolean =
        path.length <= 128 && SAFE_REL_PATH_REGEX.matches(path)
}
