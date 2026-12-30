> [!NOTE]
> 需要 **Mindustry v160.1+**（桌面 / Android）或对应的 MindustryX；服务器不需要安装。
> Requires **Mindustry v160.1+** (desktop / Android) or a matching MindustryX. Servers do not need it.

## 中文

### 本次新增

- **内置 LogicSugar 升级到 v6.7.3**
- **单位池（`unitpool`）内联跳表切换选项**：新增「共享（默认，复用 `@counter` 跳表子程序）/ 内联（每个调用点展开跳表并用 `jump` 跳出）」切换按钮及代码视图 `"inline"` 选项，裸表 + 变量索引下读写/绑定最低仅需 4 条指令
- **Mlog 重建开关**：设置页新增「尝试将Mlog重建为模组高级语言」（默认开启），关闭后打开或粘贴不含 LogicSugar 元数据的原生 Mlog 时保持原样，不再自动重建为高级语言积木与表达式卡

### 本次修复

- **修复带连字符 `@` 标识符被拆成减法（#47）**：`@pyratite-mixer` 等内容名不再被误拆为 `@pyratite - mixer`，同时保留 `@thisx-a` 等无空格减法语义
- **修复「记住上次」编辑器视图失效（#46）**：重开处理器时不再提前把 `lastEditorMode` 覆写成 `block`
- **修复代码视图临时变量与 Python 语法问题（#45）**：修复 Python 模式下 `return`/三元/`and`/位运算比较优先级输出；折叠 `match`/`return` 传感器取值、内存下标读写与复合赋值（`+=` 等），解决从 Blocks 切回 Code 时泄露 `_tmp0` 与 `write(...)`

## English

### Added

- **Bundled LogicSugar is upgraded to v6.7.3**
- **UnitPool inline jump-table toggle**: Added a **shared (default `@counter` subroutine) / inline (`jump` table expanded per call site)** toggle on `unitpool` cards and `"inline"` option in Code View; raw variable read/write/bind runs in as few as 4 instructions
- **Mlog reconstruction setting**: Added **"Try to reconstruct Mlog into LogicSugar"** (enabled by default); turning it off keeps vanilla Mlog without LogicSugar metadata raw on open/paste

### Fixed

- **Hyphenated `@` identifiers (#47)**: Fixed `@pyratite-mixer` and similar content names splitting into subtraction while keeping `@thisx-a` subtraction intact
- **'Remember last' editor mode (#46)**: Stopped `initializeEditorModeOnShow` from overwriting `lastEditorMode` with `"block"` before reading it
- **Code View temp folding & Python formatting (#45)**: Fixed Python ternary/logical/bitwise-comparison formatting, folded sensor getters into `match`/`return`, folded memory index writes/compound assignments (even without expr hints on Blocks -> Code switch), and preserved `+=` compound assignments
