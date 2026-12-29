# T-DemoLayoutSync：插件仓适配 demo 仓物理 Maven 分层

> 立项日 2026-12-11 · 计划号 `T-DemoLayoutSync` · 性质：外部语料仓布局变更的连锁适配（不改插件功能）

## §一 立项信息

- **来源消息**：2026-12-11 16:26（UTC+8，原始 sent-at `2026-12-11T08:26:41Z`）「先推送 然后你看看插件仓库未来这个demo分支合并到主分支后，插件仓库有没有需要同步调整的 先调研」；16:31「可以 出了后 提交下」——本计划立项与提交授权；16:37「先核实下开发计划的内容 不对的就更新掉 然后新建分支和工作树实施开发计划的所有内容 最后推送 记得不要往主分支合并」——本轮核对、修正与实施授权（**只推 lane 分支，不 merge master**）。
- **基线**：插件仓 `master 0b790d987`（含本计划首版提交）；demo 仓集成分支 `integration/struct-ali-align fb1f6814`（已推 Gitee，**GitHub 镜像尚无该分支/提交**）。
- **前置结论（已完成，非本单工作）**：demo 仓 25 个 Tier A 模块已物理归入 5 个族目录，5 个 Tier B 工程移入 `repro/`，`groups/` 删除；插件仓只读调研定位了全部连锁引用。
- **范围**：只同步路径引用与夹具清单；**不改插件功能、不改测试断言语义、不改构建依赖**。
- **不做**：不 merge demo 分支、不改 demo 仓、不 push demo 仓；不改 `sub-projects/`（自管子工程）；不改历史归档文档与证据快照。

## §二 demo 仓布局映射（新路径权威表）

| 族目录 | 模块 |
|---|---|
| `orm/` | mybatis-plus-demo, mybatis-plus-join-demo, mybatis-plus-kotlin-demo, custom-wrapper-demo, mp-jar-model-lib, multi-orm-demo |
| `jpa/` | jpa-hibernate-demo, jpa-embedded-prefix-demo, jpa-jar-base-lib, jpa-jar-src-parent, jpa-jar-model-lib, jpa-jar-model-demo, shadow-entity-lib, shadow-entity-demo, code-naming-embedded-demo |
| `legacy/` | native-mybatis-demo, ibatis2-demo, ibatis-callsite-demo, jdk16-demo |
| `runtime/` | oracle-demo, shardingsphere-h2-demo, gauss-multi-module-a, gauss-multi-module-b |
| `framework/` | selfdev-shared-lib, selfdev-framework-demo |
| `repro/` | agent-premain-hostile-loader-repro, cust-big-demo, jdk21-premain-crash-demo, mp-big-demo, mpsv-walk-proj |

**收敛方案**：在插件仓建单一映射表 `dev-support/test-demo/demo-layout.tsv`（module⇥family），供 gradle 门禁、setup 脚本、测试夹具、探针共用。各语言侧只保留极薄读取器：

- Kotlin：`src/test/kotlin/.../fixture/DemoLayout.kt`
- Python：`dev-support/acceptance/probes/demo_layout.py`
- Bash / PowerShell：在 setup 脚本内 `awk` / `-split "`t"` 读取，不复制模块清单。

**双布局兼容（本轮核对新增，关键）**：`demo-revision.txt` 现钉 `e2bbd7e8`（旧布局），且 CI 的 PowerShell setup 在 `GITHUB_ACTIONS=true` 时优先从 GitHub 克隆；而 `fb1f6814` 只在 Gitee。故本单**不改钉版**，统一解析器按「`<demoRoot>/<family>/<module>` 存在 ⇒ 新布局，否则旧布局」自动探测。这样 CI 旧布局与本地集成分支新布局同时绿；等 demo 分支合 master、GitHub 镜像补齐、用户另行点头后再改钉版。

## §三 必须改（合流即红）

### M0 布局表与解析器（本轮核对新增）
| 位置 | 现状 | 修法 |
|---|---|---|
| `dev-support/test-demo/demo-layout.tsv` | 不存在 | 30 行 module⇥family 权威表，带注释头 |
| `src/test/kotlin/.../fixture/DemoLayout.kt` | 不存在 | `family()` / `relativePath(demoRoot,module,rest)` / `demoRoot()`（多级 sibling 回退）/ `demoPath(...)` |
| `dev-support/acceptance/probes/demo_layout.py` | 不存在 | 同语义 Python 读取器 |

### M1 构建门禁与 CI
| 位置 | 现状 | 修法 |
|---|---|---|
| `buildSrc/src/main/kotlin/mpv-testing.gradle.kts:1424-1432` | `verifyDemoFixture` 8 条 required 全是旧模块相对路径 | 改走 TSV 解析后的布局相关路径；`:215` 的 `.resolve("…visualizer-demo")` 只定位仓根，不动 |
| `.github/workflows/nightly-full.yml:961` | `$joinDemo = Join-Path $demo 'mybatis-plus-join-demo'` | 改成由布局表解析（CI 旧布局下仍落 `mybatis-plus-join-demo`）；`:976` `-Pe2eDemoDir` 随之 |

### M2 测试夹具硬路径
| 文件:行 | 旧路径片段 | 新处理 |
|---|---|---|
| `converter/jpa/MapParamsDemoPipelineTest.kt:44` | `jpa-hibernate-demo/…` | `DemoLayout.demoPath("jpa-hibernate-demo", …)` |
| `converter/jpa/DemoJpaSqlPipelineTest.kt:54` | `jpa-hibernate-demo/…` | 同上 |
| `ui/gutter/DemoRecognitionTest.kt:35,38` | 两处：`jpa-hibernate-demo/…`、`mybatis-plus-demo/…` | 按模块走解析器（**原计划只写一处，本轮补**） |
| `ui/gutter/DemoEmbeddedPrefixReproAnchorTest.kt:27` | `jpa-embedded-prefix-demo/…` | `jpa/` |
| `ui/gutter/DemoMpChainAnchorCensusTest.kt:42` | `mybatis-plus-demo/…` | `orm/` |
| `ui/gutter/DemoJarModelReproAnchorTest.kt:25` | `jpa-jar-model-demo/…` | `jpa/` |
| `psi/jpa/JpaJarFixture.kt:56,72` | `DEMO_RELATIVE_PATH` / `BASE_LIB_DEMO_RELATIVE_PATH` | 两处均 `jpa/`（原计划已列两行，此处明确） |
| `psi/jpa/JpaInheritanceMatrixJarTest.kt:475` | `relative = "jpa-jar-src-parent/src/main/java"` | 走解析器；`:479-481` 仓根回退保留 |
| `psi/WrapperRealWorldDemoPreviewTest.kt:112` | `File(demoProjectRoot, "custom-wrapper-demo")` | `orm/` |
| `ui/gutter/DemoCodeNamingReproAnchorTest.kt:69` | `corpusModule = "code-naming-embedded-demo"` | 拼路径时补 `jpa/`（模块名本身不变） |
| `psi/jpa/HbmXmlEntityResolverLargeProjectCostTest.kt:40` | `cust-big-demo/cust-metadata/…` | `repro/` |

### M3 环境脚本 / 探针 / skill（本轮核对补 4 处）
- `dev-support/test-demo/setup-test-env.sh:70-76`、`.ps1:119-125`：7 条 required 改走布局表解析
- `dev-support/acceptance/probes/probe_bc_U42.py:95`：`DEMO_ROOT, "jpa-embedded-prefix-demo"` → `jpa/…`
- **`dev-support/acceptance/probes/probe_bc_U33.py:38,39`（新增）**：`NATIVE_CFG` / `NATIVE_SRC` 的 `native-mybatis-demo` → 解析器
- **`dev-support/acceptance/probes/probe_acc_D264.py:53`（新增）**：`REL = 'custom-wrapper-demo/src/...'` → `orm/…`
- **`dev-support/e2e-fake-ide/run-e2e.sh:58`（新增）**：默认 `${MPSV_DEMO_ROOT}/mybatis-plus-join-demo` → 解析器；`:76` 注释示例同步
- `.agents/skills/ide-demo-gif/SKILL.md:253`：`open_file("mybatis-plus-demo/src/.../UserMapper.xml")` → `orm/…`

## §四 建议改（不影响门禁，按优先级）

1. 活跃入口文档：`src/test/resources/fixtures/README.md:14-15,27,29,56-66,111,134,154`、`dev-support/test-demo/README.md:9,78,135,149,156`
2. 活跃验收/运维文档补族前缀：`dev-support/e2e-fake-ide/README.md:40,87`、`dev-support/sandbox-preset/README.md:65`、`dev-support/db-env/README.md:61`、`dev-support/acceptance/BC_RUNBOOK.md:62,66,76`、`docs/验收文档/20261207-0130…md:20`、`docs/LESSONS.md:11`
3. `docs/` 复扫 **219 个文件**命中模块名（原估 244 口径不同）；优先同步活跃验收文档，历史归档正文保留原文，在 `docs/索引/` 加一条全仓迁移注记指向 §二，不改 219 份正文
4. `.agents/skills/ide-ui-acceptance/SKILL.md:97` 模块名提示补族目录
5. **不改**：`record/` 录制脚本、`dev-support/agent-capture-repro/*.log` 证据快照、历史归档正文

## §五 不用改（调研确认）

- **元守卫 `GuardSelfTestCoverageMetaGuardTest`**：扫描面为插件仓 `repoRoot()/src/test/kotlin`（`:101-116`），不读 demo 路径；demo 分层不新增 Guard 类。**会先红的是 `verifyDemoFixture`，别误判为守卫回归。**
- **纯文案/注释/虚拟路径**：`EntityClassFinder.kt:462`、`MbgExampleCallResolver.kt:707`、`PreviewAssemblyWarm.kt:18`、`EntityClassResolver.kt:139`、`InjectionAggregateDecisionTest.kt:20,26`、`SourceCaptureGuideChoiceTest.kt:135,137`、`IbatisParamCandidatePickTest.kt:16,27,28`、`HibernateNamingConfigProbeTest.kt:89-114`、`EntrySourceMatcherTest.kt:129`、`SqlPreviewPanelBindStateTest.kt:137,152`、`ShadowModuleOrderTest.kt:28-31`
- **sibling / `.worktrees/` 回退逻辑**：demo 仓根未变，仅仓内模块下沉，`WrapperRealWorldDemoPreviewTest.kt:94-108`、`DemoCodeNamingReproAnchorTest.kt:93-100`、`.agents/skills/psi-sql-preview-e2e/SKILL.md:72-76,219`、`.gitignore:132` 保留（统一到 `DemoLayout.demoRoot()` 的多级回退即可）
- **插件仓 `sub-projects/`**：自管子工程，不受影响

## §六 里程碑与门禁

| 步 | 内容 | 门禁 |
|---|---|---|
| M0 | 建 TSV 映射表 + Kotlin/Python 解析器 | 表 30 行、新/旧布局探测单测或脚本自检通过 |
| M1 | 改 gradle `verifyDemoFixture` + nightly CI 路径 | `verifyDemoFixture` PASS（当前旧布局）；CI YAML 语法检查 |
| M2 | 11 处测试夹具硬路径同步 | 受影响测试类全绿（至少 `xml.*` + 点名的 Demo* 测试） |
| M3 | 脚本/探针/skill 路径同步 | setup 脚本 required 全部可解析；探针 smoke PASS |
| M4 | 活跃文档同步 + 索引层迁移注记 | 活跃文档断链 0；历史归档正文不改 |
| M5 | 合流前最小门禁 | `./gradlew test --tests "cn.song.mybatisplus.visualizer.convention.GuardSelfTestCoverageMetaGuardTest"`（~34s）；本单**不新增/改名测试类**，按 L172 不升级 testFast |

## §七 验收标准

1. 当前旧布局（钉版 e2bbd7e8）与 demo 集成分支新布局（fb1f6814）下，`verifyDemoFixture` 与受影响 11 个测试类均全绿。
2. 插件仓对 demo 模块的硬编码路径 100% 经 §二 解析表/解析器；无 `FileNotFoundException` / fixture missing。
3. 活跃文档（`fixtures/README`、`setup/README`、`e2e README`、当前验收文档、skill）路径示例全部有效；历史归档由索引层注记标注迁移。
4. 元守卫单类门禁 BUILD SUCCESS；本单不新增 Guard 类，无需登记 `GUARD_CLASSES`。
5. 插件功能零改动：`src/main/**` 不改，CI 新 run 全绿。
6. **只推 lane 分支**：`git push origin lane/demo-layout-sync`（及 github 同名分支），master 不 merge、不 push。

## §八 风险与约束

- **硬红线**：merge / push / tag 前用户明确同意；本轮 16:37 已授权「最后推送」，口径为**推 lane 分支、不 merge master**。
- demo 仓集成分支尚未合 master、GitHub 镜像缺失，故钉版不动、解析器做双布局探测；若 demo 布局再调整，§二 TSV 需同步更新。
- 元守卫与 `verifyDemoFixture` 是两道独立门禁，不要把后者的红算到前者头上（L172 延伸）。
- 历史归档 219 文件不做全量回改，避免污染基线证据。

## §九 状态

- 2026-12-11 16:31 计划落笔并提交（首版只出计划，不改代码）。
- 2026-12-11 16:37 用户授权实施；16:4x 主会话复核发现并修正 6 处：基线 commit、GitHub 镜像缺口/双布局探测、M0 解析器、`DemoRecognitionTest` 第二处、4 处漏列脚本/探针、docs 计数口径。
- 2026-12-11 17:3x lane `lane/demo-layout-sync` 实施完成（33 文件，含 4 个新增基础件）：A/B 两组并行改 Gradle + 11 个测试夹具 + setup/CI/3 探针 + skill/活跃文档；主会话复核修掉 3 个实施缺陷（`File` 三参构造、解析器拿文件名做 `isDirectory` 探测、`JpaJarFixture` 常量丢 demo 仓目录名前缀）。
- 门禁读数：`verifyDemoFixture` 新布局（fb1f6814）与旧布局（e2bbd7e8 符号链接模拟）各 BUILD SUCCESSFUL；Python 解析器双布局 smoke 逐字回到原路径；定向 `test` **12 类 / 60 例 / 0 失败 0 错误 0 跳过**（元守卫 8 例 + 11 个 Demo* 类），BUILD SUCCESSFUL 6m41s。
- 未做：`src/main/**` 零改动；未新增/改名测试类（按 L172 不升级 testFast）；未 merge master、未 push master；GitHub 镜像仍无 demo 分层分支，钉版保持 e2bbd7e8。
