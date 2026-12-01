---
name: pitfall-yield-gate-plugin-level-vacuum
description: 让位（yield）门的可复用教训——判据要按能力面/语言侧分档，且「注册≠投递」要追到 MetaLanguage；同款图标共存时用户无法分辨来源，会让「正确让位」被误读成「对方没渲染/我方重复」
metadata:
  node_type: memory
  type: project
  originSessionId: sess_7933450a-6d57-4756-a185-caac0d14c652
---

2026-11-24 实例（Mapper 跳转图标）：让位写成 `shouldYield(用户开关, 对方插件是否启用)`，两侧（XML 语句行、Mapper 接口行）同一道门。历次归因变化本身是教训：先判「MPJ 3.7.0 删了 UAST」→ 错；再判「UAST 死注册、对方不画」→ 也错（UAST 是 MetaLanguage，会投递）；真相是**让位正确、两家图标同款**，用户无法分辨才把「剩下那枚是对方的」读成「我方没渲染」。

可复用规则：

1. 让位判据取**能力侧**而不是插件启停：先确认对方在该语言/方向/能力面确实有产出（同类先例：原生 inlay 让位走 `NativeColumnInlayYieldGate` 的能力级探测，见 [[feedback-prefer-ide-native-yield-on-overlap]]）。
2. **注册面 ≠ 投递面，但结论要追到 MetaLanguage 层**：`language="UAST"` 不是死注册——`UastMetaLanguage extends MetaLanguage` 会让 Java/Kotlin 文件收到 UAST provider（见 [[reference-intellij-uast-linemarker-metamatch]]）。只查 `allForLanguageOrAny` 的 base 链会漏。
3. 共存视觉问题先查**图标是否同款**（见 [[reference-mapper-jump-icons-identical-to-mpj]]）：同款时「让位」与「并排」都难解释，必须给我方可辨标识。
4. 让位开关 apply 必须**主动重算**（`DaemonCodeAnalyzer.restart`）——line marker 是慢趟缓存，不重算时用户三次切换看到的是不同趟读数，会把「XML 行剩一枚对方图标」误读成「让位恢复正常」。
5. 排障口径：报「图标没了」时先用 tooltip 认来源（我方 `跳转到 Mapper 接口方法`、对方 `navigation to mapper class/method`），不要只按外观数个数；外观相同就往「图标资源是否同源」上查。
6. **同款图标共存时，让位要留下「用户需要看到我方图标」的一侧**：本项目最终取「XML 语句行让、Mapper 接口方法行不让」——用户原话「mapper 中的图标没显示」就是 Java 侧被让空的代价；判据是「让位后该侧还有没有可辨识的我方入口」，而不是「对方在不在位」。设置项保持单个、由插件内部按方向固定（用户明确「配置不用拆，应该插件自动处理」）。
7. 改一侧门控后横向 grep 别的测试里的「对照半边」空断言（见 [[pitfall-cross-surface-test-assertion-coupling]]）——那是 CI 分片才会红的盲区。

关联 [[project-mapper-nav-yield-by-side-20261124]]、[[reference-mpj-linemarker-providers-20261124]]、[[pitfall-cross-surface-test-assertion-coupling]]。