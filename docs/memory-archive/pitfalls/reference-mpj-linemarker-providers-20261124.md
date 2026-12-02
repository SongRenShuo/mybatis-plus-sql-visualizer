---
name: reference-mpj-linemarker-providers-20261124
description: MPJ 3.6.8 vs 3.7.0 的 lineMarkerProvider 注册与职责（fernflower 反编译实证）——两版都注册 `UAST view.A`（接口方法→XML），且该 UAST 注册在 263 上**会**被投递（UastMetaLanguage），MPJ 的 Java 侧箭头正常渲染
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_7933450a-6d57-4756-a185-caac0d14c652
---

本机两套 MPJ 发行包（`%APPDATA%\JetBrains\IntelliJIdea<ver>\plugins\MyBatisCodeHelper-Pro\lib\instrumented-MyBatisCodeHelper-Pro241-<version>.jar`）：

- 2026.2 目录＝`3.6.8+2321`：`UAST view.A`、`XML view.J`、`JAVA view.o.a / o.c / G`
- 2026.3 目录＝`3.7.0+2321`：`UAST view.A`、`XML view.I`、`JAVA view.n.a / n.c / F`

差别只是 XML 侧 `J→I`、Java 侧 `o.*→n.*+F` 的类名与打包；**两版都注册 UAST provider 且都会跑**（平台机制见 [[reference-intellij-uast-linemarker-metamatch]]，旧「UAST 死注册」结论已推翻）。

职责（fernflower 反编译 `view/*`，产物在 `%TEMP%\mpj370\out\com\ccnode\codegenerator\view\`）：

- `view.A`（两版都有）= `MybatisJavaLineMarkerProvider`，Mapper 接口/类 → XML：`UastUtils.getUParentForIdentifier` → `getAsJavaPsiElement(..., PsiMethod.class)` → `E.a.a(method, project, className).d()` → marker（`A.java:117-170`）。类分支在 `:43-115`（`isInterface` 受 `Profile.checkMappingIsJavaInterface` 约束，默认 false）。
- `view.J`（3.6.8）/ `view.I`（3.7.0，`MybatisXmlLineMarkerProvider`）= XML 侧，只处理 `XmlToken`/`XmlAttribute`：`namespace → mapper class`、语句 `id → mapper method`，文案 `navigation to mapper class`。
- `view.o.a` / `view.n.a` = provider 方法跳转（注解 `type`/`method`），文案 `navigation to provider method`。
- `view.o.c` / `view.n.c` = 注解 `method` → mapper 方法（`getProviderPackageName` / `getProviderMapperPackageName`），文案 `navigation to mapper method`。
- `view.G` / `view.F` = SqlSession 调用跳转（`ProjectProfile.getSupportSqlSessionSelect()`）。

MPJ 包里没有任何同类插件/让位字符串（`view/` 包 grep `MyBatisX|visualizer` 零命中）⇒ 不做互让，可排除「双方互让死锁」。全包只有 5 个类引用 `GutterIconRenderer`，没有 `MarkupModel.addLineHighlighter` 旁路。

**图标**：MPJ 的 marker 图标来自 `ah.r.b()` → `s.a` 默认档 `("default", "/icon/mybatis_java.svg", "/icon/mybatis_xml.svg")`，与本插件同款（见 [[reference-mapper-jump-icons-identical-to-mpj]]）。

操作坑：

- `javap -cp .` 会因混淆类大小写同名（`view.G.class` 与 `view/g.class`）解析歧义，必须 `-cp <jar>`。
- 抽 `META-INF/plugin.xml`：`unzip -o -q <jar> "META-INF/plugin.xml"` 再 grep——UAST 那条在 `:586`，**容易看漏**（本轮就漏过一次，只看后几行会把 5 条里的第 1 条丢掉）。
- 反编译单类：unzip 出 `com/ccnode/codegenerator/view/*` 与 `view/n/*` → ConsoleDecompiler。

用途：判「对方在当前 IDE 是否会画某一侧图标」以 jar 字节 + 平台投递机制为准，不看版本号或文档。

## 2026-11-25 补：3.7.1 与「注册 ≠ 出图」

- 2026.3 目录已升到 `3.7.1+2321`：`lineMarkerProvider` 五条与 3.7.0 逐一相同（`UAST view.A`、`XML view.I`、`JAVA view.n.a / n.c / F`），`view.A` 字节码也与 3.7.0 同构（仍处理 `PsiMethod` → XML）。
- **但 2026.3 真机实测 Java 侧不出图标**：用户 `RoleMapper` / `OrderMapper` 方法行只有本插件 1 枚；XML 侧 MPJ 的红色箭头正常（`id → mapper method`、`namespace → mapper class`）。
- 结论：MPJ 的 Java 侧箭头在 3.6.8~3.7.1 都只是「注册在」，2026.3 上不产出；让位若覆盖 Java 侧，只有 MyBatisX/MyBatisPlus 能顶上。见 [[reference-mybatis-nav-peer-plugins-matrix-20261125]]、[[reference-intellij-uast-linemarker-metamatch]]。

关联 [[project-mapper-nav-namespace-and-class-jump-20261125]]、[[project-mapper-nav-yield-by-side-20261124]]。