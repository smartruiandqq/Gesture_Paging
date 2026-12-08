package uts.sdk.modules.gesturePaging

import android.os.SystemClock
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 隔空翻页判定器，支持两种模式（由 config.mode 切换，运行中改配置即时生效）：
 *
 * 1) wave 挥手模式：
 *    - 出现预热：手刚进入画面先稳定 ARM_DELAY_MS 才允许触发。
 *    - 高速门槛：只认快速挥动，缓慢漂移不触发。
 *    - 翻后锁定：触发一次后进入 LOCKED，回摆不触发反方向。
 *    - 重新武装：收手 >= RETRACT_MS 或静止 >= STILL_MS。
 *
 * 2) pose 姿势模式（举手判定 + 收回重置）：
 *    - 手进入画面先稳定 POSE_STABLE_MS 认姿势。
 *    - 握拳 → 下一页（只触发一次）。
 *    - 张开手掌 → 上一页（只触发一次）。
 *    - 触发后 LOCKED，一直握着/张着也不会连翻。
 *    - 只有把手收回（移出画面 >= RETRACT_MS）才解锁，再次举起重新判定。
 *
 * onStatus 把「无手/预热/就绪/锁定/太远」等状态抛给上层（悬浮窗/日志），已去重。
 */
class HandMotionDetector(
    private val configProvider: () -> GestureConfig,
    private val onGesture: (direction: String, axis: String) -> Unit,
    private val onStatus: (label: String) -> Unit = {}
) {
    private enum class WavePhase { SEARCHING, WARMUP, READY, LOCKED }
    private enum class PosePhase { NONE, WARMUP, LOCKED }

    private data class Sample(val t: Long, val x: Float, val y: Float, val size: Float)

    companion object {
        // wave
        private const val WINDOW_MS = 280L
        private const val MIN_DT_MS = 150L
        private const val MIN_HAND_SIZE = 0.08f
        private const val ARM_DELAY_MS = 400L
        private const val RETRACT_MS = 150L
        private const val STILL_MS = 600L
        private const val STILL_SPEED = 0.18
        private const val MIN_SPEED = 0.45
        private const val DOMINANCE = 1.2f
        // pose
        private const val POSE_STABLE_MS = 300L
    }

    // ---- 通用 ----
    private var currentMode = ""

    // ---- wave 状态 ----
    private val buf = ArrayDeque<Sample>()
    private var wavePhase = WavePhase.SEARCHING
    private var handSeenAt = 0L
    private var absentSince = 0L
    private var stillSince = 0L
    private var lastTrigger = 0L
    private var lastFrameT = 0L
    private var lastFrameX = 0f
    private var lastFrameY = 0f

    // ---- pose 状态 ----
    private var posePhase = PosePhase.NONE
    private var poseCandidate = -1      // 0 拳头 / 1 手掌 / 2 半握
    private var poseStableSince = 0L
    private var poseAbsentSince = 0L

    private var lastStatus = ""

    fun reset() {
        resetWave()
        resetPose()
        lastStatus = ""
    }

    private fun resetWave() {
        buf.clear()
        wavePhase = WavePhase.SEARCHING
        handSeenAt = 0L
        absentSince = 0L
        stillSince = 0L
        lastTrigger = 0L
        lastFrameT = 0L
    }

    private fun resetPose() {
        posePhase = PosePhase.NONE
        poseCandidate = -1
        poseStableSince = 0L
        poseAbsentSince = 0L
    }

    fun onFrame(landmarks: List<NormalizedLandmark>?) {
        val now = SystemClock.uptimeMillis()
        val cfg = configProvider()

        // 模式切换时重置，避免残留状态误触发
        if (cfg.mode != currentMode) {
            currentMode = cfg.mode
            resetWave()
            resetPose()
            lastStatus = ""
        }

        if (currentMode == "pose") {
            onFramePose(now, landmarks)
        } else {
            onFrameWave(now, landmarks, cfg)
        }
    }

    // ======================= pose 模式 =======================

    private fun onFramePose(now: Long, landmarks: List<NormalizedLandmark>?) {
        if (landmarks == null || landmarks.size < 21) {
            if (poseAbsentSince == 0L) poseAbsentSince = now
            // 收手足够久 → 解锁，回到待判定
            if (posePhase != PosePhase.NONE && now - poseAbsentSince >= RETRACT_MS) {
                posePhase = PosePhase.NONE
                poseCandidate = -1
            }
            setStatus(if (posePhase == PosePhase.LOCKED) "已锁定·收手解锁" else "无手")
            return
        }
        poseAbsentSince = 0L

        if (handSize(landmarks) < MIN_HAND_SIZE) {
            setStatus("手太远")
            return
        }

        val pose = classifyPose(landmarks) // 0 拳头 / 1 手掌 / 2 半握

        when (posePhase) {
            PosePhase.NONE -> {
                posePhase = PosePhase.WARMUP
                poseCandidate = pose
                poseStableSince = now
                setStatus("认手中…")
            }

            PosePhase.WARMUP -> {
                if (pose != poseCandidate) {
                    poseCandidate = pose
                    poseStableSince = now
                }
                when (pose) {
                    0 -> {
                        setStatus("握拳…")
                        if (now - poseStableSince >= POSE_STABLE_MS) firePose("next")
                    }
                    1 -> {
                        setStatus("手掌…")
                        if (now - poseStableSince >= POSE_STABLE_MS) firePose("prev")
                    }
                    else -> setStatus("举手或握拳")
                }
            }

            PosePhase.LOCKED -> {
                setStatus("已锁定·收手解锁")
            }
        }
    }

    private fun firePose(direction: String) {
        posePhase = PosePhase.LOCKED
        onGesture(direction, "pose")
    }

    /** 0 拳头 / 1 手掌 / 2 半握 */
    private fun classifyPose(lm: List<NormalizedLandmark>): Int {
        val wrist = lm[0]
        // (PIP, TIP) 对：食指 6/8、中指 10/12、无名 14/16、小指 18/20
        val pairs = intArrayOf(6, 8, 10, 12, 14, 16, 18, 20)
        var extended = 0
        var i = 0
        while (i < pairs.size) {
            val pip = lm[pairs[i]]
            val tip = lm[pairs[i + 1]]
            if (dist(wrist, tip) > dist(wrist, pip) * 1.15) extended++
            i += 2
        }
        return when {
            extended <= 1 -> 0
            extended >= 3 -> 1
            else -> 2
        }
    }

    // ======================= wave 模式 =======================

    private fun onFrameWave(now: Long, landmarks: List<NormalizedLandmark>?, cfg: GestureConfig) {
        if (landmarks == null || landmarks.size < 21) {
            onWaveNoHand(now)
            return
        }
        absentSince = 0L

        val wrist = landmarks[0]
        val size = handSize(landmarks)

        // 帧间速度（用于"静止"判定）
        var frameSpeed = 0.0
        if (lastFrameT != 0L) {
            val dtf = (now - lastFrameT).toDouble() / 1000.0
            if (dtf > 0.0) {
                frameSpeed = hypot(
                    (wrist.x() - lastFrameX).toDouble(),
                    (wrist.y() - lastFrameY).toDouble()
                ) / dtf
            }
        }
        lastFrameT = now
        lastFrameX = wrist.x()
        lastFrameY = wrist.y()

        // 手出现 → 进入预热
        if (wavePhase == WavePhase.SEARCHING) {
            wavePhase = WavePhase.WARMUP
            handSeenAt = now
            buf.clear()
            stillSince = 0L
        }

        // 手太小（太远）视为不可用，等靠近再说
        if (size < MIN_HAND_SIZE) {
            buf.clear()
            stillSince = 0L
            setStatus("手太远")
            return
        }

        buf.addLast(Sample(now, wrist.x(), wrist.y(), size))
        while (buf.size > 48) buf.removeFirst()
        while (buf.isNotEmpty() && now - buf.first().t > 800) buf.removeFirst()

        // 静止累计
        if (frameSpeed >= STILL_SPEED) {
            stillSince = 0L
        } else if (stillSince == 0L) {
            stillSince = now
        }

        when (wavePhase) {
            WavePhase.WARMUP -> {
                setStatus("预热中…")
                if (now - handSeenAt >= ARM_DELAY_MS) {
                    wavePhase = WavePhase.READY
                    buf.clear()
                    stillSince = 0L
                    setStatus("就绪")
                }
            }

            WavePhase.LOCKED -> {
                setStatus("已锁定·收手或停0.6s")
                if (stillSince != 0L && now - stillSince >= STILL_MS) {
                    wavePhase = WavePhase.READY
                    buf.clear()
                    stillSince = 0L
                    setStatus("就绪")
                }
            }

            WavePhase.READY -> {
                setStatus("就绪")
                if (now - lastTrigger < cfg.cooldownMs) return

                val old = buf.lastOrNull { now - it.t >= WINDOW_MS } ?: return
                val dt = (now - old.t).toFloat()
                if (dt < MIN_DT_MS) return

                val dx = wrist.x() - old.x
                val dy = wrist.y() - old.y
                val speed = hypot(dx.toDouble(), dy.toDouble()) / (dt / 1000.0)
                if (speed < MIN_SPEED) return

                val thr = cfg.sensitivity
                val horizontal = abs(dx) > thr && abs(dx) > abs(dy) * DOMINANCE
                val vertical = abs(dy) > thr && abs(dy) > abs(dx) * DOMINANCE

                if (cfg.horizontalEnabled && horizontal) {
                    var next = dx < 0f
                    if (cfg.invertHorizontal) next = !next
                    fireWave(now, if (next) "next" else "prev", "h")
                } else if (cfg.verticalEnabled && vertical) {
                    fireWave(now, if (dy < 0f) "next" else "prev", "v")
                }
            }

            WavePhase.SEARCHING -> {
                setStatus("等待手…")
            }
        }
    }

    private fun fireWave(now: Long, direction: String, axis: String) {
        lastTrigger = now
        wavePhase = WavePhase.LOCKED
        buf.clear()
        stillSince = 0L
        onGesture(direction, axis)
    }

    private fun onWaveNoHand(now: Long) {
        buf.clear()
        lastFrameT = 0L
        stillSince = 0L
        if (absentSince == 0L) absentSince = now
        if (now - absentSince >= RETRACT_MS) {
            wavePhase = WavePhase.SEARCHING
            handSeenAt = 0L
        }
        setStatus("无手")
    }

    // ======================= 工具 =======================

    private fun handSize(lm: List<NormalizedLandmark>): Float {
        val wrist = lm[0]
        val midMcp = lm[9]
        return hypot(
            (wrist.x() - midMcp.x()).toDouble(),
            (wrist.y() - midMcp.y()).toDouble()
        ).toFloat()
    }

    private fun dist(a: NormalizedLandmark, b: NormalizedLandmark): Double {
        return hypot((a.x() - b.x()).toDouble(), (a.y() - b.y()).toDouble())
    }

    private fun setStatus(label: String) {
        if (label != lastStatus) {
            lastStatus = label
            onStatus(label)
        }
    }
}
