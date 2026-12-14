---
name: reference-openidea-plugin-ci-gate-design
description: OpenIDEA 插件仓的 CI 门禁设计——触发分支必须写默认分支（写过 main 导致从不触发）、三 job（static/test/package）、CLI 0.1.51 不许 continue-on-error、rust-cache、ci/** 供合并候选
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_0632cd73-fcd6-4bbd-a241-6ad62dbaa244
---

2026-11-25 在 `openidea-mybatis-plus-sql-visualizer` 落地（`.github/workflows/build.yml`，提交 `a276ea1`）。

## 三个实测坑

1. **触发分支写成 `main`，而仓库默认分支是 `master`** ⇒ push 从不触发，CI「看起来存在、实际没跑过」。新仓骨架由子代理生成时就踩了这个；改为 `branches: [master, 'ci/**']` 后才真正触发（run 45584221072）。
2. **CLI 步骤不许 `continue-on-error`**：包内 `openidea-plugin` 只从 Release 下 `openidea-plugin-linux-x86_64.gz`（tag `v0.1.51` 只有这一个资产）。原写法把 CLI 设为可失败，再给 build/check 加 `if: steps.cli.outcome == 'success'` —— 拿不到 CLI 时这两个门禁**静默跳过**，绿的只是 fmt/clippy/test，等于假绿。正解：CLI 步骤硬失败，`--version | grep 0.1.51` 断言版本。
3. **CLI 必须钉 0.1.51**：`openidea-plugin new/build` 把 SDK 依赖 tag 取工具自身版本（0.1.51 → API 1.15）；用 main 编的会写 1.16，装了 0.1.51 的用户加载不了。

## 推荐结构

| job | 内容 |
| --- | --- |
| `static` | `cargo fmt --all --check`、`cargo clippy --all-targets -- -D warnings` |
| `test` | `cargo test` |
| `package`（needs 上两者） | 装 CLI 0.1.51 → `openidea-plugin build` → `check .` → `scripts/verify-engine.sh` → 上传 `dist/plugin.wasm` + `Cargo.lock` |

- 三个 job 都加 `Swatinem/rust-cache@v2`；`dtolnay/rust-toolchain` 钉 1.98.1 + `targets: wasm32-wasip2`。
- `ci/**` 分支的价值：合并候选不动 master 就能过全量门禁（`git push github HEAD:refs/heads/ci/gate-<n>` → `gh run watch`）。
- 本地只跑定向（车道内 fmt + 本模块测试、合并点一次 test+build+check），全量交这里；本机十路并行编译才是资源瓶颈。

## 实测读数（2026-11-25）

- run `45584221072`（master @ `a276ea1`）三 job **全绿**：`static` / `test` / `package`。
- `package` 腿的 CLI 下载在 ubuntu runner 上**成功**（Release 资产 `openidea-plugin-linux-x86_64.gz` 可用；`--version | grep 0.1.51` 通过），说明「硬失败 + 版本断言」写法可行，不必退回 `cargo install --git` 源码编译（那要 ~50min）。
- README 顶部挂 badge（提交 `1a95697`），指向 `.github/workflows/build.yml`；badge 只在 workflow 文件同名时生效。

**Why:** 门禁失效最危险的不是红，而是「跳过还能绿」；触发分支写错则连红的机会都没有。
**How to apply:** 新插件仓照此建 workflow，先确认默认分支名再写 `on.push.branches`；任何条件跳过 build/check 的写法都要删掉。配套见 [[reference-multi-agent-lane-ownership-protocol]]、[[reference-openidea-plugin-dev-env-20261125]]。