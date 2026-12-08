package uts.sdk.modules.gesturePaging

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.util.Log
import android.view.accessibility.AccessibilityEvent

/**
 * 无障碍服务：向当前界面注入滑动 / 点击，用于翻页
 */
class TurnAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "GesturePaging"

        @Volatile
        var instance: TurnAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "Accessibility service connected")
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 本服务只做手势注入，不消费事件
    }

    override fun onInterrupt() {
        // no-op
    }

    /**
     * 执行翻页动作
     * @param direction "next" | "prev"
     * @param axis "h" 横向 / "v" 纵向
     */
    fun performPageAction(direction: String, axis: String) {
        val cfg = GestureConfig.load(this)

        // 仅目标应用生效
        if (cfg.onlyTarget && cfg.targetPackage.isNotEmpty()) {
            val pkg = try {
                rootInActiveWindow?.packageName?.toString()
            } catch (e: Exception) {
                null
            }
            if (pkg != null && pkg != cfg.targetPackage) {
                Log.d(TAG, "skip: foreground=$pkg target=${cfg.targetPackage}")
                return
            }
        }

        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val isNext = direction == "next"

        if (cfg.actionMode == "tap") {
            // 点击模式：右侧=下一页，左侧=上一页
            val x = if (isNext) w * 0.86f else w * 0.14f
            tapAt(x, h * 0.5f)
        } else {
            if (axis == "v" && cfg.verticalEnabled) {
                // 竖向：下一页=手指上滑
                val x = w * 0.5f
                if (isNext) swipe(x, h * 0.72f, x, h * 0.30f, 220)
                else swipe(x, h * 0.30f, x, h * 0.72f, 220)
            } else {
                // 横向：下一页=从右往左滑
                if (isNext) swipe(w * 0.82f, h * 0.5f, w * 0.18f, h * 0.5f, 220)
                else swipe(w * 0.18f, h * 0.5f, w * 0.82f, h * 0.5f, 220)
            }
        }
    }

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long) {
        try {
            val path = Path()
            path.moveTo(x1, y1)
            path.lineTo(x2, y2)
            val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            dispatchGesture(gesture, null, null)
        } catch (e: Exception) {
            Log.e(TAG, "swipe failed", e)
        }
    }

    private fun tapAt(x: Float, y: Float) {
        try {
            val path = Path()
            path.moveTo(x, y)
            path.lineTo(x + 1f, y + 1f)
            val stroke = GestureDescription.StrokeDescription(path, 0, 60)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            dispatchGesture(gesture, null, null)
        } catch (e: Exception) {
            Log.e(TAG, "tap failed", e)
        }
    }
}
