> [!NOTE]
> 需要 **Mindustry v160.1+**（桌面 / Android）或对应的 MindustryX；服务器不需要安装。
> Requires **Mindustry v160.1+** (desktop / Android) or a matching MindustryX. Servers do not need it.

## 中文

### 本次修复

- **内置 LogicSugar 升级到 v6.4.10**
- **修复 `if` 等表达式处理带 `-` 连字符变量时错误将反引号 `` `` `` 编入产物变量名导致变成新变量的问题**
- **修复逻辑编辑菜单中的“重新运行”点击无反应、未重新加载处理器的问题**
- **单位池操作积木切换操作类型改为列表弹窗选择（与“控制单位”语句一致）**
- **优化移动端积木输入框“确定”按钮尺寸与底部边距，点击按钮下方不再误判为取消**
- **在变量面板中显示单位池槽位变量（`__ls_up_<池名>_<编号>`），方便调试查看实时单位池状态（内部临时变量仍保持隐藏）**

## English

### Fixed

- **Bundled LogicSugar is updated to v6.4.10**
- **Fixed hyphenated variable names in `if`/expression conditions leaking backticks (`` `a-b` ``) into compiled mlog variable names**
- **Fixed the Edit menu's "Restart" button doing nothing when the logic code was unchanged**
- **Changed UnitPool operation block selector from cycling to a popup list picker (matching Unit Control)**
- **Enlarged mobile block-field dialog's Apply button and ignored accidental taps below the sheet so slips under Apply never cancel**
- **Exposed UnitPool slot variables (`__ls_up_<pool>_<index>`) in variable viewers for live pool debugging while keeping internal scratch variables hidden**
