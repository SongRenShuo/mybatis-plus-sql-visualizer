---
name: project-capture-coverage-25-20261118
description: 增强捕获方言护栏 14→25 与虚谷/崖山接线（2026-11-18 已提交推双仓），含字节层实证的两处形态修正与两族认领
metadata:
  node_type: memory
  type: project
  originSessionId: sess_77c4d0ef-5171-4662-a185-3b0b523b7768
---

route 方言 15→25 后，`DialectCaptureCoverageTest` 的方言对账表仍写死 **14 项、自检下限 `>= 14`**，新方言全在护栏之外——正是该守卫自己要防的「方言可选、角标可见、增强捕获一条不出」。顺带发现 **GoldenDB 也没进这张表**。

## 已落地（2026-11-18，提交 `19b88f8e2` / `d7bad91f7`，已推双仓）

- 对账表 14 → **25**，自检下限同步 25。
- 走既有驱动 6 族无需新增登记：TiDB / PolarDB-X / PolarDB（`com.mysql.`）、GBase 8c（`org.postgresql.`+`org.opengauss.`）、UXDB / AntDB（`org.postgresql.`）。
- **新接线 2 族**（`DriverRegistry` + `WeaveSpecs` 两面 + agent 测试 classpath + `verification-metadata.xml` 的 sha256 登记）：
  - 虚谷 XuGu（xugu-jdbc 12.3.9）：`com.xugu.cloudjdbc.{Statement, PreparedStatement}` 语句面 + `Connection` prepare 面；驱动 `com.xugu.cloudjdbc.Driver`。
  - 崖山 YashanDB（yashandb-jdbc 1.10.7）：`YasStatement`/`YasConnection` 是**接口**，织入点是 `StatementImpl` / `PreparedStatementImpl` / `ConnectionImpl`；照接口名登记会零命中。
- **两族无公开驱动**：GBase 8a（`com.gbase.`）、神通 Oscar（`com.oscar.`）的 maven-metadata 在 Central 均 404 ⇒ 写 `VENDOR_NOT_COVERED` 认领，注明 GBase 8a 真机腿与常见用法走 MariaDB Connector/J（`org.mariadb.` 已覆盖）。

## 字节层实证逼出来的两处形态修正

1. **XuGu `CallableStatement` 没有自有 execute 族**（继承 `PreparedStatement`）⇒ 单列只会 zero-hit（报「登记了却零命中」）。同理 `YasCallableStatement` 也没有。
2. **YashanDB `StatementImpl.addBatch(String)` 出口发 `chop_frame`**，全套形态会让织入产物 `VerifyError: Bad local variable type` ⇒ 改用**不含 ADD_BATCH/CLEAR_BATCH** 的形态（与达梦同族限制，代价＝批文本不累积，如实登记）。

## 读数

agent 全量 **51 类 / 301 例 / 0 失败**；反向探针整族摘掉 `com.xugu.` 前缀 → 护栏恰红，还原转绿（只改类名保留前缀仍绿——守卫按前缀判，见 [[project-route-tsaf10-fork]]）。

真机侧同批结论：新增方言矩阵 4 腿全 PASS（TiDB 262 词 45s / GBase 8a 262 词 47s / XuGu 262 词 916s / GBase 8c 以 openGauss 5.0.0 代理 86 词 9s）；既有 12 方言回归 12 过 1 跳过（`opengauss_official_nocreate` 无 public 建表权限，在册豁免）。
