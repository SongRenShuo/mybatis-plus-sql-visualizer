---
name: pitfall-alias-map-serves-two-consumers
description: 一张「别名→表」映射被两个消费方共用时，改 key 的取值会连带改坏另一个消费方——
  MPJ 的 join 别名（t1/t2）与 fill 的渲染别名（裸 t）是两套，统一改会让错误从一个别名换到另一个，
  且因列归属同步改写而测试自洽全绿
metadata:
  node_type: memory
  type: project
  originSessionId: sess_275b6de1-81ba-4303-aa51-c1c41a815ae9
---

# 别名映射被两个消费方共用：改 key 会静默改坏另一个（D311 实证，2026-11-30）

## 形态

`MpjLambdaConverter` 的 `buildAliasToTable` 同时喂两个消费方：

1. `parseJoin` / FROM 渲染：别名要 MPJ 真实值（join 是 `t`+全局序号 → `t1`）
2. `parseFill`：拿列的 `tableAlias` 当**查找键**查表，查到后**直接把同一个 key 当渲染别名用**

```kotlin
val alias = tagFieldArg.column.tableAlias ?: return null
childTable = aliasToTable[alias] ?: return null
childAlias = alias            // ← 查找键被直接当渲染值
```

而 `SqlGenerator.generateFill` 原样输出 `SELECT … FROM <childTable> <childAlias> WHERE <childAlias>.<tagField> IN (?)`。

## MPJ 的真实语义：两套别名

- **join**：`tableAlias="t"` + `tableIndex` 序号 → `t1`、`t2`
- **fill**：MPJ 在 fill 内部**新建一个独立 wrapper**（`FillUtils.doFill` → `new MPJLambdaWrapper<>(oneClass)`），
  没有 join 序号 → 渲染的是**裸 `t`**（探针实测 `SELECT t.id,t.user_id FROM user_address … WHERE t.id IN (?)`）

## 为什么这是陷阱

任务本意是「把所有类名首字母小写的兜底统一改成 `t`+序号」。照做的话：

- join 从错的 `addressDO` 修成对的 `t1` ✅
- fill 从错的 `addressDO` 改成**另一个错的** `t1` ❌

而且它**自洽地骗过测试**：`attributeJoinColumns` 用同一张表派生出的 `classToAlias` 把 fill 的
tagField 列同步改写成 `t1`，查找命中，一路绿灯——但渲染结果与真实 SQL 不符。
这是「守卫把缺陷当契约」的第二种形态：不是测试写错了期望，而是**数据流让错误的期望看起来自洽**。

## 判据与修法

**判据**：问一句「这张 map 的 key 是**查找键**还是**渲染值**？」两者被同一个变量承载时，
任何对 key 取值域的更动都会污染渲染方。

**修法（已落地）**：把两者拆开——

```kotlin
val lookupAlias = tagFieldArg.column.tableAlias ?: return null
childTable = aliasToTable[lookupAlias] ?: return null
childAlias = MpjDefaultJoinAlias.PREFIX     // 恒裸 t，与 join 序号无关
```

并**单独钉一条用例**断言「fill 渲染 = `FROM … t`」，而不是只断言「fill 被解析出来了」——
后者对别名取值零判别力。

## 派活时的连带教训

主控在派活里写「所有兜底统一改 `t`+序号」就是埋雷：**这类「统一改」指令必须先让执行方枚举
全体消费方**。子代理第 0 步探针查出 fill 是裸 `t` 后当场被要求改口径，才没把错误搬一次家。

反向验证读数：把 `parseFill` 的裸 `t` 改回跟随 join 别名 → 13 tests / 5 failed（含
`D311_fill渲染使用裸t而非join别名或类名`）；还原后全绿。

关联：[[reference-mp-last-overwrite-and-count-sql-semantics]]、
[[project-preview-warn-action-parity-20261130]]、[[pitfall-guard-expectation-drift-latent-red]]、
[[pitfall-fake-green-test-assertions]]
