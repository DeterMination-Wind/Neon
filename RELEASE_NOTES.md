> [!NOTE]
> 需要 **Mindustry v160.1+**（桌面 / Android）或对应的 MindustryX；服务器不需要安装。
> Requires **Mindustry v160.1+** (desktop / Android) or a matching MindustryX. Servers do not need it.

## 中文

### 本次修复

- **内置 LogicSugar 升级到 v6.4.2，修复代码视图按回车或 Tab 确认自动补全后额外插入换行或空格的问题**
- **修复代码视图使用 Shift 加方向上键或 Ctrl 加 Shift 加 Home 向上扩展选区失效的问题**
- **修复高分屏与高缩放下自动补全弹窗滚动偏移、长常量名与说明重叠、透字以及多处弹窗尺寸溢出的问题**
- **修复设置页与菜单中部分按钮偏窄或换行，以及提示弹窗出现原始星号和错误语言名称的问题**
- **修复 Python 模式下嵌套 `match` 缩进错乱、内层循环 `break` 被删、整除运算符 `//` 被当作注释以及带表达式边界的 `range` 退化为 `while` 的问题**
- **修复 `offloaddef void`、`select always`、`op atan2` 以及省略初值与步长的 `for` 循环在代码视图与积木模式往返切换时失真或退化的问题**

## English

### Fixed

- **Bundled LogicSugar is updated to v6.4.2, fixing extra newlines or spaces inserted right after accepting autocomplete with Enter or Tab in Code View**
- **Fixed upward keyboard selection with Shift plus Up and Ctrl plus Shift plus Home failing to extend or scroll in Code View**
- **Fixed autocomplete popup scroll scaling, long constant label collisions, background bleed-through, and oversized dialogs on high-DPI displays**
- **Fixed tight or wrapping buttons in settings and menus, raw asterisks in the MDT notice, and hardcoded language labels in the unsaved close prompt**
- **Fixed Python nested `match` indentation, stripped inner-loop `break`, `//` floor division being lexed as comments, and expression-bounded `range` loops degenerating into `while`**
- **Fixed `offloaddef void`, `select always`, `op atan2`, and `for` loops with omitted init and step losing semantics or degenerating across Code View and block mode round-trips**
