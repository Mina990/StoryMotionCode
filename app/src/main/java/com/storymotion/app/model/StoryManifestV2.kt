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
    val pages: List<ManifestPage>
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
    val sha256: String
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
                        }
                    }
                }
            }
        }

        val lastPageEnd = manifest.pages.last().endTimeMs
        if (abs(manifest.totalDurationMs - lastPageEnd) > durationToleranceMs) {
            errors += "totalDurationMs diverges from final page endTimeMs"
        }

        return errors
    }

    private fun isSafeRelativePath(path: String): Boolean {
        return path.length <= 128 && SAFE_REL_PATH_REGEX.matches(path)
    }
}
