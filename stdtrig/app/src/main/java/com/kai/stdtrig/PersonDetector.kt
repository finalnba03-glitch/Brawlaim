package com.kai.stdtrig

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import java.nio.ByteBuffer

class PersonDetector(ctx: Context) {
    private val det: ObjectDetector = ObjectDetector.createFromOptions(
        ctx,
        ObjectDetector.ObjectDetectorOptions.builder()
            .setBaseOptions(
                BaseOptions.builder()
                    .setModelAssetPath("efficientdet_lite0.tflite")
                    .setNumThreads(4)
                    .build()
            )
            .setRunningMode(RunningMode.IMAGE)
            .setMaxResults(8)
            .setScoreThreshold(0.35f)
            .build()
    )

    private var scratch: Bitmap? = null

    fun bitmapOf(pl: android.media.Image.Plane): Bitmap {
        val w = pl.rowStride / 4
        var b = scratch
        if (b == null || b.width != w || b.height != DetectorCH) {
            b = Bitmap.createBitmap(w, DetectorCH, Bitmap.Config.ARGB_8888)
            scratch = b
        }
        pl.buffer.rewind()
        b.copyPixelsFromBuffer(pl.buffer)
        return b
    }

    fun detect(bmp: Bitmap): List<RectF> {
        val img = BitmapImageBuilder(bmp).build()
        val res = det.detect(img)
        val out = ArrayList<RectF>()
        for (d in res.detections()) {
            val c = d.categories().maxByOrNull { it.score() } ?: continue
            if (c.categoryName().orElse("") != "person") continue
            out.add(RectF(d.boundingBox()))
        }
        return out
    }

    fun isTeammate(buf: ByteBuffer, rowStride: Int, box: RectF): Boolean {
        val x0 = (box.left * DetectorCW).toInt().coerceIn(0, DetectorCW - 1)
        val x1 = (box.right * DetectorCW).toInt().coerceIn(0, DetectorCW)
        val yTop = (box.top * DetectorCH).toInt()
        val y0 = (yTop - (box.height() * DetectorCH * 0.09f).toInt() - 4).coerceAtLeast(0)
        val y1 = yTop.coerceIn(0, DetectorCH)
        var blue = 0
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val o = y * rowStride + x * 4
                val b0 = buf.get(o).toInt() and 255
                val g = buf.get(o + 1).toInt() and 255
                val r0 = buf.get(o + 2).toInt() and 255
                if (isBlue(r0, g, b0) || isBlue(b0, g, r0)) blue++
                x += 2
            }
            y += 2
        }
        return blue >= 12
    }

    private fun isBlue(r: Int, g: Int, b: Int): Boolean {
        val mx = maxOf(r, g, b)
        val mn = minOf(r, g, b)
        if (mx < 80 || mx == mn) return false
        if ((mx - mn).toFloat() / mx < 0.45f) return false
        return b >= g + 40 && b > r + 40
    }

    companion object {
        const val DetectorCW = 480
        const val DetectorCH = 270
    }
}
