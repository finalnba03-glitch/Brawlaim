package com.smith.brawlaim

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread

class CaptureService : Service() {

    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private val detector by lazy { EntityDetector(applicationContext) }
    private var lastFire = 0L
    private var lastDrive = 0L

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotif()
        val resCode = intent?.getIntExtra("code", 0) ?: 0
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>("data") ?: return START_NOT_STICKY
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mgr.getMediaProjection(resCode, data)
        try {
            startCapture()
        } catch (t: Throwable) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    private fun startCapture() {
        thread = HandlerThread("capture").also { it.start() }
        handler = Handler(thread!!.looper)

        val m = resources.displayMetrics
        val w = m.widthPixels
        val h = m.heightPixels

        // Android 14+ requires a registered callback before createVirtualDisplay.
        projection!!.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                display?.release()
                display = null
            }
        }, handler)

        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        display = projection!!.createVirtualDisplay(
            "brawlaim", w, h, m.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader!!.surface, null, handler
        )

        reader!!.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                if (!Config.enabled) return@setOnImageAvailableListener
                val frame = toBitmap(img)
                var canvas: Canvas? = null
                var ps = 1f
                if (Config.previewOn) {
                    val pw = (frame.width / 4).coerceAtLeast(1)
                    val ph = (frame.height / 4).coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
                    val c = Canvas(bmp)
                    c.drawBitmap(frame, null, Rect(0, 0, pw, ph), null)
                    canvas = c
                    ps = pw.toFloat() / frame.width
                    Config.previewBmp = bmp
                }
                val now = System.currentTimeMillis()
                val t = detector.detect(frame, now, canvas, ps)
                frame.recycle()
                if (t != null) {
                    Config.lastTx = t.x
                    Config.lastTy = t.y
                    Config.lastFound = true
                } else {
                    Config.lastFound = false
                }

                // Pyla-style autofarm/dodge/aim: one gesture per tick (move stroke + optional fire stroke).
                if (Config.enabled && Config.mode != Config.MODE_OFF) {
                    val mv = Brain.movement()
                    val mvx = mv?.get(0) ?: 0f
                    val mvy = mv?.get(1) ?: 0f
                    val wantFire = Config.modeAim() && Config.autoFire && t != null && Config.lastFound
                    if (now - lastDrive >= Config.moveIntervalMs || wantFire) {
                        lastDrive = now
                        val fireNow = wantFire && now - lastFire >= Config.fireIntervalMs
                        if (fireNow) lastFire = now
                        AimAccessibilityService.instance?.drive(
                            mvx, mvy, fireNow,
                            Config.lastTx - Config.attackBtnX, Config.lastTy - Config.attackBtnY
                        )
                    }
                }
            } catch (_: Exception) {
            } finally {
                img.close()
            }
        }, handler)
    }

    private fun toBitmap(img: android.media.Image): Bitmap {
        val plane = img.planes[0]
        val rowPadding = plane.rowStride - plane.pixelStride * img.width
        val paddedWidth = img.width + rowPadding / plane.pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, img.height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(plane.buffer)
        val cropped = Bitmap.createBitmap(padded, 0, 0, img.width, img.height)
        padded.recycle()
        return cropped
    }

    private fun startForegroundNotif() {
        val ch = "brawlaim"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(NotificationChannel(ch, "BrawlAim", NotificationManager.IMPORTANCE_LOW))
        }
        startForeground(1, Notification.Builder(this, ch)
            .setContentTitle("BrawlAim running")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build())
    }

    override fun onDestroy() {
        display?.release()
        reader?.close()
        thread?.quitSafely()
        projection?.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null
}
