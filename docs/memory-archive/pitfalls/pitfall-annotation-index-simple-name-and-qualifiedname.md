---
name: pitfall-annotation-index-simple-name-and-qualifiedname
description: 用平台注解索引反查实体时的两条硬事实——JavaAnnotationIndex 的键是「注解简单名」（属性值根本不进索引，按 FQN 查恒空）；PsiAnnotation.qualifiedName 在注解类解析不到时返回短名而不是 null（按 FQN 相等比较会静默废掉整条路径）。附按 ORM 分源的注解表与「注解都没命中就退回全项目推断」的回补链
metadata:
  node_type: memory
  type: project
  originSessionId: sess_4043a4bb-4569-4ef9-8e28-84e10cd22b20
---

2026-11-13 晚，把「表名 → 实体类」反查从「扫全项目类」换成「先问平台注解索引」时踩到的两条，
每条都足以让整条链路静默变空（用例全绿、功能全废）。

## 1. 注解索引的键是**简单名**，属性值不进索引

243 字节码实证（`plugins/java/lib/java-impl.jar!com/intellij/psi/impl/java/stubs/JavaAnnotationElementType`）：

```java
indexStub(stub, sink):
  key = getReferenceShortName(stub.getText())   // 先 indexOf('(') 截断，再取短类名
  sink.occurrence(JavaStubIndexKeys.ANNOTATIONS, key)
```

⇒ `JavaAnnotationIndex.getAnnotations(<键>)` 的键永远是 `TableName` / `Table`，**不是 FQN**；
`@TableName("cust_address")` 的属性名/属性值**都不进索引**。
全 IDE 132 个索引注册里 4 个与注解相关，**没有一个按属性值建键** ⇒ 「注解属性值 → 类」的 O(log n)
直查在平台层不存在，只能「按注解名取候选（索引）→ 逐候选读注解值过滤（PSI）」。

踩坑现场：`XmlSqlCompletionContextResolver.findTableNameEntities` 的兜底分支把 **FQN** 传给了
`getAnnotations(...)` ⇒ 该分支**从未命中过**，而它只在「注解类解析不到」时走，正是它要救的场景
（工程没接 MP 依赖 / 测试环境）。修：传简单名 + 按注解原文筛同名（不 resolve），守卫
`XmlSqlCompletionContextResolverIndexKeySourceScanTest`（剥注释后扫 `getAnnotations(` 的实参）。

## 2. `PsiAnnotation.getQualifiedName()` 解析不到时返回**短名**，不是 null

探针实测（Light/Heavy 夹具都一样）：

```
ref=TableName qn=TableName        ← 期望 null 或 FQN，实际是短名
```

所以「能解析出 FQN 时必须等于目标 FQN」这种判据写成 `resolved == null || resolved == FQN`
会把**所有缺依赖场景**判成「别家同名注解」⇒ 按 ORM 分源 + 回补一起静默失效。
同一晚实测：11 个反查用例同时归零，就是这个判据写的。
正确判据：**只有带包的 FQN 才参与比较**（`if (resolved.contains('.')) resolved else null`）。

## 3. 按 ORM 分源 + 未命中回补（收窄候选时的必备结构）

只认 MP `@TableName` 会把 JPA 工程整片漏掉，而这类漏**在夹具里看不见**（返回空后走推断那半边，绿得无意义）。
落地形态见 `psi/TableNameAnnotations`（单一事实源）：

| 源 | 简单名 | 取值属性 |
|---|---|---|
| MP | `TableName` | `value` |
| JPA（javax / jakarta 两代） | `Table` | `name` |

再加一条**回补链**：注解索引查不到该表时，跑一次「全项目推断扫描」并入同一索引（MBG / iBatis / Kotlin /
自定义映射根本没有表名注解）。真机读数：单 MP 源 `tables=812`（16804 个类里只有 812 个带注解），
加 JPA 源后 `tables=1044→1037`，注解索引建成的稳态耗时 4737ms → **187ms**。

## 4. 测试与守卫口径

- Heavy 夹具里注解索引**是能用的**（与 Light 不同）；但不要因此断言「必走注解索引」——夹具环境会变。
- 守卫要分两层：①纯函数（`sourceOf` / `tableNameOf` / `simpleNames`，7 例）；②**接线源码守卫**
  （防「holder 有用例但没人调它」的空绿）。反向：摘掉 JPA 源 → 5 例红。
- 源码扫描守卫读源文件时**必须先剥注释**——KDoc 里写着 `getAnnotations(...)` 会被当调用点（实测 2 处误报）；
  且这类文件按仓内约定命名 `*SourceScanTest`，否则落不进元守卫扫描面（见 [[pitfall-ci-reds-meta-guard-db-bucket-fatal]]）。

关联：[[pitfall-candidate-scan-cap-cache-and-test-traps]]（同一条链上的缓存坑）、
[[project-startup-read-lock-freeze-20261113]]（本轮读数全在该文件）、
[[reference-cust-big-demo-fixture]]（812/16804 这组数字的工程）。
