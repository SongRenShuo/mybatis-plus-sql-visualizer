# T-UpdateCheckPerf：检查更新双源探测耗时收口——开发计划

- **立项日**：2026-12-15（Tuesday）
- **编号声明**：本册新占 **D338**（用户报障，「检查更新」变慢，已由调研核实为**设计性能问题**）。实测 `grep -rl "D338" docs/` 零命中（D337 已被 `T-MultiValueGate` 占用，按纪律取下一个）；本册非新需求，不占 FR 号（沿用既有「用户报障」口径）。
- **状态**：✅ 已实施 · 已合 master（2026-12-15 15:11 `--no-ff` merge `02bcef56b`，车道 `lane/update-check-perf` 提交 `9eef34678`；车道分支与工作树已随合流清理；2026-12-24 状态订正——原「待合流」为过期状态）。**读数**：定向 `update.*` 全包 **322 例 0 失败 0 错误 0 跳过**（含新增 `PluginUpdateRunnerCheckPerfTest` 7 例）；最小门禁 `GuardSelfTestCoverageMetaGuardTest` **8/0/0/0**；**反向验证**——撤掉短路 → `PluginUpdateRunnerCheckPerfTest.Gitee已Available时短路…` 与 `MarketplaceUpdateProbeTest.双源合并表` **恰红 2 例**（市场 `2026.12.16` / `2026.12.9` 反超 Gitee），恢复 → 全绿。

---

## 一、根因（带 file:line，调研读数可信）

一次「检查更新」= **2 条串行外网请求**：

1. **Gitee 清单** `update/update.json`（≈0.4–0.9s，约 2.2KB）——`PluginUpdateRunner.check` `:115` `fetch(url)`；
2. **无条件 Marketplace 探测** `plugins.jetbrains.com/api/plugins/33633/updates?size=20`（gzip 195KB，其中 **93% 是不解析的 `notes`**；直连实测 5.6–6.3s）——`PluginUpdateRunner.kt:168` `val release = runCatching { probe() }.getOrNull()`。

感知总时长 ≈ **4.0–7.2s**（对比 2026.12.9 单请求 0.4–0.9s）。

**关键缺陷（探测在版本比较之前无条件执行）**：

- `PluginUpdateRunner.kt:168` 无条件 `probe()`；
- `PluginUpdateRunner.kt:173` 才做 `VersionComparator.compare(release.version, baseline) <= 0` 的比较；
- 本次场景：清单已是 `2026.12.15-beta.1`（`CheckResult.Available`），市场最高才 `2026.12.12` ⇒ `probe` 纯属白跑，且跑了约 6s。

**超时口径两头错**：

| 位置 | 现值 | 问题 |
|---|---|---|
| 清单 `UpdateApi.kt:22-23`（`connectTimeout`/`readTimeout`，`fetchOutcome` 在 `:40-41` 消费） | connect **15s** / read **30s** | 对 2.2KB 无意义，最坏 45s |
| 探测 `MarketplaceUpdateProbe.kt:114,117`（`fetchText` 在 `:298-299` 消费） | connect 3s / read 5s | 5s 只是**每次读空闲超时**，**不封顶总时长**（实测 6.3s 成功、无压缩路径 **20s 未收完**） |

**已排除的噪声改动**：`66a002c9d`（downloadUrl 网关）与 `c31b8ec21`（通道文案）**不产生任何额外请求**（`downloadUrlOf` 纯字符串拼装），不要动它们。

---

## 二、方案（按收益排序）

### #1 短路——**Gitee 优先**语义（最高收益，直接砍掉第二条请求）

用户确认「**检查更新应优先 Gitee**」。语义定案：

| Gitee 清单 `single` | 行为 | 说明 |
|---|---|---|
| `CheckResult.Available` | **短路直接返回**，**不探测市场** | Gitee 已给出高于当前的新版 ⇒ 以 Gitee 为准，展示 Gitee 版本与 Gitee 包地址；砍掉探测 |
| `CheckResult.UpToDate` | **仍探测市场**（交叉核对正式版） | 保住「**正式版已发、清单落后、市场更高**」这一档的双源兜底：内测清单只推 `-beta.N`，正式版在 Marketplace；清单已最新但市场有更高正式版时仍能发现 |
| `CheckResult.Failure` | **不探测市场**（既有口径） | 清单侧失败如实报错，不被市场读数盖掉 |

实现点：`PluginUpdateRunner.check` `:134` 在调 `mergeWithMarketplace` **之前**加 `if (single is CheckResult.Available) return single`。`mergeWithMarketplace` 原有的「`single is Available` ⇒ baseline = 清单版本、市场须严格更高才胜出」逻辑保留（Gitee 优先的合并口径：同版本市场不抢、市场更高才让位；该分支因短路而不再由 `check` 触达，属**防御性保留**）。

> Gitee 优先的展示语义：`single is Available` ⇒ 直接返回 Gitee 版本（不探测）；`mergeWithMarketplace` 的 `<= 0` 比较保证「两源都有且同版本 ⇒ Gitee 胜」，仅 Gitee 不可用/无更新时市场才可能胜出。

### #2 埋点（成功路径此前**零日志**，必须补）

`PluginUpdateRunner.check` 加 `LOG.info` 耗时日志，字段：`gitee ms` / `probe ms` / `probe 结果` / `total ms` / `是否短路` / 各阶段结果摘要。短路路径单独一行、非短路路径合并后一行。用 `System.nanoTime()` 口径（毫秒整数）。

### #3 超时收紧（让最坏不无上界）

1. **清单** `UpdateApi.kt:22-23`：拆出清单专用常量 `MANIFEST_CONNECT_TIMEOUT_MS = 5_000` / `MANIFEST_READ_TIMEOUT_MS = 8_000`（`fetchOutcome` 用）；`download()` 仍用原 `CONNECT 15s`/`READ 30s`（下载 8.9MB 包，不动其超时，避免波及下载链）。
2. **探测** `MarketplaceUpdateProbe`：
   - `READ_TIMEOUT_MS` 5_000 → **3_000**（单次读空闲更快失败）；
   - `fetchText` 加**总预算** `TOTAL_BUDGET_MS = 4_000`：用单线程 `Future.get(4s)` 包住整次 `HttpRequests` 调用（连接 + 全部读取），超时 `cancel(true)` 并返回 null。零持久线程（每次探测 `finally` `shutdownNow`）⇒ 不引入类加载器常驻引用（避开 T-DynUpdate 卸载顾虑）。

### #4 可选——探测分档 `?size=5` → 按需 `?size=20`

`probe` 先打 `size=5`（常见情形 5 条最新里就有可兼容的最高版，payload 约为 `size=20` 的 1/4）；若首页**没有任何可兼容条目**（`channel` 全非空 / `since`/`until` 全不兼容等罕见情形）再补打一次 `size=20` 兜底兼容性。**已核实的不可用手段（勿用）**：`fields=` / `includeNotes=` 服务端忽略、`/updates/latest` 404。

---

## 三、验收判据（可量化）

1. **Gitee Available ⇒ 不探测**：`probe` seam 调用次数 == 0，返回 Gitee 的 `Available`（版本 + 下载地址 + `source=GITEE`）——单测直接断言。
2. **Gitee UpToDate + 市场更高 ⇒ 仍合并**：`probe` 调用次数 == 1，市场胜出返回市场 `Available`（保住双源能力）。
3. **Gitee Failure ⇒ 不探测**：维持既有行为（探针连调都不调）。
4. **超时收紧**：清单 fetch 常量 5s/8s；探测总预算 4s 封顶（read 3s）。
5. **读数日志**：成功路径出现 1 行 `LOG.info`，含 gitee/probe/total ms 与是否短路。
6. 定向测试 0 失败 + 最小门禁（`GuardSelfTestCoverageMetaGuardTest`）0 失败。

---

## 四、测试与反向验证

利用既有 `mpvs.update.probe` seam（`PluginUpdateRunner.check` 的 `probe`/`probeEnabled`/`policy` 函数参数）与 `MarketplaceUpdateProbe.probe(currentBuild, fetch)` 的注入缝。

新增用例（普通测试类 `PluginUpdateRunnerCheckPerfTest`，**命名不含 `Guard` / 非 `*SourceScanTest`** ⇒ 按 2026-12-11 门禁口径 L172：**免登记 `GUARD_CLASSES`、免全量 `testFast`**，跑定向 + 最小门禁）：

- ① **Gitee Available ⇒ 短路**：`probe = { probed++; release }`，清单给 `2026.12.15-beta.1`、当前 `2026.12.14` ⇒ 断言 `probed == 0` 且结果 `Available("2026.12.15-beta.1")`、`source=GITEE`、下载地址为 Gitee 包地址（**不调市场、展示 Gitee 版本**）。
- ② **Gitee UpToDate + 市场更高 ⇒ 仍合并**：清单 `2026.12.12`、当前 `2026.12.13`（清单已最新）⇒ 市场 `2026.12.15` 胜出，`probed == 1` 且结果为市场 `Available`。
- ③ **探测分档（若实施 #4）**：`fetch` 捕获 URL——可兼容首条在 `size=5` 页 ⇒ 只打一次、URL 为 `size=5`；首条全不兼容 ⇒ 补打 `size=20` 且取到兼容最高版。
- ④ **超时常量**：`MarketplaceUpdateProbe` 相关常量与 `UpdateApi` 清单超时口径（若可 internal 暴露则断言；否则以「预算封顶」行为用例覆盖）。

**反向验证**：撤掉 `check` 里的短路分支（`if (single is CheckResult.Available) return single`）⇒ 用例①**恰红**（`probed` 变 1）；恢复 ⇒ 复绿。按 2026-12-11 门禁口径跑：

```
./gradlew test --tests "cn.song.mybatisplus.visualizer.update.PluginUpdateRunnerCheckPerfTest" \
  --tests "cn.song.mybatisplus.visualizer.update.PluginUpdateRunnerTest" \
  --tests "cn.song.mybatisplus.visualizer.update.MarketplaceUpdateProbeTest"
./gradlew test --tests "cn.song.mybatisplus.visualizer.convention.GuardSelfTestCoverageMetaGuardTest"
```

---

## 五、读数口径

- **耗时口径**：`System.nanoTime()` 差值取毫秒整数；`gitee` = `fetch` 调用耗时、`probe` = `probe()` 调用耗时、`total` = `check` 全程。
- **短路判定**：`single is CheckResult.Available` 时 `shortCircuit=true`、`probe=skipped`。
- **对照读数（调研）**：改前 ≈4.0–7.2s（2 条串行外网请求）；改后主场景（清单 Available）≈0.4–0.9s（仅 1 条 Gitee 请求）。
- **反向验证读数**：撤短路后用例①红（`probed` 计数 0→1）。

---

## 六、明确不做 / 风险与回滚

- **不动** `UpdateApi.download` 超时（下载链 8.9MB 包，保持 15s/30s）。
- **不动** `downloadUrlOf`（网关 URL）与通道文案（`66a002c9d` / `c31b8ec21`）。
- **不动** `update/update.json`、`update/plugins.xml`、发行说明、CHANGELOG。
- **不动** `MergeWithMarketplace` 的 `custom` 档零请求、`probeEnabled` 关档零请求、失败不覆盖清单失败等既有口径。
- **风险 1**：短路过宽会伤「正式版已发、清单落后、市场更高」兜底。缓解：**只**在 `single is Available` 短路，`UpToDate` 仍探测（用例②红线）。
- **风险 2**：探测分档（#4）首页漏掉兼容条目。缓解：无兼容条目时补打 `size=20` 兜底 + 用例③两分支。
- **风险 3**：总预算线程触及动态卸载类加载器。缓解：每次探测新建线程、`finally` `shutdownNow`，无持久常驻线程。
- **回滚**：改动收敛在 `PluginUpdateRunner.kt` / `UpdateApi.kt` / `MarketplaceUpdateProbe.kt` + 新增测试类，单提交可整体 revert。

---

## 七、执行序

1. 立项本册 + 索引登记行。
2. 车道 `lane/update-check-perf`：§二 #1/#2/#3（+#4）+ §四测试。
3. 定向 + 最小门禁读数；反向验证（撤短路 → 用例①红 → 恢复 → 绿）。
4. 本地提交（含索引登记 + 本册状态回填）；**不 push、不 merge**，合流交主控。
