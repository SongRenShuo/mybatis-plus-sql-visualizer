---
name: reference-filetypeindex-vs-disk-test-files
description: BasePlatformTestCase 里用 java.io.File 写盘 + refresh 造的夹具：路径→PSI
  能读到，但不进 FileTypeIndex——按索引/namespace 查文件的链必须改用 myFixture.addFileToProject；顺带
  PsiTreeUtil 的包名
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_2e6c34a8-130e-43a0-a784-b9d4d57a5188
---

# 测试夹具：写盘文件不进 FileTypeIndex（20261111 实测）

- 现象：`McpSourceLocatorRenderAtLineTest` 用 `File(project.basePath, rel).writeText` + `LocalFileSystem.refreshAndFindFileByIoFile` 造 `sqlmap/User.xml`。`McpFilePathResolver` → `PsiManager.findFile` 能解析（路径→PSI 通），但 iBatis 的 namespace→文件解析走 `FileTypeIndex.getFiles(XML, projectScope)`，**看不到这份文件** → 返回「iBatis statement not found」。
- 修法：需要被**索引**查到的夹具用 `myFixture.addFileToProject("sqlmap/User.xml", content)`（进项目索引/内容根）；必须按 `basePath` 绝对路径解析的那份（MCP 的「文件+行号」入口）继续 `writeText`。两种夹具各司其职，别拿一种当另一种用。
- 既有 mapper 用例一直只走「路径→PSI」，所以这个盲区从未暴露；新增「按 namespace / 项目内文件清单」的解析链时才踩到。
- 顺带：`PsiTreeUtil` 的包是 `com.intellij.psi.util`（不是 `com.intellij.psi`）；写错在 `compileTestKotlin` 报两行 `Unresolved reference`（`PsiTreeUtil` + 连带 `.value`）。

## 要按「类名 → 类」索引查的用例必须走 Heavy（20261111 实测）

需要 `PsiShortNamesCache.getClassesByName(短名, allScope)`（如从 iBatis/XML 里的类短名或 typeAlias
反查项目类）时，`BasePlatformTestCase` + `myFixture.addClass` 直接**编译不过**——`addClass` 在该
fixture 类型上 `Unresolved reference`。正确形态照 `heavy/EntityClassFinderHeavyTest`：

- 基类 `HeavyPlatformTestCase`；
- `WriteCommandAction.runWriteCommandAction(project, Computable { ... })` 里
  `createTestProjectStructure()` → `src.createChildData(this, "User.java")` → `VfsUtil.saveText(vf, content)`
  → `PsiManager.getInstance(project).findFile(vf)`，再 `PsiTreeUtil.findChildOfType(file, PsiClass::class.java)`。

成本：一个 Heavy 类单轮实测 **13m49s**（磁盘项目 + 索引），所以**诊断读数要一次批量**——把「短名索引命中数 /
facade 结果 / 被测函数输出」全拼进同一条断言消息，别逐段加探针反复跑（同类成本见
[[project-ibatis-param-class-quote-20261111]]）。