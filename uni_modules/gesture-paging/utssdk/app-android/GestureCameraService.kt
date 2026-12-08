package uts.sdk.modules.gesturePaging

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 前台服务：持续用前置摄像头取帧 -> MediaPipe -> 挥手/姿势判定 -> 无障碍注入翻页
 *
 * 附带反馈：
 *  - 悬浮状态条（需悬浮窗权限）：实时显示 无手/预热/就绪/锁定/认手中…
 *  - 震动：每次真正翻页时震一下（下一页/上一页节奏不同）
 *
 * 放在 Service 而不是 WebView：切到微信读书后 WebView 会进后台、相机被系统停掉，
 * 只有前台服务能持续用相机。
 */
class GestureCameraService : Service(), LifecycleOwner {

    companion object {
        private const val TAG = "GesturePaging"
        private const val CHANNEL_ID = "gesture_paging"
        private const val NOTIF_ID = 0x6A11

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var appContext: Context? = null
            private set
    }

    private lateinit var lifecycleRegistry: LifecycleRegistry
    private var executor: ExecutorService? = null
    private var provider: ProcessCameraProvider? = null
    private var handLandmarker: HandLandmarker? = null
    private var detector: HandMotionDetector? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var vibrator: Vibrator? = null
    private var windowManager: WindowManager? = null
    private var overlayView: TextView? = null

    override val lifecycle: Lifecycle
        get() = lifecycleRegistry

    override fun onCreate() {
        super.onCreate()
        appContext = applicationContext
        lifecycleRegistry = LifecycleRegistry(this)
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED

        vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator

        detector = HandMotionDetector(
            configProvider = { GestureConfig.load(this) },
            onGesture = { direction, axis ->
                vibrate(direction)
                NativeGesture.emitEvent("$direction:$axis")
                TurnAccessibilityService.instance?.performPageAction(direction, axis)
            },
            onStatus = { label -> updateOverlayStatus(label) }
        )
        executor = Executors.newSingleThreadExecutor()

        startForegroundWithNotification()
        setupOverlay()
        initMediaPipe()
        startCamera()
        isRunning = true
        Log.i(TAG, "Camera gesture service started")
    }

    private fun startForegroundWithNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "隔空翻页",
                NotificationManager.IMPORTANCE_LOW
            )
            ch.description = "前置摄像头隔空翻页运行中"
            nm.createNotificationChannel(ch)
        }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val notif: Notification = builder
            .setContentTitle("隔空翻页运行中")
            .setContentText("把手机放稳，在前摄前挥手/握拳翻页")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    // ======================= 悬浮状态窗 =======================

    @Suppress("DEPRECATION")
    private fun setupOverlay() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Log.w(TAG, "overlay permission not granted, skip status HUD")
            return
        }
        val tv = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setBackgroundColor(0x99000000.toInt())
            text = "隔空翻页: 启动中…"
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = dp(12)
        lp.y = dp(80)

        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        try {
            windowManager?.addView(tv, lp)
            overlayView = tv
        } catch (e: Exception) {
            Log.e(TAG, "add overlay failed", e)
        }
    }

    private fun updateOverlayStatus(label: String) {
        mainHandler.post {
            overlayView?.text = "隔空翻页: $label"
        }
    }

    private fun removeOverlay() {
        try {
            val wm = windowManager
            val v = overlayView
            if (wm != null && v != null) wm.removeView(v)
        } catch (e: Exception) {
            Log.w(TAG, "remove overlay failed", e)
        }
        overlayView = null
        windowManager = null
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    // ======================= 震动反馈 =======================

    private fun vibrate(direction: String) {
        val v = vibrator ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (direction == "next") {
                    v.vibrate(VibrationEffect.createOneShot(45, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 25, 50, 25), -1))
                }
            } else {
                @Suppress("DEPRECATION")
                if (direction == "next") v.vibrate(45)
                else v.vibrate(longArrayOf(0, 25, 50, 25), -1)
            }
        } catch (e: Exception) {
            Log.w(TAG, "vibrate failed", e)
        }
    }

    // ======================= MediaPipe / 相机 =======================

    private fun initMediaPipe() {
        try {
            val base = BaseOptions.builder()
                .setModelAssetPath("hand_landmarker.task")
                .setDelegate(Delegate.CPU)
                .build()

            val options = HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(base)
                .setRunningMode(RunningMode.LIVE_STREAM)
                .setNumHands(1)
                .setMinHandDetectionConfidence(0.5f)
                .setMinHandPresenceConfidence(0.5f)
                .setMinTrackingConfidence(0.5f)
                .setResultListener { result: HandLandmarkerResult, _ ->
                    val hands = result.landmarks()
                    if (hands.isNullOrEmpty()) {
                        detector?.onFrame(null)
                    } else {
                        detector?.onFrame(hands[0])
                    }
                }
                .setErrorListener { e ->
                    Log.e(TAG, "MediaPipe error", e)
                    NativeGesture.emitError("MediaPipe: ${e.message}")
                }
                .build()

            handLandmarker = HandLandmarker.createFromOptions(this, options)
            Log.i(TAG, "MediaPipe HandLandmarker ready")
        } catch (e: Exception) {
            Log.e(TAG, "initMediaPipe failed", e)
            NativeGesture.emitError("MediaPipe 初始化失败: ${e.message}")
        }
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val prov = future.get()
                provider = prov

                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                analysis.setAnalyzer(executor!!) { proxy -> analyze(proxy) }

                prov.unbindAll()
                prov.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
                Log.i(TAG, "Camera bound (front)")
            } catch (e: Exception) {
                Log.e(TAG, "startCamera failed", e)
                NativeGesture.emitError("相机启动失败: ${e.message}")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyze(proxy: ImageProxy) {
        try {
            val lm = handLandmarker ?: return
            var bmp: Bitmap = proxy.toBitmap()
            val rot = proxy.imageInfo.rotationDegrees
            if (rot != 0) bmp = rotateBitmap(bmp, rot)
            val mpImage = BitmapImageBuilder(bmp).build()
            lm.detectAsync(mpImage, SystemClock.uptimeMillis())
        } catch (e: Exception) {
            // 单帧失败忽略，不影响后续帧
        } finally {
            proxy.close()
        }
    }

    private fun rotateBitmap(src: Bitmap, degrees: Int): Bitmap {
        if (degrees == 0) return src
        val m = Matrix()
        m.postRotate(degrees.toFloat())
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isRunning = false
        removeOverlay()
        try {
            provider?.unbindAll()
        } catch (e: Exception) {
        }
        try {
            handLandmarker?.close()
        } catch (e: Exception) {
        }
        handLandmarker = null
        try {
            executor?.shutdown()
        } catch (e: Exception) {
        }
        executor = null
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        try {
            stopForeground(true)
        } catch (e: Exception) {
        }
        Log.i(TAG, "Camera gesture service destroyed")
        super.onDestroy()
    }
}
