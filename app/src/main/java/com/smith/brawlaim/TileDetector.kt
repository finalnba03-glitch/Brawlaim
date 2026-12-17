package com.smith.brawlaim

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Terrain segmentation via PylaAI tileDetector.onnx (CC BY-NC 4.0).
// Input: RGB float [1,3,480,832] in [0,1], letterbox pad 114/255.
// Output: class_ids uint8 [1,480,832] (+ confidence float).
class TileDetector(context: Context) {

    data class Terrain(
        val walls: List<EBox> = emptyList(),
        val bushes: List<EBox> = emptyList(),
        val water: List<EBox> = emptyList(),
        val gas: List<EBox> = emptyList()
    )

    private val env = OrtEnvironment.getEnvironment()
    private var session: OrtSession? = null
    private var inputName: String? = null
    private val inH = 480
    private val inW = 832

    // class id -> bucket; -1 = not a tile we track
    private val buckets = intArrayOf(
        -1, // 0 ground
        0,  // 1 wall
        1,  // 2 bush
        0,  // 3 rope_fence
        2,  // 4 water
        0,  // 5 out_of_bounds
        0,  // 6 indestructible_wall
        -1, // 7 jump_pad
        -1, // 8 teleport
        -1, // 9 heal_pad
        -1, // 10 speed
        -1, // 11 slow
        -1, // 12 damage
        0,  // 13 fragile
        3   // 14 gas
    )
    private val minConf = floatArrayOf(0.60f, 0.60f, 0.75f, 0.60f) // wall, bush, water, gas
    @Volatile var last: Terrain = Terrain()
    @Volatile var info = "..."

    init {
        try {
            val bytes = context.assets.open("tileDetector.onnx").readBytes()
            val opts = OrtSession.SessionOptions()
            opts.setIntraOpNumThreads(4)
            val s = env.createSession(bytes, opts)
            session = s
            inputName = s.inputNames.iterator().next()
            info = "tile loaded ${bytes.size / 1024}KB"
        } catch (e: Throwable) {
            info = "TILE LOAD ERR: ${e.javaClass.simpleName}"
        }
    }

    fun scan(frame: Bitmap): Terrain {
        val s = session ?: return Terrain()
        val name = inputName ?: return Terrain()
        try {
            return run(s, name, frame)
        } catch (e: Throwable) {
            info = "TILE RUN ERR: ${e.javaClass.simpleName} ${e.message}"
            return Terrain()
        }
    }

    private fun run(session: OrtSession, name: String, frame: Bitmap): Terrain {
        val sw = frame.width
        val sh = frame.height
        if (sw < 8 || sh < 8) return Terrain()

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
        val pad = 114f / 255f
        val input = FloatArray(3 * plane) { pad }
        var idx = 0
        for (y in 0 until newH) {
            val rowBase = (padY + y) * inW + padX
            for (x in 0 until newW) {
                val c = px[idx++]
                val r = ((c shr 16) and 0xFF) / 255f
                val g = ((c shr 8) and 0xFF) / 255f
                val b = (c and 0xFF) / 255f
                input[rowBase + x] = r
                input[plane + rowBase + x] = g
                input[2 * plane + rowBase + x] = b
            }
        }

        val shape = longArrayOf(1, 3, inH.toLong(), inW.toLong())
        var ids: IntArray? = null
        var conf: FloatArray? = null

        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape).use { tensor ->
            session.run(mapOf(name to tensor)).use { result ->
                var oId: OnnxTensor? = null
                var oCf: OnnxTensor? = null
                val all = ArrayList<Pair<String, OnnxTensor>>()
                for (entry in result) {
                    val t = entry.value as? OnnxTensor ?: continue
                    all.add(entry.key to t)
                }
                for ((k, t) in all) {
                    if (k.contains("class", true)) oId = t
                    if (k.contains("conf", true)) oCf = t
                }
                if (oId == null && all.isNotEmpty()) oId = all[0].second
                if (oCf == null && all.size > 1) oCf = all[1].second
                val idT = oId ?: return Terrain()
                val cfT = oCf ?: return Terrain()
                val byteBuf = idT.byteBuffer
                val floatBuf = cfT.floatBuffer
                if (byteBuf != null && floatBuf != null) {
                    val a = IntArray(byteBuf.remaining())
                    for (i in a.indices) a[i] = byteBuf.get(i).toInt() and 0xFF
                    ids = a
                    val f = FloatArray(floatBuf.remaining())
                    floatBuf.get(f)
                    conf = f
                }
                if (ids == null) {
                    val f0 = idT.floatBuffer
                    if (f0 != null) {
                        val a = IntArray(f0.remaining())
                        for (i in a.indices) a[i] = f0.get(i).toInt()
                        ids = a
                    }
                }
                if (conf == null) {
                    val f1 = cfT.floatBuffer
                    if (f1 != null) {
                        val f = FloatArray(f1.remaining())
                        f1.get(f)
                        conf = f
                    }
                }
            }
        }

        val idArr = ids ?: return Terrain()
        val cfArr = conf ?: return Terrain()

        val cells = intArrayOf(0, 0, 0, 0)
        val out = ArrayList<MutableList<EBox>>()
        repeat(4) { out.add(ArrayList()) }

        val stepY = max(2, (54.0 * newH / 1080.0).toInt())
        val stepX = stepY
        val total = stepX * stepY

        var y0 = 0
        while (y0 < newH) {
            val yEnd = min(newH, y0 + stepY)
            var x0 = 0
            while (x0 < newW) {
                val xEnd = min(newW, x0 + stepX)
                cells.fill(0)
                for (yy in y0 until yEnd) {
                    val base = (padY + yy) * inW
                    for (xx in x0 until xEnd) {
                        val p = base + padX + xx
                        val cid = idArr[p]
                        if (cid < 0 || cid >= buckets.size) continue
                        val b = buckets[cid]
                        if (b < 0) continue
                        if (cfArr[p] < minConf[b]) continue
                        cells[b]++
                    }
                }
                for (b in 0 until 4) {
                    // require the bucket to dominate the cell
                    val cnt = cells[b]
                    val others = total - cnt
                    if (cnt * 4 >= total && cnt > others) {
                        val fx1 = (x0 - padX) / scale
                        val fy1 = (y0 - padY) / scale
                        val fx2 = (xEnd - padX) / scale
                        val fy2 = (yEnd - padY) / scale
                        if (fx2 > 0 && fy2 > 0 && fx1 < sw && fy1 < sh) {
                            out[b].add(EBox(max(0f, fx1), max(0f, fy1), min(sw.toFloat(), fx2), min(sh.toFloat(), fy2), 1f, b))
                        }
                    }
                }
                x0 += stepX
            }
            y0 += stepY
        }

        val t = Terrain(out[0], out[1], out[2], out[3])
        last = t
        info = "tiles w=${t.walls.size} b=${t.bushes.size} wa=${t.water.size}"
        return t
    }
}
