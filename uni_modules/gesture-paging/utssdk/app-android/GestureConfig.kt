package uts.sdk.modules.gesturePaging

import android.content.Context
import org.json.JSONObject

/**
 * 配置数据 + 持久化（SharedPreferences）
 */
data class GestureConfig(
    var targetPackage: String = "com.tencent.weread",
    var onlyTarget: Boolean = true,
    var actionMode: String = "swipe",
    /** wave 挥手 / pose 姿势（握拳=下一页，手掌=上一页） */
    var mode: String = "wave",
    var horizontalEnabled: Boolean = true,
    var verticalEnabled: Boolean = false,
    var invertHorizontal: Boolean = false,
    var sensitivity: Float = 0.12f,
    var cooldownMs: Int = 900,
    var detectFps: Int = 12
) {
    companion object {
        private const val PREF = "gesture_paging"
        private const val KEY = "config_json"

        @Volatile
        private var cached: GestureConfig? = null

        fun load(ctx: Context): GestureConfig {
            cached?.let { return it }
            val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val json = sp.getString(KEY, null)
            val c = if (json.isNullOrEmpty()) GestureConfig() else fromJson(json)
            cached = c
            return c
        }

        fun save(ctx: Context, c: GestureConfig) {
            cached = c
            ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY, toJson(c))
                .apply()
        }

        fun fromJson(json: String): GestureConfig {
            return try {
                val o = JSONObject(json)
                val d = GestureConfig()
                GestureConfig(
                    targetPackage = o.optString("targetPackage", d.targetPackage),
                    onlyTarget = o.optBoolean("onlyTarget", d.onlyTarget),
                    actionMode = o.optString("actionMode", d.actionMode),
                    mode = o.optString("mode", d.mode),
                    horizontalEnabled = o.optBoolean("horizontalEnabled", d.horizontalEnabled),
                    verticalEnabled = o.optBoolean("verticalEnabled", d.verticalEnabled),
                    invertHorizontal = o.optBoolean("invertHorizontal", d.invertHorizontal),
                    sensitivity = o.optDouble("sensitivity", d.sensitivity.toDouble()).toFloat(),
                    cooldownMs = o.optInt("cooldownMs", d.cooldownMs),
                    detectFps = o.optInt("detectFps", d.detectFps)
                )
            } catch (e: Exception) {
                GestureConfig()
            }
        }

        fun toJson(c: GestureConfig): String {
            val o = JSONObject()
            o.put("targetPackage", c.targetPackage)
            o.put("onlyTarget", c.onlyTarget)
            o.put("actionMode", c.actionMode)
            o.put("mode", c.mode)
            o.put("horizontalEnabled", c.horizontalEnabled)
            o.put("verticalEnabled", c.verticalEnabled)
            o.put("invertHorizontal", c.invertHorizontal)
            o.put("sensitivity", c.sensitivity.toDouble())
            o.put("cooldownMs", c.cooldownMs)
            o.put("detectFps", c.detectFps)
            return o.toString()
        }
    }
}
