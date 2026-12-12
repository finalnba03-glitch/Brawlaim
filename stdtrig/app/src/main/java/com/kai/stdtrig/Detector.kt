package com.kai.stdtrig

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max

class Detector {
    data class Blob(val cx: Float, val cy: Float, val bw: Int, val bh: Int, val n: Int)

    fun detect(buf: ByteBuffer, rowStride: Int): List<Blob> {
        val gw = CW / CELL + 1
        val gh = CH / CELL + 1
        val cnt = IntArray(gw * gh)
        val sx = FloatArray(gw * gh)
        val sy = FloatArray(gw * gh)
        val mx = IntArray(gw * gh) { Int.MAX_VALUE }
        val mxx = IntArray(gw * gh) { Int.MIN_VALUE }
        val my = IntArray(gw * gh) { Int.MAX_VALUE }
        val myy = IntArray(gw * gh) { Int.MIN_VALUE }

        var y = 0
        while (y < CH) {
            val row = y * rowStride
            var x = 0
            while (x < CW) {
                val o = row + x * 4
                if (isRed(buf.get(o), buf.get(o + 1), buf.get(o + 2))) {
                    val c = (y / CELL) * gw + x / CELL
                    cnt[c]++
                    sx[c] = sx[c] + x.toFloat()
                    sy[c] = sy[c] + y.toFloat()
                    if (x < mx[c]) mx[c] = x
                    if (x > mxx[c]) mxx[c] = x
                    if (y < my[c]) my[c] = y
                    if (y > myy[c]) myy[c] = y
                }
                x += STEP
            }
            y += STEP
        }

        val seen = BooleanArray(gw * gh)
        val stack = IntArray(gw * gh)
        val raw = ArrayList<Blob>()
        for (start in 0 until gw * gh) {
            if (seen[start] || cnt[start] == 0) continue
            var sp = 0
            stack[sp++] = start
            seen[start] = true
            var t = 0
            var ax = 0f
            var ay = 0f
            var x0 = Int.MAX_VALUE
            var x1 = Int.MIN_VALUE
            var y0 = Int.MAX_VALUE
            var y1 = Int.MIN_VALUE
            while (sp > 0) {
                val c = stack[--sp]
                t += cnt[c]
                ax += sx[c]
                ay += sy[c]
                if (mx[c] < x0) x0 = mx[c]
                if (mxx[c] > x1) x1 = mxx[c]
                if (my[c] < y0) y0 = my[c]
                if (myy[c] > y1) y1 = myy[c]
                val cx = c % gw
                val cy = c / gw
                fun push(nx: Int, ny: Int) {
                    if (nx in 0 until gw && ny in 0 until gh) {
                        val j = ny * gw + nx
                        if (!seen[j] && cnt[j] > 0) { seen[j] = true; stack[sp++] = j }
                    }
                }
                push(cx - 1, cy); push(cx + 1, cy); push(cx, cy - 1); push(cx, cy + 1)
            }
            if (t < MIN_PIXELS) continue
            val w = x1 - x0 + 1
            val h = y1 - y0 + 1
            if (w < 6 || w > 130 || h < 2 || h > 18) continue
            if (w.toFloat() / h < 1.4f) continue
            val bl = Blob(ax / t, ay / t, w, h, t)
            if (bl.cx < CW * 0.04f || bl.cx > CW * 0.85f || bl.cy < CH * 0.12f || bl.cy > CH * 0.94f) continue
            raw.add(bl)
        }
        return merge(raw)
    }

    private fun merge(inp: MutableList<Blob>): List<Blob> {
        val out = ArrayList<Blob>()
        for (b in inp) {
            var hit = -1
            for (i in out.indices) {
                val g = out[i]
                if (abs(g.cy - b.cy) <= maxOf(g.bh, b.bh).toFloat() &&
                    abs(g.cx - b.cx) <= (g.bw + b.bw) / 2f + 24f) { hit = i; break }
            }
            if (hit >= 0) {
                val g = out[hit]
                val n = g.n + b.n
                out[hit] = Blob(
                    (g.cx * g.n + b.cx * b.n) / n,
                    (g.cy * g.n + b.cy * b.n) / n,
                    maxOf(g.bw, b.bw), maxOf(g.bh, b.bh), n
                )
            } else out.add(b)
        }
        return out
    }

    private fun isRed(r0: Byte, g0: Byte, b0: Byte): Boolean {
        val r = r0.toInt() and 255
        val g = g0.toInt() and 255
        val b = b0.toInt() and 255
        val mx = maxOf(r, g, b)
        val mn = minOf(r, g, b)
        if (mx < 90 || mn == mx) return false
        val s = (mx - mn).toFloat() / mx
        if (s < 0.5f) return false
        val d = (mx - mn).toFloat()
        val h = when (mx) {
            r -> 60f * ((g - b) / d)
            g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }
        val hh = (h + 360f) % 360f
        return hh < 25f || hh > 335f
    }

    companion object {
        const val CW = 480
        const val CH = 270
        private const val CELL = 6
        private const val STEP = 2
        private const val MIN_PIXELS = 10
    }
}
