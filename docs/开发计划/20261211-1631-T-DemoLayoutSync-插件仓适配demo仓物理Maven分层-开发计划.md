# T-DemoLayoutSync：插件仓适配 demo 仓物理 Maven 分层

> 立项日 2026-12-11 · 计划号 `T-DemoLayoutSync` · 性质：外部语料仓布局变更的连锁适配（不改插件功能）

## §一 立项信息

- **来源消息**：2026-12-11 16:26（UTC+8，原始 sent-at `2026-12-11T08:26:41Z`）「先推送 然后你看看插件仓库未来这个demo分支合并到主分支后，插件仓库有没有需要同步调整的 先调研」；16:31「可以 出了后 提交下」——本计划立项与提交授权。
- **基线**：插件仓 `master 687ddff65`（工作区干净）；demo 仓集成分支 `integration/struct-ali-align fb1f6814`（已推 Gitee）。
- **前置结论（已完成，非本单工作）**：demo 仓 25 个 Tier A 模块已物理归入 5 个族目录，5 个 Tier B 工程移入 `repro/`，`groups/` 删除；插件仓只读调研定位了全部连锁引用。
- **范围**：只同步路径引用与夹具清单；**不改插件功能、不改测试断言语义、不改构建依赖**。
- **不做**：不 merge demo 分支、不 push（除非另行点头）；不改 `sub-projects/`（自管子工程）；不改历史归档文档与证据快照。

## §二 demo 仓布局映射（新路径权威表）

| 族目录 | 模块 |
|---|---|
| `orm/` | mybatis-plus-demo, mybatis-plus-join-demo, mybatis-plus-kotlin-demo, custom-wrapper-demo, mp-jar-model-lib, multi-orm-demo |
| `jpa/` | jpa-hibernate-demo, jpa-embedded-prefix-demo, jpa-jar-base-lib, jpa-jar-src-parent, jpa-jar-model-lib, jpa-jar-model-demo, shadow-entity-lib, shadow-entity-demo, code-naming-embedded-demo |
| `legacy/` | native-mybatis-demo, ibatis2-demo, ibatis-callsite-demo, jdk16-demo |
| `runtime/` | oracle-demo, shardingsphere-h2-demo, gauss-multi-module-a, gauss-multi-module-b |
| `framework/` | selfdev-shared-lib, selfdev-framework-demo |
| `repro/` | agent-premain-hostile-loader-repro, cust-big-demo, jdk21-premain-crash-demo, mp-big-demo, mpsv-walk-proj |

**收敛方案**：在插件仓建单一映射表（建议 `dev-support/test-demo/demo-layout.json` 或 Gradle 常量），供 gradle 门禁、setup 脚本、测试夹具、探针共用，避免下次布局调整再散落改。

## §三 必须改（合流即红）

### M1 构建门禁与 CI
| 位置 | 现状 | 修法 |
|---|---|---|
| `buildSrc/src/main/kotlin/mpv-testing.gradle.kts:1424-1432` | `verifyDemoFixture` 8 条 required 全是旧模块相对路径 | 按 §二 加族前缀；`:215` 的 `.resolve("…visualizer-demo")` 只定位仓根，不动 |
| `.github/workflows/nightly-full.yml:961` | `$joinDemo = Join-Path $demo 'mybatis-plus-join-demo'` | 改 `orm/mybatis-plus-join-demo`；`:976` `-Pe2eDemoDir` 随之 |

### M2 测试夹具硬路径（10+ 处）
| 文件:行 | 旧路径片段 | 新前缀 |
|---|---|---|
| `MapParamsDemoPipelineTest.kt:44` | `mybatis-plus-demo/…` | `orm/` |
| `DemoJpaSqlPipelineTest.kt:54` | `jpa-hibernate-demo/…` | `jpa/` |
| `DemoRecognitionTest.kt:35,38` | 两处 demo 模块路径 | 按模块 |
| `DemoEmbeddedPrefixReproAnchorTest.kt:27` | `jpa-embedded-prefix-demo/…` | `jpa/` |
| `DemoMpChainAnchorCensusTest.kt:42` | MP 主模块 | `orm/` |
| `DemoJarModelReproAnchorTest.kt:25` | `jpa-jar-model-lib/…` | `jpa/` |
| `JpaJarFixture.kt:56,72` | `DEMO_RELATIVE_PATH` / `BASE_LIB_DEMO_RELATIVE_PATH` | `jpa/` |
| `JpaInheritanceMatrixJarTest.kt:475` | `relative = "jpa-jar-src-parent/src/main/java"` | `jpa/…`；`:479-481` 仓根回退保留 |
| `WrapperRealWorldDemoPreviewTest.kt:112` | `File(demoProjectRoot, "custom-wrapper-demo")` | `orm/` |
| `DemoCodeNamingReproAnchorTest.kt:69` | `corpusModule = "code-naming-embedded-demo"` | `jpa/…` |
| `HbmXmlEntityResolverLargeProjectCostTest.kt:40` | `cust-big-demo/cust-metadata/…` | `repro/` |

### M3 环境脚本 / 探针 / skill
- `dev-support/test-demo/setup-test-env.sh:70-76`、`.ps1:119-125`：7 条 required 清单补族前缀
- `dev-support/acceptance/probes/probe_bc_U42.py:95`：`os.path.join(bc.DEMO_ROOT, "jpa-embedded-prefix-demo")` → `jpa/…`
- `.agents/skills/ide-demo-gif/SKILL.md:253`：`open_file("mybatis-plus-demo/src/.../UserMapper.xml")` → `orm/…`

## §四 建议改（不影响门禁，按优先级）

1. 活跃入口文档：`src/test/resources/fixtures/README.md:14-15,27,29,56-66,111`、`dev-support/test-demo/README.md:9,78,135,149,156`
2. `docs/` 共 244 个文件命中路径文本，优先同步活跃验收文档（如 `docs/验收文档/20261207-0130…md:20`）、`docs/LESSONS.md:11`；历史归档可保留原文并加一行「路径已迁移，见 §二」
3. `.agents/skills/ide-ui-acceptance/SKILL.md:97` 模块名提示补族目录
4. **不改**：`record/` 录制脚本、`dev-support/agent-capture-repro/*.log` 证据快照、历史归档正文

## §五 不用改（调研确认）

- **元守卫 `GuardSelfTestCoverageMetaGuardTest`**：扫描面为插件仓 `repoRoot()/src/test/kotlin`（`:101-116`），不读 demo 路径；demo 分层不新增 Guard 类。**会先红的是 `verifyDemoFixture`，别误判为守卫回归。**
- **纯文案/注释/虚拟路径**：`EntityClassFinder.kt:462`、`MbgExampleCallResolver.kt:707`、`PreviewAssemblyWarm.kt:18`、`EntityClassResolver.kt:139`、`InjectionAggregateDecisionTest.kt:20,26`、`SourceCaptureGuideChoiceTest.kt:135,137`、`IbatisParamCandidatePickTest.kt:16,27,28`、`HibernateNamingConfigProbeTest.kt:89-114`
- **sibling / `.worktrees/` 回退逻辑**：demo 仓根未变，仅仓内模块下沉，`WrapperRealWorldDemoPreviewTest.kt:94-108`、`DemoCodeNamingReproAnchorTest.kt:93-100`、`.agents/skills/psi-sql-preview-e2e/SKILL.md:72-76,219`、`.gitignore:132` 保留
- **插件仓 `sub-projects/`**：自管子工程，不受影响

## §六 里程碑与门禁

| 步 | 内容 | 门禁 |
|---|---|---|
| M1 | 建 demo 布局映射表；改 gradle `verifyDemoFixture` + nightly CI 路径 | `verifyDemoFixture` PASS；CI YAML 语法检查 |
| M2 | 10+ 处测试夹具硬路径同步 | 受影响测试类全绿（至少 `xml.*` + 点名的 Demo* 测试） |
| M3 | 3 个脚本/探针/skill 路径同步 | setup 脚本 required 全部可解析；探针 smoke PASS |
| M4 | 活跃文档同步 + 历史归档加迁移注记 | 活跃文档断链 0；docs 命中数下降到仅归档 |
| M5 | 合流前最小门禁 | `./gradlew test --tests "cn.song.mybatisplus.visualizer.convention.GuardSelfTestCoverageMetaGuardTest"`（~34s）；本单不新增/改名测试类，按 L172 不升级 testFast |

## §七 验收标准

1. demo 仓物理分层分支合入后，`verifyDemoFixture` 与受影响 11 个测试类全绿。
2. 插件仓对 demo 模块的硬编码路径 100% 走 §二 映射表；新布局下无 `FileNotFoundException` / fixture missing。
3. 活跃文档（`fixtures/README`、`setup/README`、当前验收文档、skill）路径示例全部有效；历史归档标注迁移。
4. 元守卫单类门禁 BUILD SUCCESS；本单不新增 Guard 类，无需登记 `GUARD_CLASSES`。
5. 插件功能零改动：`src/main/**` 不改（除必要时路径常量集中化），CI 新 run 全绿。

## §八 风险与约束

- **硬红线**：merge / push / tag 前用户明确同意；默认只本地提交。
- demo 仓集成分支尚未合 master，本计划是**前置适配**；若 demo 布局再调整，§二 映射表需同步更新。
- 元守卫与 `verifyDemoFixture` 是两道独立门禁，不要把后者的红算到前者头上（2026-12-11 CI 事故教训 L172 的延伸）。
- 历史归档 244 文件不做全量回改，避免污染基线证据。

## §九 状态

- 2026-12-11 16:31 计划落笔并提交（本轮只出计划，不改代码）。
