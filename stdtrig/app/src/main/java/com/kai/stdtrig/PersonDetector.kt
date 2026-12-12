package com.kai.stdtrig

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import java.nio.ByteBuffer

class PersonDetector(ctx: Context) {
    private val det: ObjectDetector = create(ctx)
    private var scratch: Bitmap? = null
    private var roiBmp: Bitmap? = null
    private var roiCanvas: Canvas? = null

    private fun create(ctx: Context): ObjectDetector {
        fun opts(delegate: Delegate) = ObjectDetector.ObjectDetectorOptions.builder()
            .setBaseOptions(
                BaseOptions.builder()
                    .setModelAssetPath("efficientdet_lite0.tflite")
                    .setDelegate(delegate)
                    .build()
            )
            .setRunningMode(RunningMode.IMAGE)
            .setMaxResults(6)
            .setScoreThreshold(0.22f)
            .build()
        return try {
            ObjectDetector.createFromOptions(ctx, opts(Delegate.GPU))
        } catch (t: Throwable) {
            ObjectDetector.createFromOptions(ctx, opts(Delegate.CPU))
        }
    }

    fun bitmapOf(pl: android.media.Image.Plane, capH: Int): Bitmap {
        val w = pl.rowStride / 4
        var b = scratch
        if (b == null || b.width != w || b.height != capH) {
            b = Bitmap.createBitmap(w, capH, Bitmap.Config.ARGB_8888)
            scratch = b
        }
        pl.buffer.rewind()
        b.copyPixelsFromBuffer(pl.buffer)
        return b
    }

    fun crop(src: Bitmap, x: Int, y: Int, w: Int, h: Int): Bitmap {
        var b = roiBmp
        if (b == null || b.width != w || b.height != h) {
            b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            roiBmp = b
            roiCanvas = Canvas(b)
        }
        roiCanvas!!.drawBitmap(src, Rect(x, y, x + w, y + h), Rect(0, 0, w, h), null)
        return b
    }

    fun detect(bmp: Bitmap): List<RectF> {
        val img = BitmapImageBuilder(bmp).build()
        val res = det.detect(img)
        val out = ArrayList<RectF>()
        for (d in res.detections()) {
            val c = d.categories().maxByOrNull { it.score() } ?: continue
            if (c.categoryName() != "person") continue
            out.add(RectF(d.boundingBox()))
        }
        return out
    }

    fun isTeammate(buf: ByteBuffer, rowStride: Int, box: RectF, x0i: Int, y0i: Int, roiW: Int, roiH: Int): Boolean {
        val x0 = (x0i + box.left * roiW).toInt().coerceAtLeast(0)
        val x1 = (x0i + box.right * roiW).toInt().coerceAtLeast(0)
        val yTop = (y0i + box.top * roiH).toInt()
        val y0 = (yTop - (box.height() * roiH * 0.10f).toInt() - 4).coerceAtLeast(0)
        val y1 = yTop.coerceAtLeast(0)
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
        const val CapW = 1280
        const val CapH = 576
    }
}
