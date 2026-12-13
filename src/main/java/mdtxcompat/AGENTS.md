# src/main/java/mdtxcompat/ 代理说明

`mdtxcompat` 隔离 Neon 对 MindustryX 的依赖；详见 `../../../../docs/subsystems/overlay-compat.md`。编译期 `mindustryX.*` 边界、桥 `UNSUPPORTED` 契约与 `LegacyMindustryXGuard` 标记类规则已由 `NeonArchitectureRulesTest` 强制校验。

## 运行时探测与降级语义

- `main` 路径 `AutoDetectingOverlayUiBridge` 首次使用时锁定委托：核心加载器存在 MindustryX 标记类 → `MindustryXOverlayUiBridge`；否则 `bundledOverlayActive && external.isSupported()` → ocb 同 FQCN 副本；否则 → `NeonEmbeddedOverlayUiBridge`（冻结兜底，勿与 `OverlayUI` 手工同步）。`mainX` 直接注入确定实现，不探测。
- `LegacyMindustryXGuard.rejectLegacyMindustryX("Neon")` 在原版 `main` 探测到 X 运行时即抛错提示升级/回退（不做版本字符串比较）；跨类加载器取类走 `loadMindustryXClass()`，真 X 在场时仅认核心加载器。
- 桥初始化失败仅记录并降级，不向外抛异常，且探测失败不得每帧重试。

## 设置迁移与窗口尺寸陷阱

- `OverlaySettingsCompat` 在原生 `overlayUI.*` 与内嵌 `neoncompat.overlayUI.*` 间迁移窗口状态；改键名须保留迁移路径。
- 新增悬浮窗优先 `resizable=false`；确需缩放的窗口依赖 `OverlayWindowSizeSeed` 首次可见 `pack()` 兜底，勿逐窗手写 pack。将已有窗口改为 `resizable=false` 会清空其已保存 `size` 并移除缩放手柄。
- 改桥后须同时验证原版（ocb / 内嵌兜底）与 MindustryX（`mainX`）路径。
