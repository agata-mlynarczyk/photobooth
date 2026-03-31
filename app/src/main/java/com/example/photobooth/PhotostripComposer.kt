package com.example.photobooth

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.exifinterface.media.ExifInterface
import java.io.File

object PhotostripComposer {
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    fun compose(
        context: Context,
        frameSpec: FrameSpec,
        photoFiles: List<File>,
    ): Bitmap {
        require(photoFiles.size == frameSpec.slots.size) {
            "Expected ${frameSpec.slots.size} photos, received ${photoFiles.size}"
        }

        val output = Bitmap.createBitmap(
            frameSpec.outputWidth,
            frameSpec.outputHeight,
            Bitmap.Config.ARGB_8888,
        )
        val canvas = Canvas(output)
        canvas.drawColor(frameSpec.backgroundColor)

        loadBitmapFromAsset(context, frameSpec.backgroundAsset)?.let { background ->
            val src = Rect(0, 0, background.width, background.height)
            val dst = Rect(0, 0, output.width, output.height)
            canvas.drawBitmap(background, src, dst, bitmapPaint)
            background.recycle()
        }

        photoFiles.zip(frameSpec.slots).forEach { (file, slot) ->
            val source = decodeBitmapWithExif(file)
            val destination = Rect(slot.x, slot.y, slot.x + slot.width, slot.y + slot.height)
            val crop = centerCropRect(source.width, source.height, destination.width(), destination.height())
            canvas.drawBitmap(source, crop, destination, bitmapPaint)
            source.recycle()
        }

        loadBitmapFromAsset(context, frameSpec.overlayAsset)?.let { overlay ->
            val src = Rect(0, 0, overlay.width, overlay.height)
            val dst = Rect(0, 0, output.width, output.height)
            canvas.drawBitmap(overlay, src, dst, bitmapPaint)
            overlay.recycle()
        }

        return output
    }

    private fun loadBitmapFromAsset(context: Context, assetName: String?): Bitmap? {
        if (assetName.isNullOrBlank()) {
            return null
        }

        return runCatching {
            context.assets.open(assetName).use(BitmapFactory::decodeStream)
        }.getOrNull()
    }

    private fun decodeBitmapWithExif(file: File): Bitmap {
        val original = requireNotNull(BitmapFactory.decodeFile(file.absolutePath)) {
            "Failed to decode ${file.absolutePath}"
        }
        val exif = ExifInterface(file)
        val rotation = when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }

        if (rotation == 0f) {
            return original
        }

        val matrix = android.graphics.Matrix().apply { postRotate(rotation) }
        val rotated = Bitmap.createBitmap(original, 0, 0, original.width, original.height, matrix, true)
        original.recycle()
        return rotated
    }

    private fun centerCropRect(
        sourceWidth: Int,
        sourceHeight: Int,
        targetWidth: Int,
        targetHeight: Int,
    ): Rect {
        val sourceAspect = sourceWidth.toFloat() / sourceHeight
        val targetAspect = targetWidth.toFloat() / targetHeight

        return if (sourceAspect > targetAspect) {
            val croppedWidth = (sourceHeight * targetAspect).toInt()
            val left = (sourceWidth - croppedWidth) / 2
            Rect(left, 0, left + croppedWidth, sourceHeight)
        } else {
            val croppedHeight = (sourceWidth / targetAspect).toInt()
            val top = (sourceHeight - croppedHeight) / 2
            Rect(0, top, sourceWidth, top + croppedHeight)
        }
    }
}
