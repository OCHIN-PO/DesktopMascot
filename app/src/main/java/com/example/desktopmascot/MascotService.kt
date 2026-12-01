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
import kotlin.math.hypot
import kotlin.random.Random

class MascotService : Service() {

    private lateinit var wm: WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var memeAnimator: ValueAnimator? = null

    private val actors = mutableMapOf<Int, MascotActor>()
    private var enableWalk = true
    private var homeOnly = true
    private var isHiddenByApp = false
    private var launcherPackages = setOf<String>()
    private var lastBumpTime = 0L

    private enum class State { IDLE, DRAG, WALK, TAP_REACT, SLEEP, BUMP }

    private inner class MascotActor(val charId: Int) {
        val imageView = ImageView(this@MascotService).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        val bubbleView: TextView
        val mParams: WindowManager.LayoutParams
        val bParams: WindowManager.LayoutParams

        var idleFrames = listOf<Bitmap>()
        var dragFrame: Bitmap? = null
        var walkLeftFrames = listOf<Bitmap>()
        var walkRightFrames = listOf<Bitmap>()
        var tapSets = listOf<List<Bitmap>>()
        var sleepFrames = listOf<Bitmap>()

        var tapLines = listOf<String>()
        var walkLines = listOf<String>()
        var bumpLines = listOf<String>()
        var idleLines = listOf<String>()

        var state = State.IDLE
        var frameIdx = 0
        var activeTapFrames = listOf<Bitmap>()
        var lastInteract = System.currentTimeMillis()
        var walkEnd = 0L
        var bumpEnd = 0L
        var dirX = 0f
        var dirY = 0f

        var initX = 0; var initY = 0
        var touchX = 0f; touchY = 0f
        var isMoving = false
        var hideBubbleTask: Runnable? = null

        init {
            val p = MascotStorage.prefs(this@MascotService)
            val sz = dp(p.getInt("c${charId}_size", 150))
            imageView.pivotY = sz.toFloat()

            val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
            mParams = WindowManager.LayoutParams(
                sz, sz, flag,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = p.getInt("c${charId}_pos_x", if (charId == 1) 80 else 280)
                y = p.getInt("c${charId}_pos_y", if (charId == 1) 300 else 420)
            }

            bubbleView = TextView(this@MascotService).apply {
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

            reloadConfig()
            reloadImages()
            setupTouch()

            wm.addView(imageView, mParams)
            wm.addView(bubbleView, bParams)
            if (isHiddenByApp) imageView.visibility = View.GONE
        }

        fun reloadConfig() {
            tapLines = MascotStorage.getLines(this@MascotService, charId, "tap_line", 5)
            walkLines = MascotStorage.getLines(this@MascotService, charId, "walk_line", 5)
            bumpLines = MascotStorage.getLines(this@MascotService, charId, "bump_line", 5)
            idleLines = MascotStorage.getLines(this@MascotService, charId, "idle_line", 25)
        }

        fun reloadImages() {
            val sz = mParams.width
            idleFrames = MascotStorage.loadFrameList(this@MascotService, charId, "idle", 3, sz)
            dragFrame = MascotStorage.loadBitmap(this@MascotService, charId, "drag_1", sz, withShadow = true)

            val cL = MascotStorage.hasCustomWalk(this@MascotService, charId, "walk_left")
            val cR = MascotStorage.hasCustomWalk(this@MascotService, charId, "walk_right")
            walkLeftFrames = when {
                cL -> MascotStorage.loadFrameList(this@MascotService, charId, "walk_left", 3, sz, false)
                cR -> MascotStorage.loadFrameList(this@MascotService, charId, "walk_right", 3, sz, true)
                else -> MascotStorage.loadFrameList(this@MascotService, charId, "walk_left", 3, sz, false)
            }
            walkRightFrames = when {
                cR -> MascotStorage.loadFrameList(this@MascotService, charId, "walk_right", 3, sz, false)
                cL -> MascotStorage.loadFrameList(this@MascotService, charId, "walk_left", 3, sz, true)
                else -> MascotStorage.loadFrameList(this@MascotService, charId, "walk_right", 3, sz, false)
            }

            tapSets = (1..3).mapNotNull { g ->
                MascotStorage.loadFrameList(this@MascotService, charId, "tap$g", 3, sz).takeIf { it.isNotEmpty() }
            }
            sleepFrames = MascotStorage.loadFrameList(this@MascotService, charId, "sleep", 3, sz)
            applyFrame()
        }

        fun updateSize() {
            val sz = dp(MascotStorage.prefs(this@MascotService).getInt("c${charId}_size", 150))
            mParams.width = sz; mParams.height = sz
            imageView.pivotY = sz.toFloat()
            reloadImages()
            if (imageView.isAttachedToWindow) wm.updateViewLayout(imageView, mParams)
            updateBubblePos()
        }

        fun bringToFront() {
            if (!imageView.isAttachedToWindow) return
            try {
                wm.removeView(imageView)
                wm.addView(imageView, mParams)
                wm.removeView(bubbleView)
                wm.addView(bubbleView, bParams)
            } catch (_: Exception) {}
        }

        fun applyFrame() {
            val list = when (state) {
                State.IDLE -> idleFrames
                State.DRAG, State.BUMP -> listOfNotNull(dragFrame).ifEmpty { idleFrames }
                State.WALK -> if (dirX >= 0f) walkRightFrames else walkLeftFrames
                State.TAP_REACT -> activeTapFrames.ifEmpty { idleFrames }
                State.SLEEP -> sleepFrames.ifEmpty { idleFrames }
            }
            if (list.isNotEmpty()) imageView.setImageBitmap(list[frameIdx % list.size])
        }

        fun playBounce() {
            val sx = PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.24f, 0.9f, 1f)
            val sy = PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 0.8f, 1.15f, 1f)
            ObjectAnimator.ofPropertyValuesHolder(imageView, sx, sy).apply {
                duration = 380L; interpolator = OvershootInterpolator(); start()
            }
        }

        fun triggerBump(awayX: Float, awayY: Float, speak: Boolean) {
            state = State.BUMP
            bumpEnd = System.currentTimeMillis() + 750L
            dirX = awayX; dirY = awayY
            applyFrame()
            playBounce()
            if (speak && bumpLines.isNotEmpty()) showBubble(bumpLines.random())
        }

        private fun setupTouch() {
            imageView.setOnTouchListener { _, e ->
                lastInteract = System.currentTimeMillis()
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initX = mParams.x; initY = mParams.y
                        touchX = e.rawX; touchY = e.rawY
                        isMoving = false
                        bringToFront()
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (e.rawX - touchX).toInt()
                        val dy = (e.rawY - touchY).toInt()
                        if (abs(dx) > 10 || abs(dy) > 10) {
                            isMoving = true
                            if (state != State.DRAG) { state = State.DRAG; applyFrame() }
                        }
                        if (isMoving) {
mParams.x = initX + dx
mParams.y = initY + dy
wm.updateViewLayout(imageView, mParams)
updateBubblePos()
checkCollision()
}
true
}
MotionEvent.ACTION_UP -> {
if (isMoving) {
state = State.IDLE
applyFrame()
MascotStorage.prefs(this@MascotService).edit()
.putInt("c${charId}_pos_x", mParams.x)
.putInt("c${charId}_pos_y", mParams.y).apply()
} else {
playBounce()
if (tapSets.isNotEmpty()) {
activeTapFrames = tapSets.random()
state = State.TAP_REACT
frameIdx = 0
applyFrame()
} else state = State.IDLE
if (tapLines.isNotEmpty()) showBubble(tapLines.random())
}
true
}
else -> false
}
}
}
fun showBubble(txt: String) {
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
fun updateBubblePos(w: Int = bubbleView.measuredWidth.takeIf { it > 0 } ?: dp(120), h: Int = bubbleView.measuredHeight.takeIf { it > 0 } ?: dp(44)) {
if (!bubbleView.isAttachedToWindow) return
val sw = resources.displayMetrics.widthPixels
val m = dp(8)
bParams.x = (mParams.x + mParams.width / 2 - w / 2).coerceIn(m, (sw - w - m).coerceAtLeast(m))
var ty = mParams.y - h - dp(4)
if (ty < dp(32)) ty = mParams.y + mParams.height + dp(4)
bParams.y = ty
wm.updateViewLayout(bubbleView, bParams)
}
fun destroy() {
hideBubbleTask?.let { handler.removeCallbacks(it) }
if (bubbleView.isAttachedToWindow) wm.removeView(bubbleView)
if (imageView.isAttachedToWindow) wm.removeView(imageView)
}
}
override fun onBind(intent: Intent?): IBinder? = null
override fun onCreate() {
super.onCreate()
wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
startForegroundNotif()
cacheLaunchers()
reloadGlobalConfig()
syncSlots()
startMemeBreath()
handler.post(frameLoop)
handler.post(aiLoop)
handler.postDelayed(idleTalkLoop, 60_000L)
handler.post(homeCheckLoop)
}
override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
when (intent?.action) {
"ACTION_SYNC_SLOTS" -> syncSlots()
"ACTION_UPDATE_SIZE" -> actors.values.forEach { it.updateSize() }
"ACTION_RELOAD_IMAGES" -> actors.values.forEach { it.reloadImages() }
"ACTION_RELOAD_CONFIG" -> {
reloadGlobalConfig()
actors.values.forEach { it.reloadConfig() }
}
}
return START_STICKY
}
private fun reloadGlobalConfig() {
val p = MascotStorage.prefs(this)
enableWalk = p.getBoolean("enable_walk", true)
homeOnly = p.getBoolean("home_only_mode", true)
}
private fun syncSlots() {
val p = MascotStorage.prefs(this)
for (id in 1..2) {
val active = p.getBoolean("c${id}_active", false)
if (active && !actors.containsKey(id)) {
actors[id] = MascotActor(id)
} else if (!active && actors.containsKey(id)) {
actors.remove(id)?.destroy()
}
}
if (actors.isEmpty()) stopSelf()
}
private fun startMemeBreath() {
memeAnimator?.cancel()
memeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
duration = 650L
repeatMode = ValueAnimator.REVERSE
repeatCount = ValueAnimator.INFINITE
addUpdateListener { anim ->
val v = anim.animatedValue as Float
actors.values.forEach { a ->
if (a.state == State.DRAG || a.state == State.BUMP) return@forEach
val amp = if (a.state == State.SLEEP) 0.025f else 0.045f
a.imageView.scaleY = 1f - amp + (v * amp * 1.8f)
a.imageView.scaleX = 1f + (amp * 0.6f) - (v * amp * 1.1f)
}
}
start()
}
}
private val frameLoop = object : Runnable {
override fun run() {
actors.values.forEach { a ->
a.frameIdx++
if (a.state == State.TAP_REACT && a.frameIdx >= a.activeTapFrames.size) {
a.state = State.IDLE
a.frameIdx = 0
}
a.applyFrame()
}
handler.postDelayed(this, 260L)
}
}
private val aiLoop = object : Runnable {
override fun run() {
val now = System.currentTimeMillis()
val sw = resources.displayMetrics.widthPixels
val sh = resources.displayMetrics.heightPixels
if (!isHiddenByApp) {
actors.values.forEach { a ->
if (a.state == State.DRAG || a.state == State.TAP_REACT) return@forEach
if (a.state == State.BUMP) {
if (now > a.bumpEnd) {
a.state = State.IDLE
} else {
val nx = (a.mParams.x + (a.dirX * dp(3)).toInt()).coerceIn(0, (sw - a.mParams.width).coerceAtLeast(0))
val ny = (a.mParams.y + (a.dirY * dp(3)).toInt()).coerceIn(dp(24), (sh - a.mParams.height - dp(24)).coerceAtLeast(dp(24)))
a.mParams.x = nx; a.mParams.y = ny
if (a.imageView.isAttachedToWindow) {
wm.updateViewLayout(a.imageView, a.mParams)
a.updateBubblePos()
}
}
return@forEach
}
if (now - a.lastInteract > 180_000L && a.sleepFrames.isNotEmpty()) {
if (a.state != State.SLEEP) { a.state = State.SLEEP; a.frameIdx = 0; a.showBubble("zzz…") }
} else if (a.state == State.WALK) {
if (now > a.walkEnd) {
a.state = State.IDLE
} else {
var nx = a.mParams.x + (a.dirX * dp(4)).toInt()
var ny = a.mParams.y + (a.dirY * dp(4)).toInt()
if (nx < 0) { nx = 0; a.dirX = abs(a.dirX) }
if (nx > sw - a.mParams.width) { nx = sw - a.mParams.width; a.dirX = -abs(a.dirX) }
if (ny < dp(28)) { ny = dp(28); a.dirY = abs(a.dirY) }
if (ny > sh - a.mParams.height - dp(36)) { ny = sh - a.mParams.height - dp(36); a.dirY = -abs(a.dirY) }
a.mParams.x = nx; a.mParams.y = ny
if (a.imageView.isAttachedToWindow) {
wm.updateViewLayout(a.imageView, a.mParams)
a.updateBubblePos()
}
}
} else if (a.state == State.IDLE && enableWalk && Random.nextInt(100) < 3) {
val angle = Random.nextDouble(0.0, Math.PI * 2)
a.dirX = kotlin.math.cos(angle).toFloat()
a.dirY = kotlin.math.sin(angle).toFloat()
a.state = State.WALK
a.walkEnd = now + Random.nextLong(2200L, 4500L)
a.bringToFront()
if (a.walkLines.isNotEmpty() && Random.nextBoolean()) a.showBubble(a.walkLines.random())
}
}
checkCollision()
}
handler.postDelayed(this, 80L)
}
}
private fun checkCollision() {
val a1 = actors[1] ?: return
val a2 = actors[2] ?: return
val now = System.currentTimeMillis()
if (now - lastBumpTime < 3500L) return
val c1x = a1.mParams.x + a1.mParams.width / 2f
val c1y = a1.mParams.y + a1.mParams.height / 2f
val c2x = a2.mParams.x + a2.mParams.width / 2f
val c2y = a2.mParams.y + a2.mParams.height / 2f
val dist = hypot(c1x - c2x, c1y - c2y)
val hitDist = (a1.mParams.width + a2.mParams.width) * 0.28f
if (dist < hitDist) {
lastBumpTime = now
val dx = if (dist > 1f) (c1x - c2x) / dist else 1f
val dy = if (dist > 1f) (c1y - c2y) / dist else 0f
val speaker = if (Random.nextBoolean()) 1 else 2
if (a1.state != State.DRAG) a1.triggerBump(dx, dy, speak = (speaker == 1 || a2.bumpLines.isEmpty()))
if (a2.state != State.DRAG) a2.triggerBump(-dx, -dy, speak = (speaker == 2 || a1.bumpLines.isEmpty()))
}
}
private val idleTalkLoop = object : Runnable {
override fun run() {
if (!isHiddenByApp) {
actors.values.forEach { a ->
if (a.state != State.SLEEP && a.idleLines.isNotEmpty() && Random.nextBoolean()) {
a.showBubble(a.idleLines.random())
}
}
}
handler.postDelayed(this, 60_000L)
}
}
private val homeCheckLoop = object : Runnable {
override fun run() {
val vis = if (!homeOnly) true else isLauncherForeground()
if (vis && isHiddenByApp) {
isHiddenByApp = false
actors.values.forEach { it.imageView.visibility = View.VISIBLE }
} else if (!vis && !isHiddenByApp) {
isHiddenByApp = true
actors.values.forEach {
it.imageView.visibility = View.GONE
it.bubbleView.visibility = View.GONE
}
}
handler.postDelayed(this, 500L)
}
}
private fun cacheLaunchers() {
val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
@Suppress("DEPRECATION")
val list = packageManager.queryIntentActivities(i, PackageManager.MATCH_DEFAULT_ONLY)
launcherPackages = list.mapNotNull { it.activityInfo?.packageName }.toSet()
}
private fun isLauncherForeground(): Boolean {
val usm = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return true
val now = System.currentTimeMillis()
val events = usm.queryEvents(now - 60_000L, now)
var lastPkg: String? = null
val ev = UsageEvents.Event()
while (events.hasNextEvent()) {
events.getNextEvent(ev)
if (ev.eventType == 1) lastPkg = ev.packageName
}
if (lastPkg == null) return !isHiddenByApp
return lastPkg == packageName || launcherPackages.contains(lastPkg)
}
private fun startForegroundNotif() {
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
getSystemService(NotificationManager::class.java).createNotificationChannel(
NotificationChannel("MascotCh", "HAKONIWA", NotificationManager.IMPORTANCE_LOW)
)
}
val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, "MascotCh") else @Suppress("DEPRECATION") Notification.Builder(this)
val n = b.setContentTitle("HAKONIWA").setContentText("箱庭でお散歩中です").setSmallIcon(R.drawable.applicationicon).setContentIntent(pi).build()
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, n)
}
private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
override fun onDestroy() {
super.onDestroy()
memeAnimator?.cancel()
handler.removeCallbacksAndMessages(null)
actors.values.forEach { it.destroy() }
actors.clear()
}
}
