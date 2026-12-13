# src/main/java/bektools/ 代理说明

`bektools` 是 Neon 聚合壳；架构长文见 `../../../../docs/subsystems/bektools-core.md`。入口描述符、`BekToolsModX` 零业务逻辑约束、`SubmodSettingsHostTable.build()` 守卫、隔离封装与中英 bundle 对齐已由 `./gradlew test` 自动校验。

## 运行时陷阱（无法静态证明）

- **内容加载时序**：子模组在 `BekToolsMod` 构造器中 `new` + `init()`，早于 `ClientLauncher` 的 `content.load()`；此时 `Vars.content.blocks()` 为空，依赖内容数据的模块必须惰性初始化或挂 `ClientLoadEvent`。
- **挂载顺序**：全局 UI/事件型 feature（CustomMarker、BetterScreenShot、Profiler）必须在所有子模组初始化之后挂载，避免前置失败留下幽灵窗口。
- **空指针与故障展示**：`moduleGates` 关闭的模块不构造也不初始化，失败模块记入 `moduleFailures` 并在设置页展示 `@bektools.module.failed`；所有模块字段消费点均须判空。
- **MindustryX 设置页渲染**：外层分类固定仅注册单一 `NeonSettingsHostSetting`，右栏 `SubmodSettingsHostTable` 内联渲染且 `build()` 直接 `return this;` 而不 `clearChildren()`，改渲染逻辑前须确认不触发 MindustryX `SettingsTable.act()` 自动重建或丢行。

## 设计与隐私边界

- 核心只做装配、设置汇总、隔离与指令/遥测挂接，不写业务；新模块需 X 定制时写 `*ModX` 并在 `BekToolsModX` 构造器替换工厂。
- 复用现有入口（`mdtxcompat` 桥、`bektools.ui.RbmStyle`、隔离层）；日志使用 `arc.util.Log` 并带 `Neon: ` 前缀；无独立设置项的模块仍须在 `buildModuleEntries()` 提供 `bektools.section.<id>.none` 占位。
- bundled 子模组须短路自带 `GithubUpdateCheck`（统一由 `modupdater` 负责）。
- `PostHogUsageReporter` 原始 UUID 不落盘、不外发、不进日志，但玩家名为明文（非完全匿名）；增删模块时同步更新 `snapshotSubmodStates()`，改动上报字段前须评估隐私边界。
