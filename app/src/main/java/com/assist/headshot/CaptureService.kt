package com.assist.headshot

import android.app.*
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import java.nio.ByteBuffer
import kotlin.math.hypot

class CaptureService : Service() {

    private lateinit var projection: MediaProjection
    private lateinit var vd: VirtualDisplay
    private lateinit var reader: ImageReader
    private lateinit var overlay: OverlayView
    private lateinit var wm: WindowManager
    private lateinit var detector: Detector

    private val bg = HandlerThread("detect").apply { start() }
    private val handler = Handler(bg.looper)

    @Volatile private var running = false
    private var screenW = 0
    private var screenH = 0
    private val div = 2

    // ==== tuning lock kepala ====
    private val headThr = 0.55f          // ambang confidence kepala
    private val alpha = 0.4f             // smoothing
    private val graceMs = 300L           // tahan target terakhir selama ini
    private var lastSeenAt = 0L
    private var smoothTarget: Detection? = null

    // ==== counter rasio ====
    private var lockCount = 0
    private var missCount = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) return START_NOT_STICKY
        val code = intent.getIntExtra("code", 0)
        val data = intent.getParcelableExtra<Intent>("data") ?: return START_NOT_STICKY
        if (!running) start(code, data)
        return START_STICKY
    }

    private fun start(code: Int, data: Intent) {
        running = true
        val mgr = getSystemService(MediaProjectionManager::class.java)
        projection = mgr.getMediaProjection(code, data)

        val dm = DisplayMetrics()
        val disp = getSystemService(WindowManager::class.java).defaultDisplay
        @Suppress("DEPRECATION") disp.getRealMetrics(dm)
        screenW = dm.widthPixels
        screenH = dm.heightPixels
        val cw = screenW / div
        val ch = screenH / div

        reader = ImageReader.newInstance(cw, ch, PixelFormat.RGBA_8888, 2)
        vd = projection.createVirtualDisplay(
            "cap", cw, ch, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface, null, handler
        )

        detector = Detector(applicationContext)
        setupOverlay()
        startForegroundNotif()

        reader.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try { process(img) } finally { img.close() }
        }, handler)
    }

    private fun process(img: Image) {
        val plane = img.planes[0]
        val w = img.width
        val h = img.height
        val rowStride = plane.rowStride
        val buf = plane.buffer

        val padded = ByteBuffer.allocate(rowStride * h)
        padded.put(buf); padded.rewind()

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(padded)

        val dets = detector.detect(bmp)

        // ---- hanya kepala, tanpa fallback badan ----
        val heads = dets.filter { it.conf >= headThr }

        val target = heads.maxByOrNull { d ->
            val cx = d.x + d.w / 2
            val cy = d.y + d.h / 2
            val dist = hypot(cx - 0.5f, cy - 0.5f)
            d.conf * (1f - dist * 1.5f)
        }

        val now = System.currentTimeMillis()

        if (target != null) {
            lockCount++
            lastSeenAt = now
            smoothTarget = if (smoothTarget == null) target else {
                val p = smoothTarget!!
                Detection(
                    p.x + alpha * (target.x - p.x),
                    p.y + alpha * (target.y - p.y),
                    p.w + alpha * (target.w - p.w),
                    p.h + alpha * (target.h - p.h),
                    target.conf
                )
            }
        } else {
            missCount++
            // grace period: tahan target terakhir sebentar
            if (now - lastSeenAt > graceMs) {
                smoothTarget = null
            }
        }

        overlay.target = smoothTarget
        handler.post { overlay.invalidate() }

        // log rasio tiap 50 lock
        if ((lockCount + missCount) % 50 == 0 && lockCount > 0) {
            val ratio = lockCount.toFloat() / (lockCount + missCount)
            Log.d("HeadLock", "lock=$lockCount miss=$missCount ratio=$ratio")
        }
    }

    private fun setupOverlay() {
        wm = getSystemService(WindowManager::class.java)
        overlay = OverlayView(this)
        overlay.screenW = screenW
        overlay.screenH = screenH
        val lp = WindowManager.LayoutParams(
            screenW, screenH,
            if (Build.VERSION.SDK_INT >= 26)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        wm.addView(overlay, lp)
    }

    private fun startForegroundNotif() {
        val ch = "cap"
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(ch, "Capture", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val n = NotificationCompat.Builder(this, ch)
            .setContentTitle("HeadshotAssist")
            .setContentText("Lock kepala aktif")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .build()
        startForeground(1, n)
    }

    override fun onDestroy() {
        running = false
        try { vd.release() } catch (_: Throwable) {}
        try { reader.close() } catch (_: Throwable) {}
        try { projection.stop() } catch (_: Throwable) {}
        try { wm.removeView(overlay) } catch (_: Throwable) {}
        super.onDestroy()
    }
}