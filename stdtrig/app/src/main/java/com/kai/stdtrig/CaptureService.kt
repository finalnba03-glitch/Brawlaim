package com.kai.stdtrig

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast

class CaptureService : Service() {
    private var projection: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var bg: HandlerThread? = null
    private var prefs: SharedPreferences? = null
    private var engine: TriggerEngine? = null
    private val detector = Detector()
    private var wm: WindowManager? = null
    private var draw: DrawOverlay? = null
    private var panel: Panel? = null
    private var marker: TextView? = null
    private var markerLp: WindowManager.LayoutParams? = null
    private var mdx = 0f
    private var mdy = 0f
    private var frameCount = 0
    private var fpsT = 0L
    private var fps = 0
    private var sw = 0
    private var sh = 0

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WindowManager::class.java)
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        when (i?.action) {
            "stop" -> { cleanup(); stopSelf(); return START_NOT_STICKY }
            "start" -> start(i)
        }
        return START_NOT_STICKY
    }

    private fun start(i: Intent) {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "нет разрешения оверлея", Toast.LENGTH_LONG).show()
            stopSelf(); return
        }
        startForegroundNotif()
        val code = i.getIntExtra("code", 0)
        @Suppress("DEPRECATION")
        val data = i.getParcelableExtra("data") as Intent? ?: run { stopSelf(); return }
        prefs = getSharedPreferences("stdtrig", Context.MODE_PRIVATE)
        engine = TriggerEngine(prefs!!)
        screenSize()
        val mpm = getSystemService(MediaProjectionManager::class.java)
        projection = mpm.getMediaProjection(code, data)
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { cleanup(); stopSelf() }
        }, Handler(mainLooper))
        addOverlays()
        bg = HandlerThread("cap").also { it.start() }
        reader = ImageReader.newInstance(Detector.CW, Detector.CH, PixelFormat.RGBA_8888, 2)
        vd = projection?.createVirtualDisplay(
            "cap", Detector.CW, Detector.CH, resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader?.surface, null, null
        )
        reader?.setOnImageAvailableListener({ process() }, Handler(bg!!.looper))
        if (TriggerA11y.instance == null) Toast.makeText(this, "служба доступности выключена", Toast.LENGTH_LONG).show()
    }

    private fun screenSize(): Pair<Int, Int> {
        if (sw == 0) {
            val w = getSystemService(WindowManager::class.java)
            if (Build.VERSION.SDK_INT >= 30) {
                val b = w.currentWindowMetrics.bounds
                sw = b.width(); sh = b.height()
            } else {
                val d = DisplayMetrics()
                @Suppress("DEPRECATION")
                w.getDefaultDisplay().getRealMetrics(d)
                sw = d.widthPixels; sh = d.heightPixels
            }
        }
        return sw to sh
    }

    private fun addOverlays() {
        val d = DrawOverlay(this)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        wm?.addView(d, lp)
        draw = d

        val p = Panel(this)
        p.state = { (engine?.enabled ?: false) to (engine?.mode ?: 0) }
        p.onToggle = { engine?.let { it.enabled = !it.enabled; it.save() }; p.refresh() }
        p.onMode = { engine?.let { it.mode = (it.mode + 1) % 3; it.save() }; p.refresh() }
        p.onOffset = { delta -> engine?.adjustOff(sh, delta); p.refresh() }
        val plp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 24; y = 360 }
        p.attach(wm!!, plp)
        wm?.addView(p, plp)
        panel = p
        p.refresh()

        val m = TextView(this)
        val size = (72 * resources.displayMetrics.density).toInt()
        m.text = "◉"
        m.textSize = 30f
        m.gravity = Gravity.CENTER
        m.setTextColor(0xFFFF4444.toInt())
        m.setBackgroundColor(0x33000000)
        val mlp = WindowManager.LayoutParams(
            size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        val e = engine!!
        mlp.x = if (e.fireX >= 0f) (e.fireX - size / 2f).toInt() else (sw * 0.87f - size / 2f).toInt()
        mlp.y = if (e.fireY >= 0f) (e.fireY - size / 2f).toInt() else (sh * 0.87f - size / 2f).toInt()
        m.setOnTouchListener { _, ev ->
            val l = markerLp ?: return@setOnTouchListener false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { mdx = ev.rawX - l.x; mdy = ev.rawY - l.y; true }
                MotionEvent.ACTION_MOVE -> {
                    l.x = (ev.rawX - mdx).toInt(); l.y = (ev.rawY - mdy).toInt()
                    wm?.updateViewLayout(m, l); true
                }
                MotionEvent.ACTION_UP -> {
                    e.fireX = l.x + size / 2f
                    e.fireY = l.y + size / 2f
                    e.save(); true
                }
                else -> false
            }
        }
        wm?.addView(m, mlp)
        marker = m
        markerLp = mlp
    }

    private fun process() {
        val img = reader?.acquireLatestImage() ?: return
        try {
            val pl = img.planes[0]
            val blobs = detector.detect(pl.buffer, pl.rowStride)
            val e = engine ?: return
            val st = e.tick(blobs, sw, sh)
            if (st.fire) TriggerA11y.instance?.tap(e.fireX, e.fireY)
            if (st.aimDx != 0f || st.aimDy != 0f) {
                TriggerA11y.instance?.swipe(sw / 2f, sh / 2f, sw / 2f + st.aimDx, sh / 2f + st.aimDy, 60)
            }
            frameCount++
            val now = SystemClock.uptimeMillis()
            if (now - fpsT >= 1000) { fps = frameCount; frameCount = 0; fpsT = now }
            draw?.let { d ->
                d.post {
                    d.blobs = blobs
                    d.mode = e.mode
                    d.enabled = e.enabled
                    d.a11y = TriggerA11y.instance != null
                    d.fps = fps
                    d.headOff = e.currentOff(sh)
                    d.invalidate()
                }
            }
        } finally {
            img.close()
        }
    }

    private fun startForegroundNotif() {
        val ch = "s2t"
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(ch, "stdtrig", NotificationManager.IMPORTANCE_LOW))
        val n: Notification = Notification.Builder(this, ch)
            .setContentTitle("stdtrig")
            .setContentText("armed")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(1, n)
    }

    private fun cleanup() {
        try { draw?.let { wm?.removeView(it) } } catch (_: Throwable) {}
        try { panel?.let { wm?.removeView(it) } } catch (_: Throwable) {}
        try { marker?.let { wm?.removeView(it) } } catch (_: Throwable) {}
        draw = null; panel = null; marker = null
        try { vd?.release() } catch (_: Throwable) {}
        vd = null
        try { reader?.close() } catch (_: Throwable) {}
        reader = null
        try { projection?.stop() } catch (_: Throwable) {}
        projection = null
        bg?.quitSafely(); bg = null
        stopForeground(true)
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }
}
