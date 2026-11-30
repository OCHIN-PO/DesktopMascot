package com.example.desktopmascot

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
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import kotlin.math.abs

class MascotService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var mascotView: ImageView
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var prefs: SharedPreferences

    private var initialX = 0
    private var initialY = 0
    private var initialTouchX = 0f
    private var initialTouchY = 0f
    private var isMoving = false

    companion object {
        private const val CHANNEL_ID = "MascotServiceChannel"
        private const val NOTIFICATION_ID = 1
        private const val PREFS_NAME = "MascotPrefs"
        private const val KEY_SIZE = "mascot_size"
        private const val KEY_POS_X = "mascot_pos_x"
        private const val KEY_POS_Y = "mascot_pos_y"
        private const val DEFAULT_SIZE_DP = 150
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    override fun onCreate() {
        super.onCreate()
        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        // フォアグラウンドサービスとして通知を開始
        startForegroundServiceWithNotification()

        // マスコット用のImageViewを生成
        mascotView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        // 保存されているサイズと位置を取得
        val sizePx = dpToPx(prefs.getInt(KEY_SIZE, DEFAULT_SIZE_DP))
        val savedX = prefs.getInt(KEY_POS_X, 100)
        val savedY = prefs.getInt(KEY_POS_Y, 300)

        // 画像を安全に縮小してセット
        loadSafeBitmap(sizePx)

        // オーバーレイ表示のパラメータ設定
        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        params = WindowManager.LayoutParams(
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

        // タッチ操作（ドラッグ移動＆タップアニメーション）の設定
        setupTouchListener()

        // 画面に追加
        windowManager.addView(mascotView, params)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // MainActivityからサイズ変更や再召喚の合図が来たときの処理
        if (intent?.action == "ACTION_UPDATE_SIZE") {
            updateMascotSize()
        }
        return START_STICKY
    }

    private fun updateMascotSize() {
        val newSizeDp = prefs.getInt(KEY_SIZE, DEFAULT_SIZE_DP)
        val newSizePx = dpToPx(newSizeDp)

        // 画像を新しいサイズに合わせて再読み込み
        loadSafeBitmap(newSizePx)

        // ウィンドウのサイズを更新して再描画
        if (::mascotView.isInitialized && mascotView.isAttachedToWindow) {
            params.width = newSizePx
            params.height = newSizePx
            windowManager.updateViewLayout(mascotView, params)
        }
    }

    private fun setupTouchListener() {
        mascotView.setOnTouchListener(object : View.OnTouchListener {
            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        isMoving = false
                        return true
                    }

                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - initialTouchX).toInt()
                        val dy = (event.rawY - initialTouchY).toInt()

                        // 10ピクセル以上動いたら「ドラッグ移動」とみなす
                        if (abs(dx) > 10 || abs(dy) > 10) {
                            isMoving = true
                        }

                        if (isMoving) {
                            params.x = initialX + dx
                            params.y = initialY + dy
                            windowManager.updateViewLayout(mascotView, params)
                        }
                        return true
                    }

                    MotionEvent.ACTION_UP -> {
                        if (isMoving) {
                            // 移動後の位置を記憶する
                            prefs.edit()
                                .putInt(KEY_POS_X, params.x)
                                .putInt(KEY_POS_Y, params.y)
                                .apply()
                        } else {
                            // 移動していなければ「タップ」とみなしてぷよん！と弾む
                            playBounceAnimation()
                        }
                        return true
                    }
                }
                return false
            }
        })
    }

    // ぷよん！と弾むアニメーション
    private fun playBounceAnimation() {
        val scaleX = PropertyValuesHolder.ofFloat(View.SCALE_X, 1.0f, 1.25f, 0.9f, 1.05f, 1.0f)
        val scaleY = PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.0f, 0.8f, 1.15f, 0.95f, 1.0f)

        ObjectAnimator.ofPropertyValuesHolder(mascotView, scaleX, scaleY).apply {
            duration = 450
            interpolator = OvershootInterpolator()
            start()
        }
    }

    // メモリ不足を防ぐための安全縮小読み込み
    private fun loadSafeBitmap(targetSizePx: Int) {
        val options = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeResource(resources, R.drawable.shoumen1, options)

        options.inSampleSize = calculateInSampleSize(options, targetSizePx, targetSizePx)
        options.inJustDecodeBounds = false

        val bitmap: Bitmap? = BitmapFactory.decodeResource(resources, R.drawable.shoumen1, options)
        mascotView.setImageBitmap(bitmap)
    }

    private fun calculateInSampleSize(options: BitmapFactory.Options, reqWidth: Int, reqHeight: Int): Int {
        val (height: Int, width: Int) = options.outHeight to options.outWidth
        var inSampleSize = 1

        if (height > reqHeight || width > reqWidth) {
            val halfHeight: Int = height / 2
            val halfWidth: Int = width / 2
            while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    private fun dpToPx(dp: Int): Int {
        val density = resources.displayMetrics.density
        return (dp * density).toInt()
    }

    private fun startForegroundServiceWithNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "デスクトップマスコット稼働中",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "マスコットを画面に表示し続けるための通知です"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }

        // 通知をタップしたらMainActivityを開く設定
        val notificationIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            notificationIntent,
            PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("デスクトップマスコット")
                .setContentText("画面でお散歩中です")
                .setSmallIcon(R.drawable.shoumen1)
                .setContentIntent(pendingIntent)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("デスクトップマスコット")
                .setContentText("画面でお散歩中です")
                .setSmallIcon(R.drawable.shoumen1)
                .setContentIntent(pendingIntent)
                .build()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        // おやすみボタンが押されたとき、画面からマスコットを綺麗に消す
        if (::mascotView.isInitialized && mascotView.isAttachedToWindow) {
            windowManager.removeView(mascotView)
        }
    }
}
