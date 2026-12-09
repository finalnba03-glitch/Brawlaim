package com.smith.brawlaim

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.IBinder
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.ToggleButton

class OverlayService : Service() {

    private lateinit var wm: WindowManager
    private var root: View? = null
    private var lp: WindowManager.LayoutParams? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager

        lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 20
            y = 180
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xCC000000.toInt())
            setPadding(28, 28, 28, 28)
        }

        val toggle = ToggleButton(this).apply {
            textOn = "ON"
            textOff = "OFF"
            isChecked = Config.enabled
            setOnCheckedChangeListener { _, v -> Config.enabled = v }
        }
        box.addView(toggle)

        fun slider(label: String, init: Float, min: Float, max: Float, set: (Float) -> Unit) {
            box.addView(TextView(this).apply {
                text = label
                setTextColor(Color.WHITE)
            })
            box.addView(SeekBar(this).apply {
                this.max = 1000
                progress = (((init - min) / (max - min)).coerceIn(0f, 1f) * 1000).toInt()
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) =
                        set(min + (max - min) * p / 1000f)
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {}
                })
            })
        }

        slider("lead", Config.leadFactor, 0f, 0.5f) { Config.leadFactor = it }
        slider("fire ms", Config.fireIntervalMs.toFloat(), 80f, 600f) { Config.fireIntervalMs = it.toLong() }
        slider("drag radius", Config.dragRadius, 100f, 700f) { Config.dragRadius = it }
        slider("red R", Config.redR.toFloat(), 90f, 240f) { Config.redR = it.toInt() }
        slider("red G max", Config.redGMax.toFloat(), 40f, 200f) { Config.redGMax = it.toInt() }
        slider("min bar px", Config.minBarPx.toFloat(), 8f, 120f) { Config.minBarPx = it.toInt() }

        box.addView(Button(this).apply {
            text = "set attack = 86%/82%"
            setOnClickListener {
                val dm = resources.displayMetrics
                Config.attackBtnX = dm.widthPixels * 0.86f
                Config.attackBtnY = dm.heightPixels * 0.82f
            }
        })

        root = box
        wm.addView(box, lp)
    }

    override fun onDestroy() {
        root?.let { runCatching { wm.removeViewImmediate(it) } }
        root = null
        super.onDestroy()
    }
}
