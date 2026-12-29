package com.jayesh.voltdex.data.admin

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Build
import androidx.core.graphics.scale
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * On-device product image validator and optimizer matching the legacy Spring Boot spec:
 * - Magic-byte format validation (JPEG, PNG, WebP only; rejects SVG/spoofed files)
 * - Size limit (10 MB), max dimension (8000 px), max pixels (25 MP) checked BEFORE decoding
 * - EXIF orientation applied and ALL metadata stripped by redrawing to a fresh Bitmap
 * - Progressive resize to 128 px thumb (target 15 KB) and 1200 px detail (target 200 KB), no upscaling
 * - Content-addressed SHA-256 over thumb + detail WebP bytes for deduplication
 */
object ProductImageProcessor {
    const val MAX_FILE_SIZE_BYTES = 10L * 1024L * 1024L
    const val MAX_DIMENSION_PX = 8_000
    const val MAX_PIXELS = 25_000_000L
    const val THUMB_MAX_PX = 128
    const val THUMB_TARGET_BYTES = 15 * 1024
    const val DETAIL_MAX_PX = 1_200
    const val DETAIL_TARGET_BYTES = 200 * 1024

    private val QUALITY_STEPS = intArrayOf(85, 78, 70, 62, 54, 45)

    data class ProcessedProductImage(
        val contentSha256: String,
        val originalFormat: String,
        val originalBytes: Int,
        val sourceWidth: Int,
        val sourceHeight: Int,
        val hasAlpha: Boolean,
        val thumbBytes: ByteArray,
        val thumbWidth: Int,
        val thumbHeight: Int,
        val detailBytes: ByteArray,
        val detailWidth: Int,
        val detailHeight: Int
    ) {
        val totalOutputBytes: Int get() = thumbBytes.size + detailBytes.size
    }

    fun process(inputStream: InputStream): ProcessedProductImage {
        val raw = readBounded(inputStream, MAX_FILE_SIZE_BYTES)
        if (raw.size < 12) {
            throw IllegalArgumentException("Uploaded file is empty or too small to be a valid image.")
        }
        val format = detectFormatByMagicBytes(raw)

        // Decode bounds strictly BEFORE allocating full pixel buffer.
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, boundsOpts)
        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) {
            throw IllegalArgumentException("Corrupted or unreadable $format image.")
        }
        if (rawW > MAX_DIMENSION_PX || rawH > MAX_DIMENSION_PX) {
            throw IllegalArgumentException("Image dimensions (${rawW}x$rawH) exceed ${MAX_DIMENSION_PX}px limit.")
        }
        if (rawW.toLong() * rawH.toLong() > MAX_PIXELS) {
            throw IllegalArgumentException("Image pixel count exceeds safe decoding limit (25 MP).")
        }

        val orientation = readExifOrientation(raw)
        val sampleSize = computeSafeSampleSize(rawW, rawH, DETAIL_MAX_PX * 2)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, decodeOpts)
            ?: throw IllegalArgumentException("Unable to decode $format image.")

        val oriented = applyExifOrientation(decoded, orientation)
        if (oriented !== decoded) decoded.recycle()

        val hasAlpha = oriented.hasAlpha()
        val detail = scaleToFit(oriented, DETAIL_MAX_PX)
        val thumb = scaleToFit(detail, THUMB_MAX_PX)

        val detailWebp = encodeWebpWithTarget(detail, DETAIL_TARGET_BYTES)
        val thumbWebp = encodeWebpWithTarget(thumb, THUMB_TARGET_BYTES)

        val srcW = oriented.width
        val srcH = oriented.height
        val detailW = detail.width
        val detailH = detail.height
        val thumbW = thumb.width
        val thumbH = thumb.height

        if (thumb !== detail) thumb.recycle()
        if (detail !== oriented) detail.recycle()
        oriented.recycle()

        val sha256 = computeCombinedSha256(thumbWebp, detailWebp)
        return ProcessedProductImage(
            contentSha256 = sha256,
            originalFormat = format,
            originalBytes = raw.size,
            sourceWidth = srcW,
            sourceHeight = srcH,
            hasAlpha = hasAlpha,
            thumbBytes = thumbWebp,
            thumbWidth = thumbW,
            thumbHeight = thumbH,
            detailBytes = detailWebp,
            detailWidth = detailW,
            detailHeight = detailH
        )
    }

    internal fun detectFormatByMagicBytes(bytes: ByteArray): String {
        if (bytes.size >= 3 &&
            (bytes[0].toInt() and 0xFF) == 0xFF &&
            (bytes[1].toInt() and 0xFF) == 0xD8 &&
            (bytes[2].toInt() and 0xFF) == 0xFF
        ) {
            return "JPEG"
        }
        if (bytes.size >= 8 &&
            (bytes[0].toInt() and 0xFF) == 0x89 &&
            bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() && bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()
        ) {
            return "PNG"
        }
        if (bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() && bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
        ) {
            return "WEBP"
        }
        val head = String(bytes, 0, min(bytes.size, 64), Charsets.UTF_8).trim().lowercase()
        if (head.startsWith("<svg") || head.startsWith("<?xml") || head.startsWith("<!doctype svg")) {
            throw IllegalArgumentException("SVG files are not allowed. Upload a JPEG, PNG, or WebP image.")
        }
        throw IllegalArgumentException("Unsupported or spoofed image format. Only JPEG, PNG, and WebP images are accepted.")
    }

    private fun readBounded(input: InputStream, maxBytes: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buf)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                throw IllegalArgumentException("Image exceeds maximum allowed size of 10 MB.")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun readExifOrientation(raw: ByteArray): Int = try {
        val exif = ExifInterface(ByteArrayInputStream(raw))
        exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (_: Exception) {
        ExifInterface.ORIENTATION_NORMAL
    }

    private fun applyExifOrientation(src: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return src.copy(Bitmap.Config.ARGB_8888, false) // Fresh bitmap strips metadata.
        }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    private fun computeSafeSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var sample = 1
        while (width / (sample * 2) >= maxDim || height / (sample * 2) >= maxDim) {
            sample *= 2
        }
        return sample
    }

    private fun scaleToFit(src: Bitmap, maxBox: Int): Bitmap {
        if (src.width <= maxBox && src.height <= maxBox) return src
        val scale = min(maxBox.toDouble() / src.width, maxBox.toDouble() / src.height)
        val targetW = (src.width * scale).roundToInt().coerceAtLeast(1)
        val targetH = (src.height * scale).roundToInt().coerceAtLeast(1)
        return src.scale(targetW, targetH, filter = true)
    }

    @Suppress("DEPRECATION")
    private fun encodeWebpWithTarget(bitmap: Bitmap, targetBytes: Int): ByteArray {
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }
        var best: ByteArray? = null
        for (q in QUALITY_STEPS) {
            val out = ByteArrayOutputStream()
            bitmap.compress(format, q, out)
            val bytes = out.toByteArray()
            if (best == null || bytes.size < best.size) best = bytes
            if (bytes.size <= targetBytes) return bytes
        }
        return best ?: error("WebP encoding failed")
    }

    private fun computeCombinedSha256(thumb: ByteArray, detail: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(thumb)
        md.update(0)
        md.update(detail)
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
