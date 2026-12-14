---
name: pitfall-annotation-sql-completion-shadowed-by-platform
description: IDEA Ultimate 的 Database Tools 会把 @Select 字符串注入成 SQL，光标处语言变 SQL ⇒ 我们注册在
  JAVA 上的注解补全不被咨询；平台上那屏补全是它自己的（带 varchar 尾缀的数据库函数），不是我们的
metadata:
  node_type: memory
  type: project
---

`AnnotationSqlCompletionContributor` 注册在 `language="JAVA"`（`plugin.xml:386`），服务 `@Select`/`@Insert`/
`@Update`/`@Delete` 字符串内的 SQL 补全。**在装了 Database Tools（Ultimate 自带）的 IDE 里，它在注解字符串内
完全不执行**——因为平台把那段字符串注入成了 SQL，光标处语言是 SQL，JAVA 语言的贡献器不会被咨询。

## 症状（容易被误判成我们自己的 bug）

在 `@Select("SELECT se COUNT(*) FROM \`user\` WHERE status = #{status}")` 里打小写 `se`，弹出列表是
`session_user` / `case` / `false` / `current_user` / `system_user` / `user`，`SELECT` 不在里面。
看着像「我们的关键字补全又丢了 SELECT」，实际整屏都不是我们的。

## 三条判据（2026-12-01 实测，用于把「不是我们」定死）

1. **日志零痕迹**：我们的注解补全会经 `resolveSourceContext` → `XmlSqlCompletionContextResolver`，每次都打
   `[open-perf] ctx detail`。沙盒重启后到复现之间，`[open-perf]` **0 条** ⇒ 链路没进来过。
2. **守卫不会拦**：demo 用 `org.apache.ibatis.annotations.Select`，`AnnotationSqlPreviewService.LITERAL_ANNOTATIONS`
   = `{Select, Insert, Update, Delete}` 认它；字面量是 String、且是注解 value ⇒ 四条守卫都应放行。
3. **候选不是我们的**：那六个名字既不在 `SqlLexer.KEYWORDS`（66 个**全大写**），也不在 `SQL_FUNCTIONS`；
   而它们带 `varchar` 尾缀与蓝色 `F` 图标 = **数据库函数元数据**的展示形态 —— 平台 SQL 补全的特征。

## 为什么不算「冲突」

- **平台注入生效时**：光标语言是 SQL，我们的 JAVA 贡献器不被调用；我们注册在 SQL 上的
  `SqlCompletionContributor` 有 `IS_PREVIEW_EDITOR` 守卫，只服务预览编辑器，直接返回。⇒ 同一份结果集里
  只有平台在产候选，谈不上冲突或重复项。
- **平台未注入时**（Community 版、或注入被关掉）：Java 字符串内平台本来就没有 SQL 补全，此时才轮到我们，
  也没有第二方在同一位产候选。

## 影响面与口径

- Ultimate + Database Tools 用户：**看不到我们的注解 SQL 补全**（能力失效），但没有副作用、不产生重复候选。
- 要验我们这条能力，必须在**平台不注入**的环境里做（Community、或临时禁用 Database Tools、或用户在
  Language Injections 里删掉那条规则）；在 Ultimate 默认配置下验不了。
- **决定（2026-12-01）**：接受被遮蔽，不为它加代码。验收清单 §补全「不截断文档内容」的 ④ 记为
  「平台遮蔽，验不到；不冲突」，其余三处（预览面板 / mapper XML / 注入片段）按实测读数结案。

## 出处

2026-12-01 真机复核（沙盒 `.intellijPlatform/sandbox` / IU-2024.3.7.1），日志
`[open-perf]` 零条 + 六项候选与 `KEYWORDS`/`SQL_FUNCTIONS` 无交集；截图见会话记录（14:5x、15:0x 两次）。
