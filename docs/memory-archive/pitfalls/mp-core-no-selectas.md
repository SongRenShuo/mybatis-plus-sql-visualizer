---
name: mp-core-no-selectas
description: MP core 3.5.14/3.5.17 没有 selectAs 重载，反向生成带别名投影必须整链回落字符串
  QueryWrapper.select，测试按 selectAs 断言会红
metadata:
  node_type: memory
  type: project
  originSessionId: sess_13bd728a-c47f-4204-a267-f528b9f57f9d
---

反编译实证（2026-10-18，`mybatis-plus-core-3.5.14.jar` 与 `3.5.17.jar`，javap 扫 `Query`/`AbstractWrapper`/`LambdaQueryWrapper`/`QueryWrapper`）：**均无 `selectAs` 重载**。因此：

- `JavaCodeGenerator` 在普通 `LAMBDA` 形态下遇到带别名投影时，唯一可编译产物是**整链回落** `new QueryWrapper<Entity>().select("col AS alias", …)`；`needsStringProjection` 里的 `alias != null` 条件是正确契约，不是过度回退。
- 反向测试 `AliasDualTrackDefenseTest` / `JavaCodeGeneratorJoinTest` 里曾断言 `selectAs(User::getName, …)` 的用例属**过时契约**，按现行可编译产物校正（断言 `select("… AS …")` 且 `assertFalse(contains("selectAs"))`）。
- `MPJLambdaWrapper`（mybatis-plus-join）自身有 `selectAs`，`MPJ_LAMBDA` 形态的既有断言保持不变。

**Why**：这轮全量门禁因此红了 4 例（反向别名 3 + JOIN 别名 1），我先误以为生成器回退过宽并改了产品代码，随后 javap 证伪并回退，改为校正测试。

**How to apply**：给 MP core lambda 链生成别名的代码前先 `javap` 确认 API；看到 `selectAs` 断言先查测试写于哪个 MP 版本/哪个 wrapper。相关：[[project-test-conventions]]。
