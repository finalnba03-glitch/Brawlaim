package com.kai.stdtrig

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

class DrawOverlay(c: Context) : View(c) {
    var blobs: List<Detector.Blob> = emptyList()
    var mode = 1
    var enabled = false
    var a11y = false
    var fps = 0
    var headOff = 0f

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = 30f
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 2f || h < 2f) return
        val cx = w / 2f
        val cy = h / 2f
        p.color = if (enabled) 0xFF33FF66.toInt() else 0xFF888888.toInt()
        when (mode) {
            0 -> canvas.drawRect(cx - w * 0.028f, cy - 40f, cx + w * 0.028f, cy + h * 0.10f, p)
            1 -> canvas.drawCircle(cx, cy, w * 0.013f, p)
            2 -> { canvas.drawCircle(cx, cy, w * 0.10f, p); canvas.drawCircle(cx, cy, w * 0.013f, p) }
        }
        val sx = w / Detector.CW
        val sy = h / Detector.CH
        p.color = 0xFFFF3333.toInt()
        for (b in blobs) {
            val bx = b.cx * sx
            val by = b.cy * sy
            canvas.drawRect(bx - b.bw * sx / 2f, by - b.bh * sy / 2f, bx + b.bw * sx / 2f, by + b.bh * sy / 2f, p)
            canvas.drawCircle(bx, by + headOff, 6f, p)
        }
        t.color = 0xFFFFFFFF.toInt()
        val nm = when (mode) { 0 -> "BODY"; 1 -> "HEAD"; else -> "AIM+TR" }
        canvas.drawText(
            "${if (enabled) "ON" else "off"}  $nm  fps:$fps  tags:${blobs.size}  a11y:${if (a11y) "ok" else "OFF"}",
            28f, 44f, t
        )
    }
}

class Panel(c: Context) : LinearLayout(c) {
    var onToggle: (() -> Unit)? = null
    var onMode: (() -> Unit)? = null
    var onOffset: ((Float) -> Unit)? = null
    var state: () -> Pair<Boolean, Int> = { false to 1 }

    private lateinit var tOn: TextView
    private lateinit var tMode: TextView
    private var wm: WindowManager? = null
    private var lp: WindowManager.LayoutParams? = null
    private var dx0 = 0f
    private var dy0 = 0f

    init {
        orientation = VERTICAL
        setBackgroundColor(0xAA000000.toInt())
        setPadding(12, 8, 12, 12)
        val head = TextView(context).apply {
            text = "▚ stdtrig"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(8, 10, 8, 10)
            setOnTouchListener { _, e ->
                val p = lp ?: return@setOnTouchListener false
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { dx0 = e.rawX - p.x; dy0 = e.rawY - p.y; true }
                    MotionEvent.ACTION_MOVE -> {
                        p.x = (e.rawX - dx0).toInt(); p.y = (e.rawY - dy0).toInt()
                        wm?.updateViewLayout(this@Panel, p); true
                    }
                    else -> false
                }
            }
        }
        tOn = item("START") { onToggle?.invoke(); refresh() }
        tMode = item("M: HEAD") { onMode?.invoke(); refresh() }
        val offM = item("OFF -") { onOffset?.invoke(-8f); refresh() }
        val offP = item("OFF +") { onOffset?.invoke(8f); refresh() }
        addView(head)
        addView(tOn)
        addView(tMode)
        addView(offM)
        addView(offP)
        refresh()
    }

    fun attach(wm: WindowManager, p: WindowManager.LayoutParams) { this.wm = wm; this.lp = p }

    fun refresh() {
        val (en, mo) = state()
        val names = arrayOf("BODY", "HEAD", "AIM+TR")
        tOn.text = if (en) "STOP" else "START"
        tMode.text = "M: " + names[mo % 3]
    }

    private fun item(s: String, click: () -> Unit): TextView = TextView(context).apply {
        text = s
        textSize = 15f
        setTextColor(0xFFFFFFFF.toInt())
        setPadding(20, 16, 20, 16)
        isClickable = true
        setOnClickListener { click() }
    }
}
