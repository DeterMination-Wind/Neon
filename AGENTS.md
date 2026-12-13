# Neon

Mindustry 客户端辅助模组聚合仓库（Java 17 / Kotlin / Gradle）。架构边界、描述符一致性与格式规范已由测试与 Git 钩子自动校验（启用钩子：`git config core.hooksPath .githooks`）。

## 构建与测试

```bash
./gradlew test          # 编译并运行回归、架构边界与仓库规则检查
./gradlew compileJava   # 快速编译验证
./gradlew clean deploy  # 打包合并 jar/zip 与 jarLocalDev
```
