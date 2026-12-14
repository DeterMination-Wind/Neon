> [!NOTE]
> 需要 **Mindustry v160.1+**（桌面 / Android）或对应的 MindustryX；服务器不需要安装。
> Requires **Mindustry v160.1+** (desktop / Android) or a matching MindustryX. Servers do not need it.

## 中文

### 本次修复

- **内置 LogicSugar 升级到 v6.4.3，修复代码视图横向滚动存在距离上限及右侧滚动条遮挡最右侧字符的问题**
- **从代码视图自动补全中移除了不存在的 `Math.atan2` 函数**
- **修复 Python 模式下行首 `//` 未识别为注释以及 `//` 缺少右操作数时未报错反而静默编译的问题**
- **修复移动端积木视图呼出输入框时点击空白处仅收起输入法而未取消关闭弹窗的问题**
- **修复代码视图中中文变量名无法触发自动补全的问题**

## English

### Fixed

- **Bundled LogicSugar is updated to v6.4.3, fixing horizontal scrolling limits and the right scrollbar covering rightmost characters in Code View**
- **Removed the non-existent `Math.atan2` function from Code View autocomplete**
- **Fixed leading `//` in Python mode not being treated as a comment and dangling `//` without a right-hand operand compiling silently instead of reporting an error**
- **Fixed tapping the blank backdrop outside the mobile block input dialog only dismissing the keyboard instead of cancelling and closing the dialog**
- **Fixed Chinese variable names failing to trigger autocomplete in Code View**
