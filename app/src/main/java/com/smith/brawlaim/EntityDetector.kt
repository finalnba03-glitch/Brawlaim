package com.smith.brawlaim

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import java.nio.FloatBuffer
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

// Enemy detection via PylaAI's open model (CC BY-NC 4.0): mainInGameModel.onnx.
// Classes: 0 player, 1 teammate, 2 enemy, ... ; pose with a "ground" keypoint.
class EntityDetector(context: Context) {

    data class Target(val x: Float, val y: Float, val vx: Float, val vy: Float)

    private val env = OrtEnvironment.getEnvironment()
    private var session: OrtSession? = null
    private var inputName: String? = null
    private val inH = 384
    private val inW = 640
    private val nClasses = 6
    private val enemyClass = 2
    private var reportedShape = false

    private var hasPrev = false
    private var prevX = 0f
    private var prevY = 0f
    private var prevTime = 0L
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

    fun detect(frame: Bitmap, now: Long): Target? {
        val s = session ?: return null
        val name = inputName ?: return null
        try {
            return run(s, name, frame, now)
        } catch (e: Throwable) {
            Config.detInfo = "RUN ERR: ${e.javaClass.simpleName} ${e.message}"
            return null
        }
    }

    private fun run(session: OrtSession, name: String, frame: Bitmap, now: Long): Target? {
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
        for (y in 0 until newH) {
            val rowBase = (padY + y) * inW + padX
            for (x in 0 until newW) {
                val c = px[idx++]
                input[rowBase + x] = ((c shr 16) and 0xFF) / 255f
                input[plane + rowBase + x] = ((c shr 8) and 0xFF) / 255f
                input[2 * plane + rowBase + x] = (c and 0xFF) / 255f
            }
        }

        val shape = longArrayOf(1, 3, inH.toLong(), inW.toLong())
        var bestD = Float.MAX_VALUE
        var bx = 0f
        var by = 0f
        var found = false
        var nEnemy = 0
        var maxConf = 0f

        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape).use { tensor ->
            session.run(mapOf(name to tensor)).use { result ->
                val out = result.get(0) as OnnxTensor
                val dims = out.info.shape
                val fb = out.floatBuffer
                val total = fb.remaining()
                val arr = FloatArray(total)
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

                if (!reportedShape) {
                    Config.detInfo = "out=${dims.joinToString(",")} ch=$channels a=$anchors"
                    reportedShape = true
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
                            if (sc > best) { best = sc; bc = k }
                        }
                        conf = best; classId = bc; kpBase = 4 + nClasses
                    }
                    if (classId == enemyClass) {
                        nEnemy++
                        if (conf > maxConf) maxConf = conf
                    }
                    if (classId != enemyClass) continue
                    if (conf < Config.detConf) continue

                    val kpx = if (channels >= kpBase + 3) v(kpBase, a) else Float.NaN
                    val kpy = if (channels >= kpBase + 3) v(kpBase + 1, a) else Float.NaN
                    val kpConf = if (channels >= kpBase + 3) v(kpBase + 2, a) else 0f

                    var mx: Float
                    var my: Float
                    if (!kpx.isNaN() && kpConf >= 0.2f) {
                        mx = kpx; my = kpy
                    } else {
                        mx = v(0, a); my = v(1, a) + v(3, a) / 2f
                    }

                    val fx = (mx - padX) / scale
                    val fy = (my - padY) / scale
                    if (fx < 0 || fy < 0 || fx > sw || fy > sh) continue

                    val dist = hypot((fx - Config.attackBtnX).toDouble(), (fy - Config.attackBtnY).toDouble()).toFloat()
                    if (dist < bestD) { bestD = dist; bx = fx; by = fy; found = true }
                }
            }
        }

        Config.detInfo = "enemies=$nEnemy maxConf=${"%.2f".format(maxConf)}"

        if (!found) { hasPrev = false; hc = 0; return null }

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

        val dist = hypot((bx - Config.attackBtnX).toDouble(), (by - Config.attackBtnY).toDouble()).toFloat()
        val flight = dist / Config.bulletSpeed.coerceAtLeast(1f) + Config.latencyMs / 1000f
        return Target(bx + vx * flight, by + vy * flight, vx, vy)
    }
}
