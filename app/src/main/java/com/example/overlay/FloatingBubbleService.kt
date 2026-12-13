package com.example.overlay

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.live.AppSettingsStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

private const val CHANNEL_ID = "musaedi_floating_bubble"
private const val NOTIFICATION_ID = 4402
private const val LONG_PRESS_TIMEOUT_MS = 550L

object TapConfirmationBridge {
    @Volatile
    private var pendingDecision: CompletableDeferred<Boolean>? = null

    suspend fun requestConfirmation(context: Context, label: String): Boolean {
        if (!Settings.canDrawOverlays(context)) return false
        val deferred = CompletableDeferred<Boolean>()
        pendingDecision?.complete(false)
        pendingDecision = deferred

        try {
            val intent = Intent(context, FloatingBubbleService::class.java).apply {
                action = FloatingBubbleService.ACTION_SHOW_TAP_CONFIRMATION
                putExtra(FloatingBubbleService.EXTRA_TAP_LABEL, label)
            }
            ContextCompat.startForegroundService(context, intent)
        } catch (_: Exception) {
            if (pendingDecision === deferred) {
                pendingDecision = null
            }
            return false
        }

        val approved = withTimeoutOrNull(30_000L) {
            deferred.await()
        } ?: false

        if (pendingDecision === deferred) {
            pendingDecision = null
        }
        return approved
    }

    fun submitDecision(approved: Boolean) {
        pendingDecision?.complete(approved)
        pendingDecision = null
    }
}

class FloatingBubbleService : Service() {

    private var windowManager: WindowManager? = null
    private var bubbleView: View? = null
    private var confirmationView: View? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || !Settings.canDrawOverlays(this)) {
            TapConfirmationBridge.submitDecision(false)
            stopBubbleAndSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val bubbleEnabled = AppSettingsStore(this).isFloatingBubbleEnabled()
        if (bubbleEnabled && bubbleView == null) {
            showBubble()
        } else if (!bubbleEnabled && bubbleView != null) {
            removeBubble()
        }

        if (intent?.action == ACTION_SHOW_TAP_CONFIRMATION) {
            val label = intent.getStringExtra(EXTRA_TAP_LABEL).orEmpty().trim()
            if (label.isNotEmpty()) {
                showTapConfirmationOverlay(label)
            } else {
                TapConfirmationBridge.submitDecision(false)
                if (!bubbleEnabled) {
                    stopBubbleAndSelf()
                }
            }
            return START_NOT_STICKY
        }

        return if (bubbleEnabled) START_STICKY else START_NOT_STICKY
    }

    private fun showTapConfirmationOverlay(label: String) {
        removeConfirmationView()
        val wm = (windowManager ?: getSystemService(Context.WINDOW_SERVICE) as WindowManager).also {
            windowManager = it
        }

        val density = resources.displayMetrics.density
        val dp = { v: Int -> (v * density).toInt() }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(18), dp(20), dp(16))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 20 * density
                setColor(Color.parseColor("#141824"))
                setStroke(dp(1).coerceAtLeast(1), Color.parseColor("#4BE3B8"))
            }
            elevation = 12 * density
        }

        val questionText = TextView(this).apply {
            text = getString(R.string.tap_confirm_question, label)
            setTextColor(Color.parseColor("#F5F7FA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(14))
        }
        card.addView(questionText)

        val buttonsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        val yesBtn = Button(this).apply {
            text = getString(R.string.tap_confirm_yes)
            setTextColor(Color.parseColor("#0D111A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            minimumHeight = dp(48)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14 * density
                setColor(Color.parseColor("#4BE3B8"))
            }
            setOnClickListener {
                removeConfirmationView()
                TapConfirmationBridge.submitDecision(true)
                if (!AppSettingsStore(this@FloatingBubbleService).isFloatingBubbleEnabled()) {
                    stopBubbleAndSelf()
                }
            }
        }

        val noBtn = Button(this).apply {
            text = getString(R.string.tap_confirm_no)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            minimumHeight = dp(48)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14 * density
                setColor(Color.parseColor("#E53935"))
            }
            setOnClickListener {
                removeConfirmationView()
                TapConfirmationBridge.submitDecision(false)
                if (!AppSettingsStore(this@FloatingBubbleService).isFloatingBubbleEnabled()) {
                    stopBubbleAndSelf()
                }
            }
        }

        val btnLpYes = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
            marginEnd = dp(8)
        }
        val btnLpNo = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
            marginStart = dp(8)
        }
        buttonsRow.addView(yesBtn, btnLpYes)
        buttonsRow.addView(noBtn, btnLpNo)
        card.addView(buttonsRow)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val widthPx = (resources.displayMetrics.widthPixels * 0.86f).toInt().coerceAtMost(dp(360))
        val params = WindowManager.LayoutParams(
            widthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        try {
            wm.addView(card, params)
            confirmationView = card
        } catch (_: Exception) {
            TapConfirmationBridge.submitDecision(false)
            if (!AppSettingsStore(this).isFloatingBubbleEnabled()) {
                stopBubbleAndSelf()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val density = resources.displayMetrics.density
        val sizePx = (56 * density).toInt()
        val padPx = (6 * density).toInt()
        val strokePx = (2 * density).toInt().coerceAtLeast(1)

        val container = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#141824"))
                setStroke(strokePx, Color.parseColor("#4BE3B8"))
            }
            elevation = 8 * density
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
        }

        val iconView = ImageView(this).apply {
            setImageResource(R.drawable.ic_launcher_art)
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
        }
        val iconLp = FrameLayout.LayoutParams(
            sizePx - padPx * 2,
            sizePx - padPx * 2,
            Gravity.CENTER
        )
        container.addView(iconView, iconLp)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (16 * density).toInt()
            y = (220 * density).toInt()
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var moved = false
        var longPressTriggered = false

        val longPressRunnable = Runnable {
            if (!moved) {
                longPressTriggered = true
                container.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                openMainApp(startCall = true)
            }
        }

        container.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    moved = false
                    longPressTriggered = false
                    mainHandler.removeCallbacks(longPressRunnable)
                    mainHandler.postDelayed(longPressRunnable, LONG_PRESS_TIMEOUT_MS)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        moved = true
                        mainHandler.removeCallbacks(longPressRunnable)
                    }
                    if (moved) {
                        params.x = initialX + dx
                        params.y = initialY + dy
                        try {
                            wm.updateViewLayout(container, params)
                        } catch (_: Exception) {}
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    if (!moved && !longPressTriggered) {
                        openMainApp(startCall = false)
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    true
                }

                else -> false
            }
        }

        try {
            wm.addView(container, params)
            bubbleView = container
        } catch (_: Exception) {
            stopBubbleAndSelf()
        }
    }

    private fun openMainApp(startCall: Boolean) {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (startCall) {
                putExtra(MainActivity.EXTRA_START_CALL_FROM_BUBBLE, true)
            } else {
                putExtra(MainActivity.EXTRA_OPEN_CHAT_FROM_BUBBLE, true)
            }
        }
        startActivity(intent)
    }

    private fun buildNotification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.floating_bubble_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                )
                nm.createNotificationChannel(channel)
            }
        }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_OPEN_CHAT_FROM_BUBBLE, true)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_face_notification)
            .setContentTitle(getString(R.string.floating_bubble_notif_title))
            .setContentText(getString(R.string.floating_bubble_notif_text))
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun removeBubble() {
        mainHandler.removeCallbacksAndMessages(null)
        val view = bubbleView ?: return
        bubbleView = null
        try {
            windowManager?.removeView(view)
        } catch (_: Exception) {}
    }

    private fun removeConfirmationView() {
        val view = confirmationView ?: return
        confirmationView = null
        try {
            windowManager?.removeView(view)
        } catch (_: Exception) {}
    }

    private fun stopBubbleAndSelf() {
        removeConfirmationView()
        removeBubble()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    override fun onDestroy() {
        TapConfirmationBridge.submitDecision(false)
        removeConfirmationView()
        removeBubble()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.example.ACTION_STOP_FLOATING_BUBBLE"
        const val ACTION_SHOW_TAP_CONFIRMATION = "com.example.ACTION_SHOW_TAP_CONFIRMATION"
        const val EXTRA_TAP_LABEL = "extra_tap_label"

        fun start(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, FloatingBubbleService::class.java)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: Exception) {}
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingBubbleService::class.java))
        }
    }
}
