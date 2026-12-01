---
name: pitfall-junit3-semantics-guard-test-annotation
description: BasePlatformTestCase 子类的新测试写 @Test 注解会被 Junit3SemanticsGuardTest
  拦红（CI fast(1)）——平台测试约定是 test* 方法名、零 JUnit4 注解
metadata:
  node_type: memory
  type: pitfall
  originSessionId: sess_86436c85-7dc4-4294-b1ee-bd34d6d893c6
---

给 `BasePlatformTestCase` 子类的新测试方法写 `@Test` 注解，CI fast(1) 会被 `Junit3SemanticsGuardTest` 拦红（2026-11-21 实测，run `44884236061`）：平台 TestCase 走 **JUnit38ClassRunner、按 `test*` 方法名收集用例**，`@Test`/`@Before`/`@After`/`@Rule`/`@RunWith`/`@Ignore` 注解**无效且误导**。方法本身仍会按名执行（首跑的断言失败都是真实执行的失败），所以「测试跑了、结果对」不等于没违规——守卫是源码扫描，红在 convention 而非行为。

**Why:** 仓库既有约定（归档「junit3 注解失效」族 + 该守卫报错文案自带 Why）；平台测试的正确形态 = 方法名 `test*`、零 JUnit4 注解；`Assume.assume*` 在 JUnit3 语义下抛 AssumptionViolatedException，被 runner 记为 **failed**（不是 skipped）。

**How to apply:** 新建平台测试：方法名 `test*`、零注解；违规清单逐文件逐行列出——本地跑 `Junit3SemanticsGuardTest` 即得清单（不用去 CI 日志里扒，控制台只印测试名不印消息）；守卫自带合成样本自证（违规必红 + 合规必绿）。

相关：[[pitfall-bgt-psi-isvalid-needs-readaction]]（JUnit4 迁移族）、[[pitfall-kotlin-registry-is-backtick]]（裸 `is` 被当关键字的近族坑）。
