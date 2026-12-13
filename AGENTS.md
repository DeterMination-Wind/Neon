# Neon 代理指南（AGENTS.md）

Neon 是 Mindustry 纯客户端辅助模组聚合仓库，合并 29 个同步子模组（`tools/submods.json`）与原生模块。实现事实以代码、`build.gradle` 和 `docs/` 为准；可机检的架构与格式约束已下沉至 `./gradlew test`（`neonArchitectureRulesTest`、`repoRulesCheck`）与 `.githooks/`（执行 `git config core.hooksPath .githooks` 启用）。

## 单一真源

- 子模组源码真源在 `tools/submods.json` 的 `localPath` 兄弟工作区，同步方向永远是子模组 → Neon（入口 `tools/update_submods.py`）。改子模组逻辑须先改子仓库并提交，再回 Neon 同步，勿手改同步产物（子模组包、`mindustry/`、`mindustryX/features/ui/`、`overlaycompat/`、`src/main/kotlin/advancedreplace/`、`src/main/resources/{bundles,fst-bundles,sprites}/`、`tools/submods.lock.json`）。

## 构建与验证

```powershell
.\gradlew.bat test          # 编译并运行全部回归、架构与规则检查
.\gradlew.bat compileJava   # 同步后快速编译验证
.\gradlew.bat clean deploy  # 产出合并 jar/zip 与 jarLocalDev 本地包
```

- 仅 `jarMerged` / `zipMerged` 可对外分发；公开 Release 只放单个可安装 `.jar`。本地 `jarLocalDev` 使用的临时 dev 身份严禁提交（由 `repoRulesCheck` 与 pre-commit 拦截）。

## diff 路由

| 改什么 | 先读 |
| --- | --- |
| `tools/update_submods.py`、`submods.json`、bundle 合并 | `tools/AGENTS.md` |
| 同步产物包、`mindustry/`、`overlaycompat/`、`mindustryX/features/ui/` | 对应子模组工作区；`tools/AGENTS.md` |
| `src/main/java/bektools/`、设置页、模块接入 | `src/main/java/bektools/AGENTS.md`；`docs/subsystems/bektools-core.md` |
| `src/main/java/mdtxcompat/`、Overlay 兼容 | `src/main/java/mdtxcompat/AGENTS.md`；`docs/subsystems/overlay-compat.md` |
| `build.gradle`、发布流水线、`RELEASE_NOTES.md` | `docs/development.md`；`docs/release.md` |
| `src/test/java/`、回归任务 | `docs/testing.md` |
| 用户可见功能、bundle 文案 | `docs/user/*.md`、`FEATURES.md` |

## 工作流提醒

- Neon 与各子模组为独立 Git 仓库；提交前确认工作目录且工作区干净，发现无关脏改动先报告，勿静默混入提交。
