# 更新日志

> 每次改动/新功能先记到“未发布”里；发布时再把这一节移到对应版本号下面。

## 未发布（本地）

暂无。

## v0.43.0-r7（2027-01-01）

### 新增
- **击杀嘲讽（KillTaunt）**：从原配置移植——击杀后自动在公屏发一条嘲讽消息（21 条默认文案，支持 `@player` 占位符）；`ChatPatterns` 12 条死亡消息模板识别击杀，`Cooldown` 1500ms、`OncePerPlayer` 每位玩家仅一次、`ChatDetection` 可切换聊天栏/本地击杀检测，`Debug` 输出调试日志
- **灵动岛音乐模式**：音乐播放器开启且正在播放/暂停时，灵动岛信息行整体替换为「♪ 歌曲名 │ 2:34 / 4:05」，像 iOS 灵动岛的音乐胶囊；同时音乐模块的独立卡片自动隐藏，避免重复显示。灵动岛新增 `Show Music` 开关（默认开启），灵动岛关闭时音乐卡片照常独立显示
- **Tab 玩家列表避让灵动岛**：按住 Tab 时玩家列表自动下移到灵动岛正下方（间距 8px），不再与胶囊重叠；灵动岛关闭时 Tab 位置不变
- **Tab 玩家列表融合灵动岛**：灵动岛新增 `Tab List Expand`（默认开启）——按住 Tab 时原版玩家列表隐藏，灵动岛下方展开同风格圆角玻璃玩家名单（名字 + 延迟着色，自己高亮），`Tab List Columns` 1-4 列、`Tab List Max Rows` 每列 4-20 行可调

### 修改
- **主菜单 / 服务器列表改为官方 LiquidBounce 主题**：主菜单复刻官方 `Title.svelte` 布局（LB Logo + 账号卡、Singleplayer / Multiplayer(+Realms) / LiquidBounce(Proxy Manager / Click GUI / Back) / Options 主按钮，底部 Exit / Basic Mode / Toggle Shader 与 Forum/GitHub/Discord/Twitter/YouTube/官网按钮）；新增官方风格服务器列表（搜索、Online only、ping 颜色、Join/Edit/Remove、Add/Direct/Refresh/Back，保留原版 ServerList 与 ping）；新增 `MixinAbstractButtonTheme` 统一原版按钮样式、`MixinScreen` 给所有主菜单类页面（选项、单人世界、服务器管理等）套暗色背景；补齐官方 LB logo 与 27 个菜单图标

### 优化
- **服务器 ping 移到后台线程**：`ServerStatusPinger.pingServer` 内部会同步解析 DNS，放在渲染线程的 `tick()` 里遇到慢域名/不可达服务器会卡住整个界面（加入瞬间也受影响）；现在由独立守护线程串行执行，并用 generation 防止切屏/刷新后旧 ping 任务污染；点击加入前先停掉后台 ping
- **服务器列表卡顿/卡死**：打开时不再一次性 ping 全部服务器（改为只给当前可见行排队、每 tick 最多发起 1 个 ping）；服务器过滤结果缓存并在搜索/开关/刷新/ping 完成时失效；Online only 把未 ping 完（0）和连接失败（-1）区分开
- **启动/主菜单变慢**：背景从每帧 ~540 行逐像素渐变 + 两个大圆（~1200 次填充）改为 12 段色带 + 1 次扫光；fillRounded 从逐行填充改为 2r 圆角行 + 中间一次填充；主按钮圆形图标改用预渲染 PNG（一次 blit）；图标 Identifier 缓存
- **跳过原版全景背景**：暗色模式下 CustomTitleScreen / LiquidMultiplayerScreen 不再执行原版全景/模糊；MixinScreen 改为直接绘制不透明暗色并取消原版背景（选项、单人世界、服务器管理等菜单页同样受益）

### 修复
- **退出服务器返回列表变回原版**：`TitleScreenHook` 现在也会拦截原版 `JoinMultiplayerScreen`，替换成官方主题 `LiquidMultiplayerScreen`（parent 为空时 Back 回 CustomTitleScreen）
- **ViaFabricPlus 每服务器版本不保存**：编辑服务器时 VFP 的“设置版本”修改的是 ManageServerScreen 传入的 `ServerData` 副本，原版 `copyFrom` 不带 VFP 附加字段；现在编辑前后用 `copyNameIconFrom` 双向同步 viafabricplus_forcedversion，点完成后版本会随 servers.dat 保存
- **启动崩溃（@Redirect 处理器参数类型）**：Mixin 要求第一个参数类型必须是目标类本身（Button$Plain / CycleButton），写成父类 AbstractButton 会报 InvalidInjectionException；两处处理器参数已分别改为 Button.Plain 与 CycleButton<?>
- **启动崩溃（CycleButton/Button$Plain Mixin）**：`extractDefaultSprite` 的方法引用 owner 是子类自身（Button$Plain / CycleButton），@Redirect 目标写成 AbstractButton 导致扫描 0 个目标；已拆成两个 Mixin 分别使用精确 owner
- **启动崩溃（MixinAbstractButtonTheme）**：`extractDefaultSprite` 实际在 `Button$Plain.extractContents` / `CycleButton.extractContents` 中调用，不在 `AbstractButton.extractWidgetRenderState`；原 @Redirect 目标找不到导致 Mixin 注入失败（0/1）。已改为对这两个类的 `extractContents` 重定向
- **KillTaunt 非自己击杀也触发**：本地检测此前把玩家退出游戏、离开视野、重生清场等实体移除误当死亡（日志中 `little_piglin 已退出！`、自己死亡重生后都触发了嘲讽）；现改为只认血量真正归零，去掉 `WorldEntityRemoveEvent`/`isRemoved` 判定，自己死亡时清空追踪，本地击杀窗口从 6 秒缩短到 1.5 秒
- **汉化补全**：修复 `FINAL_DICT` 从未参与翻译查找（LiquidWalk/FastExp/FreeLook/GUICloser 等一直英文）；修复滑块标签「名称+数值」整体匹配导致 Range/Delay/Chance/TrackingBuffer 等不翻译（现在先翻译名称再拼数值）；补全 Add+ 分类（拓展功能）及 12 个模块名（破甲、格挡率、延迟瞬移、火球检测、界面控制器、击杀特效、更多伤害、阻止 Esc、视角转向、Via 数据包修复+、弓飞、音乐播放器）和 70 多个设置项中文（含 KillAura 自动格挡预测系列、BowFly、ViaPacketFix+、GuiController、MusicPlayer、DynamicIsland 等）
- **KillTaunt 无聊天提示不触发**：新增 `LocalDetection`（默认开启）——攻击命中过的玩家血量归零/实体消失即判定为击杀并嘲讽，不再只依赖服务器死亡消息；聊天检测与本地检测对同一目标 3 秒内去重
- **KillTaunt 自己死亡误触发**：`被` 句式（如「A被B击杀」）里第一个捕获组是死者，修正后只在第二个捕获组是自己（即自己击杀）时发嘲讽，自己被杀时不触发
- **KillTaunt 击杀嘲讽不触发**：死亡消息模板中的空格改为可选匹配，兼容无空格格式（如「1358135490被Cirno___baka击杀。」）；捕获名自动去颜色代码/方括号前缀/尾部武器子句与句末句号，`被` 句式占位符写反时仍能解析击杀者
- **音乐卡片停靠灵动岛**：灵动岛与音乐播放同时开启时，音乐卡片自动贴到灵动岛正下方居中显示，不再重叠；灵动岛关闭或未渲染时音乐卡片回退原位置。音乐模块新增 `Dock To Island` 开关（默认开启）

## v0.43.0-r6（2026-12-26）

### 新增
- **HUD 布局器**：ClickGUI 右下角新增「HUD 布局」按钮，进入编辑模式
  - 支持拖动「积分板」和「灵动岛」到任意位置，靠近屏幕边缘/中心时自动吸附并显示辅助线；底部按钮可切换选中元素、放大/缩小（每档 10%）、复位当前元素
  - 「保存」写入 `hud-layout.json` 后生效，「取消」放弃改动；编辑时游戏内真实 HUD 暂停渲染，编辑器内实时预览（积分板有服务器数据时显示真实内容，否则显示示例）
  - 位置按可用行程的比例存储，换分辨率/横竖屏后贴边组件仍然贴边；内容超宽时自动整体缩小避免溢出
- **积分板美化（Scoreboard）**：按官方 LiquidBounce HUD Scoreboard 风格重绘服务器积分板
  - 接管原版积分板，改为圆角双色面板：头部 black 68%、主体 black 50%，带左右/上下内边距；文本内容、颜色代码、隐藏条目过滤与前 15 行限制沿用原版
  - `Radius` 默认 5px、`Padding` 默认 6px、`Header Padding` 默认 4px；`Header Color` / `Body Color` 可调
- **NoSlow · Consume · Blink**：实现上游 issue #9768（generic blink-based NoSlow）
  - 使用物品期间把移动包（`ServerboundMovePlayerPacket`）暂存到 Blink 队列，物品使用结束后再放出；服务器看到的是一直站在使用开始的位置
  - 会结束物品使用的封包（`ServerboundPlayerActionPacket`、`ServerboundSetCarriedItemPacket`）直接放行；`StartAfterTicks` 控制开始暂存前的 vanilla 减速 tick 数，`AllPackets` 可暂存所有非结束类封包
  - `StartAfterTicks` 以内的 tick 保留原版减速，避免初段包序异常

### 性能
- **HUD 布局缓存**：积分板、灵动岛不再每帧重复计算缩放与边界；屏幕尺寸、组件尺寸、位置或缩放变化时才重新计算
- **积分板内容缓存**：服务器积分板的条目、排序和文字宽度按内容签名缓存，内容不变时跳过每帧的排序、格式化和测量
- **旧配置容错**：失效的旧选项（如 `Humanized`、`Stabilized` 等已移除的模式）加载时回退默认值，不再输出完整错误堆栈

## v0.43.0-r5（2026-12-26）

### 新增
- **AutoMace（战斗）**：从 EHLiquidBounce 26.2CN 1.2.3 移植
  - 自动穿鞘翅、烟花爬升/俯冲，下降途中切胸甲并切重锤砸击；鞘翅/胸甲在背包里自动换装
  - `Mode`：`HVH`（自动飞；支持烟花俯冲、多目标连击） / `Discarded Plan`（起飞→爬升→俯冲→换装砸击→恢复的状态机）
  - 设置：`TargetRange`、`HVHAttackRange`、`HVHClimbHeight`、`DiscardedPlanClimbHeight`、`Cooldown`、`Rotate`、两套 `Rotations`、`SwingMode`、`DiveFirework`、`MultiAttack`、`MultiAttackTargets`、`AutoElytra`、`RestoreChestplate`、`AutoFirework`、`FireworkBoost`、`FireworkCooldown`、`AutoSwitchMace`、`FastSwap`、`Constraints`
  - 启用时检查快捷栏是否有重锤、烟花（缺了就提示并关闭）
  - 背包换装从原版的调度事件改写为本项目的 `inventoryPlan`，其余状态机/距离/视线判定保持原逻辑
- **灵动岛（DynamicIsland · 渲染）**
  - 屏幕顶部居中的原生胶囊 HUD：常态显示「● 玩家名 │ 客户端名 │ 服务器地址 │ 帧率 │ 延迟」，各段用 │ 分隔
  - 服务器地址取当前连接的服务器 IP（单人显示 SinglePlayer）；帧率取客户端 FPS，延迟取玩家列表里自己的 latency；FPS/延迟按阈值着色
  - 可分别开关玩家名/客户端名/服务器/帧率/延迟，内容比屏幕宽时自动整体缩小
  - 开启 Scaffold 时隐藏玩家名/客户端名/服务器/帧率/延迟，只显示「手里可用方块剩余数量 │ BPS」；BPS 为玩家水平移动速度（本 tick 位移 × 20，方块/秒），可分别开关 `Show Blocks` / `Show BPS`
  - 任意模块开启/关闭时胶囊轻微放大，并把名字/客户端整行**替换**为「● 模块名 已开启/已关闭」，1.8 秒后自动收回
  - 同一模块短时间反复开关：立即原地更新当前状态并重新计时，不再排队延迟
  - 不同模块的提示排队显示（最多 8 条），超过 5 秒的过期提示直接丢弃
  - 背景改为半透明玻璃观感（默认约 47% 不透明，能透出后面的画面），阴影/描边也调淡
  - 可调：偏移、缩放、动画速度、提示时长、提示开关、是否提示关闭、客户端显示名、背景/文字/强调/开启/关闭/描边/阴影颜色
  - 纯原生 Overlay 绘制，无 Web/资源依赖
- **移除 HudInfo**：删除左上角「Logo | FPS | Ping」指示条模块（`HudInfo`），帧率/延迟改由灵动岛显示
- **拟人转头（KillAura · Rotations · AngleSmooth · Humanized）**
  - **接近阶段**：从没瞄到敌人到瞄上的过程，`TurnSpeed`（默认 4..10°/tick）每 tick 随机，并叠加低频速度漂移、每次重新起步的随机快慢系数、间歇性微停顿，速度明显不均匀
  - **抖动**：低频手腕漂移 + 高频微颤两层；接近阶段用 `Jitter`（默认 2°），贴近目标时仍保留至少 60% 幅度
  - **锁定阶段**：准心射线进入目标碰撞箱后切换为 `LockSpeed`（默认 16..28°/tick）快速跟随；锁定期间抖动改用 `LockJitter`（默认 1°），并逐 tick 射线检测，抖动将出箱时自动二分缩放到箱内幅度（使用内缩 0.02 的箱子留安全余量），不在箱内时不叠加抖动
  - 同一实体期间保持锁定，短暂被甩出碰撞箱也会用快速追回；换目标或丢失目标才重新走接近阶段
  - 抖动叠加在独立的“意图朝向”上，不会被下一 tick 的转头步长纠正掉；朝向被鼠标/其他模块改变时自动重新同步
  - `TurnVariation`：速度波动幅度；`Smoothing`：起步/收束过渡的平滑度；`PitchFactor`：俯仰速度相对水平的倍率（默认 0.8）
  - 最终角度仍由 RotationManager 按鼠标灵敏度 GCD 归一化
- **自动自救（AutoRescue · 移动）**
  - 玩家脚下连续无方块或脚下虚空时，自动开启 Freeze（冻结）
  - `Depth`：向下扫描格数（默认 32）
  - `Trigger`：Falling（仅下落时触发，默认）/ Always（悬空即触发）
  - `IgnoreCreative` / `IgnoreElytra`：创造、旁观、鞘翅滑翔不触发
  - `Notify`：触发提示
  - 手动关闭 Freeze 后不会立刻重开，脚下恢复安全后解除抑制

- **IP 伪装（IpSpoof · 杂项）**
  - 入口在「账号管理器 → IP 伪装」（ClickGUI 模块列表中隐藏）
  - 支持 SOCKS5 / HTTP 代理，填写 Host、Port、Username、Password 后启用
  - 启用后游戏连接走代理，服务器看到的是代理出口 IP
  - `ProxyDns` / `ProxyResourcePacks`：DNS 解析与资源包下载是否也走代理
  - 只影响之后建立的连接，切换后需要重新连接服务器

## v0.43.0-r4（2026-12-20）

### 修复
- **AI 转头**（KillAura · AngleSmooth · AI）：新增纯 Kotlin MLP 推理引擎 `NativeMlpModel`，直接解析 `.params` 并执行 Linear→BatchNorm→ReLU 前向推理，不再依赖 DJL/PyTorch native。Android 分支补上模型加载与初始化标记，修复一直提示「未初始化」并回退角度平滑的问题

### 性能
- **ESP 2D**：每实体约 12~23 次 GUI 元素提交合并为 1 次批量提交
- **WorldToScreen.calculateScreenRect**：内联投影 8 个角点，去掉每帧 Vec3/Vec3f 分配
- **Legacy2D 标记**（ESP / ItemESP 共用）：每实体 4 次网格提交合并为 2 次
- **距离判断**：新增零分配 `Entity.cameraDistanceSq()`

## v0.43.0-r3

### 新增
- 账号管理器（离线 / Token / 微软）
- Telly（Add+，社区脚本整合）
- ViaPacketFix+（Add+）
- HudInfo（渲染）
- BowFly（移动）

### 改进
- 战斗模块预判
- Legit Scaffold 放置节奏随机化，Eagle/Ledge 技术隔离修复

## v0.43.0

- 基于 PojavBounceNew 0.43.0 的 Android 移植版
