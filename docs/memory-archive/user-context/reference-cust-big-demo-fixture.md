---
name: reference-cust-big-demo-fixture
description: cust-big-demo 大工程语料（demo 仓）的构成与编译前提——4 模块/40 套 MBG 三件套/1680 调用点，
  真实依赖离线可编译（mybatis 3.5.19、mybatis-plus 3.5.7 非 starter），沙盒里默认未 Load Maven
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_f586a157-4652-4c9d-b73f-14df449f2952
---

# cust-big-demo：大工程压力语料

位置：`F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer-demo/cust-big-demo`（demo 仓内独立聚合 pom，
不改 demo 根 pom）。用途：复现用户「微服务多模块 + MyBatis 与 MyBatis-Plus 分处不同子模块」的真实形态，
是插件性能与 MBG 形态验收的主力夹具。

- 模块：`cust-common`（共享库）/ `cust-center`（MyBatis-Plus 服务）/ `cust-metadata`（原生 MyBatis，
  MBG 生成风格 40 套三件套 + 约 1680 个 `selectByExample` 调用点，主战场）/ `cust-gateway`
- 另有 7 组跨模块同名类，用来压「短名多候选」的解析面

## 编译前提（2026-11-12 修好，此前一直是「42 处 import 但没有依赖」）

初版把外部依赖整段注释掉却留着 `import org.apache.ibatis.*` ⇒ `mvn compile` 必红
（`package org.apache.ibatis does not exist`，200 条 javac 错误）。**修法＝恢复真实依赖，不要写 stub**：

- `cust-metadata/pom.xml`：`org.mybatis:mybatis:3.5.19`
- `cust-center/pom.xml`：`com.baomidou:mybatis-plus:3.5.7`（**不要用 `mybatis-plus-boot-starter`**——后者拖
  spring-boot 依赖链，离线解析会炸；非 starter 只带 annotation/core/extension + mybatis 3.5.16 + jsqlparser）
- `cust-gateway`：`spring-boot-starter-web` 继续注释
- 本机 `~/.m2/repository` 有上述 jar；离线可编：`mvn -o -DskipTests compile`（`JAVA_HOME=D:/HuanJing/Java/jdk1.8.0_181`，
  maven 用 `D:\HuanJing\Maven\maven-mvnd-1.0.3\mvn\bin\mvn.cmd`）。修复后读数：四模块 `BUILD SUCCESS`，
  1378 个源文件、0 WARNING、日志无 `Downloading`。工程无 `src/test`。

## 在沙盒里打开时的注意

- runIde 把 `cust-big-demo` 当普通工程开，**不会自动 Load Maven**（提示「Maven build scripts found」+ 编辑器
  顶部「Project JDK is not defined」）；此时类索引仍可用（Go-to-Class 能命中），但依赖解析与用户现场不同。
  要贴近用户口径，先点「Load Maven Project」再验。
- 打开时会有 `Trust and Open Project` 模态框（无标题 `SunAwtDialog`，EnumWindows 走空标题过滤能取到）。
- `Ctrl+Shift+N` 搜 `CustAddressMapper` 会同时命中 `.java` 与 `mapper/*.xml`，注意选 `.xml`（第一项通常是 xml）。
- 语料形态：`CustAddressQueryServiceImpl.queryByConditionNN` 里**一个方法两条链**
  （`exampleNA.createCriteria().andX(...); selectByExample(exampleNA)` + `exampleNB…`）——这正是 D4
  缺陷的复现夹具（见 [[project-preview-openperf-m2-e2e-20261112]]）。

## 2026-11-13 扩规模轮（已交付：2500 表 / 16804 类 / 4 代 ORM）

用户判定「现有大模块还是太小」，要求扩到能复现 2026.11.12 Linux 冻结的量级（用户真实工程：**>1000 表 / 上万实体类**）。定下的硬口径：

- 总量：**表与实体 ≥2000**；**类文件 ≥10000**（每表至少实体 + Mapper 接口 + MBG Example 含 Criteria 内部类，再加 DTO/VO/Query）；**mapper XML ≥2000**（每个含 select/insert/update/delete + `<if>`/`<foreach>`/`<choose>`）。
- 不同模块不同 ORM（硬要求）：`cust-metadata` 原生 MyBatis + MBG 三件套（`selectByExample` 调用点 ≥3000，保留「一个方法两条链」形态）；`cust-center` MyBatis-Plus（`BaseMapper` + QueryWrapper/LambdaQueryWrapper ≥2000）；`cust-order` iBatis 2.x 风格（本机 `~/.m2` 有 ibatis 2.3 就真依赖，没有则降级为 MyBatis XML + `<sqlMap>` 老标签并写进 README，**不许留编译不过的 import**）；`cust-report` JPA 注解实体 + 字符串 SQL（spring-jdbc 缺失就改纯 JDBC `prepareStatement`）；`cust-gateway` 只放 ≥10 组跨模块同名类。
- 生成必须**脚本化可重放**：`cust-big-demo/tools/` 下纯标准库 Python 生成器，参数 `--tables-per-module` / `--seed`（固定 seed 两次产出一致），README 写「怎么重新生成 / 怎么缩小到 tables=50 做快速验证」。
- 判据：`mvn -o -DskipTests compile` 全模块 BUILD SUCCESS（JAVA_HOME/Maven 路径同本文件上半节）；报告要给实测数字（各模块 Java/XML 文件数、`selectByExample(` 与 Wrapper 出现次数、最大单文件行数、同名类组数），不许估。
- 已知约束：另有一路 gradle 在跑 ⇒ 只跑一次完整 mvn 编译，最多三次；`target/` 不提交；不改 demo 根 pom、不 push。

## 交付读数（2026-11-13，全部命令实测）

| 模块 | 表 | Java | mapper XML | ORM |
|---|---|---|---|---|
| cust-metadata | 1200 | 10864 | 1240 | 原生 MyBatis + MBG 三件套 |
| cust-center | 800 | 4082 | 802 | MyBatis-Plus |
| cust-order | 300 | 1203 | 0（301 sqlMap） | **iBatis 2.3.4.726 真依赖** |
| cust-report | 200 | 602 | 0 | JPA 2.2（javax.persistence-api）+ spring-jdbc 5.3.31 |
| cust-gateway | 0 | 35 | 0 | 12 组跨模块同名类 |

合计 **2500 表 / 16804 Java / 2042 mapper XML / 301 sqlMap / 19161 文件 / 88.2MB**（工作目录含 target/ 约 290MB）；`selectByExample(` 7720 处、`LambdaQueryWrapper` 8000 次（3200 实例化）；生成物最大单文件 1081 行、最大 XML 290 行。

- 生成器：`cust-big-demo/tools/gen_big_demo.py`（纯标准库、不联网、带生成标记便于 `--clean`）；参数 `--tables-per-module "metadata=1200,center=800,order=300,report=200"`、`--seed 20261113`（同 seed 两次逐字节一致）、`--print-plan`；缩小验证 `metadata=25,center=15,order=6,report=4`。
- 编译：`mvn -o -DskipTests compile` **BUILD SUCCESS 1:32**（7 模块）。**第一次必失败且不是代码错**——两路构建并发时空闲内存只剩 ~4GB，JVM 在 C2 线程 `malloc` 失败；加 `-Xms512m -Xmx1536m -XX:+UseSerialGC -XX:+CICompilerCount=2` 后一次过。⇒ 大语料编译要与 gradle 门禁错峰。
- 提交：8 笔按节点落（生成器+README → 各模块逐个 → 编译收口 → 收尾修正），中文提交信息走 `-F`；生成物不带 `target/`。
- 已知遗留：既有 `cn.song.*` 40 套语料自带 7 组跨模块重名（CustInfo/CustTag/User 等），未改动，README 已标注。

## 在插件仓测试里当夹具用（2026-11-29 实测，性能量级读数）

从插件仓的 `BasePlatformTestCase` 里可以直接读 demo 仓的真实 XML，路径惯例如下
（先例：`converter/jpa/DemoJpaSqlPipelineTest`）：

```kotlin
private val demoXmlDir = File(
    "..",
    "mybatis-plus-sql-visualizer-demo/cust-big-demo/cust-metadata/src/main/resources/mapper",
)
```

`cust-metadata/src/main/resources/mapper` 下是 **1240 个真实 mapper XML（每个约 16KB）**，
`myFixture.addFileToProject("bulk/…", src.readText())` 灌进测试工程即可造「XML 密集」规模档。

用这套夹具量出的结论（`HbmXmlEntityResolverLargeProjectCostTest`）：
三档 0 / 300 / 1200 个 XML 的冷 `resolve()` 分别是 **15 / 13 / 17ms，增量仅 2ms** ——
证明 `FileTypeIndex.getFiles(XML)` 是平台索引查询而非扫盘，与项目规模基本无关。
注意该目录下 `.hbm.xml` 只有 **1 个**，故这套语料适合压「XML 数量」但不适合压「hbm 命中数」。

灌文件时的命名纪律见 [[pitfall-baseplatform-addfiletoproject-name-collision]]
（同路径重复 `addFileToProject` 会抛 already exists）。

## demo 仓并行脏文件的处置（2026-11-13，用户「你看下回滚没有价值的 有价值的就提交」）

同一轮扩规模期间 demo 仓 `master` 上还有别的会话留下的未提交改动，按 diff 实质分档处置（口径同 [[feedback-commit-other-lane-dirty-files-judge-by-diff]]）：

- **有价值 → 提交** `d4ffb69`：`cust-center` 的 `CustInfoController.list02` / `CustInfoService(listByTenant02)` / Impl —— 「同一 `LambdaQueryWrapper` 先 `update` 再查询」的 wrapper 复用语料，与 `mybatis-plus-demo` 的 `d936412` 同型，服务 T-PreviewStmtTypeScope。
- **无价值 → 回滚**：`ibatis2-demo/src/main/resources/sqlmap/User.xml` 里两条自述「临时，验完删除」的验收 select（仓内零引用、`||` 修复已随 2026.11.12 发行）；`CustAddressMapper.java` 的纯 import 顺序调整。
- **垃圾 → 删**：误建空目录 `mybatis-plus-demo/${project.build.directory}/classes`、`application-panwei.yml.bak-20261110-hk`、0 字节 `.ai/`。
- **不进库**：`mybatis-plus-demo/src/main/resources/application-panwei.yml` 曾把磐维 profile 迁到香港（`155.103.159.54:26201`）并带真实口令；demo 仓是公开仓，未提交。**用户 2026-11-13 定案「现在都用北京的了」⇒ 该 profile 回退到北京 `103.36.220.245:26101` / 容器 `panweidb-ora`，香港迁移作废**（实例台账仍见 [[reference-panwei-instance-and-image]]）。
- 纪律复核：扩规模子代理全程未用 `git add -A`，8 笔按节点落，工作树里别车道的脏文件一个没碰（它报告的「当前只剩 panwei.yml 一个改动」与实测一致）。
