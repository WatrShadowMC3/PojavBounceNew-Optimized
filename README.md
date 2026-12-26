# PojavBounceNew-Optimized

> ⚠️ **免责声明**：本项目仅供学习交流与技术研究使用。请勿用于任何违反游戏服务条款、服务器规则或当地法律法规的用途。使用本客户端造成的账号封禁、数据丢失或其他后果，由使用者自行承担。

基于 [PojavBounceNew](https://github.com/Seagdo2/PojavBounceNew)（LiquidBounce 0.43.0 的 Android 移植版）的界面还原与性能优化分支。

把移植版里被缩小/简化掉的界面还原成 **官方 LiquidBounce Nextgen** 的样子，并修掉了若干渲染与兼容问题。

> 上游 LiquidBounce 由 [CCBlueX](https://github.com/CCBlueX/LiquidBounce) 开发，本仓库沿用其 GPL-3.0 许可。

## 适用环境

| 项 | 版本 |
|---|---|
| Minecraft | 26.3 |
| Fabric Loader | 0.19.5 |
| fabric-language-kotlin | 1.14.1 |
| Fabric API | 0.165.0+26.3 |

其他 MC 版本不兼容。

## 主要改动

### 界面还原官方样式

对照官方 `src-theme` 源码（`colors.scss` / `Panel.svelte` / `Module.svelte` / `Search.svelte` / `ArrayList.svelte` / `Notification.svelte`）逐项还原：

| 元素 | 移植版原值 | 现在 |
|---|---|---|
| ClickGUI 面板 | 130×342 | **250×545** |
| 标题栏高度 | 22 | **30**（padding 10/15） |
| 模块行高 | 17 | **30**，文字**居中** |
| 搜索框 | 180×18 | **600 宽 / top 70 / 圆角 30** |
| 面板阴影 | 多层偏移 | **0 0 10px 外发光** |
| 面板圆角 | 6 | **5** |
| ArrayList | 圆角卡片 | **左 4px 竖条 + 右侧直角、14px、black 68%** |
| 通知卡片 | 彩色渐变长条 | **300×60 深色卡片 + 40×40 状态图标** |

### 修复配色换算错误

`ClickGuiPalette` 把 `color-mix(black NN%, transparent)` 算成了 NN% 的约三分之一：

| 常量 | 修正前 | 修正后 |
|---|---|---|
| BASE_30 | 0x1E（12%） | 0x4D（30%） |
| BASE_50 | 0x2D（18%） | 0x80（50%） |
| BASE_80 | 0x4B（29%） | 0xCC（80%） |
| BASE_90 | 0x5A（35%） | 0xE6（90%） |

这是界面「发灰发透、不像原版」的根本原因。

### 恢复加载界面

移植版把 `MixinLoadingOverlay` 改成依赖主题包（`Splash.INSTANCE`），而 Android 构建禁用了主题系统，导致启动时回退成原版 Mojang 红屏。

现已换回自包含实现：固定深色背景 `#181A1B` + `ClientLogoTexture` 居中绘制 logo，并隐藏 Mojang 标志。

原版用的 `ClientRenderPipelines.JCEF.SMOOTH_TEXTURE` 在 Android 构建不可用，替换为 `GUI.SmoothTexture`。

### 移除

- 左上角 `PojavBounceNew` 水印
- 左上角 `HudInfo` 帧率/延迟指示条（改由灵动岛显示）

### 灵动岛（DynamicIsland）

- 屏幕顶部居中的半透明胶囊 HUD：玩家名 │ 客户端名 │ 服务器地址 │ 帧率 │ 延迟
- 开启 Scaffold 时隐藏前面全部信息，只显示「手里方块剩余数量 │ BPS（玩家水平移动速度，方块/秒）」
- 任意模块开关时把整行内容替换成「模块名 已开启/已关闭」，同一模块反复开关即时更新；不同模块排队显示
- 位置、缩放、动画、提示时长、各段开关与颜色均可配置

### 积分板美化（Scoreboard）

- 按官方 LiquidBounce HUD Scoreboard 风格重绘服务器自带积分板：圆角双色面板（头部 black 68% / 主体 black 50%），带内边距
- 文本内容、颜色代码、隐藏条目过滤与前 15 行限制沿用原版，服务器插件自定义的积分板同样生效
- `Radius`（默认 5）、`Padding`（默认 6）、`Header Padding`（默认 4）、`Header Color` / `Body Color` 均可调

### 拟人转头（Humanized）

- 接近阶段：`TurnSpeed` 随机速度 + 低频漂移 + 间歇微停顿，带手腕漂移与高频微颤，速度明显不均匀
- 锁定阶段：准心进入目标碰撞箱后切换 `LockSpeed` 快速跟随；`LockJitter` 逐 tick 射线检测并限制在碰撞箱内

### AutoMace（战斗）

- 从 EHLiquidBounce 26.2CN 1.2.3 移植
- HVH 模式：自动穿鞘翅、烟花爬升/俯冲，下降中切胸甲并切重锤砸击，支持多目标与烟花加速
- Discarded Plan 模式：起飞 → 爬升 → 俯冲 → 换装砸击 → 恢复的状态机
- 背包换装改为本项目 `inventoryPlan`；`FastSwap` 可压缩换装延迟

### Scaffold Legit

- **不自动转头**：`getRotations` 返回当前视角，只在已看向方块面时放置
- **边缘蹲下**：往后走且手持方块时，到边缘自动蹲（Eagle）
- 手里没有方块时不蹲

### 性能

- `textWidth` 加缓存（上限 4096 条）
- ArrayList 按状态签名缓存条目，不再每帧重建
- ClickGUI 面板测量结果缓存
- 积分板/灵动岛布局计算缓存，屏幕或内容尺寸变化时才重算
- 积分板条目按内容签名缓存，内容不变时跳过排序与文字测量
- 旧配置里失效的选项加载时回退默认值，不再刷错误堆栈
- 去掉 `java.awt.Color`，改用纯 Kotlin HSV 换算

### 汉化

- `ModuleTranslation` 约 4700 条词条
- `zh_cn.json` 934 条，覆盖 `en_us.json` 全部键
- 模块名语义化：Velocity → 反击退、GhostHand → 隔空取物、Timer → 变速 …

## 构建

原项目在部分环境会因 Loom 配置期冲突报错：

```
Cannot mutate content repository descriptor 'LoomLocalRemappedMods' after repository has been used
```

构建步骤：

1. 把 `buildSrc/src/main/kotlin/Extensions.kt` 的 `addResolvedDependencies` 改为复制声明依赖
2. `./gradlew jar`（本仓库验证于 Gradle 9.8.0 + JDK 25）
3. 把 `okio-jvm-3.18.1.jar` 的 `okio/**` 类平铺进主 jar，并从 `fabric.mod.json` 的 `jars` 数组移除该嵌套条目

第 3 步的原因：用脚本重写 jar 会导致嵌套 jar 在 Fabric 提取时失败并被静默跳过，启动时报 `NoClassDefFoundError: okio/FileSystem`。

### Telly

`Add+` 分类下的 `Telly` 模块不是本仓库原创：脚本代码由社区作者**原创**并私下提供，本仓库仅做工程整合。

## 作者

- GitHub：[@WatrShadowMC3](https://github.com/WatrShadowMC3)
- Bilibili：**WatrShadowMC**（B站账号名不带数字，可直接搜索）

## 关于 GitHub 账号

本项目原 GitHub 账号 `WatrShadowMC` 已被 GitHub 封禁（自动化判定，申诉通道要求手机验证且不支持中国大陆号码，未能恢复）。现仓库迁移至 `WatrShadowMC3`，维护者与前账号为同一人。

- 源码与 Release 已完整迁移，内容未变
- 后续更新都在本仓库提交
- B站账号不变，仍可通过 B 站私信联系作者

## 致谢

- [CCBlueX/LiquidBounce](https://github.com/CCBlueX/LiquidBounce) —— 上游客户端
- [Seagdo2/PojavBounceNew](https://github.com/Seagdo2/PojavBounceNew) —— Android 移植版
- [zxz4255/Pojavbouncenew-Nextgen](https://github.com/zxz4255/Pojavbouncenew-Nextgen) —— Android 原生音频解码与输出栈（音乐播放模块的底层实现）
- **Telly（搭路）模块** —— 脚本本体为社区作者**原创**，未公开发布，仅私下提供给本仓库使用；本仓库仅做工程整合，未参与脚本编写。脚本版权归原作者所有，如作者要求移除，请联系后即删。

## 许可证

GPL-3.0，见 [LICENSE](LICENSE)。
