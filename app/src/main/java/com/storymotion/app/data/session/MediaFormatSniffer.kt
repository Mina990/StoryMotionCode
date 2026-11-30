package com.storymotion.app.data.session

import java.io.File
import java.io.FileInputStream
import java.util.Locale

object MediaFormatSniffer {

    sealed interface SniffResult {
        data class Valid(val detectedMimeType: String) : SniffResult
        data class Invalid(val reason: String) : SniffResult
    }

    fun verifyFileFormat(
        file: File,
        relativePath: String,
        expectedMimeType: String? = null
    ): SniffResult {
        if (!file.exists() || !file.isFile || file.length() <= 0L) {
            return SniffResult.Invalid("File is missing or empty.")
        }

        val header = ByteArray(16)
        val bytesRead = try {
            FileInputStream(file).use { input ->
                input.read(header)
            }
        } catch (e: Exception) {
            return SniffResult.Invalid("Unable to read file header: ${e.message}")
        }
        if (bytesRead < 3) {
            return SniffResult.Invalid("File too small ($bytesRead bytes) to determine valid media signature.")
        }

        val ext = relativePath.substringAfterLast('.', "").lowercase(Locale.US)
        val detectedMime = when (ext) {
            "jpg", "jpeg" -> if (isJpeg(header, bytesRead)) "image/jpeg" else null
            "png" -> if (isPng(header, bytesRead)) "image/png" else null
            "webp" -> if (isWebP(header, bytesRead)) "image/webp" else null
            "mp3" -> if (isMp3(header, bytesRead)) "audio/mpeg" else null
            "wav" -> if (isWav(header, bytesRead)) "audio/wav" else null
            "ogg" -> if (isOgg(header, bytesRead)) "audio/ogg" else null
            "m4a", "aac" -> if (isM4aOrAac(header, bytesRead)) {
                if (ext == "aac") "audio/aac" else "audio/mp4"
            } else null
            else -> null
        } ?: return SniffResult.Invalid("File signature does not match expected .$ext format.")

        if (!expectedMimeType.isNullOrBlank()) {
            val normalizedExpected = expectedMimeType.lowercase(Locale.US)
            val compatible = when (normalizedExpected) {
                "audio/x-wav", "audio/wav" -> detectedMime == "audio/wav"
                "audio/mp4", "audio/aac" -> detectedMime == "audio/mp4" || detectedMime == "audio/aac"
                else -> normalizedExpected == detectedMime
            }
            if (!compatible) {
                return SniffResult.Invalid(
                    "Detected format '$detectedMime' disagrees with manifest mimeType '$expectedMimeType'."
                )
            }
        }
        return SniffResult.Valid(detectedMime)
    }

    private fun isJpeg(b: ByteArray, n: Int): Boolean =
        n >= 3 && (b[0].toInt() and 0xFF) == 0xFF &&
            (b[1].toInt() and 0xFF) == 0xD8 &&
            (b[2].toInt() and 0xFF) == 0xFF

    private fun isPng(b: ByteArray, n: Int): Boolean =
        n >= 8 && (b[0].toInt() and 0xFF) == 0x89 &&
            b[1] == 'P'.code.toByte() &&
            b[2] == 'N'.code.toByte() &&
            b[3] == 'G'.code.toByte() &&
            (b[4].toInt() and 0xFF) == 0x0D &&
            (b[5].toInt() and 0xFF) == 0x0A &&
            (b[6].toInt() and 0xFF) == 0x1A &&
            (b[7].toInt() and 0xFF) == 0x0A

    private fun isWebP(b: ByteArray, n: Int): Boolean =
        n >= 12 &&
            b[0] == 'R'.code.toByte() && b[1] == 'I'.code.toByte() &&
            b[2] == 'F'.code.toByte() && b[3] == 'F'.code.toByte() &&
            b[8] == 'W'.code.toByte() && b[9] == 'E'.code.toByte() &&
            b[10] == 'B'.code.toByte() && b[11] == 'P'.code.toByte()

    private fun isWav(b: ByteArray, n: Int): Boolean =
        n >= 12 &&
            b[0] == 'R'.code.toByte() && b[1] == 'I'.code.toByte() &&
            b[2] == 'F'.code.toByte() && b[3] == 'F'.code.toByte() &&
            b[8] == 'W'.code.toByte() && b[9] == 'A'.code.toByte() &&
            b[10] == 'V'.code.toByte() && b[11] == 'E'.code.toByte()

    private fun isOgg(b: ByteArray, n: Int): Boolean =
        n >= 4 &&
            b[0] == 'O'.code.toByte() && b[1] == 'g'.code.toByte() &&
            b[2] == 'g'.code.toByte() && b[3] == 'S'.code.toByte()

    private fun isMp3(b: ByteArray, n: Int): Boolean {
        if (n >= 3 && b[0] == 'I'.code.toByte() && b[1] == 'D'.code.toByte() && b[2] == '3'.code.toByte()) {
            return true
        }
        val b0 = b[0].toInt() and 0xFF
        val b1 = b[1].toInt() and 0xFF
        return b0 == 0xFF && (b1 and 0xE0) == 0xE0
    }

    private fun isM4aOrAac(b: ByteArray, n: Int): Boolean {
        if (n >= 8 && b[4] == 'f'.code.toByte() && b[5] == 't'.code.toByte() &&
            b[6] == 'y'.code.toByte() && b[7] == 'p'.code.toByte()
        ) {
            return true
        }
        val b0 = b[0].toInt() and 0xFF
        val b1 = b[1].toInt() and 0xFF
        return b0 == 0xFF && (b1 and 0xF0) == 0xF0
    }
}
