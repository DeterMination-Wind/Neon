# 测试指南

Neon 使用独立的 JavaExec 进程执行断言式测试。运行 `test` 或 `check` 时，Gradle 会执行下列十一个任务及 `repoRulesCheck`。属性测试固定随机种子，失败时请保留报错输入和堆栈。

## 自动化回归任务

| 任务 | 验证范围 |
| --- | --- |
| `dataImagePackerCompatTest` | 构造共享纹理、同名替换和缺失映射，检查所有权转移、卸载幂等、事件和跨类加载器安装。 |
| `pinyinScopeContextTest` | 覆盖搜索场景、文本代理、重入、索引上限、代理对截断，以及全拼、首字母和模糊读音组合。 |
| `versionUtilTest` | 检查通用版本排序、Neon 数字版本码与发布标签等价、草稿过滤和稳定版优先。 |
| `androidHostInterfaceDefaultMethodTest` | 扫描编译产物，检查具体类实现的宿主接口默认方法。 |
| `neonArchitectureRulesTest` | 检查依赖边界、兼容桥、模块隔离、测试接线和 D8 类路径。 |
| `blockEditorPropertyTest` | 检查连字符变量补全、动态输入框重建、触摸捕获、窄屏排版、缩放及回车事件。 |
| `compilerPropertyTest` | 覆盖嵌套与未完成参数、固定槽位读写、选板分栏、高亮还原、存储跨度和临时变量。 |
| `reconnectSearchTest` | 在 3×2 网格穷举所有非空有序起点子集和非空目标集合，另测 2,000 个含重复点的随机输入，与原先的整图 FIFO 搜索对照两个端点。 |
| `standaloneUpdateCheckTest` | 离线检查八个独立入口的设置、记时点、并发检查和版本比较。 |
| `neonFeedbackTest` | 检查 Neon 反馈对话框的 `mod_feedback` 事件载荷、JSON 转义、反馈按钮接线，以及中英繁本地与合并 bundle 的反馈文案键。 |
| `neonTelemetryTest` | 检查 `mod_daily_active` / `mod_session_end` 载荷（`telemetry_version:2`、`active_date`、数值 `usage_minutes`、无 `player_name`、`mod_session_end` 使用检查点/上传时间戳而非当日首次活跃时间）、墙钟计时辅助、按日待发状态编解码、15 分钟检查点与仅失败后 60 秒重试的调度语义、离开活跃游玩后丢弃亚秒余量使非活跃分支只执行一次、上传成功清除失败标志而上传线程在每批每条发送前复查 `neon-telemetry-enabled` 并释放 in-flight 标记、关闭时各上传入口均被拦截而反馈仍可用、源码不得再用帧 delta、必须有暂停/恢复监听、`submods.LogicSugar` 按模块是否加载上报，以及内嵌 LogicSugar 在 `bekBundled` 下跳过自身 reporter、使用离场丢弃亚秒余量的一次性转换与失败门控的恢复重试、上传线程每条前复查开关并释放 in-flight 标记、独立形态遥测开关只出现在独立设置页且合并 bundle 含对应键与“关闭启动后需重启生效”的说明文案。 |

```powershell
.\gradlew.bat test              # 运行全部回归任务
.\gradlew.bat versionUtilTest   # 单独运行指定任务
```

改动对应子系统时须先运行相关回归任务；发版前必须执行完整测试。

## 新增测试原则

- 纯函数、可离线断言的逻辑（如版本码换算、匹配算法、打包兼容等）优先补充为 `JavaExec` 回归任务，并接入 `test.dependsOn`。
- 强依赖游戏运行时的行为（如 Overlay 渲染、键鼠输入交互）不强行编写自动化测试，按下方手测清单覆盖。

## 手测清单

发版或合入大改动前，至少完成以下 6 项手工验证：

1. **原版客户端**（ocb Overlay 路径；内嵌副本仅作兜底）：
   - 模组正常加载，`设置 → 模组 → Neon` 可顺利打开且各分组完整。
   - 设置页尾部没有出现 `@bektools.module.failed` 错误分组。
   - 点击左侧齿轮按钮或按默认快捷键 `Z` 可正常打开 Overlay 管理器。
2. **MindustryX 客户端**（桥接路径）：
   - 确认客户端实际加载了 `mainX`（各 X 变体模块行为生效）；若真 X 运行时误入原版 `main`，应立即弹出明确的升级/回退错误，而非被吞成单个模块失败（`MINIMUM_VERSION` 为声明的版本门槛，当前代码不做版本字符串比较）。
   - 验证全部具备 X 变体的模块（`pgmm`、`sp`、`rbm`、`spdb`、`bpo`、`bhk`）行为正常。
3. **功能主开关**：将默认关闭的模块（智能拆除、导管染色、betterMiniMap、BetterPolyAi、profiler 等，以设置页当前默认值为准）开启后验证生效，再次关闭后验证恢复。
4. **Android 包**：将 `dist/Neon.jar` 安装到 Android 设备并确认可正常加载（验证 `classes.dex` 有效），重点测试涉及 Arc 输入接口的交互（如拖拽操作），防止 `AbstractMethodError` 回归。
5. **模组更新中心**：检查列表能够正确区分「可更新」「已最新」「黑名单」「无仓库」四种状态。
6. **Overlay 窗口尺寸**（验证重启不塌陷）：仅拖动位置、不拖动缩放手柄，重启客户端后窗口仍能按内容自适应尺寸（依次点验 `custommarker` 聊天坐标、`tripwire` 绘制/删除、`pgmm` 电力表、`spdb`、`stealthpath`）；拖动过缩放手柄的 `resizable` 窗口重启后应沿用已保存尺寸；隐藏窗口进入游戏后再启用时能立刻按内容定尺寸；BLS 标记节点列表在内容变窄时能够正常收缩。

## 验证边界

`build.gradle` 为 JavaExec 测试补入 `tools/deps/g3d.jar`，使 `DataManager` 能在没有完整桌面客户端的环境中初始化。编辑器测试使用 Arc 模拟环境，联网安装、实际绘制、Android 输入法和 MindustryX 仍须按上方清单手测。

电网重连搜索假定所有格子均可通行、四向移动成本相等，起点按建筑枚举顺序入队。最短路必在两端的包围盒内。等距时先比较起点顺序，再按右、左、上、下的方向序列比较最短路。若未来加入障碍物或权重，必须重新评估直接比较曼哈顿距离的分支。

拼音索引的字母集合仅用于排除不可能的匹配。已缓存的读音数组应只读。模糊匹配保留原先的贪心规则，输入 `tongong` 搜索“铜工”时，第一个音节会吃掉第二个音节开头的 g，因此无法匹配。
