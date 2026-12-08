package uts.sdk.modules.gesturePaging

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log

/**
 * 对外门面：供 UTS(index.uts) 调用。负责生命周期、配置、无障碍跳转与事件回调。
 */
object NativeGesture {
    private const val TAG = "GesturePaging"

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var onEvent: ((String) -> Unit)? = null

    @Volatile
    private var onError: ((String) -> Unit)? = null

    fun setListeners(event: (String) -> Unit, error: (String) -> Unit) {
        onEvent = event
        onError = error
    }

    fun emitEvent(msg: String) {
        val cb = onEvent ?: return
        mainHandler.post {
            try {
                cb(msg)
            } catch (e: Exception) {
                Log.w(TAG, "emitEvent callback error", e)
            }
        }
    }

    fun emitError(msg: String) {
        val cb = onError ?: return
        mainHandler.post {
            try {
                cb(msg)
            } catch (e: Exception) {
                Log.w(TAG, "emitError callback error", e)
            }
        }
    }

    /**
     * 启动前台识别服务。必须在 App 处于前台时调用（用户点按钮时）。
     */
    fun start(activity: Activity) {
        val intent = Intent(activity, GestureCameraService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            activity.startForegroundService(intent)
        } else {
            activity.startService(intent)
        }
    }

    fun stop() {
        val ctx = GestureCameraService.appContext
        if (ctx != null) {
            ctx.stopService(Intent(ctx, GestureCameraService::class.java))
        }
    }

    fun isRunning(): Boolean = GestureCameraService.isRunning

    fun isAccessibilityEnabled(context: Context): Boolean {
        if (TurnAccessibilityService.instance != null) return true
        val expected = "${context.packageName}/${TurnAccessibilityService::class.java.name}"
        val enabled = try {
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )
        } catch (e: Exception) {
            null
        } ?: return false
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    fun openAccessibilitySettings(activity: Activity) {
        try {
            val i = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            activity.startActivity(i)
        } catch (e: Exception) {
            Log.e(TAG, "openAccessibilitySettings failed", e)
        }
    }

    fun isOverlayEnabled(context: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
    }

    fun openOverlaySettings(activity: Activity) {
        try {
            val i = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${activity.packageName}")
            )
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            activity.startActivity(i)
        } catch (e: Exception) {
            Log.e(TAG, "openOverlaySettings failed", e)
        }
    }

    fun getConfigJson(context: Context): String {
        return GestureConfig.toJson(GestureConfig.load(context))
    }

    fun setConfigJson(context: Context, json: String) {
        GestureConfig.save(context, GestureConfig.fromJson(json))
    }
}
