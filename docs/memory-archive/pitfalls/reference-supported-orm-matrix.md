---
name: reference-supported-orm-matrix
description: 插件支持范围的对外口径（2026-11-26 按 converter/ 目录实测扩全）——MyBatis-Plus ✅、xbatis（原
  mybatis-mp）✅、MyBatis XML/注解 ✅、JPA/Hibernate ✅、MyBatis Dynamic SQL ✅、Querydsl ✅、Spring Data
  JDBC 部分 ✅、Easy-Query 仅 proxy ✅；**MyBatis-Flex / jOOQ / Jimmer / Fluent MyBatis / dbVisitor /
  BeetlSQL / sqltoy 一律 ❌**；grep `flex` 只命中 findFlex 方法名，别据此误判
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_874d65ba-ca9a-4d5c-bdfa-f0337a0210bc
---

2026-11-24 对外写知乎回答时一度说成「不支持 MP」，被用户纠正。核实口径：

| 框架 | 支持 | 依据 |
|---|---|---|
| MyBatis-Plus Wrapper（含 MyBatis-Plus-Join 扩展） | ✅ | `LambdaQuery/Update/DeleteConverter`、`QueryWrapperConverter`、`Mpj*Converter` 等 |
| mybatis-mp（**已改名 xbatis**）QueryChain / UpdateChain / DeleteChain | ✅ | `converter/XbatisConverter.kt`（类注释写明「xbatis（原 mybatis-mp）」；条件方法名与 MP 高度重合，归一化 `gte/lte`、`LikeMode`、`andNested/orNested` 后委托 MP 解析器） |
| MyBatis-Flex | ❌ | 无任何 flex converter |

其他支持面：MyBatis XML/注解、JPA(`EasyQueryConverter`)、`QuerydslConverter`、`MdsConverter`。

**易误判点**：`grep -i flex src/main` 会命中 `JpaMetadataReader.findFlex(...)` 等方法名，那不是 MyBatis-Flex 支持；判断某框架是否支持，看 `converter/` 下有没有对应 converter 更准。

## 2026-11-26 追加：对外横评时的完整范围（已按 `src/main/kotlin/.../converter/` 实测）

写「新 ORM 框架横评」这类内容时会被读者按名单核对，必须说准。`converter/` 下实际存在：`XbatisConverter` / `EasyQueryConverter` / `MdsConverter` / `QuerydslConverter`，**没有** jOOQ 与 Jimmer 的 converter。

| 能看见 | 不能看见 |
|---|---|
| MyBatis-Plus、MyBatis-Plus-Join、MyBatis 的 XML 与注解 SQL | **jOOQ**（API 面太大，只缓做 MVP 子集，实际未做） |
| JPA / Hibernate（派生查询、@Query、Criteria、HQL） | **Jimmer**（谓词表达式树，与已支持的 Criteria 族同族但价值密度不够，暂缓） |
| xbatis、MyBatis Dynamic SQL、Querydsl | Fluent MyBatis、dbVisitor、BeetlSQL、sqltoy、lazy-orm |
| Spring Data JDBC（**仅常用形态，非全量**） | |
| Easy-Query（**仅官方主推的 proxy 写法** `easyEntityQuery.queryable(...)`；core 的 `easyQueryClient.queryable(...)` 与 api4j 方法引用版未做） | |

按「SQL 生成时机」的三族划分也来自这张表：①编译期生成查询类（Querydsl/jOOQ/Fluent MyBatis，我方只覆盖 Querydsl）②运行期链式拼接（MP/MPJ/xbatis/Easy-Query/MDS，覆盖最全）③谓词表达式树（Jimmer/JPA Criteria，只覆盖 Criteria）。

对外（知乎/Marketplace/文章）写支持范围时按上表，Flex / jOOQ / Jimmer 都要明确说不支持——明确说不支持比吹了被拆穿更划算，而且「别为了这个插件去换框架」这句话是加分的。
