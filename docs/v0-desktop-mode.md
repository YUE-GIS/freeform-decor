# Pixel 8 小窗（freeform + 桌面装饰）验证

> 自绘贴条（LSPosed 模块）见 [`module/`](module/README.md)：贴着 freeform 窗口画标题栏、
> 拖动 / 缩放 / 最大化 / 最小化收球，不需要桌面模式。**本文件记录的是桌面模式那条早期路线**（已放弃）。

验证日期：2026-12-03
设备：Pixel 8 / Android 16 (API 36) / KernelSU + LSPosed

## 结论

**A 方案成立，且不需要写模块。** 只要绕过系统对"桌面模式"的三个限制，普通 freeform 窗口就能拿到
完整装饰：标题栏（应用图标 + 名称 + 窗口菜单）、最小化、最大化、关闭，以及跟手拖动与缩放。

实测结果（2026-12-03 17:40-17:47）：

| 能力 | 结果 | 证据 |
|---|---|---|
| 标题栏 + 关闭/最小化/最大化 | 可用 | 截图 build-out/decor_test1.png |
| 拖动 | 跟手 | bounds `(151,252)-(928,1980)` → `(421,667)-(1198,2395)` |
| 缩放 | 跟手 | 抓右下角拖 320px，高度 `1728` → `1408` |
| 普通应用启动 | 仍全屏，无副作用 | `mWindowingMode=fullscreen` |

## 为什么原来不行

Android 16 删掉了手机端 freeform 的装饰路径（`config_freeformWindowManagement` 资源已不存在），
只剩桌面模式（Desktop windowing）那一套。它在手机上被三道判断挡住：

1. `com.android.internal.R.bool.config_isDesktopModeSupported` = false
2. `com.android.internal.R.bool.config_canInternalDisplayHostDesktops` = false
3. `persist.wm.debug.desktop_mode_enforce_device_restrictions` = true（默认，强制设备白名单）

对应源码（已存档在本目录）：
- `DesktopModeStatus.java` → `canEnterDesktopMode()` / `isDeviceEligibleForDesktopMode()`
- `DesktopDisplayEventHandler.kt` → `canDesktopFirstModeBeEnabledOnDefaultDisplay`
- `DesktopModeFlags.java` → `isDesktopModeForcedEnabled()` / ToggleOverride

## 落地步骤（三步，全部可逆）

### 1. 覆盖 5 个 framework 资源（root）

`enable_desktop_overlays.sh` 做的事：

```
cmd overlay fabricate --target android --name dm_supported  android:bool/config_isDesktopModeSupported 0x12 0xffffffff
cmd overlay fabricate --target android --name dm_internal   android:bool/config_canInternalDisplayHostDesktops 0x12 0xffffffff
cmd overlay fabricate --target android --name dm_devopt     android:bool/config_isDesktopModeDevOptionSupported 0x12 0xffffffff
cmd overlay fabricate --target android --name dm_maxtasks   android:integer/config_maxDesktopWindowingActiveTasks 0x10 0x5
cmd overlay fabricate --target android --name dm_homebehind android:bool/config_showHomeBehindDesktop 0x12 0xffffffff
```

要点：`0x12` 是 `TYPE_INT_BOOLEAN`，`0xffffffff` 表示 true；`0x10` 是 `TYPE_INT_DEC`。
每个 fabricate 之后必须 `cmd overlay enable com.android.shell:<name>`。

### 2. 打开桌面体验的开发开关

```
settings put global development_override_desktop_mode_features 1
```

对应 `DesktopModeFlags.getToggleOverrideFromSystem()`，置 1 后 `isDesktopModeForcedEnabled()` 为 true。

### 3. 关掉设备白名单限制

```
setprop persist.wm.debug.desktop_mode_enforce_device_restrictions false
```

对应 `ENFORCE_DEVICE_RESTRICTIONS`，关掉后 `isDeviceEligibleForDesktopMode()` 直接返回 true。

改完需要**重启**（framework 资源与 flag 都在 system_server / SystemUI 启动时读取）。

## 如何用

```
adb shell am start --windowingMode 5 -n <包名>/<Activity>
adb shell am task resize <taskId> <left> <top> <right> <bottom>
```

注意 `--bounds` 参数在这个构建上不存在（`Unknown option: --bounds`），只能用 `am task resize`。

### 重要限制：装饰版窗口不在当前应用之上，而在独立"桌面空间"里

桌面模式的窗口不是浮层，而是被收进一个独立 root task。实测任务树：

```
Task{#223 name=Desk  mode=freeform  visible=true}        ← 整个桌面空间到前台
   ├─ Task{#227 calculator  rootTaskId=223  mode=freeform}
   └─ Task{#225 settings    rootTaskId=223  mode=freeform}
Task{#226 chrome  visible=false}                          ← 原应用被直接置为不可见
Task{#218 com.android.wm.shell.desktop_wallpaper}         ← Desk 自带壁纸 Activity
```

所以 `am start --windowingMode 5` 在有前台应用时，效果是**把 Desk 整个顶到前面**，
原来的应用被遮挡并标记不可见 —— 不是"在当前应用上叠一个小窗"。

**AOSP 的取舍（本质）**：

| 想要 | 代价 |
|---|---|
| 有装饰（标题栏 －□✕、跟手拖动缩放） | 窗口活在 Desk 独立空间里，切走就看不到 |
| 浮在当前应用之上 | 必须关掉桌面模式，回到无装饰 freeform（只能 `am task resize` + 返回键关闭） |

国产 ROM 之所以两全，是因为它们在 **SystemUI 里自绘装饰层挂到默认 display 的 freeform task 上**，
没走 Desk 这条路 —— AOSP 没有这层，要做只能自己写（hook `DesktopModeWindowDecoration` 的装饰逻辑，
或在 SystemUI 里给普通 freeform task 挂 `SurfaceControl` 装饰）。

### 原生入口：最近任务 → 应用名 → 「桌面」

**不需要装任何东西**。桌面模式启用后，Pixel Launcher 的最近任务卡片菜单里会多出一项「桌面」
（对应 `DesktopSystemShortcut`，菜单顺序：应用信息 / 分屏 / **桌面** / 暂停应用 / 屏幕截图 / 选择 / 清除）。

点它 → 应用以带完整装饰的窗口落到壁纸上（标题栏 － □ ✕），实测 `mWindowingMode=freeform`，
`mBounds=Rect(151,279 - 928,2007)`。同一桌面工作区可以并存多个窗口
（实测「设置」+「计算器」两窗同时打开，最近任务里出现一张「桌面设备」卡片代表整个工作区）。

### 为什么「浮窗」项消失了（源码互斥）

Launcher3 的 `TaskShortcutFactory.FREE_FORM.isAvailable()`：

```java
return Settings.Global.getInt(cr, "enable_freeform_support", 0) != 0
        && !DesktopModeStatus.canEnterDesktopMode(context);
```

即「浮窗」（无装饰）和「桌面」（有装饰）**互斥**：
- 桌面模式关掉 → 菜单出现「浮窗」，但窗口没有标题栏和按钮
- 桌面模式开着（当前状态）→ 「浮窗」隐藏，改由「桌面」提供，窗口有装饰

### 想更快的入口（都还没做）

| 入口 | 实现 | 成本 |
|---|---|---|
| 快捷设置磁贴 | 自建 `TileService` app（选应用 → `am start --windowingMode 5`），不依赖 LSPosed | 小，最稳 |
| 长按桌面图标菜单 | 模块 hook `com.android.launcher3.popup.SystemShortcut$Factory` 或其调用方，返回自定义 shortcut | 中 |
| 最近任务菜单加「浮窗」 | 模块 hook `com.android.launcher3.popup.ShortcutFactory`... 实际是 `quickstep.TaskOverlayFactory.getEnabledShortcuts(TaskView, TaskContainer)` 静态方法，追加一项 | 中 |
| 手势 / 悬浮球 | MacroDroid（免费版 5 个宏）或 Edge Gestures 跑 am 命令 | 小 |

桌面长按图标菜单实测只有：应用信息 / 微件 / 移除 / 我的应用 / 收藏——**没有**浮窗或桌面项。

## 回滚

```
cmd overlay disable com.android.shell:dm_supported
cmd overlay disable com.android.shell:dm_internal
cmd overlay disable com.android.shell:dm_devopt
cmd overlay disable com.android.shell:dm_maxtasks
cmd overlay disable com.android.shell:dm_homebehind
cmd overlay list | grep desktopmode   # 还有一条 desktopmode_on，一并 disable 或 overlay 删除
settings delete global development_override_desktop_mode_features
setprop persist.wm.debug.desktop_mode_enforce_device_restrictions true
```

然后重启。

## 副作用与风险

- 桌面模式的代码路径现在在手机上常驻（`WindowManagerShell` 里 `DesktopModeWindowDecorViewModel` 等已加载），
  日志量会变大，属正常
- `config_maxDesktopWindowingActiveTasks=5`：同时最多 5 个桌面窗口
- 系统更新（OTA）后 overlay 与 property 可能被重置，需要重新执行
- 没有观察到启动器、最近任务、全屏应用的异常

## 如果要做成模块

现在的方案是"改系统配置"，好处是零代码，坏处是全局生效、OTA 会掉。
若要做成 LSPosed 模块（作用域 System UI），只需 hook：

```java
// com.android.wm.shell.shared.desktopmode.DesktopModeStatus
static boolean isDeviceEligibleForDesktopMode(Context)  -> true
static boolean isDeviceEligibleForDesktopModeDevOption(Context) -> true
```

这样不用动 framework 资源，也不改系统属性，卸载模块重启即恢复。
本目录 `src/` 为空，是留给模块源码的位置。
