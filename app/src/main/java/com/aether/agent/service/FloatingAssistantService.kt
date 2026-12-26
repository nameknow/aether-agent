package com.aether.agent.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.aether.agent.MainActivity
import com.aether.agent.runtime.AetherRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Gemini-style Floating Bottom Assistant Sheet + Draggable Minimized Pill.
 * Lets the user summon Aether directly over Chrome, Manga sites, Chess, or Home screen
 * without leaving the active app, with seamless "Uygulamada devam et" handoff.
 */
class FloatingAssistantService : Service() {

    private lateinit var windowManager: WindowManager
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var rootView: View? = null
    private var isExpanded = true

    private var responseScroll: ScrollView? = null
    private var responseText: TextView? = null
    private var inputField: EditText? = null
    private var actionButton: TextView? = null
    private var voiceHelper: FreeVoiceHelper? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AetherRuntime.init(this)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        startForegroundSafe()
        AetherRuntime.setOverlayActive(true)
        voiceHelper = FreeVoiceHelper(
            context = this,
            onResult = { spoken -> inputField?.setText(spoken) },
            onStateChange = {}
        )
        showExpandedSheet()
        observeRuntime()
    }

    override fun onDestroy() {
        voiceHelper?.stopListening()
        removeCurrentView()
        AetherRuntime.setOverlayActive(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startForegroundSafe() {
        val channelId = "aether_overlay_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(channelId, "Aether Yüzen Asistan", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
            .setContentTitle("Aether Yüzen Asistan Aktif")
            .setContentText("Herhangi bir uygulamanın üzerinden komut verebilirsin.")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()

        runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        }
    }

    private fun observeRuntime() {
        serviceScope.launch {
            AetherRuntime.state.collectLatest { st ->
                val summary = st.lastAssistantSummary
                responseText?.text = summary
                responseScroll?.visibility = if (summary.isNotBlank()) View.VISIBLE else View.GONE
                actionButton?.text = if (st.isRunning) "■" else "↑"
            }
        }
    }

    private fun showExpandedSheet() {
        if (!Settings.canDrawOverlays(this)) return
        removeCurrentView()
        isExpanded = true

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 20, 28, 24)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F51A1917"))
                cornerRadii = floatArrayOf(48f, 48f, 48f, 48f, 0f, 0f, 0f, 0f)
                setStroke(2, Color.parseColor("#383530"))
            }
        }

        // Top action pills row ("Uygulamada devam et" + "Küçült" + "Kapat")
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 14)
        }

        val openAppBtn = pillButton("Uygulamada devam et", "#2B2925", "#F2EFE9") {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            startActivity(intent)
            showMinimizedBubble()
        }

        val minimizeBtn = pillButton("Küçült", "#2B2925", "#D6D1C7") {
            showMinimizedBubble()
        }

        val closeBtn = pillButton("×", "#3A2520", "#E28769") {
            stopSelf()
        }

        topRow.addView(openAppBtn)
        topRow.addView(spacer(14))
        topRow.addView(minimizeBtn)
        topRow.addView(spacer(14))
        topRow.addView(closeBtn)
        container.addView(topRow)

        // Scrollable mini response card
        val respTv = TextView(this).apply {
            text = AetherRuntime.state.value.lastAssistantSummary
            setTextColor(Color.parseColor("#F2EFE9"))
            textSize = 14f
            setLineSpacing(4f, 1.15f)
            setPadding(24, 18, 24, 18)
        }
        val scroll = ScrollView(this).apply {
            visibility = if (respTv.text.isNotBlank()) View.VISIBLE else View.GONE
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#23221F"))
                cornerRadius = 32f
                setStroke(2, Color.parseColor("#35332E"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = 16
            }
            addView(respTv)
        }
        responseText = respTv
        responseScroll = scroll
        container.addView(scroll)

        // Gemini-style bottom composer bar
        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(20, 10, 14, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#23221F"))
                cornerRadius = 999f
                setStroke(2, Color.parseColor("#44D97757"))
            }
        }

        val edit = EditText(this).apply {
            hint = "Aether'a sorun..."
            setHintTextColor(Color.parseColor("#8C877E"))
            setTextColor(Color.parseColor("#FAF9F5"))
            textSize = 15f
            background = null
            maxLines = 3
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    triggerSend()
                    true
                } else false
            }
        }
        inputField = edit

        val micBtn = TextView(this).apply {
            text = "🎤"
            textSize = 16f
            setPadding(16, 12, 16, 12)
            setOnClickListener { voiceHelper?.startListening() }
        }

        val sendBtn = TextView(this).apply {
            text = if (AetherRuntime.state.value.isRunning) "■" else "↑"
            setTextColor(Color.WHITE)
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(24, 12, 24, 12)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#D97757"))
                cornerRadius = 999f
            }
            setOnClickListener {
                if (AetherRuntime.state.value.isRunning) {
                    AetherRuntime.stopExecution()
                } else {
                    triggerSend()
                }
            }
        }
        actionButton = sendBtn

        composer.addView(edit)
        composer.addView(micBtn)
        composer.addView(spacer(8))
        composer.addView(sendBtn)
        container.addView(composer)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

        runCatching {
            windowManager.addView(container, params)
            rootView = container
        }
    }

    private fun triggerSend() {
        val prompt = inputField?.text?.toString()?.trim().orEmpty()
        if (prompt.isEmpty()) return
        inputField?.setText("")
        AetherRuntime.sendPrompt(prompt)
    }

    private fun showMinimizedBubble() {
        if (!Settings.canDrawOverlays(this)) return
        removeCurrentView()
        isExpanded = false

        val bubble = TextView(this).apply {
            text = "✦ Aether"
            setTextColor(Color.parseColor("#FAF9F5"))
            textSize = 13f
            setPadding(30, 18, 30, 18)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE1C1B18"))
                cornerRadius = 999f
                setStroke(3, Color.parseColor("#D97757"))
            }
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            x = 28
            y = 180
        }

        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        bubble.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX - (event.rawX - touchX).toInt()
                    params.y = startY - (event.rawY - touchY).toInt()
                    runCatching { windowManager.updateViewLayout(bubble, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (abs(event.rawX - touchX) < 16 && abs(event.rawY - touchY) < 16) {
                        showExpandedSheet()
                    }
                    true
                }
                else -> false
            }
        }

        runCatching {
            windowManager.addView(bubble, params)
            rootView = bubble
        }
    }

    private fun pillButton(label: String, bgHex: String, textHex: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            setTextColor(Color.parseColor(textHex))
            textSize = 12f
            setPadding(24, 12, 24, 12)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = 999f
            }
            setOnClickListener { onClick() }
        }

    private fun spacer(widthPx: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(widthPx, 1)
    }

    private fun removeCurrentView() {
        rootView?.let { runCatching { windowManager.removeView(it) } }
        rootView = null
        responseScroll = null
        responseText = null
        inputField = null
        actionButton = null
    }

    companion object {
        private const val NOTIF_ID = 4201

        fun start(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, FloatingAssistantService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingAssistantService::class.java))
        }
    }
}
