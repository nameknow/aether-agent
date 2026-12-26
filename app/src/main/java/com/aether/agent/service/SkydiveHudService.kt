package com.aether.agent.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * On-demand Skydive-style Visual HUD Overlay.
 * Draws animated tap-target rings, directional arrows (for swipes & Faz 3 chess coach),
 * and a floating Dynamic Pill with an instant 1-tap Kill Switch.
 */
class SkydiveHudService : Service() {

    private lateinit var windowManager: WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var canvasView: HudCanvasView? = null
    private var pillContainer: LinearLayout? = null
    private var statusTextView: TextView? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        instance = this
        attachOverlayViews()
    }

    override fun onDestroy() {
        detachOverlayViews()
        instance = null
        super.onDestroy()
    }

    private fun attachOverlayViews() {
        if (!Settings.canDrawOverlays(this)) return

        // 1. Full-screen pass-through visual canvas (rings & arrows)
        val drawView = HudCanvasView(this)
        val canvasParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        runCatching {
            windowManager.addView(drawView, canvasParams)
            canvasView = drawView
        }

        // 2. Top-center Dynamic Pill + Kill Switch
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(32, 18, 22, 18)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE1C1B18"))
                cornerRadius = 999f
                setStroke(2, Color.parseColor("#44D97757"))
            }
        }

        val statusTv = TextView(this).apply {
            text = "Aether hazır"
            setTextColor(Color.parseColor("#FAF9F5"))
            textSize = 13f
            maxLines = 1
        }

        val stopBtn = TextView(this).apply {
            text = "DURDUR"
            setTextColor(Color.WHITE)
            textSize = 11f
            setPadding(24, 10, 24, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#D97757"))
                cornerRadius = 999f
            }
            setOnClickListener {
                onKillSwitchPressed?.invoke()
                stopSelf()
            }
        }

        pill.addView(statusTv)
        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(24, 1)
        }
        pill.addView(spacer)
        pill.addView(stopBtn)

        val pillParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 96
        }

        runCatching {
            windowManager.addView(pill, pillParams)
            pillContainer = pill
            statusTextView = statusTv
        }
    }

    private fun detachOverlayViews() {
        canvasView?.let { runCatching { windowManager.removeView(it) } }
        pillContainer?.let { runCatching { windowManager.removeView(it) } }
        canvasView = null
        pillContainer = null
        statusTextView = null
    }

    fun showStatus(text: String) {
        mainHandler.post {
            statusTextView?.text = text.take(44)
        }
    }

    fun highlightTap(x: Int, y: Int, statusText: String) {
        mainHandler.post {
            statusTextView?.text = statusText.take(44)
            canvasView?.showTapRing(x.toFloat(), y.toFloat())
            mainHandler.postDelayed({ canvasView?.clearVisuals() }, 700L)
        }
    }

    fun showArrow(fromX: Float, fromY: Float, toX: Float, toY: Float, label: String = "") {
        mainHandler.post {
            if (label.isNotBlank()) statusTextView?.text = label.take(44)
            canvasView?.showArrow(fromX, fromY, toX, toY)
        }
    }

    private class HudCanvasView(context: Context) : View(context) {
        private var tapX: Float? = null
        private var tapY: Float? = null
        private var arrow: FloatArray? = null

        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D97757")
            style = Paint.Style.STROKE
            strokeWidth = 8f
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#33D97757")
            style = Paint.Style.FILL
        }
        private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E28769")
            style = Paint.Style.STROKE
            strokeWidth = 10f
            strokeCap = Paint.Cap.ROUND
        }

        fun showTapRing(x: Float, y: Float) {
            tapX = x
            tapY = y
            arrow = null
            invalidate()
        }

        fun showArrow(fx: Float, fy: Float, tx: Float, ty: Float) {
            tapX = null
            tapY = null
            arrow = floatArrayOf(fx, fy, tx, ty)
            invalidate()
        }

        fun clearVisuals() {
            tapX = null
            tapY = null
            arrow = null
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = tapX
            val cy = tapY
            if (cx != null && cy != null) {
                canvas.drawCircle(cx, cy, 42f, fillPaint)
                canvas.drawCircle(cx, cy, 42f, ringPaint)
                canvas.drawCircle(cx, cy, 10f, ringPaint)
            }
            val a = arrow
            if (a != null) {
                canvas.drawLine(a[0], a[1], a[2], a[3], arrowPaint)
                canvas.drawCircle(a[2], a[3], 18f, fillPaint)
                canvas.drawCircle(a[2], a[3], 18f, ringPaint)
            }
        }
    }

    companion object {
        @Volatile
        var instance: SkydiveHudService? = null
            private set

        @Volatile
        var onKillSwitchPressed: (() -> Unit)? = null

        fun startIfPermitted(context: Context) {
            if (Settings.canDrawOverlays(context)) {
                context.startService(Intent(context, SkydiveHudService::class.java))
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SkydiveHudService::class.java))
        }
    }
}
