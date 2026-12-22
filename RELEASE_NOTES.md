> [!NOTE]
> 需要 **Mindustry v160.1+**（桌面 / Android）或对应的 MindustryX；服务器不需要安装。
> Requires **Mindustry v160.1+** (desktop / Android) or a matching MindustryX. Servers do not need it.

## 中文

### 本次修复

- **内置 LogicSugar 升级到 v6.4.9**
- **修复代码视图下带 `-` 连字符变量在 `if`/`elif`/`while` 条件、整除（`//` / `Math.floor(a / b)`）及复合表达式中错误生成 `_t0`/`_t1`/`_tmp0` 临时变量的问题，并支持连字符变量重命名**
- **补全 `Math.emod`、`%%` 欧几里得取模、`Math.idiv`、`Math.logn` 运算与代码/积木双向折回**
- **优化表达式逻辑或（`||`）与比较型逻辑与（`&&`）编译，改用 `select` 实现 3 行完成 `if` 复合条件判断**

## English

### Fixed

- **Bundled LogicSugar is updated to v6.4.9**
- **Fixed hyphenated variable names in Code View `if`/`elif`/`while` conditions, floor division (`//` / `Math.floor(a / b)`), and expressions spilling into `_t0`/`_t1`/`_tmp0` temporaries, plus symbol rename support**
- **Added `Math.emod`, `%%` Euclidean modulo, `Math.idiv`, and `Math.logn` with Code/Block round-trip support**
- **Optimized logical OR (`||`) and comparison-RHS logical AND (`&&`) via `select`, lowering `if` compound conditions to 3 instructions total**
