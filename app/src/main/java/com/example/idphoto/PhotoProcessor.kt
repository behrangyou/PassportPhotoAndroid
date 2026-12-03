package com.example.idphoto

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object PhotoProcessor {

    // 600 dpi  ->  1 mm = 23.622 px
    private const val DPI = 600f
    private fun px(mm: Float) = (mm / 25.4f * DPI).roundToInt()

    val PHOTO_W = px(35f)   // 827
    val PHOTO_H = px(45f)   // 1063
    val SHEET_W = px(150f)  // 3543  (15 cm)
    val SHEET_H = px(200f)  // 4724  (20 cm)

    // ---------------------------------------------------------------- 1. single 35x45 photo

    suspend fun makePassportPhoto(raw: Bitmap, rotationDegrees: Int): Bitmap =
        withContext(Dispatchers.Default) {
            val src = prepare(raw, rotationDegrees)
            val face = detectFace(src)
            val onWhite = removeBackground(src)

            // Head (chin -> crown) should be 75 % of the photo height,
            // with 10 % free space above the head.
            val faceH = face.height().toFloat()
            val chin = face.bottom.toFloat()
            val crown = face.top - 0.25f * faceH          // add hair
            val headH = chin - crown
            val cropH = headH / 0.75f
            val cropW = cropH * 35f / 45f
            val cropTop = crown - 0.10f * cropH
            val cropLeft = face.exactCenterX() - cropW / 2f

            val out = Bitmap.createBitmap(PHOTO_W, PHOTO_H, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawColor(Color.WHITE)               // areas outside the picture stay white
            val s = PHOTO_W / cropW
            val m = Matrix().apply {
                postTranslate(-cropLeft, -cropTop)
                postScale(s, s)
            }
            canvas.drawBitmap(onWhite, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            out
        }

    /** Rotates upright and limits the size so processing stays fast and light on memory. */
    private fun prepare(raw: Bitmap, rotationDegrees: Int): Bitmap {
        val scale = min(1f, 2400f / max(raw.width, raw.height))
        val m = Matrix().apply {
            postRotate(rotationDegrees.toFloat())
            postScale(scale, scale)
        }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
    }

    private suspend fun detectFace(src: Bitmap): Rect {
        val detector = FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                .build()
        )
        try {
            val faces = detector.process(InputImage.fromBitmap(src, 0)).await()
            val best = faces.maxByOrNull { it.boundingBox.height() }
                ?: throw IllegalStateException("No face found in the photo. Please retake it.")
            return best.boundingBox
        } finally {
            detector.close()
        }
    }

    // ---------------------------------------------------------------- background -> white

    private suspend fun removeBackground(src: Bitmap): Bitmap {
        val segmenter = Segmentation.getClient(
            SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                .build()
        )
        try {
            val mask = segmenter.process(InputImage.fromBitmap(src, 0)).await()
            val buf = mask.buffer
            buf.rewind()
            val mw = mask.width
            val mh = mask.height

            val w = src.width
            val h = src.height
            val pixels = IntArray(w * h)
            src.getPixels(pixels, 0, w, 0, 0, w, h)

            for (y in 0 until h) {
                val my = min(mh - 1, y * mh / h)
                for (x in 0 until w) {
                    val mx = min(mw - 1, x * mw / w)
                    val conf = buf.getFloat((my * mw + mx) * 4)
                    // contrast curve: crisper edges than the raw confidence
                    val a = ((conf - 0.40f) / 0.25f).coerceIn(0f, 1f)
                    val i = y * w + x
                    val p = pixels[i]
                    val r = (Color.red(p) * a + 255f * (1f - a)).roundToInt()
                    val g = (Color.green(p) * a + 255f * (1f - a)).roundToInt()
                    val b = (Color.blue(p) * a + 255f * (1f - a)).roundToInt()
                    pixels[i] = Color.rgb(r, g, b)
                }
            }
            return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        } finally {
            segmenter.close()
        }
    }

    // ---------------------------------------------------------------- 2. 15 x 20 cm print sheet

    fun makePrintSheet(photo: Bitmap, gapMm: Float = 2f): Bitmap {
        val gap = px(gapMm)
        val cols = max(1, (SHEET_W + gap) / (PHOTO_W + gap))
        val rows = max(1, (SHEET_H + gap) / (PHOTO_H + gap))
        val totalW = cols * PHOTO_W + (cols - 1) * gap
        val totalH = rows * PHOTO_H + (rows - 1) * gap
        val startX = (SHEET_W - totalW) / 2
        val startY = (SHEET_H - totalH) / 2

        val sheet = Bitmap.createBitmap(SHEET_W, SHEET_H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.WHITE)

        val border = Paint().apply {
            style = Paint.Style.STROKE
            color = Color.rgb(200, 200, 200)
            strokeWidth = 2f
        }
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val left = startX + c * (PHOTO_W + gap)
                val top = startY + r * (PHOTO_H + gap)
                canvas.drawBitmap(photo, left.toFloat(), top.toFloat(), null)
                canvas.drawRect(
                    left.toFloat(), top.toFloat(),
                    (left + PHOTO_W).toFloat(), (top + PHOTO_H).toFloat(), border
                )
            }
        }
        return sheet
    }
}
