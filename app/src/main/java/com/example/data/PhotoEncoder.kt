package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Compresses user-selected Photo Picker images into compact JPEG data URIs
 * that stay comfortably under Firestore's 300 KB photoDataUrl security limit.
 */
object PhotoEncoder {

    private const val MAX_DIMENSION_PX = 360
    private const val TARGET_MAX_BYTES = 180_000 // ~240 KB base64 text, well under 300 KB limit

    suspend fun encodeUriToDataUrl(context: Context, uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        try {
            val resolver = context.contentResolver
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            } ?: return@withContext Result.failure(IllegalStateException("Could not open selected image."))

            val origWidth = boundsOpts.outWidth
            val origHeight = boundsOpts.outHeight
            if (origWidth <= 0 || origHeight <= 0) {
                return@withContext Result.failure(IllegalArgumentException("Unsupported image format."))
            }

            var sampleSize = 1
            while (max(origWidth / sampleSize, origHeight / sampleSize) > MAX_DIMENSION_PX * 2) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return@withContext Result.failure(IllegalStateException("Could not decode image."))

            val rotated = applyExifOrientation(context, uri, decoded)
            val scaled = scaleDownIfNeeded(rotated, MAX_DIMENSION_PX)

            var quality = 82
            val output = ByteArrayOutputStream()
            do {
                output.reset()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, output)
                quality -= 10
            } while (output.size() > TARGET_MAX_BYTES && quality >= 30)

            val bytes = output.toByteArray()
            if (bytes.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("Image compression failed."))
            }

            val dataUrl = "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
            if (dataUrl.length > MemberLimits.MAX_PHOTO_DATA_URL_LENGTH) {
                return@withContext Result.failure(IllegalArgumentException("Image is too large even after compression."))
            }

            if (scaled !== rotated) scaled.recycle()
            if (rotated !== decoded) rotated.recycle()
            decoded.recycle()

            Result.success(dataUrl)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun decodeDataUrlToBitmap(dataUrl: String): Bitmap? {
        if (!dataUrl.startsWith("data:image/")) return null
        val commaIndex = dataUrl.indexOf(',')
        if (commaIndex < 0 || commaIndex >= dataUrl.length - 1) return null
        return try {
            val base64Part = dataUrl.substring(commaIndex + 1)
            val bytes = Base64.decode(base64Part, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Exception) {
            null
        }
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        val largest = max(bitmap.width, bitmap.height)
        if (largest <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / largest.toFloat()
        val targetW = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val targetH = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }

    private fun applyExifOrientation(context: Context, uri: Uri, bitmap: Bitmap): Bitmap {
        return try {
            val orientation = context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL

            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
                else -> return bitmap
            }
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } catch (_: Exception) {
            bitmap
        }
    }
}
