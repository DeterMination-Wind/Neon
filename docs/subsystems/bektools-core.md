# 子系统：聚合核心（bektools）

`bektools` 包是 Neon 的聚合外壳：它本身不实现具体玩法功能，而是负责装载 29 个同步子模组及 Neon 内置功能（`customMarker`、`bss`、`profiler`、`usage reporter`），并统一完成设置收口、故障隔离与客户端指令注册。相关文档：[架构总览](../architecture.md)、[开发指南接入清单](../development.md)。

## 入口与构造

```text
BekToolsMod()                        ← 原版入口（main）
  └─ this(vanillaOverlayUi(), MarkerBridge.UNSUPPORTED, 各模块默认工厂)

BekToolsModX extends BekToolsMod     ← MDtX 入口（mainX）
  └─ super(new MindustryXOverlayUiBridge(), new MindustryXMarkerBridge(), X 工厂…)
```

- `vanillaOverlayUi()` 会先执行 `LegacyMindustryXGuard.rejectLegacyMindustryX("Neon")`：一旦真 MindustryX 运行时误入原版 `main` 类（正常 X 客户端应走 `mainX`），直接抛出升级/回退错误，**不会**吞并成单个模块失败——这是有意设计，且守卫不做版本字符串比较。
- 构造函数签名中的可替换位共有 6 个：`OverlayUiBridge`、`MarkerBridge`，以及 `pgmm`、`sp`、`rbm`、`spdb`、`bpo`、`bhk` 六个模块工厂（`ModSupplier<T>`）。其余模块均在基类中固定构造。

## 启动时序

构造阶段按序执行四类操作：其中 `DataImagePackerCompat.installHooks()` 最先直接运行（不经过加载门，也不包裹 `try/catch`）；随后的 `markBundled`、`initializeModule`、`initializeFeature` 三项均先通过加载门检查，再包裹故障隔离：

1. `DataImagePackerCompat.installHooks()`：安装数据图兼容钩子。
2. `markBundled(moduleId, …)`：将参与聚合的子模组主类上的静态 `bekBundled` 置为 `true`；个别模块附带一次性配置（如 `BetterRTSFormationSettings.configure()`）。`ocb`、`customMarker`、`bss`、`profiler` 与 `usage reporter` 不属于此类子模组，不走这一步。
3. `initializeModule(moduleId, supplier)`：实例化各模块对象并保存为字段。若工厂返回 `null`，直接判定为初始化失败。模块字段可能为 `null`，所有后续使用点都必须判空。
4. `initializeFeature(moduleId, runnable)`：执行无对象产物的内置功能初始化（`customMarker`、`bss`、`profiler`）；此时 `OverlayUiBridge` 已就绪，可直接传入 `configureCompat` / `configureOverlayUi`。

### 加载门（模块主开关）

`moduleGates` 管理每个模块的加载期主开关（映射 `moduleId` → 开关键、默认值、主开关行是否由 Neon 渲染）：

- `markBundled`、`initializeModule` 与 `initializeFeature` 在入口处均会先检查 `isModuleGatedOut(moduleId)`：当主开关关闭时直接短路，不构造对象、不调用 `init()`、不注册任何钩子或监听器，并将该模块记入 `gatedModules`。`gatedModules` 与 `moduleFailures` 彼此独立：前者代表用户主动关闭，后者代表初始化失败。
- 语义为**重启生效**：Java 类无法在运行期卸载，因此关闭主开关保证“下次启动不加载”；本次会话内则依赖模块自身的运行期开关检查（若已实现）停止行为。
- 只有 `usage-reporter` 没有加载门，它作为纯遥测基础设施始终加载。`ocb`（OverlayUI 兼容层）同样受主开关控制（`ocb-enabled`，默认开启）：它在原版客户端为其他模块绑定 `mindustryX.features.ui.OverlayUI`；关闭后原版客户端不再提供任何悬浮窗口（无齿轮按钮、无 `Z` 键，且 `registerWindow` 退化为空操作），内嵌冻结副本 `neoncompat.overlay` 仅在 ocb 构造失败时兜底（详见 [overlay-compat.md](overlay-compat.md)）。
- 没有自带开关（或完全没有设置项）的模块通过 `NeonSettingsModule.neonSwitch` 标记，由 Neon 工作台在总览卡片与详情页头卡统一渲染主开关；配置键沿用各模块自身前缀（多为 `<prefix>-enabled`，如 `smp-enabled`、`ls-enabled`、`random-enabled`、`lockattack-enabled`）。

随后在 `ClientLoadEvent` 阶段执行：

- `postHogUsageReporter.onClientLoad()`（`usage-reporter`，单独 `try/catch` 隔离）。
- `registerSettings()` 注册统一设置页，外层再包一层 `try/catch`，确保即使设置挂载异常也不会阻塞游戏加载。

## 故障隔离模型

三个初始化原语共用同一个 `LinkedHashMap<String, Throwable> moduleFailures`：

| 原语 | 输入 | 行为 |
| --- | --- | --- |
| `markBundled` | 副作用操作 | 抛错 → 记录失败 |
| `initializeModule` | 模块工厂 | 抛错或返回 `null` → 记录失败并返回 `null` |
| `initializeFeature` | 初始化代码块 | 抛错 → 记录失败 |

关键语义：

- 加载门优先于失败判定：主开关关闭的模块不会进入初始化原语，也不会被误记为失败（归入 `gatedModules`）。
- 当 `isModuleFailed(moduleId)` 为 `true` 时，后续针对同一模块的所有初始化和注册调用都会**直接短路**，首个异常即为唯一记录的根因。
- `recordModuleFailure` 确保每个模块只记录首次异常，并输出日志 `"failed; continuing without it"`。
- 涉及顺序敏感资源时需格外谨慎：例如 `profiler` 窗口必须在 `customMarker` / `bss` 之后初始化或做同等隔离，避免“后续模块失败却留下幽灵窗口”（源码注释已明确标出此坑）。
- 失败可见性：所有初始化失败的模块都会在设置工作台总览页与详情页标记为 `ModuleRuntimeState.FAILED`，展示 `@bektools.module.failed` 状态横幅与异常原因，绝不静默消失。

## 设置系统

`registerSettings()` 通过 `settingsRegistered` 标志防重入，整个生命周期只执行一次，并将 32 个模块统一收口为标签化双栏工作台（`bektools/ui/`）：

1. 调用 `snapshotSubmodStates()` 收集各模块诊断快照（包含模块可用性与当前启用状态，供会话结束遥测使用；例如建造透视是否启用、翻译功能未标记外语服务器则视为未启用、地理围栏是否已配置控制键等动态状态均在此计算）。
2. 通过 `buildModuleEntries()` 将全部模块声明为 `NeonSettingsModule`，归入 5 个顶部标签页（总览 / 建造与物流 / 战场与视野 / 逻辑与编辑 / 工具与核心），并在 `ui.settings` 分类中只注册单一宿主项 `NeonSettingsHostSetting`。
3. `NeonSettingsWorkbench` 负责整体布局：宽屏下采用「左侧 `NeonSubmodSidebar`（搜索、状态筛选、实时状态点）+ 右侧 `NeonSubmodDetailPane`（固定头卡、统一主开关、5 态 `ModuleRuntimeState` 横幅、独立滚动子设置区）」，窄屏（逻辑宽度 `< 720dp`）自动降级为列表/详情双栈导航；总览页由 `NeonOverviewPane` 呈现；独立进入 Neon 分类时 `NeonSettingsHostSetting` 自动全屏接管设置对话框并提供返回入口。
4. 启动期被加载门短路的模块（`gatedModules`）及初始化失败的模块（`moduleFailures`）不调用其 builder，而在头卡与横幅中直接展示对应生命周期状态（`DISABLED` / `PENDING_ENABLE` / `PENDING_DISABLE` / `FAILED`）与提示；子模组设置项由 `SubmodSettingsHostTable` 内联渲染，并经 `SettingsVisualNormalizer` 与 `RbmStyle` / `VscodeSettingsStyle` 统一视觉与宽度约束。

## 设置页渲染陷阱（MindustryX）

MindustryX 的 `SettingsTable.act()` 会在 `list.size` 发生变化时自动触发重建（`lastSize` 短路），这与原版行为不同。以下写法均为适配该行为，修改前请先阅读源码注释：

- 外层分类仅注册单一 `NeonSettingsHostSetting`，使外层 `SettingsTable` 的 `list.size` 恒为 1，从根源避免外层触发意外重建或追加多余 reset 按钮。
- `SubmodSettingsHostTable.build()` 属于有意的运行期覆盖，**不要添加 `@Override`**：原版并不存在该可覆盖方法，仅在 MindustryX 运行时会分派到它；覆写为直接 `return this;` 且不执行 `clearChildren()`，既阻断 MindustryX 自动重建，又完整保留子模组直接 `table.add()` 添加的自定义行。
- 切勿为了“风格统一”删除 `SubmodSettingsHostTable.build()` 或拆分外层宿主项；改动设置页渲染后，务必在原版与 MindustryX 两条路径上分别手测。

## 客户端指令

`registerClientCommands(CommandHandler)` 会对所有带客户端指令的模块逐一调用 `registerModuleCommands(moduleId, available, registration)`：

- 当前提供客户端指令的模块：`profiler`（性能分析）、`pgmm`（电网小地图）、`sp`（偷袭小道）、`rbm`（圆盘建造）、`spdb`（玩家数据库）。
- 只要 `available` 为假或模块已失败，就跳过注册；注册过程抛出的异常同样记录为模块失败。

## 内部模块

以下两个内部单元不属于玩家功能，但由聚合核心统一管理：

- `moduleProfiler`：`NeonProfilerFeature`，提供运行时性能剖析指令。
- `moduleUsageReporter`：`PostHogUsageReporter`，拆成两条流：`mod_daily_active` 在每个本地自然日首次进入真实游玩（未暂停、非编辑器）时记录并重试上传，时间戳仍是当日首次活跃时刻（`active_date`、`telemetry_version:2`、游戏与模组版本、`locale`/`platform`，不含玩家名与时长）；`mod_session_end` 用 `System.nanoTime()` 墙钟累计活跃分钟（丢弃超长挂起间隔），按本地日期分桶持久化到 `bek-posthog-pending-usage.v2`，每 30 秒检查点落盘；仅在 15 分钟活跃时间检查点、离开真实游玩（暂停/退出/关窗，移动端 `pause()` 做约 1 秒有界同步 flush）时增量上传，或在上一次上传确实失败后间隔至少 60 秒重试，未失败时的新增活跃时长本身不会触发每分钟上传。离开真实游玩、暂停或 flush 时会丢弃累计器中不足 1 秒的余量，因此离开后的非活跃分支只执行一次（落盘一次、安排一次离开时上传），暂停/菜单/编辑器期间不会逐帧 `forceSave()` 或绕过 60 秒失败重试门控；失败上传只在回到活跃游玩或恢复前台后按失败门控重试。成功才扣减已发送的整分钟并保留余数；事件 `timestamp` 是实际检查点/上传时刻（UTC now），`active_date` 仍是本地日期分桶键，载荷含 `usage_minutes`、`active_date`、`telemetry_version:2` 与模块可用性快照（`submods`；其中 `LogicSugar` 按模块是否加载上报）。待发每日活跃日期与已上报日期存在 `bek-posthog-pending-active.v2` / `bek-posthog-reported-active-dates.v2`。`Core.app.addListener` 在桌面失焦只落盘并异步上传，`DisposeEvent` 与 shutdown hook 在约 1.3 秒总预算内等待上传。`neon-telemetry-enabled` 在启动时关闭会跳过加载待发状态、安装监听器/执行器/shutdown hook 和所有上传，之后在同一会话内重新开启需要重启游戏才生效；运行中关闭会立即拦截后续调度与 flush，并对已提交到上传线程的批次在每次发送前复查开关、放弃剩余条目并释放 in-flight 标记（已经开始的那一条 HTTP 请求无法取消，可能仍会完成），重新开启后待发条目按失败门控重试；反馈事件独立于该开关。原始 UUID 不上传，用量事件不含玩家名（反馈事件仍带玩家名，因此整体**不属于完全匿名遥测**）；该模块独立捕获异常，失败/断网保留待发状态并在下次启动重试，不影响正常游玩。内嵌的 `LogicSugarMod` 在 `bekBundled=true` 时不会安装其自带的 `PostHogReporter`（不会产生 `logicsugar_*` 事件），聚合形态只由 Neon 的 `mod_*` 上报；`LogicSugar` 独立形态的 `logicsugar-telemetry-enabled` 开关只出现在独立设置页，Neon 聚合设置页不重复该项，统一由 `neon-telemetry-enabled` 控制；该独立开关行为与 Neon 一致（启动时已关闭则重新开启需重启游戏生效，运行中关闭也会阻止已提交上传批次的后续条目）。
- **应用内反馈**：总览页底部与工作台顶栏右侧的反馈按钮统一经 `NeonSettingsContext.openFeedback()` 调用 `BekToolsMod.openFeedback()`，打开与 LogicSugar 同款布局的 `NeonFeedbackDialog`（标题、说明、2000 字输入框、隐私提示、发送/取消），不再跳转 QQ 群或 Discord。发送时由 `PostHogUsageReporter.sendFeedback()` 在后台线程向 PostHog 提交 `mod_feedback` 事件，附带消息正文、`player_id`（本地 SHA-256 哈希，离线单机无可用标识时回退到本地生成的安装标识）、玩家名、游戏与 Neon 版本、`locale`、`platform` 与模块启用快照；`$geoip_country_name` 由 PostHog 按连接推导，不上传存档或处理器程序。用户主动点击发送时即使关闭 `neon-telemetry-enabled` 也会提交；失败时保留输入并提示重试。

## 改动守则

- 新增模块严格按照 [开发指南接入清单](../development.md) 接入；除非模块确实需要 X 变体，否则不要改动 `BekToolsModX`。
- 不要在聚合核心中掺入具体玩法业务逻辑；核心只负责装配、设置汇总与故障隔离。
- 所有消费模块字段的位置都必须容忍 `null`（模块初始化失败时对应字段即为 `null`）。
