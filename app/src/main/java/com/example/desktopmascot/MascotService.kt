package com.example.desktopmascot

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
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
import kotlin.random.Random

class MascotService : Service() {

    private lateinit var wm: WindowManager
    private lateinit var mascotView: ImageView
    private lateinit var bubbleView: TextView
    private lateinit var mParams: WindowManager.LayoutParams
    private lateinit var bParams: WindowManager.LayoutParams

    private var initX = 0
    private var initY = 0
    private var touchX = 0f
    private var touchY = 0f
    private var isMoving = false

    private val handler = Handler(Looper.getMainLooper())
    private var memeAnimator: ValueAnimator? = null

    private var idleFrames = listOf<Bitmap>()
    private var dragFrame: Bitmap? = null
    private var walkLeftFrames = listOf<Bitmap>()
    private var walkRightFrames = listOf<Bitmap>()
    private var tapSets = listOf<List<Bitmap>>()
    private var sleepFrames = listOf<Bitmap>()

    private enum class State { IDLE, DRAG, WALK_LEFT, WALK_RIGHT, TAP_REACT, SLEEP }
    private var state = State.IDLE
    private var frameIdx = 0
    private var activeTapFrames = listOf<Bitmap>()
    private var lastInteractTime = System.currentTimeMillis()
    private var walkEndTime = 0L
    private var isHiddenByApp = false

    private var tapLines = listOf<String>()
    private var walkLines = listOf<String>()
    private var idleLines = listOf<String>()
    private var enableWalk = true
    private var homeOnly = true
    private var launcherPackages = setOf<String>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        startForegroundNotif()
        cacheLauncherPackages()

        val prefs = MascotStorage.prefs(this)
        val sizePx = dp(prefs.getInt("mascot_size", 150))

        mascotView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            pivotY = sizePx.toFloat()
        }

        val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        mParams = WindowManager.LayoutParams(
            sizePx, sizePx, flag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("mascot_pos_x", 100)
            y = prefs.getInt("mascot_pos_y", 300)
        }

        setupBubble(flag)
        setupTouch()
        reloadConfig()
        reloadImages(sizePx)

        wm.addView(mascotView, mParams)
        wm.addView(bubbleView, bParams)

        startMemeBreath()
        handler.post(frameLoop)
        handler.post(aiLoop)
        handler.postDelayed(idleTalkLoop, 60_000L)
        handler.post(homeCheckLoop)
    }

    private fun cacheLauncherPackages() {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentActivities(homeIntent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        }
        launcherPackages = list.mapNotNull { it.activityInfo?.packageName }.toSet()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "ACTION_UPDATE_SIZE" -> {
                val sizePx = dp(MascotStorage.prefs(this).getInt("mascot_size", 150))
                mParams.width = sizePx
                mParams.height = sizePx
                mascotView.pivotY = sizePx.toFloat()
                reloadImages(sizePx)
                if (mascotView.isAttachedToWindow) wm.updateViewLayout(mascotView, mParams)
                updateBubblePos()
            }
            "ACTION_RELOAD_IMAGES" -> reloadImages(mParams.width)
            "ACTION_RELOAD_CONFIG" -> reloadConfig()
        }
        return START_STICKY
    }

    private fun reloadConfig() {
        val p = MascotStorage.prefs(this)
        enableWalk = p.getBoolean("enable_walk", true)
        homeOnly = p.getBoolean("home_only_mode", true)
        tapLines = MascotStorage.getLines(this, "tap_line", 5)
        walkLines = MascotStorage.getLines(this, "walk_line", 5)
        idleLines = MascotStorage.getLines(this, "idle_line", 25)
    }

    private fun reloadImages(sizePx: Int) {
        val def = MascotStorage.loadDefaultBitmap(this, sizePx)
        val idles = MascotStorage.loadFrameList(this, "idle", 3, sizePx)
        idleFrames = idles.ifEmpty { listOfNotNull(def) }

        dragFrame = MascotStorage.loadBitmap(this, "drag_1", sizePx)

        val wL = MascotStorage.loadFrameList(this, "walk_left", 3, sizePx, false)
        val wR = MascotStorage.loadFrameList(this, "walk_right", 3, sizePx, false)
        walkLeftFrames = when {
            wL.isNotEmpty() -> wL
            wR.isNotEmpty() -> MascotStorage.loadFrameList(this, "walk_right", 3, sizePx, true)
            else -> idleFrames
        }
        walkRightFrames = when {
            wR.isNotEmpty() -> wR
            wL.isNotEmpty() -> MascotStorage.loadFrameList(this, "walk_left", 3, sizePx, true)
            else -> idleFrames
        }

        val sets = mutableListOf<List<Bitmap>>()
        for (g in 1..3) {
            val s = MascotStorage.loadFrameList(this, "tap$g", 3, sizePx)
            if (s.isNotEmpty()) sets.add(s)
        }
        tapSets = sets

        sleepFrames = MascotStorage.loadFrameList(this, "sleep", 3, sizePx)
        applyCurrentFrame()
    }

    private fun startMemeBreath() {
        memeAnimator?.cancel()
        memeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 650L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { anim ->
                if (state == State.DRAG) return@addUpdateListener
                val v = anim.animatedValue as Float
                val amp = if (state == State.SLEEP) 0.025f else 0.045f
                mascotView.scaleY = 1f - amp + (v * amp * 1.8f)
                mascotView.scaleX = 1f + (amp * 0.6f) - (v * amp * 1.1f)
            }
            start()
        }
    }

    private val frameLoop = object : Runnable {
        override fun run() {
            val delay = when (state) {
                State.IDLE -> 750L
                State.WALK_LEFT, State.WALK_RIGHT -> 240L
                State.TAP_REACT -> 280L
                State.SLEEP -> 900L
                State.DRAG -> 400L
            }
            frameIdx++
            if (state == State.TAP_REACT && frameIdx >= activeTapFrames.size) {
                state = State.IDLE
                frameIdx = 0
            }
            applyCurrentFrame()
            handler.postDelayed(this, delay)
        }
    }

    private fun applyCurrentFrame() {
        val list = when (state) {
            State.IDLE -> idleFrames
            State.DRAG -> listOfNotNull(dragFrame).ifEmpty { idleFrames }
            State.WALK_LEFT -> walkLeftFrames
            State.WALK_RIGHT -> walkRightFrames
            State.TAP_REACT -> activeTapFrames.ifEmpty { idleFrames }
            State.SLEEP -> sleepFrames.ifEmpty { idleFrames }
        }
        if (list.isNotEmpty()) {
            mascotView.setImageBitmap(list[frameIdx % list.size])
        }
    }

    private val aiLoop = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            if (!isHiddenByApp && state != State.DRAG && state != State.TAP_REACT) {
                if (now - lastInteractTime > 180_000L && sleepFrames.isNotEmpty()) {
                    if (state != State.SLEEP) {
                        state = State.SLEEP
                        frameIdx = 0
                        showBubble("zzz…")
                    }
                } else if (state == State.WALK_LEFT || state == State.WALK_RIGHT) {
                    if (now > walkEndTime) {
                        state = State.IDLE
                        frameIdx = 0
                    } else {
                        val sw = resources.displayMetrics.widthPixels
                        val step = dp(4) * if (state == State.WALK_RIGHT) 1 else -1
                        val nextX = mParams.x + step
                        if (nextX < 0) state = State.WALK_RIGHT
                        else if (nextX > sw - mParams.width) state = State.WALK_LEFT
else mParams.x = nextX
if (mascotView.isAttachedToWindow) {
wm.updateViewLayout(mascotView, mParams)
updateBubblePos()
}
}
} else if (state == State.IDLE && enableWalk && Random.nextInt(100) < 3) {
state = if (Random.nextBoolean()) State.WALK_RIGHT else State.WALK_LEFT
frameIdx = 0
walkEndTime = now + Random.nextLong(2200L, 4500L)
if (walkLines.isNotEmpty() && Random.nextBoolean()) showBubble(walkLines.random())
}
}
handler.postDelayed(this, 80L)
}
}
private val homeCheckLoop = object : Runnable {
override fun run() {
if (!homeOnly) {
setMascotVisible(true)
} else {
setMascotVisible(isLauncherForeground())
}
handler.postDelayed(this, 500L)
}
}
private fun setMascotVisible(visible: Boolean) {
if (visible && isHiddenByApp) {
isHiddenByApp = false
mascotView.visibility = View.VISIBLE
} else if (!visible && !isHiddenByApp) {
isHiddenByApp = true
mascotView.visibility = View.GONE
bubbleView.visibility = View.GONE
}
}
private fun isLauncherForeground(): Boolean {
val usm = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return true
val now = System.currentTimeMillis()
// 直近1分間のイベントから最後に前面へ出たアプリを特定
val events = usm.queryEvents(now - 60_000L, now)
var lastPkg: String? = null
val ev = UsageEvents.Event()
while (events.hasNextEvent()) {
events.getNextEvent(ev)
if (ev.eventType == UsageEvents.Event.ACTIVITY_RESUMED || ev.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) {
lastPkg = ev.packageName
}
}
if (lastPkg == null) return !isHiddenByApp
// 自アプリ設定中または端末のホームアプリ（ランチャー）なら表示する
return lastPkg == packageName || launcherPackages.contains(lastPkg)
}
private fun setupTouch() {
mascotView.setOnTouchListener { _, e ->
lastInteractTime = System.currentTimeMillis()
when (e.action) {
MotionEvent.ACTION_DOWN -> {
initX = mParams.x; initY = mParams.y
touchX = e.rawX; touchY = e.rawY
isMoving = false
true
}
MotionEvent.ACTION_MOVE -> {
val dx = (e.rawX - touchX).toInt()
val dy = (e.rawY - touchY).toInt()
if (abs(dx) > 10 || abs(dy) > 10) {
isMoving = true
if (state != State.DRAG) { state = State.DRAG; applyCurrentFrame() }
}
if (isMoving) {
mParams.x = initX + dx
mParams.y = initY + dy
wm.updateViewLayout(mascotView, mParams)
updateBubblePos()
}
true
}
MotionEvent.ACTION_UP -> {
if (isMoving) {
state = State.IDLE
applyCurrentFrame()
MascotStorage.prefs(this).edit().putInt("mascot_pos_x", mParams.x).putInt("mascot_pos_y", mParams.y).apply()
} else {
playTapBounce()
if (tapSets.isNotEmpty()) {
activeTapFrames = tapSets.random()
state = State.TAP_REACT
frameIdx = 0
applyCurrentFrame()
} else {
state = State.IDLE
}
if (tapLines.isNotEmpty()) showBubble(tapLines.random())
}
true
}
else -> false
}
}
}
private fun playTapBounce() {
val sx = PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.22f, 0.92f, 1f)
val sy = PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 0.82f, 1.14f, 1f)
ObjectAnimator.ofPropertyValuesHolder(mascotView, sx, sy).apply {
duration = 400L; interpolator = OvershootInterpolator(); start()
}
}
private fun setupBubble(flag: Int) {
bubbleView = TextView(this).apply {
background = GradientDrawable().apply {
cornerRadius = dp(22).toFloat()
setColor(Color.parseColor("#EBFFFDF9"))
setStroke(dp(1).coerceAtLeast(2), Color.parseColor("#DCD3C9"))
}
setTextColor(Color.parseColor("#4A3E38"))
setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
typeface = Typeface.create("sans-serif-rounded", Typeface.BOLD)
letterSpacing = 0.03f
gravity = Gravity.CENTER
maxWidth = dp(230); minWidth = dp(64)
setPadding(dp(16), dp(10), dp(16), dp(10))
elevation = dp(6).toFloat()
visibility = View.GONE; alpha = 0f
}
bParams = WindowManager.LayoutParams(
-2, -2, flag,
WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
PixelFormat.TRANSLUCENT
).apply { gravity = Gravity.TOP or Gravity.START }
}
private var hideBubbleTask: Runnable? = null
private fun showBubble(txt: String) {
if (isHiddenByApp || !bubbleView.isAttachedToWindow) return
hideBubbleTask?.let { handler.removeCallbacks(it) }
bubbleView.text = txt
bubbleView.visibility = View.VISIBLE
bubbleView.measure(View.MeasureSpec.makeMeasureSpec(dp(230), View.MeasureSpec.AT_MOST), 0)
updateBubblePos(bubbleView.measuredWidth, bubbleView.measuredHeight)
bubbleView.animate().cancel()
bubbleView.scaleX = 0.75f; bubbleView.scaleY = 0.75f; bubbleView.alpha = 0f
bubbleView.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(250).setInterpolator(OvershootInterpolator(1.4f)).setListener(null).start()
hideBubbleTask = Runnable {
bubbleView.animate().alpha(0f).scaleX(0.9f).scaleY(0.9f).setDuration(200).setInterpolator(AccelerateInterpolator())
.setListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(a: Animator) { bubbleView.visibility = View.GONE } }).start()
}
handler.postDelayed(hideBubbleTask!!, 4000L)
}
private fun updateBubblePos(w: Int = bubbleView.measuredWidth.takeIf { it > 0 } ?: dp(120), h: Int = bubbleView.measuredHeight.takeIf { it > 0 } ?: dp(44)) {
if (!bubbleView.isAttachedToWindow) return
val sw = resources.displayMetrics.widthPixels
val m = dp(8)
bParams.x = (mParams.x + mParams.width / 2 - w / 2).coerceIn(m, (sw - w - m).coerceAtLeast(m))
var ty = mParams.y - h - dp(6)
if (ty < dp(32)) ty = mParams.y + mParams.height + dp(6)
bParams.y = ty
wm.updateViewLayout(bubbleView, bParams)
}
private val idleTalkLoop = object : Runnable {
override fun run() {
if (!isHiddenByApp && state != State.SLEEP && idleLines.isNotEmpty()) showBubble(idleLines.random())
handler.postDelayed(this, 60_000L)
}
}
private fun startForegroundNotif() {
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
getSystemService(NotificationManager::class.java).createNotificationChannel(
NotificationChannel("MascotCh", "デスクトップマスコット", NotificationManager.IMPORTANCE_LOW)
)
}
val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, "MascotCh") else @Suppress("DEPRECATION") Notification.Builder(this)
val n = b.setContentTitle("DesktopMascot").setContentText("画面でお散歩中です").setSmallIcon(R.drawable.shoumen1).setContentIntent(pi).build()
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, n)
}
private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
override fun onDestroy() {
super.onDestroy()
memeAnimator?.cancel()
handler.removeCallbacksAndMessages(null)
if (::bubbleView.isInitialized && bubbleView.isAttachedToWindow) wm.removeView(bubbleView)
if (::mascotView.isInitialized && mascotView.isAttachedToWindow) wm.removeView(mascotView)
}
}
