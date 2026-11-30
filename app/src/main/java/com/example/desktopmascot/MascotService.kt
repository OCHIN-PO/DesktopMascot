package com.example.desktopmascot

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.TextView
import kotlin.math.abs

class MascotService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var mascotView: ImageView
    private lateinit var bubbleView: TextView
    private lateinit var mascotParams: WindowManager.LayoutParams
    private lateinit var bubbleParams: WindowManager.LayoutParams
    private lateinit var prefs: SharedPreferences

    private var initialX = 0
    private var initialY = 0
    private var initialTouchX = 0f
    private var initialTouchY = 0f
    private var isMoving = false

    private val handler = Handler(Looper.getMainLooper())
    private var hideBubbleRunnable: Runnable? = null
    private var idleTalkRunnable: Runnable? = null

    companion object {
        private const val CHANNEL_ID = "MascotServiceChannel"
        private const val NOTIFICATION_ID = 1
        private const val PREFS_NAME = "MascotPrefs"
        private const val KEY_SIZE = "mascot_size"
        private const val KEY_POS_X = "mascot_pos_x"
        private const val KEY_POS_Y = "mascot_pos_y"
        private const val DEFAULT_SIZE_DP = 150
        private const val IDLE_TALK_INTERVAL_MS = 60_000L
        private const val BUBBLE_DISPLAY_DURATION_MS = 4_000L

        val TAP_LINES = mutableListOf(
            "ここにタップ時のセリフ1を入力…",
            "ここにタップ時のセリフ2を入力…",
            "ここにタップ時のセリフ3を入力…",
            "ここにタップ時のセリフ4を入力…",
            "ここにタップ時のセリフ5を入力…"
        )

        val WALK_LINES = mutableListOf(
            "ここに歩行中のセリフ1を入力…",
            "ここに歩行中のセリフ2を入力…",
            "ここに歩行中のセリフ3を入力…",
            "ここに歩行中のセリフ4を入力…",
            "ここに歩行中のセリフ5を入力…"
        )

        val IDLE_RANDOM_LINES = mutableListOf(
            "ここにランダムセリフ1を入力…",
            "ここにランダムセリフ2を入力…",
            "ここにランダムセリフ3を入力…",
            "ここにランダムセリフ4を入力…",
            "ここにランダムセリフ5を入力…",
            "ここにランダムセリフ6を入力…",
            "ここにランダムセリフ7を入力…",
            "ここにランダムセリフ8を入力…",
            "ここにランダムセリフ9を入力…",
            "ここにランダムセリフ10を入力…",
            "ここにランダムセリフ11を入力…",
            "ここにランダムセリフ12を入力…",
            "ここにランダムセリフ13を入力…",
            "ここにランダムセリフ14を入力…",
            "ここにランダムセリフ15を入力…",
            "ここにランダムセリフ16を入力…",
            "ここにランダムセリフ17を入力…",
            "ここにランダムセリフ18を入力…",
            "ここにランダムセリフ19を入力…",
            "ここにランダムセリフ20を入力…",
            "ここにランダムセリフ21を入力…",
            "ここにランダムセリフ22を入力…",
            "ここにランダムセリフ23を入力…",
            "ここにランダムセリフ24を入力…",
            "ここにランダムセリフ25を入力…"
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        startForegroundServiceWithNotification()

        mascotView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        val sizePx = dpToPx(prefs.getInt(KEY_SIZE, DEFAULT_SIZE_DP))
        val savedX = prefs.getInt(KEY_POS_X, 100)
        val savedY = prefs.getInt(KEY_POS_Y, 300)

        loadSafeBitmap(sizePx)

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        mascotParams = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = savedX
            y = savedY
        }

        setupBubbleView(layoutFlag)
        setupTouchListener()

        windowManager.addView(mascotView, mascotParams)
        windowManager.addView(bubbleView, bubbleParams)

        startIdleTalkTimer()
    }

    private fun setupBubbleView(layoutFlag: Int) {
        val bubbleBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(22).toFloat()
            setColor(Color.parseColor("#EBFFFDF9"))
            setStroke(dpToPx(1).coerceAtLeast(2), Color.parseColor("#DCD3C9"))
        }

        bubbleView = TextView(this).apply {
            background = bubbleBg
            setTextColor(Color.parseColor("#4A3E38"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-rounded", Typeface.BOLD)
            letterSpacing = 0.03f
            gravity = Gravity.CENTER
            maxWidth = dpToPx(230)
            minWidth = dpToPx(64)
            setPadding(dpToPx(16), dpToPx(10), dpToPx(16), dpToPx(10))
            elevation = dpToPx(6).toFloat()
            visibility = View.GONE
            alpha = 0f
        }

        bubbleParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = mascotParams.x
            y = mascotParams.y - dpToPx(50)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "ACTION_UPDATE_SIZE") {
            updateMascotSize()
        }
        return START_STICKY
    }

    private fun updateMascotSize() {
        val newSizeDp = prefs.getInt(KEY_SIZE, DEFAULT_SIZE_DP)
        val newSizePx = dpToPx(newSizeDp)
        loadSafeBitmap(newSizePx)

        if (::mascotView.isInitialized && mascotView.isAttachedToWindow) {
            mascotParams.width = newSizePx
            mascotParams.height = newSizePx
            windowManager.updateViewLayout(mascotView, mascotParams)
            updateBubblePosition()
        }
    }

    private fun setupTouchListener() {
        mascotView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = mascotParams.x
                    initialY = mascotParams.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isMoving = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) isMoving = true
                    if (isMoving) {
                        mascotParams.x = initialX + dx
                        mascotParams.y = initialY + dy
                        windowManager.updateViewLayout(mascotView, mascotParams)
                        updateBubblePosition()
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (isMoving) {
                        prefs.edit()
                            .putInt(KEY_POS_X, mascotParams.x)
                            .putInt(KEY_POS_Y, mascotParams.y)
                            .apply()
                    } else {
                        playBounceAnimation()
                        speakFromList(TAP_LINES)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun speakFromList(lines: List<String>) {
        val validLines = lines.filter { it.isNotBlank() }
        if (validLines.isEmpty()) return
        showBubble(validLines.random())
    }

    private fun showBubble(text: String) {
        if (!::bubbleView.isInitialized || !bubbleView.isAttachedToWindow) return
        hideBubbleRunnable?.let { handler.removeCallbacks(it) }

        bubbleView.text = text
        bubbleView.visibility = View.VISIBLE

        bubbleView.measure(
            View.MeasureSpec.makeMeasureSpec(dpToPx(230), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        updateBubblePosition(bubbleView.measuredWidth, bubbleView.measuredHeight)

        bubbleView.animate().cancel()
        bubbleView.scaleX = 0.75f
        bubbleView.scaleY = 0.75f
        bubbleView.alpha = 0f

        bubbleView.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(260)
            .setInterpolator(OvershootInterpolator(1.4f))
            .setListener(null)
            .start()

hideBubbleRunnable = Runnable { hideBubble() }
handler.postDelayed(hideBubbleRunnable!!, BUBBLE_DISPLAY_DURATION_MS)
}
private fun hideBubble() {
if (!::bubbleView.isInitialized || bubbleView.visibility != View.VISIBLE) return
bubbleView.animate()
.alpha(0f)
.scaleX(0.9f)
.scaleY(0.9f)
.setDuration(220)
.setInterpolator(AccelerateInterpolator())
.setListener(object : AnimatorListenerAdapter() {
override fun onAnimationEnd(animation: Animator) {
bubbleView.visibility = View.GONE
}
})
.start()
}
private fun updateBubblePosition(
measuredW: Int = bubbleView.measuredWidth.takeIf { it > 0 } ?: dpToPx(120),
measuredH: Int = bubbleView.measuredHeight.takeIf { it > 0 } ?: dpToPx(44)
) {
if (!::bubbleView.isInitialized || !bubbleView.isAttachedToWindow) return
val screenWidth = resources.displayMetrics.widthPixels
val margin = dpToPx(8)
val mascotCenterX = mascotParams.x + (mascotParams.width / 2)
var targetX = mascotCenterX - (measuredW / 2)
targetX = targetX.coerceIn(margin, (screenWidth - measuredW - margin).coerceAtLeast(margin))
var targetY = mascotParams.y - measuredH - dpToPx(6)
if (targetY < dpToPx(32)) {
targetY = mascotParams.y + mascotParams.height + dpToPx(6)
}
bubbleParams.x = targetX
bubbleParams.y = targetY
windowManager.updateViewLayout(bubbleView, bubbleParams)
}
private fun startIdleTalkTimer() {
idleTalkRunnable = object : Runnable {
override fun run() {
speakFromList(IDLE_RANDOM_LINES)
handler.postDelayed(this, IDLE_TALK_INTERVAL_MS)
}
}
handler.postDelayed(idleTalkRunnable!!, IDLE_TALK_INTERVAL_MS)
}
private fun playBounceAnimation() {
val scaleX = PropertyValuesHolder.ofFloat(View.SCALE_X, 1.0f, 1.25f, 0.9f, 1.05f, 1.0f)
val scaleY = PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.0f, 0.8f, 1.15f, 0.95f, 1.0f)
ObjectAnimator.ofPropertyValuesHolder(mascotView, scaleX, scaleY).apply {
duration = 450
interpolator = OvershootInterpolator()
start()
}
}
private fun loadSafeBitmap(targetSizePx: Int) {
val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
BitmapFactory.decodeResource(resources, R.drawable.shoumen1, options)
options.inSampleSize = calculateInSampleSize(options, targetSizePx, targetSizePx)
options.inJustDecodeBounds = false
val bitmap: Bitmap? = BitmapFactory.decodeResource(resources, R.drawable.shoumen1, options)
mascotView.setImageBitmap(bitmap)
}
private fun calculateInSampleSize(options: BitmapFactory.Options, reqWidth: Int, reqHeight: Int): Int {
val (height, width) = options.outHeight to options.outWidth
var inSampleSize = 1
if (height > reqHeight || width > reqWidth) {
val halfHeight = height / 2
val halfWidth = width / 2
while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
inSampleSize *= 2
}
}
return inSampleSize
}
private fun dpToPx(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()
private fun startForegroundServiceWithNotification() {
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
val channel = NotificationChannel(CHANNEL_ID, "デスクトップマスコット稼働中", NotificationManager.IMPORTANCE_LOW)
getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
}
val pendingIntent = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL_ID) else @Suppress("DEPRECATION") Notification.Builder(this)
val notification = builder
.setContentTitle("デスクトップマスコット")
.setContentText("画面でお散歩中です")
.setSmallIcon(R.drawable.shoumen1)
.setContentIntent(pendingIntent)
.build()
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
} else {
startForeground(NOTIFICATION_ID, notification)
}
}
override fun onDestroy() {
super.onDestroy()
hideBubbleRunnable?.let { handler.removeCallbacks(it) }
idleTalkRunnable?.let { handler.removeCallbacks(it) }
if (::bubbleView.isInitialized && bubbleView.isAttachedToWindow) windowManager.removeView(bubbleView)
if (::mascotView.isInitialized && mascotView.isAttachedToWindow) windowManager.removeView(mascotView)
}
}
