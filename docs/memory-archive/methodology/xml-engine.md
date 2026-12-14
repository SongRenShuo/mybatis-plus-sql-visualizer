---
name: xml-engine
description: M24 XML 动态 SQL 预览引擎——复刻 MyBatis 3.5.19 渲染算法、开关式模拟参数、边界与复用点
metadata:
  node_type: memory
  type: project
  originSessionId: sess_f3f85ea6-7377-43f9-85aa-00e9abb7f06c
---

# M24：XML 动态 SQL 预览引擎（2026-08-14 交付，610 全绿）

新 `xml/` 包（纯逻辑零依赖）忠实复刻 MyBatis 3.5.19 XMLLanguageDriver：
OGNL 受限求值器（判真规则：空串为真/0 为假；getter 推断；**方法白名单优先于 is 前缀推断**——isEmpty() 不被误捕）、SqlNode 树（parseDynamicTags）、DynamicContext（段间单空格 = 3.5.13+ StringJoiner）、Trim（大写副本匹配只删一次、**匹配空格保留 → `WHERE  id` 双空格是真实行为**）、Foreach（`__frch_` 逐 token 重写、Map 迭代 index=键、空集合无输出）、include 同文件展开（property 只作用于 `${}`、循环链检测）。

**模拟参数设计**：if/when 真假由面板开关直接决定（启发式默认：`== null` 关闭其余展开；开关缺席 = false），表达式求值仅无开关时兜底；顶层变量统一占位 `"1"`；foreach 次数 0~99/null 勾选；bind 覆盖值优先（protectedNames）；`${}` 未解析变量（根不在 bindings）→ 错误提示。

**工程要点**：LineMarker 必须注册在 leaf——XML gutter 用标签名 XML_NAME token 锚点；`com.intellij.modules.xml` 是插件依赖标记、IPGP 编译依赖用 `bundledModule("intellij.xml.psi")`；XML PSI 接口名是 **XmlTag/XmlFile 而非 PsiXmlTag**；面板 XML 分支复用 enabledIds/backfill；模型层依赖 xml 包（PreviewResult.xmlModel）。

**边界**：跨 namespace include 不支持；`${ew.customSqlSegment}` 按普通 `${}`（P-立项-03 引擎就绪待 Java↔XML 关联）；注解 `<script>` 不支持；XML 预览不方言化。入口：gutter + 右键（光标语句/首个语句，多语句候选后续）。

# M25：MyBatis 注解 SQL 预览（2026-08-14 交付，629 全绿）

注解构建规则对齐 3.5.19（本地 sources jar）：value 数组 `String.join(" ", value).trim()` 拼接；`startsWith("<script>")` 走与 XML 同一解析路径（script 内 `<include>` 报 Unknown element 与 3.5.19 一致）；非 script 纯文本走 TextSqlNode（`<`/`>` 无需转义）。关键点：
- **mock 双写**：变量/参数名同时放 bindings 顶层 + `_parameter` 属性（对齐 ContextMap → `_parameter` fallback——`${param1}` 与 `_parameter.param1` 都取到占位 "1"）；`${}` 求值为空提示改为「有变量引用且结果为 null」（原「根不在 bindings」检测在双写后失效）
- **Provider L1**：type→PsiClass（PsiClassType.resolve）、method→同名/`provideSql`、return 表达式用 **computeConstantExpression**（平台常量求值器：字面量/文本块/`+` 拼接/静态 final）；失败降级「动态 SQL 由 Java 生成，无法静态预览」
- **@Param**：值 > 实际名；多参数或含 @Param 补 `param1..N`；注解名匹配一律 `qualifiedName.substringAfterLast('.')`（短名 import 不 resolve）
- **gutter leaf 锚点**：注解的 `@` token（**JavaTokenType 在 com.intellij.psi 包**，不在 lang.java）；O(1) 零 resolve
- @Lang 非 XMLLanguageDriver → 提示；@Options/@Results/@SelectKey 与 SQL 文本无关忽略；databaseId 变体未实现（取默认）
- 工程坑：`PsiType` 无 resolve（PsiClassType 才有）；SqlSelectionDialog 已泛化 `List<T>`（Wrapper 链首/XmlTag 通用）
- **T-M25.1 DOCTYPE 坑**（用户实测）：禁 `disallow-doctype-decl` 会拒绝 MyBatis 官方 DTD 声明（`<!DOCTYPE mapper PUBLIC ...>`）；且 FEATURE_SECURE_PROCESSING 默认 accessExternalDTD 限制连 PUBLIC 声明解析都失败。正确组合：disallow-doctype-decl=false + external-general/parameter-entities=false（外部实体 SYSTEM 引用实测解析为空串，不报错不注入）+ isExpandEntityReferences=true（内部实体 `&name;` 正常展开，对齐 MyBatis）+ accessExternalDTD="all"（仅放行解析尝试）+ 自建 EntityResolver 拦截 DTD 读取（返回空 InputSource，不联网——对齐 MyBatis XMLMapperEntityResolver 思路）；Kotlin 里 DocumentBuilder 的 setEntityResolver 属性合成失败，须显式方法调用

# T-M25.2：OGNL 静态字段引用与判真语义（2026-08-14 交付，643 全绿）

用户真实 mapper（沙盒 cyzc-platform 的 BikeDevicePortInfoMapper.xml）bind 表达式 `||@com.cyzc...DicConstants@DIC_VALUE_...||` 复现，修复三层：
1. **`@class@field` 静态字段引用语法**（MyBatis mapper 常见 OGNL 常量写法）：AST StaticFieldRef（类名支持包路径与 `$` 内部类、尾点拒绝）；PSI 层 `XmlPreviewService.resolveStaticFields` 正则收集 `@class@field` → `JavaPsiFacade.findClass` + `computeConstantExpression(field.initializer)` 取用户项目常量真实值注入（DynamicContext.staticFieldValues 贯通 Trim/Foreach 过滤上下文）；bind 求值为空 → 提示可填写覆盖值
2. **`||X||` 剥壳兼容**：实测真实 OGNL（mybatis 3.5.19 阴影 ognl 探针）对 `||@...@FIELD||` 报 **Malformed——该写法运行时必崩**（社区非标准写法）；预览宽容递归剥壳按 `X` 解析 + 提示「bind 表达式被 || 包裹（非标准 OGNL，MyBatis 运行时会解析失败）」（保留：社区确有此写法，兼容有价值）
3. **OGNL 两套判真（易错核心）**：MyBatis ExpressionEvaluator（if test 判定：**空串为真**、0 为假、其余非 null）vs `OgnlOps.booleanValue`（`||`/`&&`/`!` 操作数：**空串为 false**、集合/Map/数组按 size、Char≠0）——引擎 `isTrue`（test 用）+ `ognlTruthy`（操作符用）双规则；**`||`/`&&` 返回第一个 truthy/falsy 操作数的值**（对齐 ASTOr/ASTAnd，`'' || @F` → @F 的值而非 Boolean）

**T-M25.2 接线坑（用户实测「静态常量求值为空」）**：`XmlPreviewService.preview` 新增 `project` 参数（静态常量 PSI 解析依赖）后，**XML 两个入口（XmlSqlGutterLineMarkerProvider / ConvertToSqlAction.previewXml）漏传 project** → 解析直接跳过 → bind 求值为空提示（注解入口 AnnotationSqlPreviewService 此前已正确传参）。**教训：给服务方法新增可选参数后必须 grep 全部调用点接线**。

**调试基础设施**（20260929 精简订正）：沙盒/日志/MCP 取证口径已由 [[reference-real-ide-debug-entry]]、[[runide-demo-verify-workflow]]、[[mcp-tools-live-test-and-open-bugs]] 三档承接——本节旧口径（沙盒 IU-2025.3.5 路径、22 工具 mcp_ide.py）已过期（现役沙盒=IU-2024.3.7.1，平台 MCP 走 dev-support/mcp-test 客户端）。留一条独有事实：沙盒曾打开**用户业务项目** `F:\code\Java\Gitee\other\cyxny\cyzc-platform`（出问题 mapper `cyzc-modules/src/main/resources/mapper/biz/BikeDevicePortInfoMapper.xml`；`DicConstants` 在 `cyzc-common`，字段 `= 1` 字面量）。

- **T-M25.2~25.5 实测修复**（沙盒真实项目验证）：① OGNL 静态字段引用 `@class@field`（bind 常见）——PSI 解析用户项目常量类字段值注入（`JavaPsiFacade.findClass` + `computeConstantExpression(initializer)`），**入口必须传 project**（gutter/action 曾漏传导致"求值为空"）；② `||X||` 剥壳——**真实 OGNL 对该写法报 Malformed（运行时必崩）**，预览宽容解析 + 提示；③ **OGNL 两套判真**：MyBatis ExpressionEvaluator（test 表达式：空串为真）vs `OgnlOps.booleanValue`（`||`/`&&`/`!` 操作数：**空串为 false**、集合按 size）；`||`/`&&` 返回第一个 truthy/falsy 操作数的**值**（ASTOr/ASTAnd）；④ foreach 集合值输入（`2,3` → `IN ( 2 , 3 )`）——先设 counts 渲染一次刷新键清单再填值（逐字符输入中间态会污染键清单）；迭代内容 trim（`IN` 单行紧凑，MyBatis 原样保留换行）；⑤ bind 自动求值回显——RenderedXmlSql.bindValues（render 后从 bindings 提取），面板参数行自动填值、手动输入优先；⑥ 错误复制按钮（warning 可见）

关联：[[project-architecture]] [[project-overview]] [[project-test-conventions]]（Kotlin 增量编译残留 NoSuchMethodError 见 flakes 清单）


# M26：MP 占位 \${ew.customSqlSegment} 展开（2026-08-15 交付，660 全绿）



P-立项-03 两项：M26-A 文件级多注解候选（Wrapper 未命中回落文件内全部 SQL 注解，0/1/多分发）；M26-B MP 占位展开。



**M26-B 占位展开链路**：mapper XML `\${ew.customSqlSegment}`/`\${ew.sqlSelect}`/`\${ew.sqlSet}` → namespace → JavaMapper 接口（findClass）→ 语句 id 同名方法 → wrapper 参数（@Param 名匹配优先，其次类型简单名含 Wrapper）→ 调用处 wrapper 实参（生产 ReferencesSearch，**Light 测试不可靠须注入 callFinder**）→ `SqlPreviewService.preview(实参)` 复用 Wrapper 全链路 SQL → 按片段类型提取回填。



关键语义与坑：

- **customSqlSegment 含 WHERE 关键字**（对齐 MP SqlHelper）：`WHERE (条件)`——模板应写 `SELECT ... \${ew.customSqlSegment}`（官方写法），写 `WHERE \${...}` 会双 WHERE（与 MP 真实行为一致，不是 bug）；空条件返回空串

- 片段提取：customSqlSegment → `WHERE (...)`；sqlSelect → SELECT 与首个 FROM 之间；sqlSet → SET 与 WHERE 之间

- **callFinder 注入的调用元素可能是 PsiMethodCallExpression 本身**（轻量查找）或方法名标识符（ReferencesSearch）——`PsiTreeUtil.getParentOfType` 默认 strict 从**父节点**找，对调用表达式自身返回 null（静默空结果，无 warning！）；须先判 `call is PsiMethodCallExpression` 直接用

- 接线：`XmlPreviewService.resolveEwPlaceholders`（占位扫描→resolve→MockObject 包装）→ `XmlPreviewModel.from(extraBindings=...)`；无 project（纯文本）→ 不展开保持占位求值为空提示

- 降级链逐级 warning：缺 namespace / 找不到接口 / 无同名方法 / 无 Wrapper 参数 / 无调用处（提示可填覆盖值）/ 多调用处取第一处

- 复用点：占位变量名 = @Param 值或参数名；MockObject 属性访问 `ew.customSqlSegment` 走既有 mock 链路



M26-A：`AnnotationSqlPreviewService.annotationCandidates(file)` 按出现顺序收集；后台 ReadAction 预计算显示文本（EDT 零 PSI）。

