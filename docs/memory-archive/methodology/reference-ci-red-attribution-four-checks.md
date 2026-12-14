---
name: reference-ci-red-attribution-four-checks
description: 判定「CI 这条红是我改的还是存量」的四项证据链——历史同 head 前一轮对比 / 文件面零交集 / 失败用例由谁引入 /
  修复分支落后多少，外加分片编号漂移不是用例集合变化的解释
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_275b6de1-81ba-4303-aa51-c1c41a815ae9
---

# CI 红归属判定：四项证据

推完 master 发现 push-test 红，先别动手修，先判归属。2026-11-29 实测有效的四步：

**① 找基线的历史 run。** 取自己改动之前那一笔（通常是父提交）在 GitHub 上已完成的 run，看它的 job 级结论与失败用例清单。同一批用例逐条对得上、连断言消息都一致，就是存量红。读法：
```
GET /repos/<o>/<r>/actions/runs/<id>/jobs
GET /repos/<o>/<r>/actions/jobs/<job_id>/logs -L
```
日志里 grep `FAILED` 与 `tests completed` 两行就够。

**② 分片编号漂移不代表用例集合变了。** 本仓 `testShards` 按权重动态装箱（`buildSrc/src/main/kotlin/mpv-testing.gradle.kts`），同一批用例在不同 run 会落到不同 `test (N)`。历史 run 红在 `(1)`/`(5)`、这轮红在 `(3)`，很可能就是同 10 例换了落点——比用例名，别比编号。

**③ 文件面零交集。** `git diff --name-only <基线> <HEAD> -- src/` 列出自己动过的生产文件，再 grep 失败用例的 `import` 面。两边没有任何调用关系才叫零交集。

**④ 修复分支落后多少。** 失败用例往往是「先落复现、修复另走分支」形态：`git log -1 -- <失败用例文件>` 看是谁引入的，`git rev-list --count origin/master..<修复分支>` 看差多少笔。若修复分支的收口记录里还写着「仅剩 1 例既有失败」，要核对那 1 例是不是同一个——是的话合流时要连带处理。

四项齐了才能说「不是我引入的，等点名」。缺任何一项就下结论，都是拿推断当证据（[[feedback-run-non-gui-verification-before-doc-claims]]）。

实例：[[project-d264-ci-red-and-fix-branch-20261129]]。
