> [!NOTE]
> 需要 **Mindustry v160.1+**（桌面 / Android）或对应的 MindustryX；服务器不需要安装。
> Requires **Mindustry v160.1+** (desktop / Android) or a matching MindustryX. Servers do not need it.

## 中文

### 本次新增

- **内置 LogicSugar 升级到 v6.7.2**

### 本次优化

- **条件表达式比较跳转融合**：`if` / `elif` / `while` / `for` 表达式以可逆比较运算（`==`、`!=`、`<`、`<=`、`>`、`>=`）或 `!expr` 结尾时，直接融合为单条取反 `jump` 指令，不再生成多余的 `op <cmp> __ls_cond_*` + `jump equal __ls_cond_* 0`（`===` 仍保留原语义）
- **反编译器同步支持**：反编译可直接还原融合比较跳转的条件表达式，保持与手写原版 mlog 的兼容性

## English

### Added

- **Bundled LogicSugar is upgraded to v6.7.2**

### Improved

- **Fused comparison jumps for condition expressions**: `if` / `elif` / `while` / `for` expressions ending in an invertible comparison (`==`, `!=`, `<`, `<=`, `>`, `>=`) or `!expr` now fuse directly into a single negated `jump` instruction instead of emitting an extra `op <cmp> __ls_cond_*` + `jump equal __ls_cond_* 0` (`===` keeps its exact semantics)
- **Decompiler support**: Decompilation recovers fused comparison jumps back into expression conditions without affecting hand-written vanilla mlog
