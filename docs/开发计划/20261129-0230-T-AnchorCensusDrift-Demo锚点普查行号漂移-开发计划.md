# Demo 锚点普查行号漂移（T-AnchorCensusDrift，D279）

- **日期**：2026-11-29 02:30
- **编号声明**：本册新占 **D279**（D278~D283 主控逐号实测全 docs 零命中，见 D278 册编号声明）。下一全新 **D280 / V256 / O-171**。
- **来源**：CI 长期红项。`DemoMpChainAnchorCensusTest.testRealUserServiceImpl_行标记普查与链锚点行` 在 master 上连续多轮红，历史 run `46159000531` / `46168274591` / `46171528651` 均有。
- **归属判定**：D264 计划册「与既有失败的区别」节已销号——与 D264 无关。本册独立处理。

---

## 一、现象（主控实测，非推断）

CI 读数（run `46168274591` 分片 3、`46159000531` 分片 1，两轮一致）：

```
DemoMpChainAnchorCensusTest > testRealUserServiceImpl_?????????? FAILED
链锚点行 = [36, 53, 65, 79, 94, 108, 120, 134, 147, 159, 172, 186, 200, 211, 227, 228, 241]
期望包含 = [36, 49, 104]
```

## 二、根因：测试硬编码行号，demo 文件加过注释导致漂移

`DemoMpChainAnchorCensusTest.kt:83-87`：

```kotlin
// 判据 1：wrapper 变量声明行（demo 36/49/104）必须有链锚点
assertTrue(
    "queryWrapper/updateWrapper 声明行(36/49/104)应有链锚点，实际=$chainLines",
    chainLines.containsAll(listOf(36, 49, 104)),
)
```

主控读真实 demo 文件（`mybatis-plus-sql-visualizer-demo/mybatis-plus-demo/src/main/java/cn/song/mybatisplusdemo/service/impl/UserServiceImpl.java`，259 行）：

| 行号 | 内容 | 是否 wrapper 声明 |
|---|---|---|
| 36 | `LambdaQueryWrapper<User> queryWrapper = new LambdaQueryWrapper<>();` | ✅ 是 |
| **49** | `     * 运行时仅非 null 字段生效。</p>` | ❌ **注释行** |
| **104** | `     * QueryWrapper exists / notExists 子查询` | ❌ **注释行** |

全文件真实 wrapper 声明行（`grep -n "Wrapper<.*> .*= *new "`）：

```
36, 53, 65, 79, 94, 108, 120, 134, 147, 186, 200, 211
```

**结论**：测试写死「49 / 104 是声明行」，但 demo 文件在两次记录的间隙里**加了注释/D255 setEntity 用例段**（45-52 行是 `listBySetEntity` 的 KDoc），把后续声明行整体下推。`36` 恰好没被推动所以仍对，`49` / `104` 双双落到注释上。

这不是插件缺陷——`chainLines` 里的 `53 / 65 / 79 / 94 / 108` 正是真实的声明行，插件工作正常。**是测试夹具脆性**：行号是外部文件的物理位置，任何一次 demo 编辑都会漂。

## 三、修法（按稳健性从高到低，推荐第 1 种）

### 方案 1（推荐）：断言「声明行的语义」而非「行号」

不写死行号，改为：从 PSI 里找出所有 `PsiLocalVariable`，其 initializer 是 `new XxxWrapper<>()`，取其声明行；断言这些行**全部**在 `chainLines` 里。

```kotlin
val declLines = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiLocalVariable::class.java)
    .filter { it.initializer?.text?.contains("Wrapper") == true }
    .map { doc.getLineNumber(it.textRange.startOffset) + 1 }
    .filter { line -> /* 该行确实是 wrapper 构造，非注释 */ }
assertTrue("所有 wrapper 声明行都应有链锚点，缺失=${declLines - chainLines}",
    chainLines.containsAll(declLines))
```

好处：demo 再加注释、再加用例都不会红；并且断言强度**更高**（现在是全部声明行，而非写死的 3 个）。

### 方案 2：行号提取做成常量 + 前置校验

保留行号断言，但先从 demo 文件里 grep 出真实声明行，与写死值比对，不一致就 fail 并提示「demo 已变更，请更新期望值」。

好处：显式暴露 demo 变更。坏处：每次 demo 改动仍要人工更新——**治标不治本**。

### 方案 3：删除判据 1，只保留 println 普查

最省事但丢失守卫价值。**不推荐**。

**取方案 1**。若实施中发现 PSI 遍历拿不到全部声明行（如 `var` 声明、局部 `Wrapper` 形参），改用方案 1 + 保留原行号断言作为**附加**信息（println 打印，不断言）。

## 四、必须同时处理的同类脆性

`grep -n "containsAll\|listOf(3[0-9]\|listOf(4[0-9]\|listOf(10[0-9]" src/test/kotlin/cn/song/mybatisplus/visualizer/ui/gutter/` —— 同包内若还有别处写死 demo 行号的断言，本册一并收口。这条是**强制交付物**（同类缺陷要全仓一起修，见 docs/LESSONS.md 的同类排查纪律）。

## 五、待验证前提

| # | 前提 | 证伪方式 |
|---|---|---|
| V1 | 插件在 53/65/79/94/108 这些真实声明行上确实画了链锚点 | 跑一次用例看 `[CENSUS]` 输出（当前读数已含这些行，成立） |
| V2 | PSI 遍历能拿到全部 wrapper 声明（含 `var`） | 改完跑一次，比对 `declLines` 与 grep 结果 |
| V3 | 同包内无其他写死 demo 行号的断言 | `grep -rn "36\|49\|104"` 逐个看上下文 |

## 六、验收口径

1. 改后 `DemoMpChainAnchorCensusTest` 在**当前 demo 文件**上全绿
2. **反向验证**：把 demo 文件复制一份、在文件头插 5 行空行，改后用例**必须仍绿**（证明不依赖行号）；原用例（未改前）在这种改动下应红——两组读数都贴
3. 只跑 `--tests "*DemoMpChainAnchorCensusTest"`，不跑全量

## 七、注意

- **不要改 demo 仓的文件**。本册修的是测试的断言方式，不是把 demo 行号改回去——后者只是把下一次漂移推后。
- demo 目录由 `demoRoot = File("..", "mybatis-plus-sql-visualizer-demo/...")` 定位，**依赖同级目录存在**。CI 上该目录来自哪个快照（`dev-support/test-demo/demo-revision.txt`）需在实施记录里写明，否则「本地绿 CI 红」无法归因。
