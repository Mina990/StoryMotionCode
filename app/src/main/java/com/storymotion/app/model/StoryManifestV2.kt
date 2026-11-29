package com.storymotion.app.model

import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlin.math.abs

@JsonClass(generateAdapter = true)
data class StoryManifestV2(
    val schemaVersion: Int,
    val storyId: String,
    val version: Int,
    val title: String,
    val language: String,
    val totalDurationMs: Long,
    val narration: ManifestNarration,
    val cover: ManifestCover,
    val pages: List<ManifestPage>,
    val sfxEvents: List<ManifestSfxEvent>? = null,
    val timingProvenance: ManifestTimingProvenance? = null
)

@JsonClass(generateAdapter = true)
data class ManifestNarration(
    val file: String,
    val sha256: String,
    val sizeBytes: Long
)

@JsonClass(generateAdapter = true)
data class ManifestCover(
    val file: String,
    val sha256: String,
    val sizeBytes: Long,
    val width: Int,
    val height: Int
)

@JsonClass(generateAdapter = true)
data class ManifestPage(
    val pageNumber: Int,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val primaryImage: String,
    val secondaryImage: String? = null,
    val swapAtMs: Long? = null,
    val words: List<ManifestWord>
)

@JsonClass(generateAdapter = true)
data class ManifestWord(
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val sfx: ManifestSfx? = null
)

@JsonClass(generateAdapter = true)
data class ManifestSfx(
    val id: String,
    val file: String,
    val sha256: String,
    val offsetMs: Long? = null,
    val onsetTrimMs: Long? = null,
    val gain: Double? = null
)

@JsonClass(generateAdapter = true)
data class ManifestSfxEvent(
    val eventId: String,
    val id: String,
    val file: String,
    val sha256: String,
    val startMs: Long,
    val onsetTrimMs: Long? = null,
    val gain: Double? = null,
    val pageNumber: Int? = null
)

@JsonClass(generateAdapter = true)
data class ManifestTimingProvenance(
    val schemaVersion: Int,
    val algorithmVersion: String,
    val narrationSha256: String,
    val pages: List<ManifestPageTimingProvenance>
)

@JsonClass(generateAdapter = true)
data class ManifestPageTimingProvenance(
    val pageNumber: Int,
    val status: String,
    val method: String,
    val algorithmVersion: String,
    val sourceFingerprint: String,
    val approvedAt: String,
    val approvedBy: String? = null
)

object StoryManifestParser {
    private val moshi: Moshi by lazy {
        Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
    }

    private val adapter by lazy {
        moshi.adapter(StoryManifestV2::class.java)
    }

    fun parse(json: String): Result<StoryManifestV2> = runCatching {
        val parsed = requireNotNull(adapter.fromJson(json)) {
            "Empty story manifest JSON."
        }
        val errors = StoryManifestValidator.validate(parsed)
        require(errors.isEmpty()) {
            "Invalid Story Schema v2 manifest: ${errors.joinToString("; ")}"
        }
        parsed
    }

    fun toJson(manifest: StoryManifestV2): String = adapter.toJson(manifest)
}

object StoryManifestValidator {
    private val SLUG_REGEX = Regex("^[a-z0-9]+(?:_[a-z0-9]+)*$")
    private val SFX_ID_REGEX = Regex("^[a-z0-9_\\-]+$")
    private val SHA256_REGEX = Regex("^[a-f0-9]{64}$")
    private val SAFE_REL_PATH_REGEX = Regex("^(?!\\/)(?!.*\\.\\.)[a-zA-Z0-9_\\-/]+\\.[a-zA-Z0-9]+$")
    private val AUDIO_EXT_REGEX = Regex(".*\\.(mp3|m4a|ogg|aac)$", RegexOption.IGNORE_CASE)
    private val SFX_EXT_REGEX = Regex(".*\\.(mp3|ogg|wav|m4a)$", RegexOption.IGNORE_CASE)
    private val IMAGE_EXT_REGEX = Regex(".*\\.(webp|png|jpg|jpeg)$", RegexOption.IGNORE_CASE)
    private val SUPPORTED_LANGUAGES = setOf("en", "ar")

    fun validate(
        manifest: StoryManifestV2,
        durationToleranceMs: Long = 1500L
    ): List<String> {
        val errors = mutableListOf<String>()

        if (manifest.schemaVersion != 2) {
            errors += "schemaVersion must be 2 (got ${manifest.schemaVersion})"
        }
        if (manifest.storyId.length !in 2..64 || !SLUG_REGEX.matches(manifest.storyId)) {
            errors += "storyId must be a valid snake_case slug (2..64 chars)"
        }
        if (manifest.version < 1) {
            errors += "version must be >= 1"
        }
        if (manifest.title.isBlank() || manifest.title.length > 120) {
            errors += "title must be 1..120 non-blank characters"
        }
        if (manifest.language !in SUPPORTED_LANGUAGES) {
            errors += "language must be 'en' or 'ar'"
        }
        if (manifest.totalDurationMs <= 0L) {
            errors += "totalDurationMs must be > 0"
        }
        if (!isSafeRelativePath(manifest.narration.file) || !AUDIO_EXT_REGEX.matches(manifest.narration.file)) {
            errors += "narration.file must be a safe relative audio path"
        }
        if (!SHA256_REGEX.matches(manifest.narration.sha256)) {
            errors += "narration.sha256 must be 64 lowercase hex chars"
        }
        if (manifest.narration.sizeBytes <= 0L) {
            errors += "narration.sizeBytes must be > 0"
        }
        if (!isSafeRelativePath(manifest.cover.file) || !IMAGE_EXT_REGEX.matches(manifest.cover.file)) {
            errors += "cover.file must be a safe relative image path"
        }
        if (!SHA256_REGEX.matches(manifest.cover.sha256)) {
            errors += "cover.sha256 must be 64 lowercase hex chars"
        }
        if (manifest.cover.sizeBytes <= 0L || manifest.cover.width < 100 || manifest.cover.height < 100) {
            errors += "cover dimensions and sizeBytes must be valid"
        }
        if (manifest.pages.isEmpty()) {
            errors += "pages must not be empty"
            return errors
        }

        var prevPageEnd = 0L
        manifest.pages.forEachIndexed { index, page ->
            val expectedNum = index + 1
            if (page.pageNumber != expectedNum) {
                errors += "pageNumber at index $index must be $expectedNum"
            }
            if (page.startTimeMs < 0L || page.endTimeMs <= page.startTimeMs) {
                errors += "Page $expectedNum has invalid time range [${page.startTimeMs}, ${page.endTimeMs}]"
            }
            if (index > 0 && page.startTimeMs < prevPageEnd) {
                errors += "Page $expectedNum overlaps previous page (${page.startTimeMs} < $prevPageEnd)"
            }
            prevPageEnd = page.endTimeMs

            if (
                !isSafeRelativePath(page.primaryImage) ||
                !page.primaryImage.startsWith("images/") ||
                !IMAGE_EXT_REGEX.matches(page.primaryImage)
            ) {
                errors += "Page $expectedNum primaryImage must be an image under images/"
            }
            if (
                page.secondaryImage != null &&
                (!isSafeRelativePath(page.secondaryImage) ||
                    !page.secondaryImage.startsWith("images/") ||
                    !IMAGE_EXT_REGEX.matches(page.secondaryImage))
            ) {
                errors += "Page $expectedNum secondaryImage must be an image under images/"
            }
            if (page.swapAtMs != null) {
                if (page.secondaryImage == null) {
                    errors += "Page $expectedNum swapAtMs requires secondaryImage"
                }
                if (page.swapAtMs < page.startTimeMs || page.swapAtMs > page.endTimeMs) {
                    errors += "Page $expectedNum swapAtMs must be inside page range"
                }
            }
            if (page.words.isEmpty()) {
                errors += "Page $expectedNum must contain at least one word"
            } else {
                var prevWordEnd = page.startTimeMs
                page.words.forEachIndexed { wIndex, word ->
                    if (word.text.isBlank() || word.text.length > 120) {
                        errors += "Page $expectedNum word $wIndex has invalid text"
                    }
                    if (word.startMs < 0L || word.endMs <= word.startMs) {
                        errors += "Page $expectedNum word $wIndex has invalid range"
                    }
                    if (word.startMs < page.startTimeMs || word.endMs > page.endTimeMs) {
                        errors += "Page $expectedNum word $wIndex lies outside page time bounds"
                    }
                    if (word.startMs < prevWordEnd) {
                        errors += "Page $expectedNum word $wIndex overlaps previous word"
                    }
                    prevWordEnd = word.endMs

                    word.sfx?.let { sfx ->
                        if (
                            sfx.id.length !in 1..64 ||
                            !SFX_ID_REGEX.matches(sfx.id) ||
                            !isSafeRelativePath(sfx.file) ||
                            !sfx.file.startsWith("sfx/") ||
                            !SFX_EXT_REGEX.matches(sfx.file) ||
                            !SHA256_REGEX.matches(sfx.sha256)
                        ) {
                            errors += "Page $expectedNum word $wIndex has invalid sfx descriptor"
                        } else {
                            sfx.offsetMs?.let { offsetMs ->
                                if (offsetMs !in -60_000L..60_000L) {
                                    errors += "Page $expectedNum word $wIndex sfx.offsetMs out of range"
                                } else if (manifest.totalDurationMs > 0L) {
                                    val triggerMs = word.startMs + offsetMs
                                    if (triggerMs < 0L || triggerMs > manifest.totalDurationMs) {
                                        errors += "Page $expectedNum word $wIndex sfx triggerMs outside story duration"
                                    }
                                }
                            }
                            sfx.onsetTrimMs?.let { trimMs ->
                                if (trimMs !in 0L..30_000L) {
                                    errors += "Page $expectedNum word $wIndex sfx.onsetTrimMs out of range"
                                }
                            }
                            sfx.gain?.let { gain ->
                                if (!gain.isFinite() || gain !in 0.0..2.0) {
                                    errors += "Page $expectedNum word $wIndex sfx.gain out of range"
                                }
                            }
                        }
                    }
                }
            }
        }

        val lastPageEnd = manifest.pages.last().endTimeMs
        if (abs(manifest.totalDurationMs - lastPageEnd) > durationToleranceMs) {
            errors += "totalDurationMs diverges from final page endTimeMs"
        }

        manifest.sfxEvents?.let { events ->
            val seenIds = mutableSetOf<String>()
            events.forEachIndexed { eIdx, evt ->
                if (evt.eventId.isBlank() || evt.eventId.length > 96 || !SFX_ID_REGEX.matches(evt.eventId)) {
                    errors += "sfxEvents[$eIdx] has invalid eventId"
                } else if (!seenIds.add(evt.eventId)) {
                    errors += "sfxEvents[$eIdx] duplicates eventId ${evt.eventId}"
                }
                if (
                    evt.id.length !in 1..64 ||
                    !SFX_ID_REGEX.matches(evt.id) ||
                    !isSafeRelativePath(evt.file) ||
                    !evt.file.startsWith("sfx/") ||
                    !SFX_EXT_REGEX.matches(evt.file) ||
                    !SHA256_REGEX.matches(evt.sha256)
                ) {
                    errors += "sfxEvents[$eIdx] has invalid sfx descriptor"
                }
                if (evt.startMs < 0L || (manifest.totalDurationMs > 0L && evt.startMs > manifest.totalDurationMs)) {
                    errors += "sfxEvents[$eIdx] startMs out of range"
                }
                evt.onsetTrimMs?.let { trim ->
                    if (trim !in 0L..30_000L) errors += "sfxEvents[$eIdx] onsetTrimMs out of range"
                }
                evt.gain?.let { g ->
                    if (!g.isFinite() || g !in 0.0..2.0) errors += "sfxEvents[$eIdx] gain out of range"
                }
                evt.pageNumber?.let { pNum ->
                    if (pNum < 1 || pNum > manifest.pages.size) errors += "sfxEvents[$eIdx] invalid pageNumber"
                }
            }
        }

        manifest.timingProvenance?.let { tp ->
            if (tp.schemaVersion != 1) errors += "timingProvenance.schemaVersion must be 1"
            if (tp.algorithmVersion.isBlank()) errors += "timingProvenance.algorithmVersion is required"
            if (!SHA256_REGEX.matches(tp.narrationSha256)) {
                errors += "timingProvenance.narrationSha256 must be 64 hex chars"
            } else if (tp.narrationSha256 != manifest.narration.sha256) {
                errors += "timingProvenance.narrationSha256 does not match narration.sha256"
            }
            if (tp.pages.size != manifest.pages.size) {
                errors += "timingProvenance.pages must match manifest.pages size"
            } else {
                tp.pages.forEachIndexed { idx, pp ->
                    val expectedNum = idx + 1
                    if (pp.pageNumber != expectedNum) errors += "timingProvenance.pages[$idx] expected pageNumber $expectedNum"
                    if (pp.status !in setOf("IMPORTED", "APPROVED")) {
                        errors += "timingProvenance.pages[$idx] status must be IMPORTED or APPROVED"
                    }
                    if (pp.method.isBlank()) errors += "timingProvenance.pages[$idx] method is required"
                    if (pp.algorithmVersion.isBlank()) errors += "timingProvenance.pages[$idx] algorithmVersion is required"
                    if (!SHA256_REGEX.matches(pp.sourceFingerprint)) errors += "timingProvenance.pages[$idx] sourceFingerprint invalid"
                    if (pp.approvedAt.length < 10) errors += "timingProvenance.pages[$idx] approvedAt invalid"
                }
            }
        }

        return errors
    }

    private fun isSafeRelativePath(path: String): Boolean {
        return path.length <= 128 && SAFE_REL_PATH_REGEX.matches(path)
    }
}
