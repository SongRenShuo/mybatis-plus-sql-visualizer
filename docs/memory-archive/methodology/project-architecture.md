# 项目架构与数据流

> 2026-09-19 与 docs/架构设计/ 三篇同步（dev e2700bb，测试基线 452 类磁盘口径/4835 用例为 20260917 口径）；全量细节以 `docs/架构设计/01-项目架构总览.md` 为准，本文件只留速查。

```
编辑器锚点(PsiElement)
 → WrapperLocator.locateWithTable()      psi/WrapperLocator.kt
     （定位三路径：wrapper 变量 / 内联 new 表达式 / 内联工厂调用；
       跨方法追踪：工厂方法 return 链、helper 实参展开、clear() 截断、if/else 分支去重）
 → SqlPreviewService.preview()           ui/SqlPreviewService.kt
     （WrapperCache 缓存 → 消费语义分派 → ConverterRegistry → 中央注入 → 预览结果）
 → ConverterRegistry.convert（SPI）      converter/WrapperConverter.kt
 → SqlStatement 模型                      model/（SelectStatement/UpdateStatement/DeleteStatement）
 → SqlGenerator.generateWithParams()     sql/SqlGenerator.kt（方言化、收集 ? 参数与 ParamHint）
 → ParameterReplacer.buildParamTable()   sql/ParameterReplacer.kt（参数对照）
 → PreviewResult → SqlPreviewDialog 弹窗
```

## 关键职责

- **WrapperLocator**：PSI 定位与链构建（最复杂模块，约 950 行）。类型识别 `detectWrapperType` 按简单类名（注意泛型参数带包名时不能用 canonicalText 末段截取，用 `PsiClassType.getClassName()`）。
- **SqlPreviewService.preview 分派优先级**：count 消费 → SELECT COUNT(*)；exists 消费 → SELECT EXISTS 包裹；updateEntityConsumed → 实体字段展开 SET；deleteConsumed → DELETE；否则 ConverterRegistry。之后串行：逻辑删除注入（@TableLogic）→ 乐观锁注入（@Version）。
- **消费语义集合**（delete/count/exists/update）按**方法名**判定；wrapper 作为实参的定位走「直接实参」路径（不递归嵌套，防跨方法误命中）。
- **缓存**：WrapperCache 键 = 文件 + 锚点偏移 + resolveVariables + 表配置签名；实体文件戳失效重算（@TableName 变更生效）。
- **风险警示**：UPDATE/DELETE 无 WHERE → 「⚠ 无 WHERE 条件，将更新/删除全表数据！」。

## 模块文件索引（src/main/kotlin/cn/song/mybatisplus/visualizer/）

- `psi/`：WrapperLocator / ArgResolver（实参→模型）/ ExpressionEvaluator（字面量求值）/ EntityResolver（注解→表列）/ BatchOperationConverter / WrapperAnchorDetector（gutter）/ WrapperCache
- `converter/`：QueryWrapperParser（单表主解析）+ 8 个 converter（见 project-models）
- `model/`：WrapperChain / Condition / SelectStatement / UpdateDeleteStatement / ColumnRef / TableInfo 等
- `sql/`：Dialect（11 方言〔20261004 精简轮订正，dev `Dialect.kt` 现值；OceanBase/openGauss 信创族已入 registry，对外口径同 11〕，`DialectRegistry.effective(project)`=方言唯一事实源：项目级压过全局、auto 模式走 `DialectInference` 推断链 agent URL > 数据源 URL（`DataSourceUrlProbe` 反射探测）> MySQL 兜底；子协议映射 `UrlSubprotocolDialects` 值须逐字对齐 `DialectRegistry.name`）/ SqlGenerator / ParameterReplacer / ParamHint
- `ui/`：SqlPreviewService / SqlPreviewDialog / SqlPreviewPanel / gutter/ / highlight/（**原生 SQL FileType 高亮** + 补全守卫 IS_PREVIEW_EDITOR）
- `config/`：PluginSettings（持久化）/ PluginSettingsPanel / PluginSettingsConfigurable
