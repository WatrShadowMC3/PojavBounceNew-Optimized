# 更新日志

> 每次改动/新功能先记到“未发布”里；发布时再把这一节移到对应版本号下面。

## 未发布（本地）

### 新增
- **拟人转头（KillAura · Rotations · AngleSmooth · Humanized）**
  - 模拟普通玩家手部滑动的转头曲线：起步加速、接近目标减速收束
  - `TurnSpeed`（°/tick 区间）：每 tick 转头速度在区间内随机，再叠加低频随机游走漂移，转速不均匀
  - `TurnVariation`：速度波动幅度；`Jitter` / `JitterChance`：转动中带相关性的手部微颤，贴近目标自然收束
  - `Smoothing`：起步/收束过渡的平滑度；俯仰速度略慢于水平并独立随机
  - 最终角度仍由 RotationManager 按鼠标灵敏度 GCD 归一化，使每 tick 增量落在真实鼠标可产生的离散格点上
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
