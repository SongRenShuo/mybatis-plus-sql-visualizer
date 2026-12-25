# T-SecurityRedTeamV2 · SEC-10 — 更新包 Ed25519 签名 开发计划

- 日期：2026-12-19 12:40（UTC+8）
- 任务源：用户 2026-12-19 12:32（UTC+8）「SEC-10 可以现在立项做吗」
- 所属集成分支：`integration/T-SecurityRedTeamV2`（当前 `0d201eabd`，gate CI 50441529572 已绿）
- 前置：SEC-04 已实现 `sha256` 完整性校验（`PluginUpdateRunner.verifySha256` + `UpdateManifest.sha256`）；SEC-10 是在其上叠加的**来源真实性**层
- 状态：🟢 已实施 · gate CI run `50445568466` success（16 job 全绿）；已在 `integration/T-SecurityRedTeamV2`（已随 2026-12-26 merge `d46fa2c26` 合入 master）
- 红线：**不合 master、不打 tag**；`update/update.json` 的字段值仍由用户发版时填（AGENTS §7）

---

## 一、背景与目标

- SEC-04 的 sha256 只能证明「下载内容 = 清单声明的摘要」，防传输损坏/半途替换；但若攻击者能同时改「包」和「清单里的 sha256」，sha256 一样被伪造通过——它不防**伪造发布方**。
- SEC-10 用 Ed25519 非对称签名补上这一环：发布者用**只有自己持有的私钥**对更新包签名，插件内置**公钥**验签，伪造包因无私钥而无法产出可验签的签名。
- 目标：`update.json` 增 `signature` 字段；插件安装前校验 Ed25519 签名，不符即拒装；与 SEC-04 的 sha256 **并存**（双保险）。

## 二、技术方案

- **公钥内置**：新增 `update/UpdateSignature.kt`，内置公钥常量（Base64 的 X.509 SubjectPublicKeyInfo）。私钥**绝不入仓**。
- **清单字段**：`UpdateManifest` 增 `signature: String? = null`（对 zip 全体字节的 detached Ed25519 签名的 Base64）。语义与 `sha256` 一致——**缺失 → WARN 放行**（兼容市场包/旧清单），**不匹配/不可验证 → 拒装**。
- **验签点**：`PluginUpdateRunner.downloadAndInstall` 在 sha256 校验之后追加签名校验分支（日志 + 用户提示文案）。
- **JDK 支持**：运行时 JBR 17/21 原生支持 `Ed25519`（JDK 15+，`KeyFactory`/`Signature` 均支持），**不引第三方加密库**。
- **发布流程**：新增 `dev-support/sign-update-zip.py`——读 `.local/` 私钥对构建出的 zip 签名，打印 Base64 与可直接粘贴的 `"signature": "..."` 行；**不自动改 `update.json`**，由用户发版时填入（同 sha256 的填值方式）。

## 三、实现分解

1. `update/UpdateSignature.kt`（新）
   - `sealed interface SigCheck { Ok; Mismatch; Unavailable(reason); Missing; InvalidKey }`
   - `fun verify(file: Path, signatureBase64: String?): SigCheck`：读 zip 全字节 → `Signature("Ed25519")` 用内置公钥验 detached 签名；Base64 解不开/公钥坏 → InvalidKey。
   - `internal const val PUBLIC_KEY_BASE64 = "..."`（生成密钥对后填入）。
2. `UpdateManifest.kt`：`data class` 加 `signature: String? = null`；`parseManifest` 读 `map["signature"]`。
3. `MarketplaceUpdateProbe.toManifest`：市场包无签名，`signature` 走默认 null（不改）。
4. `PluginUpdateRunner`：sha256 分支后追加 `when(verify(...))`——Mismatch/Unavailable/InvalidKey → 拒装（同 sha256 文案风格）；Missing → WARN。
5. 测试：
   - `UpdateSignatureTest`（新）：用**运行时生成的临时密钥对**测「正确签→Ok」「改一字节→Mismatch」「坏 Base64→InvalidKey/Unavailable」「缺签名→Missing」。
   - `UpdateManifestTest`：补 `signature` 解析。
   - `PluginUpdateRunnerTest`：补验签分支（可注入/替换公钥的测试缝，或对 verify 单测 + runner 走 Missing 分支）。
6. 发布辅助：`dev-support/sign-update-zip.py`（本地签名工具，签名私钥读 `.local/`，不入库）。

## 四、密钥管理（已定：方案甲 + GitHub Actions secret）

- 已在本机生成 Ed25519 密钥对（openssl 3.2.1，sign/verify 自检通过）。
- **私钥**：存 GitHub Actions secret `UPDATE_SIGNING_KEY`（value = 私钥 PEM 的 Base64 单行；加密存储、不进仓、不同步、**只读不回**）；另在 `.local/update-signing-key.pem`（gitignore 已忽略）留一份本地备份防丢。
- **公钥**：X.509 SPKI DER 的 Base64，硬编码进 `UpdateSignature.kt` 常量。当前公钥：
  `MCowBQYDK2VwAyEA27lalW+VJAyp7MTKtlXiNtUmcuwdeV/BnjO24Y1N2rw=`
- **签名在 CI 执行**：因 GitHub secret 不可读出，签名只能发生在 Actions 发布流程里——`build-plugin.yml` 的 publish job 用 `secrets.UPDATE_SIGNING_KEY` 对最终 zip 签名，把 Base64 签名输出到 Job Summary + 产物，用户再粘进 `update.json` 的 `signature`。
- 提醒：私钥丢失即无法再签新版本；公钥发布后不宜频繁更换。

## 五、验收判据

- `compileKotlin compileTestKotlin` 绿；`UpdateSignatureTest`/`UpdateManifestTest`/`PluginUpdateRunnerTest` 全绿（含篡改拒装、缺签名放行）。
- 分支推送双端 + `build-plugin.yml` mode=gate 全绿。
- 真机不强制（更新链真机难造，逻辑以单测为准）。
- **master 不动**；`update/update.json` 不在本次改动范围（值由用户发版时填）。

## 六、明确不做

- 不合 master、不打 tag；不代改 `update/update.json`。
- 不引入第三方加密库（用 JDK 内置 Ed25519）。
- 不改动 SEC-04 既有的 sha256 逻辑（签名是**追加**的第二道）。
- 不做「签名强制、缺失即拒」——保持 Missing→WARN 以兼容 Marketplace 市场包（其无自签）。

## 七、风险

- 私钥丢失 → 无法再签新版本（故要求用户备份；公钥一旦发布不宜频繁更换）。
- 市场包（MARKETPLACE 通道）天然无我们的签名 → 该通道走 Missing→WARN 放行，Ed25519 只约束 Gitee 自签通道；这是预期行为，需在文案里说清楚。
- 与 SEC-04 双校验并存，任一缺失都不阻装（只有「声明了却对不上」才拒），避免过度收紧导致正常更新失败。

## 八、执行记录（2026-12-19 13:0x）

- 已实现并合入集成分支：`3ca1b82` feat(update) + `7c17f03` docs(changelog)。新增 `UpdateSignature.kt`（`verify` + `SigCheck` 五态 + 内置公钥）、`UpdateManifest.signature`、`PluginUpdateRunner` 验签分支（Mismatch/Unavailable/InvalidKey 拒装、Missing 放行）、`sign-update-zip.py`、`build-plugin.yml` publish job 签名步（`if: inputs.mode=='release'||'publish'`，gate 不进）。
- 测试：UpdateSignatureTest 5 / UpdateManifestTest 9 / PluginUpdateRunnerTest 32 / GuardSelfTest 8 全 0 失败。
- 密钥：Ed25519 密钥对已生成；私钥存 GitHub secret `UPDATE_SIGNING_KEY` + `.local/update-signing-key.pem`（gitignore）备份；公钥硬编码进 `UpdateSignature.kt`。主控复核「内嵌公钥 = 私钥推导 = 生成值」三方一致。
- gate CI run `50445568466` **success**（build / test 1–5 / test fast / agenttest / verifyplugin / verify×3 / marketplace×3 全绿，gate ✓；publish/registry 按 gate 模式 skip）。
- 发版时：CI release/publish 模式用 secret 对最终 zip 签名 → Job Summary + `plugin-signature` 产物给出 Base64，粘进 `update/update.json` 的 `signature` 字段（AGENTS §7，仅用户可改）。
