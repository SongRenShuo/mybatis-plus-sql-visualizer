---
name: pitfall-wrapper-anchor-on-bodyless-method-parameter
description: 无方法体（接口/抽象方法）的 Wrapper 参数不是链起点——`WrapperAnchorDetector` 场景 B 曾把它当锚点，导致 Mapper 接口方法行多出一枚同款预览图标（用户报「图标重复」）；含测试夹具必须给 Wrapper 基类可解析 FQN 否则空绿的坑
metadata:
  node_type: memory
  type: project
  originSessionId: sess_7933450a-6d57-4756-a185-caac0d14c652
---

2026-11-26 用户报「sql 预览图标出现重复了 应是 Wrapper 导致的」（demo `OrderMapper`）。

## 规则

`WrapperAnchorDetector.anchorElement` 场景 B 对 `PsiVariable` 只看「类型是不是 Wrapper」。`PsiParameter`
同样命中——所以 `List<Order> selectByXxx(@Param("ew") Wrapper<Order> ew)` 的参数名 `ew` 上会出一枚
Wrapper 预览图标，与 T-MapperMethodSqlPreview 的方法行预览图标**同款同图**（都是 `/icons/sqlGutter.svg`），
同一行看起来就是「预览图标重复」（加上跳转箭头是三枚）。

**判据修正**：`PsiParameter` 的宿主方法 `body == null`（接口/抽象方法）时不标锚点——那里的 Wrapper 参数
只是 `${ew.customSqlSegment}` 占位符，没有链可预览；实现类与接口 `default` 方法（有 body）的参数仍可能是
方法体内的链源，照旧锚定。纯 parent 链 O(1) 判定，零 resolve。

## 测试夹具的坑（首轮反向验证空绿）

- `Wrapper` **基类**的判定链是 `detectWrapperType` 未命中 → `looksLikeWrapperName`（`*Wrapper` 前门）→
  `resolve + superChain` 分类。测试项目里没有 MP 依赖时这个 resolve 落空 → 即使摘掉修复，接口参数用例
  仍断言 null 成功（**空绿**，摘实现只红 1 条）。
- 修法：夹具里 `myFixture.addFileToProject("com/baomidou/mybatisplus/core/conditions/Wrapper.java",
  "package …; public interface Wrapper<T> {}")` 让该 FQN 可解析；补齐后摘实现恰 **2 红**（接口 + 抽象）。
- 对照：`LambdaQueryWrapper` 这类具体名是**文本命中**，不需要 resolve，夹具直接写即可。

## 验收口径

`@Param("ew") Wrapper<Order> ew` 的方法行只应有「预览 + 跳转」两枚；`ew` 参数行无预览图标。
若类声明行仍见两枚，第二枚来自同类导航插件（我方该类行只出 1 枚类跳转），与本次无关。

关联 [[project-mapper-method-sql-preview-20261125]]、[[reference-mapper-jump-icons-identical-to-mpj]]、
[[pitfall-wrapper-type-recognition-simple-name-whitelist]]。
