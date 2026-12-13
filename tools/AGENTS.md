# tools/ 代理说明

本目录管理子模组同步、版本码与 bundle 合并，不是子模组源码真源；实现以 `update_submods.py` 为准。

## 同步命令与陷阱

```powershell
python .\tools\update_submods.py --check            # 只检查，不写文件
python .\tools\update_submods.py --only <id>        # 只同步指定子模组
python .\tools\update_submods.py                    # 全量同步
python .\tools\update_submods.py --verify-build     # 同步后跑 gradlew compileJava
```

- `--check` 即使存在差异也返回 0，必须读取输出检查 `changed-since-lock` 与 `dirty-workspace`；发现 `dirty-workspace` 须回子仓库处理，勿丢弃或覆盖。
- **不要用 `--force`**（当前未改变同步路径）；全量重写直接运行默认全量同步并审查 diff。
- 勿向 `javaPackageDir` / `kotlinPackageDir` / `extraJavaDirs` / `extraResourceDirs` 塞入 Neon 侧新增文件（`preserveJavaFiles` 是唯一例外，当前用于保留 `sp` 的 `StealthPathModX.java` 与 `bls` 的 `LongWindowFlowFeature.java`）。

## bundle 合并契约

- 全量同步遇跨子模组同 key 异值直接报错，禁止静默覆盖；`tools/bektools-bundles/bundle*.properties` 为最高优先级显式覆盖，勿手改合并后的 `src/main/resources/bundles/`。
- `--only` 增量合并中仅 `ls` 对 `logicsugar.*`、`setting.logicsugar.*`、`lcategory.*`、`la.err.*` 豁免跨子模组碰撞（`instruction.*` 与其余 `la.*` 不豁免），判定须与 `child_owns_key` 保持一致。
- `fst-bundles` 复制时会裁剪与英文 `bundle.properties` 完全相同的行，勿移除此逻辑。
