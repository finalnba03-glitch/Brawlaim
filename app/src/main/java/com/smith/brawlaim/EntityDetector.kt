package com.smith.brawlaim

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import java.nio.FloatBuffer
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Enemy detection via PylaAI's open model (CC BY-NC 4.0): mainInGameModel.onnx.
// Classes: 0 player, 1 teammate, 2 enemy, ... ; pose with a "ground" keypoint.
class EntityDetector(context: Context) {

    data class Target(val x: Float, val y: Float, val vx: Float, val vy: Float)

    private class Cand(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val conf: Float, val gx: Float, val gy: Float, val cls: Int)

    private val env = OrtEnvironment.getEnvironment()
    private var session: OrtSession? = null
    private var inputName: String? = null
    private val inH = 384
    private val inW = 640
    private val nClasses = 6
    private val enemyClass = 2

    private var hasPrev = false
    private var prevX = 0f
    private var prevY = 0f
    private var prevTime = 0L
    private var nx0 = 0f
    private var ny0 = 0f
    private val histX = FloatArray(3)
    private val histY = FloatArray(3)
    private var hc = 0
    private var hi = 0

    init {
        try {
            val bytes = context.assets.open("mainInGameModel.onnx").readBytes()
            val opts = OrtSession.SessionOptions()
            opts.setIntraOpNumThreads(4)
            val s = env.createSession(bytes, opts)
            session = s
            inputName = s.inputNames.iterator().next()
            Config.detInfo = "model loaded ${bytes.size / 1024}KB"
        } catch (e: Throwable) {
            Config.detInfo = "LOAD ERR: ${e.javaClass.simpleName} ${e.message}"
        }
    }

    fun detect(frame: Bitmap, now: Long, canvas: Canvas?, previewScale: Float): Target? {
        val s = session ?: return null
        val name = inputName ?: return null
        try {
            return run(s, name, frame, now, canvas, previewScale)
        } catch (e: Throwable) {
            Config.detInfo = "RUN ERR: ${e.javaClass.simpleName} ${e.message}"
            return null
        }
    }

    private fun run(session: OrtSession, name: String, frame: Bitmap, now: Long, canvas: Canvas?, ps: Float): Target? {
        val sw = frame.width
        val sh = frame.height
        if (sw < 8 || sh < 8) return null

        val scale = min(inH.toFloat() / sh, inW.toFloat() / sw)
        val newW = (sw * scale).roundToInt().coerceAtLeast(1)
        val newH = (sh * scale).roundToInt().coerceAtLeast(1)
        val padX = (inW - newW) / 2
        val padY = (inH - newH) / 2

        val resized = Bitmap.createScaledBitmap(frame, newW, newH, true)
        val px = IntArray(newW * newH)
        resized.getPixels(px, 0, newW, 0, 0, newW, newH)
        resized.recycle()

        val plane = inH * inW
        val input = FloatArray(3 * plane) { 114f / 255f }
        var idx = 0
        val swap = Config.swapRB
        for (y in 0 until newH) {
            val rowBase = (padY + y) * inW + padX
            for (x in 0 until newW) {
                val c = px[idx++]
                val r = ((c shr 16) and 0xFF) / 255f
                val g = ((c shr 8) and 0xFF) / 255f
                val b = (c and 0xFF) / 255f
                input[rowBase + x] = if (swap) b else r
                input[plane + rowBase + x] = g
                input[2 * plane + rowBase + x] = if (swap) r else b
            }
        }

        val shape = longArrayOf(1, 3, inH.toLong(), inW.toLong())
        val cands = ArrayList<Cand>()
        var maxConf = 0f
        val maxCls = FloatArray(nClasses)

        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape).use { tensor ->
            session.run(mapOf(name to tensor)).use { result ->
                val out = result.get(0) as OnnxTensor
                val dims = out.info.shape
                val fb = out.floatBuffer
                val arr = FloatArray(fb.remaining())
                fb.get(arr)

                var channels: Int
                var anchors: Int
                var chFirst: Boolean
                if (dims.size == 3 && (dims[1] == 9L || dims[1] == 13L)) {
                    channels = dims[1].toInt(); anchors = dims[2].toInt(); chFirst = true
                } else if (dims.size == 3) {
                    channels = dims[2].toInt(); anchors = dims[1].toInt(); chFirst = false
                } else {
                    Config.detInfo = "bad out dims=${dims.joinToString(",")}"
                    return null
                }

                val end2end = channels == 9
                fun v(c: Int, a: Int): Float = if (chFirst) arr[c * anchors + a] else arr[a * channels + c]

                for (a in 0 until anchors) {
                    var classId: Int
                    var conf: Float
                    val kpBase: Int
                    if (end2end) {
                        conf = v(4, a); classId = v(5, a).toInt(); kpBase = 6
                    } else {
                        var best = -1f; var bc = 0
                        for (k in 0 until nClasses) {
                            val sc = v(4 + k, a)
                            if (sc > maxCls[k]) maxCls[k] = sc
                            if (sc > best) { best = sc; bc = k }
                        }
                        conf = best; classId = bc; kpBase = 4 + nClasses
                    }
                    if (conf > maxConf) maxConf = conf
                    if (conf < 0.30f) continue
                    if (classId < 0 || classId >= nClasses) continue

                    val cx = v(0, a); val cy = v(1, a); val bw = v(2, a); val bh = v(3, a)
                    val x1 = (cx - bw / 2 - padX) / scale
                    val y1 = (cy - bh / 2 - padY) / scale
                    val x2 = (cx + bw / 2 - padX) / scale
                    val y2 = (cy + bh / 2 - padY) / scale

                    // Use the box (visibly on the enemy); the pose ground-keypoint decodes unreliably here.
                    val gx = (x1 + x2) / 2f
                    val gy = y2
                    cands.add(Cand(x1, y1, x2, y2, conf, gx, gy, classId))
                }
            }
        }

        // greedy NMS per enemy
        cands.sortByDescending { it.conf }
        val kept = ArrayList<Cand>()
        for (c in cands) {
            var ok = true
            for (k in kept) {
                if (k.cls == c.cls && iou(c, k) > 0.5f) { ok = false; break }
            }
            if (ok) kept.add(c)
        }

        // draw boxes on the preview
        if (canvas != null) {
            val boxPaint = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 3f; isAntiAlias = true }
            val dotPaint = Paint().apply { style = Paint.Style.FILL; isAntiAlias = true }
            for (k in kept) {
                boxPaint.color = if (k.conf >= Config.detConf) Color.GREEN else Color.YELLOW
                canvas.drawRect(k.x1 * ps, k.y1 * ps, k.x2 * ps, k.y2 * ps, boxPaint)
                dotPaint.color = Color.MAGENTA
                canvas.drawCircle(k.gx * ps, k.gy * ps, 5f, dotPaint)
            }
        }

        // Aim at the enemy CLOSEST to the player, ignoring the HUD strips
        // (top scoreboard and bottom control/button bar) where red UI gets misdetected.
        var chosen: Cand? = null
        val cx0 = sw / 2f
        val cy0 = sh / 2f
        val topM = sh * 0.08f
        val botM = sh * 0.80f
        var bestD = Float.MAX_VALUE
        for (k in kept) {
            if (k.cls != enemyClass) continue
            if (k.conf < Config.detConf) continue
            if (k.gx < 0 || k.gy < 0 || k.gx > sw || k.gy > sh) continue
            if (k.gy < topM || k.gy > botM) continue
            val d = hypot((k.gx - cx0).toDouble(), (k.gy - cy0).toDouble()).toFloat()
            if (d < bestD) { bestD = d; chosen = k }
        }

        if (canvas != null) {
            val lp = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 4f; isAntiAlias = true; color = Color.CYAN }
            val cp = Paint().apply { style = Paint.Style.FILL; isAntiAlias = true; color = Color.CYAN }
            chosen?.let {
                canvas.drawLine(Config.attackBtnX * ps, Config.attackBtnY * ps, it.gx * ps, it.gy * ps, lp)
                canvas.drawCircle(it.gx * ps, it.gy * ps, 8f, cp)
            }
        }

        Config.detInfo = "k=${kept.size} p=${"%.2f".format(maxCls[0])} t=${"%.2f".format(maxCls[1])} e=${"%.2f".format(maxCls[2])} pick=${chosen?.conf?.let { "%.2f".format(it) } ?: "-"}"

        // Pyla-style scan: player (cls 0), all enemies (cls 2)
        val playerBox = kept.filter { it.cls == 0 && it.conf >= Config.detConf * 0.8f && it.gy > topM && it.gy < botM }
            .maxByOrNull { it.conf }
        val enemies = kept.filter { it.cls == enemyClass && it.conf >= Config.detConf && it.gx > 0 && it.gy > topM && it.gy < botM }
        if (playerBox != null) { nx0 = playerBox.gx; ny0 = playerBox.gy }
        val nearest = enemies.minByOrNull { hypot((it.gx - (playerBox?.gx ?: nx0)).toDouble(), (it.gy - (playerBox?.gy ?: ny0)).toDouble()) }
        Config.scan = if (nearest != null) {
            ScanData(
                playerFound = playerBox != null,
                px = playerBox?.gx ?: nx0,
                py = playerBox?.gy ?: ny0,
                enemyFound = true,
                ex = nearest.gx,
                ey = nearest.gy,
                evx = 0f,
                evy = 0f,
                enemyCount = enemies.size
            )
        } else {
            ScanData(
                playerFound = playerBox != null,
                px = playerBox?.gx ?: nx0,
                py = playerBox?.gy ?: ny0,
                enemyFound = false, ex = 0f, ey = 0f, evx = 0f, evy = 0f, enemyCount = 0
            )
        }

        val ch = chosen ?: run { hasPrev = false; hc = 0; return null }
        val bx = ch.gx
        val by = ch.gy

        var rawVx = 0f; var rawVy = 0f
        if (hasPrev) {
            val dt = ((now - prevTime).coerceAtLeast(16)).toFloat() / 1000f
            rawVx = (bx - prevX) / dt
            rawVy = (by - prevY) / dt
        }
        prevX = bx; prevY = by; prevTime = now; hasPrev = true

        histX[hi] = rawVx; histY[hi] = rawVy
        hi = (hi + 1) % 3
        if (hc < 3) hc++
        var sx = 0f; var sy = 0f
        for (i in 0 until hc) { sx += histX[i]; sy += histY[i] }
        val vx = sx / hc; val vy = sy / hc

        if (Config.scan.enemyFound) {
            Config.scan = Config.scan.copy(evx = vx, evy = vy)
        }

        val dist = hypot((bx - Config.attackBtnX).toDouble(), (by - Config.attackBtnY).toDouble()).toFloat()
        val flight = dist / Config.bulletSpeed.coerceAtLeast(1f) + Config.latencyMs / 1000f
        return Target(bx + vx * flight, by + vy * flight, vx, vy)
    }

    private fun iou(a: Cand, b: Cand): Float {
        val ix1 = max(a.x1, b.x1); val iy1 = max(a.y1, b.y1)
        val ix2 = min(a.x2, b.x2); val iy2 = min(a.y2, b.y2)
        val iw = max(0f, ix2 - ix1); val ih = max(0f, iy2 - iy1)
        val inter = iw * ih
        val ua = (a.x2 - a.x1) * (a.y2 - a.y1) + (b.x2 - b.x1) * (b.y2 - b.y1) - inter
        return if (ua <= 0f) 0f else inter / ua
    }
}
