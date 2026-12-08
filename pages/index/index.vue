<template>
  <view class="page">
    <view class="header">
      <text class="title">隔空翻页</text>
      <text class="subtitle">前置摄像头挥手 → 自动翻页（个人自用）</text>
    </view>

    <!-- 状态 -->
    <view class="card">
      <view class="row">
        <text class="label">无障碍服务</text>
        <text :class="['badge', a11yOn ? 'ok' : 'bad']">{{ a11yOn ? '已开启' : '未开启' }}</text>
      </view>
      <view class="row">
        <text class="label">识别服务</text>
        <text :class="['badge', running ? 'ok' : 'bad']">{{ running ? '运行中' : '已停止' }}</text>
      </view>

      <view class="btn-row">
        <button class="btn ghost" size="mini" @click="refreshStatus">刷新状态</button>
        <button class="btn ghost" size="mini" @click="openA11y">去开启无障碍</button>
        <button class="btn ghost" size="mini" @click="requestPerm">相机权限</button>
      </view>

      <view class="btn-row">
        <button class="btn ghost" size="mini" @click="openOverlay">悬浮窗权限</button>
      </view>

      <view class="btn-row">
        <button class="btn primary" :disabled="running" @click="startDetect">启动识别</button>
        <button class="btn danger" :disabled="!running" @click="stopDetect">停止识别</button>
      </view>
    </view>

    <!-- 参数 -->
    <view class="card">
      <text class="card-title">手势模式</text>
      <view class="seg">
        <view :class="['seg-item', form.mode === 'wave' ? 'active' : '']" @click="form.mode = 'wave'">
          <text>挥手</text>
        </view>
        <view :class="['seg-item', form.mode === 'pose' ? 'active' : '']" @click="form.mode = 'pose'">
          <text>姿势</text>
        </view>
      </view>
      <text class="hint">姿势：握拳=下一页，张开手掌=上一页；翻一次后需收回手再举一次。</text>

      <text class="card-title">翻页方式</text>
      <view class="seg">
        <view :class="['seg-item', form.actionMode === 'swipe' ? 'active' : '']" @click="form.actionMode = 'swipe'">
          <text>滑动手势</text>
        </view>
        <view :class="['seg-item', form.actionMode === 'tap' ? 'active' : '']" @click="form.actionMode = 'tap'">
          <text>点击左右</text>
        </view>
      </view>

      <view class="field">
        <text class="label">目标包名</text>
        <input class="input" v-model="form.targetPackage" placeholder="com.tencent.weread" />
      </view>

      <view class="row">
        <text class="label">仅目标应用生效</text>
        <switch :checked="form.onlyTarget" color="#38bdf8" @change="e => (form.onlyTarget = e.detail.value)" />
      </view>

      <view class="row">
        <text class="label">左右翻转（方向反了再开）</text>
        <switch :checked="form.invertHorizontal" color="#38bdf8" @change="e => (form.invertHorizontal = e.detail.value)" />
      </view>

      <view class="row">
        <text class="label">启用上下挥</text>
        <switch :checked="form.verticalEnabled" color="#38bdf8" @change="e => (form.verticalEnabled = e.detail.value)" />
      </view>

      <view class="field">
        <view class="row">
          <text class="label">灵敏度</text>
          <text class="value">{{ form.sensitivity.toFixed(2) }}</text>
        </view>
        <slider :value="form.sensitivity * 100" :min="4" :max="30" :step="1" activeColor="#38bdf8"
          @change="e => (form.sensitivity = e.detail.value / 100)" />
      </view>

      <view class="field">
        <view class="row">
          <text class="label">防抖冷却</text>
          <text class="value">{{ form.cooldownMs }} ms</text>
        </view>
        <slider :value="form.cooldownMs" :min="300" :max="2000" :step="100" activeColor="#38bdf8"
          @change="e => (form.cooldownMs = e.detail.value)" />
      </view>

      <view class="field">
        <view class="row">
          <text class="label">识别帧率</text>
          <text class="value">{{ form.detectFps }} fps</text>
        </view>
        <slider :value="form.detectFps" :min="5" :max="30" :step="1" activeColor="#38bdf8"
          @change="e => (form.detectFps = e.detail.value)" />
      </view>

      <button class="btn primary block" @click="saveConfig">保存参数</button>
    </view>

    <!-- 日志 -->
    <view class="card">
      <view class="row">
        <text class="card-title">事件日志</text>
        <text class="link" @click="logs = []">清空</text>
      </view>
      <scroll-view scroll-y class="log-box">
        <text v-if="logs.length === 0" class="log-empty">暂无事件，启动后挥手试试</text>
        <text v-for="(l, i) in logs" :key="i" class="log-line">{{ l }}</text>
      </scroll-view>
    </view>

    <view class="footer">
      <text class="hint">白天使用效果最佳；暗光下识别率会下降。个人自用，不上架。</text>
    </view>
  </view>
</template>

<script>
// #ifdef APP-PLUS
import * as GP from '@/uni_modules/gesture-paging'
// #endif

export default {
  data() {
    return {
      a11yOn: false,
      running: false,
      logs: [],
      form: {
        targetPackage: 'com.tencent.weread',
        onlyTarget: true,
        actionMode: 'swipe',
        mode: 'wave',
        horizontalEnabled: true,
        verticalEnabled: false,
        invertHorizontal: false,
        sensitivity: 0.12,
        cooldownMs: 900,
        detectFps: 12
      }
    }
  },
  onLoad() {
    this.initListeners()
    this.loadConfig()
    this.refreshStatus()
  },
  onShow() {
    this.refreshStatus()
  },
  methods: {
    initListeners() {
      // #ifdef APP-PLUS
      GP.setListeners(
        (msg) => this.pushLog('手势事件: ' + msg),
        (msg) => this.pushLog('错误: ' + msg)
      )
      // #endif
    },
    loadConfig() {
      // #ifdef APP-PLUS
      try {
        const c = GP.getConfig()
        if (c) this.form = Object.assign({}, this.form, c)
      } catch (e) {
        console.log('loadConfig error', e)
      }
      // #endif
    },
    refreshStatus() {
      // #ifdef APP-PLUS
      try {
        this.a11yOn = GP.isAccessibilityEnabled()
        this.running = GP.isRunning()
      } catch (e) {
        console.log('refreshStatus error', e)
      }
      // #endif
    },
    openA11y() {
      // #ifdef APP-PLUS
      GP.openAccessibilitySettings()
      uni.showToast({ title: '请在系统设置里开启「隔空翻页」', icon: 'none' })
      // #endif
    },
    openOverlay() {
      // #ifdef APP-PLUS
      GP.openOverlaySettings()
      uni.showToast({ title: '请允许「显示在其他应用上层」', icon: 'none' })
      // #endif
    },
    requestPerm() {
      // #ifdef APP-PLUS
      GP.requestCameraPermission((granted) => {
        this.pushLog('相机权限: ' + (granted ? '已授予' : '被拒绝'))
        uni.showToast({ title: granted ? '权限已授予' : '权限被拒绝', icon: 'none' })
      })
      // #endif
    },
    saveConfig() {
      // #ifdef APP-PLUS
      try {
        GP.setConfig(this.form)
        uni.showToast({ title: '参数已保存', icon: 'none' })
        this.pushLog('参数已保存')
      } catch (e) {
        this.pushLog('保存失败: ' + e)
      }
      // #endif
    },
    startDetect() {
      // #ifdef APP-PLUS
      if (!this.a11yOn) {
        uni.showToast({ title: '请先开启无障碍服务', icon: 'none' })
        return
      }
      try {
        GP.setConfig(this.form)
        const ok = GP.start()
        this.running = GP.isRunning() || ok
        this.pushLog(ok ? '识别服务已启动' : '启动失败，请检查相机权限')
        if (ok) uni.showToast({ title: '已启动，去微信读书挥手吧', icon: 'none' })
      } catch (e) {
        this.pushLog('启动异常: ' + e)
      }
      // #endif
    },
    stopDetect() {
      // #ifdef APP-PLUS
      try {
        GP.stop()
        this.running = false
        this.pushLog('识别服务已停止')
      } catch (e) {
        this.pushLog('停止异常: ' + e)
      }
      // #endif
    },
    pushLog(msg) {
      const t = new Date()
      const hh = String(t.getHours()).padStart(2, '0')
      const mm = String(t.getMinutes()).padStart(2, '0')
      const ss = String(t.getSeconds()).padStart(2, '0')
      this.logs.unshift(`[${hh}:${mm}:${ss}] ${msg}`)
      if (this.logs.length > 100) this.logs.pop()
    }
  }
}
</script>

<style>
.page {
  min-height: 100vh;
  background-color: #0f172a;
  padding: 24rpx;
  box-sizing: border-box;
}
.header {
  padding: 16rpx 8rpx 24rpx;
}
.title {
  display: block;
  font-size: 44rpx;
  font-weight: 700;
  color: #f8fafc;
}
.subtitle {
  display: block;
  margin-top: 8rpx;
  font-size: 24rpx;
  color: #94a3b8;
}
.card {
  background-color: #1e293b;
  border-radius: 20rpx;
  padding: 24rpx;
  margin-bottom: 20rpx;
}
.card-title {
  font-size: 30rpx;
  font-weight: 600;
  color: #e2e8f0;
}
.row {
  display: flex;
  flex-direction: row;
  align-items: center;
  justify-content: space-between;
  padding: 12rpx 0;
}
.label {
  font-size: 28rpx;
  color: #cbd5e1;
}
.value {
  font-size: 26rpx;
  color: #38bdf8;
}
.badge {
  font-size: 24rpx;
  padding: 4rpx 16rpx;
  border-radius: 999rpx;
}
.badge.ok {
  background-color: rgba(34, 197, 94, 0.15);
  color: #4ade80;
}
.badge.bad {
  background-color: rgba(239, 68, 68, 0.15);
  color: #f87171;
}
.btn-row {
  display: flex;
  flex-direction: row;
  gap: 16rpx;
  margin-top: 16rpx;
}
.btn {
  flex: 1;
  font-size: 26rpx;
  border-radius: 12rpx;
  border: none;
  line-height: 2.4;
}
.btn.primary {
  background-color: #38bdf8;
  color: #06263a;
}
.btn.danger {
  background-color: #ef4444;
  color: #fff;
}
.btn.ghost {
  background-color: #334155;
  color: #e2e8f0;
}
.btn.block {
  width: 100%;
  margin-top: 20rpx;
}
.seg {
  display: flex;
  flex-direction: row;
  background-color: #0f172a;
  border-radius: 12rpx;
  padding: 6rpx;
  margin: 12rpx 0 16rpx;
}
.seg-item {
  flex: 1;
  text-align: center;
  padding: 14rpx 0;
  border-radius: 10rpx;
  color: #94a3b8;
  font-size: 26rpx;
}
.seg-item.active {
  background-color: #38bdf8;
  color: #06263a;
  font-weight: 600;
}
.field {
  margin-top: 12rpx;
}
.input {
  background-color: #0f172a;
  border-radius: 10rpx;
  padding: 16rpx 20rpx;
  color: #e2e8f0;
  font-size: 26rpx;
  margin-top: 8rpx;
}
.link {
  color: #38bdf8;
  font-size: 24rpx;
}
.log-box {
  height: 360rpx;
  margin-top: 12rpx;
}
.log-empty {
  color: #64748b;
  font-size: 24rpx;
}
.log-line {
  display: block;
  font-size: 24rpx;
  color: #cbd5e1;
  line-height: 1.8;
  font-family: monospace;
}
.footer {
  padding: 8rpx;
}
.hint {
  font-size: 22rpx;
  color: #64748b;
}
</style>
