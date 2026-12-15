# Freeform Decor

轻量、低侵入的 Android 原生虚拟屏小窗（Floating Window）LSPosed 模块，支持 **Android 11 ～ 16（API 30 ～ 36）** 类原生 AOSP / Pixel 设备。

> **说明**：本项目为个人自用打磨项目，已在 **Pixel 8（Android 16 / API 36）** 与 **一加 3（Android 11 / API 30，类原生 AOSP）** + KernelSU + LSPosed 环境实测通过，暂不承诺适配 MIUI / HyperOS / ColorOS / OneUI 等深度定制系统，欢迎提 PR 交流。

---

## 核心特性

- **极简架构、极低风险**：无额外常驻进程、约 60KB 纯 Java APK、零 Gradle 依赖；全局仅 **4 个严格隔离的 Hook 点**（`system_server` 侧补丁仅对本模块创建的 `ffdecor-vd-*` 虚拟屏生效），大幅降低升级卡开机风险。
- **原生分辨率等比渲染**：基于 `VirtualDisplay` + 硬件加速 `TextureView`（动态匹配主屏宽度与 DPI，默认 `9:14` 黄金比例），GPU 等比缩放字体与界面，突破原生 Freeform 的 `220dp` 最小尺寸限制。
- **无感跨屏迁移不重载**：全屏 ↔ 小窗双向切换时通过针对 `ffdecor-vd-*` 的 `DisplayConfigHook` 与 `RelaunchGuardHook` 抑制几何/硬件配置重建，激励广告、视频与游戏不消失、不黑屏。
- **后台保活关闭**：关闭小窗时使用 `WindowContainerTransaction.reorder(..., false)` 将任务安静退回主屏后台，**不调用 `removeTask`**，避免触发 `Service.onTaskRemoved()` 导致 YouTube Music 等后台音乐播放中断。
- **240Hz 历史触控采样回放**：注入触摸时按时间顺序回放全部 `getHistorySize()` 批量采样并保留原始输入设备属性，让 Chrome / WebView 在小窗内拥有原生流畅的惯性滑动。
- **系统原生侧滑返回按焦点分流**：直接复用 Android 屏幕左右边缘返回手势，自动路由到**最后点击过的窗口**（小窗 A / 小窗 B / 主屏应用），无需在小窗内额外放返回按钮。
- **横屏自动切换、输入法避让、锁屏隐藏与防遮挡兼容**：
  - 视频全屏或横屏游戏自动切换为 `14:9` 横屏小窗形态，退出横屏自动还原竖屏；
  - 键盘在主屏底部弹出时自动将遮挡的小窗平滑上移，收起键盘后自动归位；
  - 锁屏时自动隐藏小窗、悬浮球与侧边把手，解锁后自动恢复；
  - Android 12+ 全部浮层设置 `PRIVATE_FLAG_TRUSTED_OVERLAY`，不影响权限弹窗与安装器点击；Android 11 自动切换 `TYPE_SYSTEM_DIALOG` 并启用轻量敏感界面自动避让守卫（支持在侧边面板右下角「避让」模式中一键添加/勾选自定义应用，绿点标记）。
- **智能侧边启动面板 & 持久化记忆**：支持长按图标置顶常用（金点标记）、最近打开自动靠前（蓝点标记），复用已有后台单任务不堆积重复实例，并持久化记忆侧边把手位置与偏好窗口宽度。

---

## 手势与交互说明

| 区域 | 手势 | 效果 |
| --- | --- | --- |
| **屏幕侧边白条** | 向内轻滑 / 点击 | 同侧弹出紧凑 3 列应用面板（顶部带「当前应用转小窗」） |
| **屏幕侧边白条** | 上下拖动 / 拖至对侧 | 调整高度或贴靠左/右边缘（自动持久化记忆） |
| **应用面板图标** | 长按 | 置顶 / 取消置顶常用应用 |
| **应用面板右下「避让」**（仅 Android 11） | 点击切换 | 进入避让白名单模式：顶部可一键「避让当前应用」，点选图标勾选/取消自动隐藏（绿点标记） |
| **小窗顶栏** | 慢速拖动 | 120fps 跟手移动，靠边齐平停靠（自动避让状态栏与挖孔） |
| **小窗顶栏** | 快速向左 / 右一甩（Fling） | 平滑缩入该侧边缘变为 **48dp 应用图标悬浮球**（点球展开，拖动贴边） |
| **小窗顶栏** | 双击 | 平滑切换普通小窗 ↔ `132dp` 迷你窗 |
| **小窗底部小白条** | 下拉（变蓝） | 真实窗口边界撑开动画并还原至主屏全屏 |
| **小窗底部小白条** | 上拉（变红） | 缩小淡出关闭小窗，应用安静退回后台保活 |
| **小窗左下 / 右下弧形角** | 拖动 | 等比缩放小窗尺寸（最低 `112dp`，自动记忆宽度） |
| **屏幕左右边缘** | 系统原生侧滑返回 | 自动发送给最后点击的窗口（小窗顶条高亮提示当前焦点） |

---

## 环境要求与安装

1. **系统环境**：Android 11+（API 30+，已实测 **Pixel 8 / Android 16** 与 **一加 3 / Android 11**），已安装 Root（KernelSU / Magisk）与 LSPosed。
2. **安装 APK**：构建或安装 `ffdecor.apk`。
3. **LSPosed 作用域（勾选两项）**：
   - **系统界面**（`com.android.systemui`）—— 必需，承载小窗浮层、侧边栏、触控注入与返回手势分流；
   - **系统框架**（`android`）—— 推荐，用于全屏 ↔ 小窗无感迁移防重载补丁。
4. 勾选后**重启手机**生效（之后若仅修改 SystemUI 侧代码，覆盖安装 APK 后执行 `su -c 'pkill -f com.android.systemui'` 即可热重载）。

---

## 从源码构建（无需 Gradle）

依赖：JDK 11+（支持 `javac --release 8`）与 Android SDK（`build-tools 34.0.0+` 及 `platforms/android-34+`）。

### Windows PowerShell
```powershell
# 设置 ANDROID_HOME 或通过 -Sdk 指定 Android SDK 目录
.\build.ps1 -Sdk "C:\Path\To\Android\Sdk"
```

### 跨平台 Python
```bash
export ANDROID_HOME=/path/to/android/sdk
python3 build.py
```

构建完成后会在项目根目录生成 `ffdecor.apk`（首次构建若不存在 `debug.keystore` 会自动使用 `keytool` 生成本地调试签名）。

> **开发注意**：`d8 8.2` 处理 `--release 8` 的匿名内部类 / Lambda 可能触发 NPE，本项目所有源码均使用命名类，提交 PR 时请保持同一风格。

---

## 文档与目录结构

```text
freeform-decor/
├── build.ps1              # Windows PowerShell 零 Gradle 一键构建脚本
├── build.py               # 跨平台 Python 构建脚本
├── AndroidManifest.xml
├── assets/xposed_init     # LSPosed 入口
├── src/com/wb/ffdecor/    # 模块源码（纯 Java）
├── stubs/                 # 编译期 Xposed API stub（不打入 DEX）
├── scripts/               # ADB 调试与日志辅助脚本
├── UPGRADE_NOTES.md       # 底层 Hook / 反射清单与系统升级排障指南
└── docs/                  # 早期架构演进与设计笔记
```

- 升级系统前后的风险清单与排障命令请参考：[UPGRADE_NOTES.md](UPGRADE_NOTES.md)

---

## 开源协议

本项目基于 [GNU General Public License v3.0](LICENSE) 开源。
