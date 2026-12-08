# 隔空翻页 (Gesture Paging)

用手机**前置摄像头**识别隔空挥手，通过**无障碍服务**向屏幕注入滑动/点击，实现自己在用微信读书时「挥手翻页」。个人自用、不上架。

## 能做什么

- 在摄像头前**左右挥手** → 设备自动翻页（默认左挥=下一页，右挥=上一页）
- 可选「点击左右」模式：点屏幕右侧翻下一 页、左侧翻上一页
- 只在你指定的 App（默认微信读书 `com.tencent.weread`）前台时生效
- 灵敏度、防抖冷却、识别帧率可调
- 事件日志实时回显，方便调参

## 原理

```
前置摄像头(CameraX) ──帧──▶ MediaPipe HandLandmarker ──手部关键点──▶
  挥手方向判定 ──▶ 无障碍服务 dispatchGesture ──▶ 微信读书翻页
```

- **为什么用前台服务**：切到微信读书后，本 App 的 WebView 会退到后台，相机被系统停用；只有**前台服务（camera 类型）**能持续取帧。
- **为什么用无障碍**：普通 App 不能向别的 App 注入触摸事件；无障碍服务可通过 `dispatchGesture` 合法实现（仅本机、需用户手动开启）。

## 目录结构

```
Gesture_Paging/
├─ manifest.json / pages.json / main.js / App.vue / uni.scss / index.html
├─ pages/index/index.vue                     # 控制台 UI（状态/开关/参数/日志）
└─ uni_modules/gesture-paging/
   ├─ package.json
   └─ utssdk/
      ├─ interface.uts                       # 前端类型与函数签名
      └─ app-android/
         ├─ index.uts                        # JS ↔ Kotlin 桥接
         ├─ config.json                      # 依赖/最低 SDK
         ├─ AndroidManifest.xml              # 权限 + 两个 Service
         ├─ GestureConfig.kt                 # 配置 + SharedPreferences
         ├─ NativeGesture.kt                 # 对 UTS 暴露的门面
         ├─ HandMotionDetector.kt            # 挥手方向判定
         ├─ TurnAccessibilityService.kt      # 注入滑动/点击
         ├─ GestureCameraService.kt          # 相机 + MediaPipe 前台服务
         ├─ res/xml/accessibility_service_config.xml
         ├─ res/values/strings.xml
         └─ assets/hand_landmarker.task      # MediaPipe 模型(~7.5MB)
```

## 运行步骤（HBuilderX）

> 含原生 Kotlin 的 UTS 插件**不能用标准基座**，必须用「自定义调试基座」。

1. 用 HBuilderX（≥ 4.25）打开本目录。
2. `manifest.json` → 基础配置，填入 DCloud 的 **AppID**（用于制作自定义基座）。
3. 真机连接后：`运行 → 运行到手机或模拟器 → 制作自定义调试基座`（勾选 Android，待打包完成）。
4. 用自定义基座运行到**安卓手机**。
5. App 内操作顺序：
   1. 点「相机权限」→ 允许相机（Android 13+ 也允许通知）。
   2. 点「去开启无障碍」→ 系统设置里找到「隔空翻页」并开启。
   3. 点「启动识别」。
   4. 切到微信读书看书 → 在前摄前**挥手**翻页。
6. 方向反了：回 App 打开「左右翻转」再试；误触多：调低灵敏度或加大冷却。

## 参数说明

| 参数 | 含义 | 默认 |
|------|------|------|
| 翻页方式 | `swipe` 滑动 / `tap` 点击左右 | swipe |
| 目标包名 | 仅该 App 生效 | `com.tencent.weread` |
| 仅目标应用生效 | 关闭则任意 App 都会注入 | 开 |
| 左右翻转 | 前摄镜像导致方向反了就开 | 关 |
| 启用上下挥 | 竖向手势（上=下一页） | 关 |
| 灵敏度 | 归一化位移阈值，越小越灵敏 | 0.12 |
| 防抖冷却 | 两次触发最小间隔(ms) | 900 |
| 识别帧率 | 期望检测帧率(fps) | 12 |

## 已知风险 / 排错

- **compileSdk 34**：CameraX 1.3.x 与 MediaPipe 0.10.14 需要 compileSdk 34。若本地 HBuilderX 的 uni-app SDK 仍是 31 会编译失败。降级方案：CameraX 改 `1.2.3`，并把手动 RGBA_8888→Bitmap 自行实现（去掉 `proxy.toBitmap()`）。详见 `开发文档.md` 第 10 节。
- **自定义基座必须**：UTS + 原生 Kotlin 改动后需重新制作基座，否则看不到新服务。
- **切后台/锁屏**：系统可能回收相机；保持前台服务通知常驻，必要时把本 App 加入电池白名单。
- **暗光/远距离**：白天、手离镜头 30–80cm 效果最佳；手太小（<0.08）会被忽略以防误触。
- **无障碍被系统杀**：部分 ROM 会自动关闭无障碍，需在系统里允许自启动/后台常驻。
- **首帧延迟**：MediaPipe 初始化约 1–2 秒，刚启动时多等一会儿再挥。

## 打包

```bash
# 云端打包：HBuilderX → 发行 → 原生App-云打包（勾选 Android，使用自有证书）
```
个人使用可直接用 DCloud 公共测试证书；正式自签更稳妥。打包产物为 APK，侧载安装即可。

## 备注

- 仅 Android（`app-android`），iOS 未实现（iOS 无法注入其它 App 触摸）。
- 模型来源：MediaPipe `hand_landmarker.task` float16。
- 本工程为个人自用，识别与注入均在本机完成，无任何网络上传。
