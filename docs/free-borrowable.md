# 从 Hoerire/Free 可以借鉴的东西

> 记于 2026-12-04，freeform-decor 暂停之后。
> 仓库：https://github.com/Hoerire/Free（Kotlin / GPL-3.0 / 55 stars / 2026-11 建，仍在更新）

## 它到底是什么

不是"自己实现一套小窗"，而是给 **ColorOS 17 的私有小窗子系统**换了一层交互外壳。
窗口、动效、模糊、贴边、并发数量裁决全部来自 OPPO 在 system_server 里加的
`Flexible window` 家族，模块只做三件事：抢输入、改策略、自绘界面。

证据（`hook/OemClasses.kt`）：

```kotlin
const val FLEXIBLE_TASK_CONTROLLER   = "com.android.server.wm.FlexibleTaskController"
const val FLEXIBLE_WINDOW_SERVICE    = "com.android.server.wm.FlexibleWindowManagerService"
const val FLEXIBLE_TASK_SCALE_MANAGER = "com.android.server.wm.FlexibleTaskScaleManager"
const val FLEXIBLE_CAPTION_VIEW      = "com.android.server.wm.FlexibleCaptionView"
const val FLOAT_HANDLE_CONTROLLER    = "com.android.server.wm.FloatHandleController"
const val EXIT_FLEXIBLE_TASK_TO_FLOAT_STRATEGY = "...ExitFlexibleTaskToFloatStrategy"
const val TASK_EXT_IMPL              = "com.android.server.wm.TaskExtImpl"
```

所以它 README 里敢写"窗口、动效与模糊都走 ColorOS 自己的链路，看起来像系统自带" ——
因为那本来就是厂商的实现在跑。

## 为什么在 Pixel 8 上装不了

- 上面那些类在 AOSP 里不存在，hook 全部落空；
- 它的作用域要求勾**系统框架**（system_server），那是改窗口管理逻辑本身的权限；
- 我们当时在 **SystemUI** 进程，只能发 Binder 调用，天花板就是"在窗口外面贴装饰"。

## 值得借鉴的设计（按价值排序）

1. **贴边白条** —— 收起后不是图标球，而是一条 4dp 宽、距边 8dp 的白色竖条，平时不透明、
   空闲约 2 秒变淡；长按拖动时临时恢复图标。比 56dp 的悬浮球克制得多，视觉噪音几乎为零。
2. **迷你窗是第三态** —— 小窗 ↔ 迷你 ↔ 贴边，不是二元。而且"迷你窗不计入并发数量"，
   可以和一个小窗同时存在；数量超限时只关最旧的普通小窗，迷你窗永远保留。
3. **贴边挂机** —— 收成浮标后应用不进入暂停，继续按前台状态跑（渲染、下载、挂机不断），
   还会拿到系统后台豁免。代价明确写出来了：持续占 CPU/GPU，耗电发热上升。只对浮标里的任务生效。
4. **扇形菜单** —— 底角斜向内上滑，最多七格，按窗口状态分流：全屏→小窗、小窗→迷你、
   迷你→小窗、贴边→原样。这个入口比"贴条上点 + 选应用"快一个数量级。
5. **长按静音** —— 长按 0.5s 只静音当前窗口所属应用。判定要求按下点落在浮动窗口可见区域内、
   位移不超过 40px，所以拖窗口和缩放不会误触发。这个小细节很值得抄。
6. **横条沉浸** —— 手势条与小窗底部的横条平时隐藏，触摸才出现、松手收回；关键是
   **不占位、应用不下沉**，布局与内容位置不变（和系统自带的开关不同）。
7. **自动贴边** —— 名单内的应用全屏时，上滑返回桌面就自动收成浮标继续跑；
   已经是小窗/迷你/贴边的不管。
8. **手势参数化** —— 触发范围 24–160dp、命中范围 40–220dp、滑动距离 16–200dp，
   下拉还要求方向落在竖直 ±20° 内才触发，避免内滑后随手一斜就误开面板。
9. **排除列表** —— 名单内应用在前台时模块全部功能停用，离开自动恢复；锁屏息屏也停。

## 如果以后还想做，门槛在哪

要继续往前走，必须下到 **system_server** hook `ActivityTaskManagerService` /
`WindowManagerService`，去改这几件事：

- freeform 的最小尺寸检查（`defaultMinSize` 220dp）
- 任务的可见性/退出策略（能不能真正"压到后台"）
- 窗口装饰的绘制位置（标题条能不能进系统合成层，而不是我们自绘 overlay）

代价：bootloop 风险、版本适配成本、每次系统更新都要重新定位混淆点。
Free 之所以轻松，是因为厂商已经把这些都写好了，它只是在上面加壳。

## 关键路径（如果要读源码）

```
app/src/main/kotlin/io/github/hoerire/free/
├── hook/                  # 各功能钩子，OemClasses.kt 是类名总表
│   └── launch/            # 启动路径改写（小窗拉起、数量限制）
├── platform/coloros/      # 厂商适配层，ColorOsFreeform*.kt
└── window/                # 自绘 overlay：扇形菜单、几何、动效
```
