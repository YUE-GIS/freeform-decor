# Freeform Decor（LSPosed 模块）

> **状态：已暂停（2026-12-03）**
>
> 功能全跑通了，但平台限制把上限压得太低，先停在这。三条硬墙：
> ① freeform 窗口最小 220dp（本机 578px），缩不下去；
> ② 没有"隐藏窗口"的 API —— `IActivityTaskManager` 里根本没有 `moveTaskToBack`，
>    所谓"最小化"只能把桌面提到最前面来盖住；
> ③ 窗口 resize 是重排布局，不是等比缩放，字号永远不变。
>
> 想继续得换路线，见文末「已经否掉的路线」。恢复使用：
> `python build.py` → `adb install -r ffdecor.apk` → `adb shell su -c 'pkill -f com.android.systemui'`。

自绘小窗贴条：在 **默认显示区** 的 freeform 任务上挂一条标题栏（应用图标、名称、最小化/最大化/关闭），
不依赖 Android 桌面模式的 Desk 空间，目标是国产 ROM 那种"浮在当前应用之上的小窗"。

## 现状：Phase 1 可用（贴条 + 拖动 + 关闭 + 应用选择器）

实测（Android 16 / Pixel 8 / 桌面模式关闭）：

- 贴条挂在 freeform 任务上方，含 **图标 + 应用名 + − + □ + ＋ + ✕**，实测浮在 Chrome / 计算器之上
- **− 最小化**：把桌面切到前台（`startActivityFromRecents(homeTaskId)`），窗口被桌面盖住即"消失"，
  贴条与手柄一起撤掉，改显示一个 **56dp 圆形悬浮球**（应用图标）。球可拖动、松手自动贴边；
  **点一下**即还原到最小化前的 bounds 并提到前台。
  - 为什么不用"缩小"：系统对 freeform 有 `defaultMinSize`（这台机 220dp ≈ 577px），
    而且要 `resizeTask` 到 2×2 会被钳成 577×577，位置也会被拉回屏幕内至少留 ~48dp 可见，
    结果右下角留一块残影。切桌面才是真正"看不见"。
- **□ 最大化**：任务铺满（状态栏下方 38dp 起），贴条变成顶部整宽标题栏、圆角归零、缩放手柄隐藏；
  再点 □ 还原。状态是"记账式"的：最小化 → 最大化 → 还原，会先回到最小化那一档
- **右下角 ◢ 手柄**：拖拽改尺寸，40ms 节流 `resizeTask`，实测 `(945,1920)→(712,1508)` 跟随手指
- **回桌面自动收球**：按 Home 后浮窗任务被桌面盖住（`isVisible=false`），此时自动收成悬浮球并保住原 bounds；
  点球即还原。**锁屏/息屏不触发**——同样 `isVisible=false`，但检测到桌面任务没在前台，所以不动
- **用户自己把窗口调回来**（最近任务里点选）：检测到该任务重新可见就自动解除收起、撤掉球
- **拖动**：按 40ms 节流调 `ActivityTaskManager.resizeTask(taskId, rect, 0)`，实测位移 (196,450) 与手指 (200,460) 一致
- **✕**：`removeTask(taskId)`，任务与贴条同时消失
- **＋**：全屏半透明面板 + 应用列表（实测 46 个应用），点选即用
  `ActivityOptions.setLaunchWindowingMode(5) + setLaunchBounds(rect)` 在**当前界面之上**开小窗。
  实测同时存在两个小窗（设置 + Gmail），各自独立贴条

### 架构

| 文件 | 职责 |
|---|---|
| `Probe.java` | LSPosed 入口，等 SystemUI Application 就绪后启动 Decor；注册 `com.wb.ffdecor.DUMP` 调试广播 |
| `Decor.java` | 轮询 `getTasks()`（400ms），每 400ms 同步一次贴条；封装 `resizeTask` / `removeTask` / `launchFreeform` |
| `CaptionBar.java` | 贴条本体（`TYPE_NAVIGATION_BAR_PANEL` 浮层），处理拖动与按钮 |
| `PickerOverlay.java` | 全屏 scrim + 圆角面板 + ListView |
| `AppLoader.java` / `AppListAdapter.java` / `ApplyItems.java` | 后台枚举可启动应用并回填列表 |

### 视觉

- 贴条：14dp 圆角、1px 半透明描边、`#F01C1C20` 底色、6dp 阴影，出现时 140ms 淡入 + 轻微放大
- 悬浮球：56dp 圆形、应用图标、出现时 180ms Overshoot 弹出
- 最大化状态：圆角归零、贴条变整宽标题栏

### 已知限制

- 贴条是**独立浮层窗口**，层级固定：当一个窗口叠在另一个之上时，被压住那层的贴条仍可能露出来
- 拖动靠 `resizeTask`，不如原生 `startMovingTask` 跟手（后者在 Android 16 的 `IWindowManager` 里已不存在）
- 任务同步是 400ms 轮询，外部用 `am task resize` 改尺寸时贴条会滞后一拍
- **窗口塞不进悬浮球**（已实测三条路，全部走不通）：
  1. `resizeTask` 有下限：`TaskInfo.defaultMinSize = 220dp`（本机 577px），缩到 2×2 会被钳成 577×577
  2. 位置也被钳制：系统保证窗口至少 ~48dp 留在屏幕内，缩到角落也只能露出 126×147 的残影
  3. 把球放到那块残影上会落进手势导航区，拖动直接被系统的 Home 手势抢走（实测球一拖就回桌面）
  结论：只能是"球 + 独立窗口"两件事，做不到"窗口被球吞掉"
- **窗口最小 220dp（本机 578×578）**：这是 framework 的硬下限，`resizeTask` 请求更小的值会被钳回去。
  拖手柄拖过这个尺寸后窗口就不动了，这是正常的，不是卡死
- **内容是"重排"不是"等比缩放"**：窗口变窄时 app 收到 configuration 变化后重新布局（字号不变、换行变多），
  只有声明 `resizeableActivity=false` 的老 app 才会走 size compat 把整块画面等比缩进去。Android 没有
  "像 macOS 那样整体缩小平铺"的选项，这是平台行为
- 拖手柄超过下限时，松手会用 `getTaskBounds` 读回真实 bounds 重新贴手柄（`SettleResize`），否则手柄会停在窗口外面
- **最小化会切到桌面**：因为只有桌面能盖住 freeform 窗口。所以"在某个应用上开着浮窗 → 点最小化"会落到桌面，
  再点球窗口回到桌面上方（不是回到原来那个应用上面）。这是当前实现最明显的取舍。
  试过"优先落到另一个还开着的小窗"（多窗场景更顺），但两窗位置不完全重合时，被收起的窗口会从另一个窗口边上
  露出一块，比直接回桌面更像 bug，所以否掉了
- 最小化状态不用 `isVisible` 判断（freeform 任务被别的窗口压住时它仍然是 `true`），改用 `isFocused` ——
  否则球会在 2.5 秒后被自己 release 掉再重建，日志里能看到 `release` → `bubble+` 循环
- 多个球同时存在时默认位置按 68dp 往下错开，不再全部叠在 `0.6 × 屏高` 那个点上（叠住就只剩最上面一个可见）
- 悬浮球与贴条同层，多个球/贴条之间的上下关系按创建顺序，不跟任务 z-order 走
- 从桌面图标启动一个已有浮窗任务时，系统可能把它切成全屏（`mode=1`），贴条随之消失——这是系统行为，暂时没拦
- 最大化是把 freeform 任务拉到满屏，任务仍是 `mode=5`（不是真全屏任务），全屏应用若有自己的 inset 处理会略有差异
- 贴条与手柄都是独立浮层窗口（每窗 2 个），同时开 5 个窗就是 10 个面板窗口，暂未做数量上限
- **启动小窗要求屏幕已解锁**：锁屏时 `startActivity` 会被系统推迟，落到全屏（实测踩过）

## 构建

```
python build.py        # 产出 ffdecor.apk
```

链路：`javac --release 8` → `d8` → `aapt2 link -A assets` → 塞 `classes.dex` → `zipalign` → `apksigner`。

两个已知坑：

- **不能 `--release 11`**：d8 8.2 处理匿名内部类（`Probe$1.class`）时会 NPE。改用 8，并把 `Runnable` 直接实现在主类上，避免生成内部类。
- **Xposed API 没有可用 jar**（Maven 上的 `de.robv.android.xposed:api:82` 已 404），所以 `stubs/` 里放了自己写的同名 stub，
  只用于编译；运行时由 LSPosed 提供真实实现。改动 stub 的包名或方法签名会导致桥接找不到入口。

## 启用

1. 安装 `ffdecor.apk`
2. LSPosed 管理器 → 模块 → **Freeform Decor** → 启用
3. 作用域勾 **系统界面（com.android.systemui）**
4. 重启（或 `su -c pkill -f com.android.systemui` 后重新拉起）
5. 看日志：`bash probe_log.sh`

## 后续阶段

| 阶段 | 内容 | 状态 |
|---|---|---|
| Phase 1 | 贴条 overlay：图标 + 应用名 + ✕，跟随任务 bounds | ✅ 已完成 |
| Phase 1.5 | 贴条上的 ＋：应用列表，选中即以小窗打开 | ✅ 已完成 |
| Phase 2 | 拖动（`resizeTask` 节流） | ✅ 已完成 |
| Phase 3 | 角落缩放手柄 | ✅ 已完成 |
| Phase 4 | 最小化 / 最大化 | ✅ 已完成（最小化=收起为悬浮球） |
| Phase 5 | 改用 `TaskStackListener` 取代 400ms 轮询 | 待做（需编译期 stub） |

## 已经否掉的路线（2026-12-03 暂停时整理）

| 想法 | 为什么不行 |
|---|---|
| 最小化的窗口缩进 56dp 悬浮球、跟着球移动 | `resizeTask` 有 `defaultMinSize` 220dp，2×2 会被钳成 578×578；位置同样被钳，至少留 ~48dp 在屏内；那 48dp 正好压在手势导航区，球一拖就被 Home 手势抢走 |
| 用 `moveTaskToBack` 把窗口压到后台实现真正的"最小化" | `IActivityTaskManager` 没有这个方法。实测接口清单只有 `resizeTask` / `removeTask` / `getTaskBounds` / `startActivityFromRecents` / `setTaskResizeable` / `moveTaskToRootTask` / `moveRootTaskToDisplay` |
| 用 `moveTaskToRootTask(task, homeRootTask, false)` 让窗口沉到桌面底下 | 抛 `InvocationTargetException`；而且它是把 freeform 任务并进全屏 root task，方向是反的 |
| 最小化时落到"另一个还开着的小窗"，不打断多窗 | 逻辑能跑（`minimized 247 -> task 263`），但两窗位置不重合时被收起的窗口会从边上露出一块，比回桌面更像 bug |
| 窗口变小时内容等比缩放（像 macOS） | 只有 manifest 写 `resizeableActivity=false` 的 app 才走 size compat 整体缩放，现代 app 一律重排；无法从外部强制 |
| 桌面模式（DesktopModeWindowDecoration）+ overlay 伪造 flag | 需要真实的 desktop 环境（display area / 桌面空间），手机端 `config_freeformWindowManagement` 已被删除，走不通。详见上级目录 `README.md` |

## 同类项目参考

[Hoerire/Free](https://github.com/Hoerire/Free) 是 ColorOS 17 的小窗模块，做得比这个完整得多，
但它 hook 的是厂商私有的 Flexible window 子系统（`com.android.server.wm.FlexibleTaskController` 等），
AOSP 上根本没有这些类，装不了。可借鉴的交互设计记在 `../../docs/free-borrowable.md`。
