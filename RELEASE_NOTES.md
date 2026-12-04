> [!NOTE]
> 需 Mindustry v160.1 及以上版本，兼容原版桌面端、Android 移动端与 MindustryX，服务器不需要安装。
> Requires Mindustry v160.1 or newer; compatible with vanilla desktop, Android, and MindustryX. Servers do not need it.

## 中文

### 全新设置工作台与安全控制
- **全新标签化双栏设置工作台**：采用统一黑金扁平风格并全屏接管设置对话框，提供「总览 / 建造与物流 / 战场与视野 / 逻辑与编辑 / 工具与核心」五大分区、左侧模块搜索与状态筛选、统一控件排版与模组专属图标，并修复宽屏文字截断、移动端横屏布局压缩、返回键导航及 MindustryX 切页闪烁问题。
- **PVP 安全预设与隐私开关**：总览页新增实时 PVP 迷雾安全状态指示、一键「PVP 竞技安全预设」与「原版轻量预设」、使用统计遥测开关及独立同源模组冲突检测；遥测上报前已在本地对玩家 UUID 做哈希脱敏。
- **五项迷雾模块可配置化**：电网小地图、绊线、增强小地图、潜行路径、炮塔范围显示全部新增可配置的迷雾穿透开关，默认关闭以保障多人 PVP 公平性。

### 核心子模组重要升级
- **逻辑语法糖（LogicSugar v6.3.0）**：新增 TypeScript / C++ / Python 代码视图、移动端逻辑编辑器、注释积木、世界区域标注、多线程并行排序及编译器 / IDE 增强。
- **智能放置（SmartPlacement v1.1.1）**：新增跨线与交叉设置，修复管道交叉退化为管道桥、三连反向分拣器改桥等问题。
- **智能拆除（AutoPruner）**：重构为基于电网连通图的割点剥离算法，仅拆除多余电力节点并维持电网联通；支持 E 星光束节点，同时豁免发电建筑。
- **电网小地图（PGMM v1.19.2）**：新增发电折线图，并修复悬浮窗缩放手柄异常。
- **悬浮窗与基础模块同步**：同步物流速率增强（BLS v2.0.2）、圆盘快捷建造（RBM v5.7.2）、绊线（Tripwire v1.1.1）、更好的 PolyAI（BetterPolyAi v0.1.3）及拼音搜索支持（PinyinSearchSupport），修复悬浮窗重启尺寸异常、按内容收缩、探测逻辑与注入守卫。

### 跨端兼容性与稳定性修复
- **Android 与触控修复**：修复 Android 读档闪退、旧版系统逻辑反编译闪退、中文系统回退英文、切后台字体丢失与平板鼠标拖选异常；构建流程加入 `classes.dex` 完整性与方法数校验。
- **联机与性能修复**：修复默认快捷键冲突、跨房幽灵绊线、公共服换图丢服名、高危操作缺少二次确认，以及多处后台异常风暴、全图管道无裁剪重绘、弱网翻译重试风暴和切图显存 / 内存泄漏；优化原生模块热路径与反射桥接开销。

## English

### Redesigned Settings Workbench & Safety Controls
- **Tabbed Dual-Pane Settings Workbench**: Unified black-and-gold flat workbench with full-screen dialog takeover, five domain tabs (Overview, Build & Logistics, Combat & Vision, Logic & Editor, Tools & Core), sidebar search/filtering, normalized sub-mod controls, and mod-specific category icon. Fixed wide-screen label truncation, mobile landscape layout collapse, back-key navigation, and MindustryX tab-switch flickering.
- **PVP Safety Presets & Privacy Controls**: Added a live PVP fog-safety indicator, one-click PVP Safe and Vanilla Light presets, a usage-telemetry opt-out toggle, and standalone duplicate-mod conflict detection; player UUIDs are now hashed locally prior to telemetry submission.
- **Configurable Fog-of-War Penetration**: Added opt-in fog-penetration toggles (disabled by default for PVP fairness) across Power Grid Minimap, Tripwire, Better Minimap, Stealth Path, and Custom Turret Display.

### Major Bundled Sub-Mod Upgrades
- **LogicSugar v6.3.0**: Added TypeScript / C++ / Python code views, mobile logic editor, comment blocks, world region annotations, multithreaded parallel sorting, and compiler/IDE improvements.
- **SmartPlacement v1.1.1**: Added crossing settings and fixed duct crossings degrading into duct bridges as well as triple inverted-sorter bridging.
- **AutoPruner**: Rebuilt power-node pruning around connectivity-preserving articulation-point analysis, supporting Erekir beam nodes while exempting power generators.
- **Power Grid Minimap (PGMM v1.19.2)**: Added power generation line graphs and fixed OverlayUI resize handles.
- **Overlay & Core Sub-Mod Sync**: Synced BetterLogisticsSpeed (v2.0.2), RadialBuildMenu (v5.7.2), Tripwire (v1.1.1), BetterPolyAi (v0.1.3), and PinyinSearchSupport with overlay size-seeding, content-fit sizing, detection, and injection-guard fixes.

### Cross-Platform Compatibility & Stability Fixes
- **Android & Input**: Fixed Android save-loading crashes, legacy Android logic decompiler crashes, Chinese locale fallback, background font loss, and tablet mouse drag-selection; added `classes.dex` integrity and method-count checks to the release workflow.
- **Multiplayer & Performance**: Fixed default hotkey collisions, cross-server ghost tripwires, server attribution loss on map rotation, missing destructive confirmations, background exception storms, unculled duct rendering, weak-network translation retry storms, and map-switch memory leaks; optimized native hot paths and reflection bridges.
