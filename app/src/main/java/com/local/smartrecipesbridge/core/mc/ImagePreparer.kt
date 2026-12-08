package com.local.smartrecipesbridge.core.mc

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class PreparedImage(
    val jpegBytes: ByteArray,
    val previewBitmap: Bitmap,
    val width: Int,
    val height: Int,
)

/**
 * Prepares a user-selected Android gallery image for Monsieur Cuisine upload:
 * - Downsamples via inJustDecodeBounds + inSampleSize to avoid OOM on high-MP photos
 * - Applies EXIF orientation rotation via ExifInterface
 * - Scales long side to <= 1600 px
 * - Re-encodes as JPEG (85% quality, stepping down if > 2 MB), which also strips all EXIF/GPS metadata
 */
class ImagePreparer(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun prepare(uri: Uri): PreparedImage = withContext(ioDispatcher) {
        val resolver = context.contentResolver

        // 1. Read bounds without allocating full bitmap.
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        } ?: throw IllegalArgumentException("Impossibile aprire l'immagine selezionata.")

        val rawWidth = boundsOpts.outWidth
        val rawHeight = boundsOpts.outHeight
        if (rawWidth <= 0 || rawHeight <= 0) {
            throw IllegalArgumentException("Formato immagine non leggibile o corrotto.")
        }

        // 2. Compute safe inSampleSize.
        val sampleSize = computeInSampleSize(rawWidth, rawHeight, MAX_DIMENSION_PX)
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        var bitmap = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: throw IllegalArgumentException("Decodifica immagine fallita.")

        // 3. Apply EXIF orientation if present.
        val orientation = try {
            resolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val rotated = applyExifOrientation(bitmap, orientation)
        if (rotated !== bitmap) {
            bitmap.recycle()
            bitmap = rotated
        }

        // 4. Exact scale to <= 1600 px long side.
        val longest = max(bitmap.width, bitmap.height)
        if (longest > MAX_DIMENSION_PX) {
            val scale = MAX_DIMENSION_PX.toFloat() / longest.toFloat()
            val targetW = max(1, (bitmap.width * scale).roundToInt())
            val targetH = max(1, (bitmap.height * scale).roundToInt())
            val scaled = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
            if (scaled !== bitmap) {
                bitmap.recycle()
                bitmap = scaled
            }
        }

        // 5. Re-encode as JPEG (strips all EXIF/GPS metadata) within 2 MB cap.
        var quality = INITIAL_JPEG_QUALITY
        var bytes = compressJpeg(bitmap, quality)
        while (bytes.size > MAX_BYTES && quality > MIN_JPEG_QUALITY) {
            quality -= 10
            bytes = compressJpeg(bitmap, quality)
        }

        PreparedImage(
            jpegBytes = bytes,
            previewBitmap = bitmap,
            width = bitmap.width,
            height = bitmap.height,
        )
    }

    private fun compressJpeg(bitmap: Bitmap, quality: Int): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return out.toByteArray()
    }

    private fun computeInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var inSampleSize = 1
        var halfW = width / 2
        var halfH = height / 2
        while (halfW / inSampleSize >= maxDim || halfH / inSampleSize >= maxDim) {
            inSampleSize *= 2
        }
        return inSampleSize
    }

    private fun applyExifOrientation(source: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.preScale(-1f, 1f)
            }
            else -> return source
        }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    companion object {
        const val MAX_DIMENSION_PX: Int = 1600
        const val INITIAL_JPEG_QUALITY: Int = 85
        const val MIN_JPEG_QUALITY: Int = 45
        const val MAX_BYTES: Int = 2 * 1024 * 1024
    }
}
