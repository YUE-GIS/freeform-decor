# freeform-decor 维护与系统升级适配指南

> 本文档记录 `freeform-decor` 的全部底层依赖点（LSPosed Hook 与隐藏 API 反射）、系统升级影响评估，以及未来 Android QPR / Android 17 升级失效时的快速排查与修复流程。

---

## 1. 系统升级兼容性总览

| 升级类型 | 预期兼容性 | 说明 |
| --- | --- | --- |
| **Pixel 每月安全补丁** | 99% 直接可用 | 底层 `WMS`/`ATM`/`VirtualDisplay` 接口月更几乎不变动。 |
| **季度更新（QPR1 / QPR2 / QPR3）** | 大概率可用，少数需微调 | 仅 `SystemBackHook` 依赖的 SystemUI 返回手势内部类偶尔会重构。 |
| **Android 大版本（如 16 → 17）** | 需检查并小幅适配 | 重点核对下方 3 组隐藏接口与 Hook 点。 |

### 安全性设计（为什么不易卡开机）
- 全局总共只有 **4 个 Hook 点**，全部包裹 `try/catch` 兜底。
- `system_server` 侧的 2 个 Hook **严格通过 `mDisplayInfo.name.startsWith("ffdecor-vd-")` 隔离**，对系统原生显示器和普通应用完全透传无副作用。
- 任意单个 Hook 失效只会使对应子功能降级（例如侧滑返回不再路由到小窗、或切小窗时应用重新加载），**不会导致系统无限重启**。

---

## 2. 底层依赖清单（按升级易变程度排序）

### 2.1 高风险：SystemUI 返回手势路由
- **文件**：[SystemBackHook.java](src/com/wb/ffdecor/SystemBackHook.java)、[SystemBackTriggerHook.java](src/com/wb/ffdecor/SystemBackTriggerHook.java)、[SystemBackMotionHook.java](src/com/wb/ffdecor/SystemBackMotionHook.java)
- **宿主进程**：`com.android.systemui`
- **Hook 点**：
  1. `com.android.systemui.navigationbar.gestural.EdgeBackGestureHandler$1..12` → `triggerBack()`
     - 当前已通过 `$1..$12` 循环查找声明了 `triggerBack()` 的匿名内部类，可自动抵御匿名类编号漂移。
  2. `com.android.systemui.navigationbar.gestural.EdgeBackGestureHandler` → `onMotionEvent(...)`（回退 `onInputEvent(...)`）
     - 用于读取主屏真实点击坐标，点击主屏应用时立刻把返回手势焦点切回主屏（失败时自动回退到 `ACTION_OUTSIDE` 兜底）。
  3. `com.android.wm.shell.back.BackAnimationController$BackAnimationImpl` → `onBackMotion(...)`
- **失效表现**：
  - 侧边返回手势不再发送到小窗，而是直接让主屏应用返回（小窗其他功能完全正常）。
  - `logcat -s FFDECOR:*` 中出现 `failed to locate EdgeBackGestureHandler BackCallback.triggerBack` 或 `hook BackAnimationImpl.onBackMotion failed`。
- **修复方法**：
  - 导出设备上的 `/system_ext/priv-app/SystemUIGoogle/SystemUIGoogle.apk`（或用 `dexdump`/`jadx` 查 `EdgeBackGestureHandler` 和 `BackAnimationController`），确认新方法名或类名并更新 `SystemBackHook.java`。

---

### 2.2 中风险：SystemUI 侧隐藏 API 反射
- **文件**：[VdManager.java](src/com/wb/ffdecor/VdManager.java)、[VdInput.java](src/com/wb/ffdecor/VdInput.java)、[VdWindowUtil.java](src/com/wb/ffdecor/VdWindowUtil.java)
- **宿主进程**：`com.android.systemui`
- **反射清单**：

| 类 / 服务 | 方法 / 字段 | 用途 | 失效表现 |
| --- | --- | --- | --- |
| `android.app.ActivityTaskManager` | `getService()` | 获取 `IActivityTaskManager` | 小窗管理器启动失败（`VdManager.bind failed`） |
| `IActivityTaskManager` | `getTasks(...)`（自动探测 4/3/2/1 参数） | 枚举主屏/虚拟屏任务（Android 11 自动走 `getTasks(int)`） | 无法“当前应用转小窗”、关闭/全屏无法迁移任务 |
| `IActivityTaskManager` | `moveRootTaskToDisplay` / `moveStackToDisplay` | 主屏 ↔ 虚拟屏无感迁移任务（Android 11 自动降级为 `moveStackToDisplay`） | 无法当前应用转小窗 / 下拉全屏 / 后台保活关闭 |
| `IActivityTaskManager` | `removeTask(int)` | 保留反射（当前已尽量不调用） | 无直接影响 |
| `IActivityTaskManager` | `setFocusedRootTask` / `setFocusedStack` / `setFocusedTask` / `focusTopTask` / `startActivityFromRecents` + `VdFocusKick` | 全屏还原与后台关闭后稳定窗口焦点（确保 `ViewRootImpl` 收到焦点不丢 `KEYCODE_BACK`） | 全屏还原后返回键无反应或需再点一次画面 |
| `android.view.WindowManagerGlobal` | `getWindowManagerService()` | 获取 `IWindowManager` | `VdManager.bind failed` |
| `IWindowManager` | `setDisplayImePolicy(int, int)` / `setShouldShowIme(int, boolean)` | 强制虚拟屏输入法显示在主屏（Android 11 自动降级为 `setShouldShowIme(vdId, false)`） | 键盘弹在小窗内而非主屏底部 |
| `IWindowManager` | `setRemoveContentMode(int, int)` | 虚拟屏销毁时保留任务不杀进程 | 仅作双保险，主流程已主动迁回主屏后台 |
| `android.window.WindowOrganizer` / `WindowContainerTransaction` | `applyTransaction` / `reorder(WindowContainerToken, boolean)` | 关闭小窗时把任务压到主屏最底层 | 关闭小窗后该应用会弹到主屏最前面 |
| `android.hardware.input.InputManagerGlobal` | `getInstance().injectInputEvent(InputEvent, int)` + `InputEvent.setDisplayId(int)` | 多点触控与返回键注入到虚拟屏 | 小窗画面可看但无法点击/滑动 |
| `android.hardware.display.DisplayManager` | 隐藏标志位常量：`0x4c49`（`PUBLIC \| OWN_CONTENT_ONLY \| SUPPORTS_TOUCH \| TRUSTED \| OWN_DISPLAY_GROUP \| OWN_FOCUS`） | 创建可触摸受信任虚拟屏 | `createVirtualDisplay` 抛 `SecurityException` 或返回 `null` |
| `WindowManager.LayoutParams` | `setTrustedOverlay()` / `privateFlags \|= 0x20000000` | 标记受信任悬浮窗，避免权限弹窗触发防劫持无法点击 | 系统权限弹窗/安装器“允许”按钮点不动 |

- **特别注意（Pixel 8 Android 16 已踩过的坑）**：
  - 严禁在 `com.android.systemui` 中传递 `VIRTUAL_DISPLAY_FLAG_ALWAYS_UNLOCKED` 或 `VIRTUAL_DISPLAY_FLAG_SECURE`，会触发权限不足的 `SecurityException`。

---

### 2.3 低风险：`system_server` 防重载补丁
- **文件**：[SystemServerHook.java](src/com/wb/ffdecor/SystemServerHook.java)、[DisplayConfigHook.java](src/com/wb/ffdecor/DisplayConfigHook.java)、[RelaunchGuardHook.java](src/com/wb/ffdecor/RelaunchGuardHook.java)
- **宿主进程**：`android`（系统框架，修改后需重启手机生效）
- **Hook 点**：
  1. `com.android.server.wm.DisplayContent.computeScreenConfiguration(...)`（`hookAllMethods`，按参数类型动态查找 `Configuration`）
     - 读取内部字段/方法：`mDisplayInfo.name`、`mWmService`、`getDefaultDisplayContentLocked()`、`getConfiguration()`。
  2. `com.android.server.wm.ActivityRecord.shouldRelaunchLocked(...)`（`hookAllMethods`，读取 `args[0]` 作为 `changes` 掩码）
     - 读取内部字段/方法：`getDisplayContent()` / `mDisplayContent`、`getTask()` / `task`、`mTaskId`。
- **失效表现**：
  - 仅在切小窗或下拉全屏时，激励广告（PixAI 等）或视频/游戏页面重新加载、黑屏或消失；普通小窗打开与操作仍正常。

---

## 3. 升级后快速自检与排障流程

系统更新重启后，连上电脑执行以下 3 条命令即可在 10 秒内定位所有问题：

### 第一步：查看启动与 Hook 日志
```powershell
adb logcat -d -v time -s FFDECOR:* FFDECOR_SYS:*
```
正常应看到：
- `FFDECOR_SYS`: `hooked DisplayContent.computeScreenConfiguration count=1`（或 `>=1`）
- `FFDECOR_SYS`: `hooked ActivityRecord.shouldRelaunchLocked count=1`（或 `>=1`）
- `FFDECOR`: `hooked EdgeBackGestureHandler$...triggerBack count=1`
- `FFDECOR`: `hooked EdgeBackGestureHandler.onInputEvent count=1`
- `FFDECOR`: `hooked BackAnimationImpl.onBackMotion count=1`
- `FFDECOR`: `VdManager started (flags=0x4c49)`

### 第二步：使用内置探针查看最新隐藏 API 签名
```powershell
adb logcat -c
adb shell "am broadcast -a com.wb.ffdecor.DUMP"
Start-Sleep -Seconds 2
adb logcat -d -v time -s FFDECOR:*
```
[Probe.java](src/com/wb/ffdecor/Probe.java) 会打印出当前系统版本 `IActivityTaskManager`、`IWindowManager`、`DisplayManager` 与 `TaskInfo` 的实际方法签名与字段，直接对照修改反射参数即可。

### 第三步：紧急止损（若升级后异常）
- **仅小窗异常**：在 LSPosed Manager 取消勾选 `系统界面`，执行 `adb shell "su -c 'pkill -f com.android.systemui'"` 立即恢复。
- **怀疑 `system_server` Hook 异常**：在 LSPosed Manager 取消勾选 `系统框架` 并重启手机；或通过 KernelSU 安全模式禁用 `zygisk_lsposed`。

---

## 4. 构建约束备忘

- 本项目使用轻量原生工具链 [build.ps1](build.ps1)（`javac --release 8` + `d8` 34.0.0 + `aapt2` + `zipalign` + `apksigner`），零 Gradle 依赖。
- **严禁在 Java 源码中使用匿名内部类或 Lambda 表达式**：`d8 8.2` 处理 `--release 8` 的匿名类 / NestHost 属性时会抛 NPE，所有回调和 `Runnable` 均需写成独立的包级命名类。
- 仅修改 `com.android.systemui` 侧代码时，装完 APK 后只需 `pkill -f com.android.systemui` 即可热生效；只有修改 `SystemServerHook` / `DisplayConfigHook` / `RelaunchGuardHook` 时才需要重启手机。
