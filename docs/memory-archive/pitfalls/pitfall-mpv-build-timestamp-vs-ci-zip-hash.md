---
name: pitfall-mpv-build-timestamp-vs-ci-zip-hash
description: MPV-Build 是每次构建唯一的毫秒时间戳，本地 buildPlugin 的 zip 哈希必与 CI 包不同——跑 gitee-release.py --from-github 前先把 build/distributions 里的同名旧包挪走，否则 sha256 比对炸
metadata:
  node_type: memory
  type: project
  originSessionId: sess_c0d561d8-362b-43ca-913b-a6bfb07cc567
---

# 本地 zip 与 CI 包永不相同（MPV-Build 时间戳）

`build.gradle.kts:266` 起：MANIFEST 的 `MPV-Build` 写的是 `System.currentTimeMillis()`，注释明确「每次构建唯一」。
⇒ **同一提交、同样源码，本地 `buildPlugin` 出的 zip 与 CI 出的 zip sha256 必然不同**（内容差一个字节级的构建戳）。

**踩法**：`dev-support/gitee-release.py` 默认会拿 `build/distributions/mybatis-plus-sql-visualizer-{version}.zip`
与线上附件逐字节比 sha256（`--verify-only` 下是**硬失败**）。本地留着一份旧的同名包 ⇒ 比对直接炸。

**处置**（2026-11-10 两次发行都按这条走）：跑 `--from-github` 之前先
`mv build/distributions/mybatis-plus-sql-visualizer-{version}.zip /tmp/`，让脚本从 GitHub Release 下载附件、
以下载件为准；随后 `--verify-only [--prerelease]` 的比对才有意义（比的是它自己下载的那份）。

**别踩的反向推断**：`--from-github` 建版流程里的 sha256 比对只告警、`--verify-only` 才是硬失败——
所以"建版时告警过"不代表没问题，收尾一定补一次 `--verify-only`。

**另一个同脚本坑（20261111 实测）**：`--from-github` 旗标本身不能漏——漏了会直接落到
「建版要求本地 zip」分支报 `zip not found / 先跑 ./gradlew buildPlugin`（脚本的 ①.5
「从 GitHub 下载附件」在 ③「建版」之前，只有带旗标才会先下载）。报这条错先查旗标，不是构建没跑。

相关：[[feedback-beta-same-day-version-numbering]]、[[project-ibatis2-gap-fix-round]]、[[project-release-20261111-formal]]。
