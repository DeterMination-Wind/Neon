> [!NOTE]
> 需要 **Mindustry v160.1+**（桌面 / Android）或对应的 MindustryX；服务器不需要安装。
> Requires **Mindustry v160.1+** (desktop / Android) or a matching MindustryX. Servers do not need it.

## 中文

### 本次新增

- **内置 LogicSugar 升级到 v6.7.1**

### 本次修复

- **代码视图 `@` 内置变量与复合赋值优化**：`@counter = @counter + 1`、`++`/`--` 及位运算/幂/整除复合赋值（`&=`/`|=`/`^=`/`<<=`/`>>=`/`**=`/`//=`）直接编译为单条 `op` 指令，不再产生多余中间变量
- **多操作数与连续表达式链折叠**：含变量且操作数 ≥ 3 的表达式及连续多条 `expr` 语句不再在代码视图中露出 `_tmpN` 临时变量
- **诊断报错行号精准定位**：单位池、`flaglayout`、函数及多线程相关错误正确指向实际出错行而非第 1 行
- **移动端输入法与编辑体验修复**：撤回/重做后光标回到变更末尾并保持输入法不收起；查找/替换输入框首点即保持输入法；上下查找、替换、大小写开关与顶栏按钮点击不再收起输入法

## English

### Added

- **Bundled LogicSugar is upgraded to v6.7.1**

### Fixed

- **Direct `@` built-in variable & compound assignments in Code View**: Assignments like `@counter = @counter + 1`, `++`/`--`, and bitwise/power/floor-div compound assignments (`&=`, `|=`, `^=`, `<<=`, `>>=`, `**=`, `//=`) now compile to a single `op` instruction without redundant temporaries
- **Multi-operand & chained expression folding**: Expressions with 3+ operands and consecutive `expr` chains no longer leak `_tmpN` temporaries in Code View
- **Accurate diagnostic line numbers**: Errors in unit pools, `flaglayout`, functions, and multithreading now point to the actual offending line instead of line 1
- **Mobile IME & editing experience**: Undo/redo restores the caret to the end of the affected text without dismissing the keyboard; Find/Replace inputs keep the IME open on first tap, and find navigation, replace, case toggle, and top-bar buttons no longer dismiss the IME
