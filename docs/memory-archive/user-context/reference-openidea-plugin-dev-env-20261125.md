---
name: reference-openidea-plugin-dev-env-20261125
description: 本机 OpenIDEA 插件开发环境的最终落位（Rust 走默认 ~/.rustup 1.98.1 只补 wasm32-wasip2；Node 走 NVM 的 22.22.3 + 仓根 .nvmdrc；CLI 0.1.51 在 ~/.cargo/bin）
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_0632cd73-fcd6-4bbd-a241-6ad62dbaa244
---

开发 OpenIDEA 插件（Rust WASM 组件）的官方要求与 2026-11-25 实测落位。**最终状态**：

| 项 | 要求 | 落位（最终） |
| --- | --- | --- |
| Rust | stable ≥ 1.96，含 clippy/rustfmt | **默认家目录 `C:\Users\USER\.rustup` 的 1.98.1**，无任何 Rust 用户级环境变量 |
| wasm target | `wasm32-wasip2` | 已补到默认 toolchain |
| Node | 22.x（≥22.22.2） | NVM Desktop（nvm-windows 1.2.2，根 `D:\HuanJing\nvm`）装 **v22.22.3**；**仓根 `.nvmdrc` 写 `22.22.3`** 做目录级锁定 |
| pnpm | 11 | 11.29.0，装进 `D:\HuanJing\nvm\22.22.3` 全局前缀，随版本切换 |
| CLI | `openidea-plugin` | **0.1.51（plugin API 1.15.0）**，`C:\Users\USER\.cargo\bin\openidea-plugin.exe`，由 `--tag v0.1.51` 源码编译 |

验证读数（按注册表复刻的全新子进程）：`rustc/cargo 1.98.1`、`rustup 1.29.3`、targets 含 `wasm32-wasip2`、`node v22.22.3`、`npm 10.9.8`、`pnpm 11.29.0`；smoke `cargo build --release --target wasm32-wasip2` 7.00 s / 14,355 B / 头 8 字节 `00 61 73 6d 0d 00 01 00`（component 而非 core module）。

关键教训：

- **不要为插件另装一套 Rust**。本机原本 1.98.1 已达标，只缺 target；曾装 1.100.0 到 `D:\HuanJing\rust` 并用用户级 `RUSTUP_HOME/CARGO_HOME` 劫持，会让既有 Rust 工程与新终端「失联」、旧 registry 缓存不命中、全量重编。用户否掉后已回退，`D:\HuanJing\rust` 冗余已在 2026-11-25 按用户批准删除（实测释放 **2.86 GB**）；`D:\HuanJing\openidea-dev\smoke` 保留（几百 KB）。
- **Node 不另装**：用户有 NVM Desktop，用 `.nvmdrc` 目录级指定版本，pnpm 装在该版本全局前缀里；不要手工往 User PATH 写死版本路径（切版本即失效）。
- **必须用 `v0.1.51` 的 CLI 生成脚手架**：`openidea-plugin new` 的 `Cargo.toml` 依赖 tag 取工具自身版本，用 main 编的会生成 1.16 依赖，0.1.51 用户加载不了。
- 遗留：User PATH 尾部有历史 `D:\HuanJing\nvm\22.10.0`，会抢 NVM 切换优先级，建议在 NVM Desktop 清理。
- 完整审计与回滚命令见 `docs/调研报告/20261125-openidea-support/11-dev-env.md`。

**Why:** 环境装法决定是否要额外激活步骤，也决定 CI 与 `rust-toolchain.toml` 该钉哪些版本。
**How to apply:** 新仓 CI 固定 Rust 1.98.1 / Node 22 / pnpm 11 / CLI 0.1.51；本地靠 `.nvmdrc` + 默认 rustup，不引入任何便携激活脚本（见 [[feedback-no-portable-isolation-install]]）。