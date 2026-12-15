> [!NOTE]
> 需要 **Mindustry v160.1+**（桌面 / Android）或对应的 MindustryX；服务器不需要安装。
> Requires **Mindustry v160.1+** (desktop / Android) or a matching MindustryX. Servers do not need it.

## 中文

### 本次修复

- **内置 LogicSugar 升级到 v6.4.4，修复代码视图中行号字号偏大且达到三位行号时发生溢出的问题**
- **修复代码视图中使用 `Math.*` 表达式时重复生成临时减法指令以及连字符变量名无法直接编译的问题**
- **修复代码视图自动补全无法识别带 `-` 连字符变量名的问题**
- **修复移动端积木视图输入框点击文本框或补全项时输入法意外收起的问题**

## English

### Fixed

- **Bundled LogicSugar is updated to v6.4.4, fixing oversized line-number digits and three-digit line-number overflow in Code View**
- **Fixed `Math.*` expressions emitting duplicate temporary subtraction instructions and hyphenated variable names failing to compile directly in Code View**
- **Fixed Code View autocomplete failing to recognize variable names containing hyphens**
- **Fixed the soft keyboard collapsing when tapping the text field or completion badges inside the mobile block input dialog**
