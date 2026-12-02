---
name: reference-mybatis-nav-peer-plugins-matrix-20261125
description: MyBatis 导航同类插件能力矩阵（20261125 反编译 + 真机）——MPJ 3.7.1 仍注册 UAST 但 2026.3 Java 侧不出图标（XML 侧正常）；MyBatisX/MyBatisPlus 的 JAVA 侧 MapperLineMarkerProvider 会画；zMyBatis/日志类无
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_7933450a-6d57-4756-a185-caac0d14c652
---

判「让位后对方能否顶上」按侧分别核，不能只看「插件在位」。

| 插件 | pluginId | XML 侧 | Java 侧 |
|---|---|---|---|
| MyBatisCodeHelperPro 3.7.1+2321 | `com.ccnode.codegenerator.MyBatisCodeHelperPro` | 画（`XML view.I`：namespace→class、id→method，箭头红色） | **注册在**（`UAST view.A`，字节码与 3.7.0 同构）但 **2026.3 实测不产出**（用户 IDE 里 Java 方法行只有我方 1 枚） |
| MyBatisX 1.7.6 | `com.baomidou.plugin.idea.mybatisx` | 画（`StatementLineMarkerProvider`，锚 `mapper` 根标签名与 `select/insert/update/delete` 标签名） | **画**（`MapperLineMarkerProvider`，`language=JAVA`，`PsiMethodAbstractElementFilter` → `JavaService.processMethod`，图标 `/images/mapper_method.svg`，tooltip `Navigation to target in mapper xml`；也有 `PsiClassAbstractElementFilter` 类级） |
| MyBatisPlus 1.7.2 | `com.baomidou.plugin.idea.mybatisPlus` | 画（`PlusStatementLinePlusMarkerProvider`，与 MyBatisX 同构 fork） | **画**（`PlusMapperLineMarkerProvider`） |
| zMyBatis 26.04.02 | `com.algorist.zMyBatis` | 无 lineMarkerProvider / gotoDeclarationHandler | 无 |
| MyBatis Log / Log Free / MybatisLogFormat / JRebel mybatisPlus / APIfox Helper | — | 无 Mapper gutter（日志还原 / 热重载 / API 文档） | 无 |

判据与坑：

- **「注册了」≠「会画」**：MPJ 的 `view.A` 在 3.6.8/3.7.0/3.7.1 三版都注册（`plugin.xml` 里 `language="UAST"` 那条在 UAST 行，容易看漏），但 2026.3 真机 Java 侧始终无箭头；XML 侧稳定。让位如果要保 Java 行不空，只能依赖 MyBatisX / MyBatisPlus。
- MyBatisX 的 `AbstractElementFilter.collectNavigationMarkers` 对 `PsiNameIdentifierOwner` 的 `nameIdentifier` 建 marker；`JavaService.processMethod` 命中 XML 语句才出 → 方法行与类名行都有。
- **Java 方法行 SQL 预览图标：三家都没有**（20261125 需求分析复核）：MPJ `view.A`、MyBatisX `MapperLineMarkerProvider`、MyBatisPlus `PlusMapperLineMarkerProvider` 出的都是「跳转箭头」，没有「点开预览 SQL」的 gutter 入口 ⇒ 该能力不登记 `MyBatisCompetitorGate` 让位，也不受「让出跳转图标」开关影响（见 [[project-mapper-method-sql-preview-20261125]]）。
- 三家插件 id 需分别登记（`com.baomidou.plugin.idea.mybatisx` 与 `...mybatisPlus` 大小写不同），不要用 `com.baomidou.plugin.idea.` 宽前缀。
- 反编译入口：`unzip -o <jar> 'META-INF/plugin.xml'` 后 grep `lineMarkerProvider`；类用 IDEA 自带 fernflower `ConsoleDecompiler`。

关联 [[project-mapper-nav-namespace-and-class-jump-20261125]]、[[reference-mpj-linemarker-providers-20261124]]、[[reference-intellij-uast-linemarker-metamatch]]、[[reference-mapper-jump-icons-identical-to-mpj]]。
