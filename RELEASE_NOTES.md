> [!NOTE]
> 需要 **Mindustry v160.1+**（桌面 / Android）或对应的 MindustryX；服务器不需要安装。
> Requires **Mindustry v160.1+** (desktop / Android) or a matching MindustryX. Servers do not need it.

## 中文

### 本次新增

- **内置 LogicSugar 升级到 v6.6.0**
- **代码视图新增 `iterlinks()` 语法糖，支持遍历处理器链接并用同行 `if` 或 `where` 过滤**

### 本次改动

- **积木选板中高级流程控制与单位控制默认顺序重新整理，额外单位控制积木改用单位控制配色**

### 本次修复

- **库函数返回表达式与嵌套实参中的调用不再遗漏函数体，内联编译也不再误报源码载体缺失**
- **代码视图不再吞掉以 `type` 开头的变量语句，并提示不要把 `.type` 与字符串比较**
- **源码载体分片超过指令上限时改为拒绝保存并保留草稿，不再静默丢失源码**

## English

### Added

- **Bundled LogicSugar is updated to v6.6.0**
- **Code View adds `iterlinks()` syntax to iterate processor links, with inline `if` or `where` filtering**

### Changed

- **The default palette order for Advanced Flow Control and Unit Control has been reorganized, and the extra unit-control cards now use the Unit Control colour**

### Fixed

- **Calls inside library return expressions and nested arguments no longer omit function bodies, and inline compilation no longer falsely reports a missing carrier**
- **Code View no longer swallows variable statements starting with `type` and warns against comparing `.type` with a string**
- **Source carriers whose shards exceed the instruction limit now refuse the save and keep the draft instead of silently dropping the source**
