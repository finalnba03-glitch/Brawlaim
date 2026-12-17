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

// Entity detection via PylaAI's open model (CC BY-NC 4.0): mainInGameModel.onnx.
// Classes: 0 player, 1 teammate, 2 enemy, 3 teammate_spawnable, 4 enemy_spawnable, 5 ignored_spawnable.
class EntityDetector(context: Context) {

    data class Target(val x: Float, val y: Float, val vx: Float, val vy: Float)

    private class Cand(
        val x1: Float, val y1: Float, val x2: Float, val y2: Float,
        val conf: Float, val gx: Float, val gy: Float, val cls: Int
    )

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
    private val histX = FloatArray(3)
    private val histY = FloatArray(3)
    private var hc = 0
    private var hi = 0
    private var nx0 = 0f
    private var ny0 = 0f

    @Volatile var lastWorld: World = World.EMPTY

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

    // Backwards-compatible: returns the predicted aim point toward the nearest enemy.
    fun detect(frame: Bitmap, now: Long, canvas: Canvas?, previewScale: Float): Target? {
        val world = scan(frame, now, canvas, previewScale)
        val e = world.enemies.minByOrNull { hypot((it.cx - nx0).toDouble(), (it.cy - ny0).toDouble()) }
        if (e != null && e.cx == prevX && e.cy == prevY) {
            // velocity was computed in scan()
        }
        if (e == null) return null
        val bx = e.cx
        val by = e.cy
        val vx = smoothedVx
        val vy = smoothedVy
        val dist = hypot((bx - Config.attackBtnX).toDouble(), (by - Config.attackBtnY).toDouble()).toFloat()
        val flight = dist / Config.bulletSpeed.coerceAtLeast(1f) + Config.latencyMs / 1000f
        return Target(bx + vx * flight, by + vy * flight, vx, vy)
    }

    private var smoothedVx = 0f
    private var smoothedVy = 0f

    // Full scan: fills Config.world entities (terrain is merged by TileDetector in CaptureService).
    fun scan(frame: Bitmap, now: Long, canvas: Canvas?, ps: Float): World {
        val s = session ?: return World.EMPTY
        val name = inputName ?: return World.EMPTY
        return try {
            run(s, name, frame, now, canvas, ps)
        } catch (e: Throwable) {
            Config.detInfo = "RUN ERR: ${e.javaClass.simpleName} ${e.message}"
            World.EMPTY
        }
    }

    private fun run(session: OrtSession, name: String, frame: Bitmap, now: Long, canvas: Canvas?, ps: Float): World {
        val sw = frame.width
        val sh = frame.height
        if (sw < 8 || sh < 8) return World.EMPTY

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
                    return World.EMPTY
                }

                val end2end = channels == 9
                fun v(c: Int, a: Int): Float = if (chFirst) arr[c * anchors + a] else arr[a * channels + c]

                for (a in 0 until anchors) {
                    val classId: Int
                    val conf: Float
                    if (end2end) {
                        conf = v(4, a); classId = v(5, a).toInt()
                    } else {
                        var best = -1f; var bc = 0
                        for (k in 0 until nClasses) {
                            val sc = v(4 + k, a)
                            if (sc > maxCls[k]) maxCls[k] = sc
                            if (sc > best) { best = sc; bc = k }
                        }
                        conf = best; classId = bc
                    }
                    if (conf < 0.25f) continue
                    if (classId < 0 || classId >= nClasses) continue

                    val cx = v(0, a); val cy = v(1, a); val bw = v(2, a); val bh = v(3, a)
                    val x1 = (cx - bw / 2 - padX) / scale
                    val y1 = (cy - bh / 2 - padY) / scale
                    val x2 = (cx + bw / 2 - padX) / scale
                    val y2 = (cy + bh / 2 - padY) / scale

                    val gx = (x1 + x2) / 2f
                    val gy = (y1 + y2) / 2f
                    cands.add(Cand(x1, y1, x2, y2, conf, gx, gy, classId))
                }
            }
        }

        // greedy NMS per class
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
                boxPaint.color = when (k.cls) {
                    0 -> Color.CYAN
                    1 -> Color.GREEN
                    2 -> if (k.conf >= Config.detConf) Color.RED else Color.YELLOW
                    3 -> Color.GREEN
                    4 -> Color.MAGENTA
                    else -> Color.GRAY
                }
                canvas.drawRect(k.x1 * ps, k.y1 * ps, k.x2 * ps, k.y2 * ps, boxPaint)
                dotPaint.color = Color.MAGENTA
                canvas.drawCircle(k.gx * ps, k.gy * ps, 5f, dotPaint)
            }
        }

        val topM = sh * 0.08f
        val botM = sh * 0.80f
        val thr = Config.detConf

        fun boxes(cls: Int, minConf: Float): List<EBox> =
            kept.filter { it.cls == cls && it.conf >= minConf && it.gx > 0 && it.gy > 0 && it.gx < sw && it.gy < sh && it.gy > topM && it.gy < botM }
                .map { EBox(it.x1, it.y1, it.x2, it.y2, it.conf, it.cls) }

        val playerBox = boxes(0, thr * 0.8f).maxByOrNull { it.conf }
        val teammates = boxes(1, thr)
        val enemies = boxes(2, thr)
        val enemySpawnables = boxes(4, thr)

        if (playerBox != null) { nx0 = playerBox.cx; ny0 = playerBox.cy }

        // velocity of nearest enemy (for prediction / dodge)
        val nearestForVel = enemies.minByOrNull { hypot((it.cx - nx0).toDouble(), (it.cy - ny0).toDouble()) }
        if (nearestForVel != null) {
            val bx = nearestForVel.cx; val by = nearestForVel.cy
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
            smoothedVx = sx / hc; smoothedVy = sy / hc
        } else {
            hasPrev = false; hc = 0
            smoothedVx = 0f; smoothedVy = 0f
        }
        Config.enemyVx = smoothedVx
        Config.enemyVy = smoothedVy

        Config.detInfo = "k=${kept.size} p=${"%.2f".format(maxCls[0])} t=${"%.2f".format(maxCls[1])} e=${"%.2f".format(maxCls[2])} en=${enemies.size}"

        val prev = Config.world
        val world = World(
            w = sw, h = sh,
            player = playerBox,
            teammates = teammates,
            enemies = enemies,
            enemySpawnables = enemySpawnables,
            walls = prev.walls,
            bushes = prev.bushes,
            water = prev.water,
            gas = prev.gas
        )
        lastWorld = world
        return world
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
