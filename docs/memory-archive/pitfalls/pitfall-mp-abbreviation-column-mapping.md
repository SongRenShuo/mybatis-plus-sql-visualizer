---
name: pitfall-mp-abbreviation-column-mapping
description: MyBatis-Plus 默认命名策略把连续大写缩写逐字符拆开（orderID → order_i_d，与 MP 官方默认一致），字段名含 ID/URL/JSON 等缩写时必须显式 @TableField，否则查不出数据
metadata:
  node_type: memory
  type: project
  originSessionId: sess_fd128d0e-d320-4865-9871-208872610cd6
---

MyBatis-Plus 的 `toSnakeCase` 是**逐字符**处理：非首位大写字母前一律插 `_` 再全小写。于是 `orderID` → `order_i_d`、`repoID` → `repo_i_d`、`assetURL` → `asset_u_r_l`、`pkgJSON` → `pkg_j_s_o_n`——**这不是 bug，MP 官方默认策略就是这个行为**，所以「本机能跑」反过来说明有人显式写了注解，别拿它当「默认策略能用」的证据。

**Why**：这类映射错误的症状是「查不出数据 / 字段恒为 null」，而编译、启动、单测（用内存夹具直接 setter/getter）全都绿——纯 ORM 映射层的静默错，门禁发现不了。命名带缩写的实体在真实业务里很常见（repo/asset/pkg/api 类领域词几乎必带）。

**How to apply**：
- 建实体时凡字段名含 `ID`/`URL`/`JSON`/`API`/`SQL` 等连续大写缩写，**一律显式 `@TableField("真实列名")`**，不依赖默认策略。
- 批量建完实体后加一条反射比对用例：扫 `@TableName` 标注的类，按注解（缺省则按默认策略）算出列名，与实际建表 DDL 的列集合做差集，差集非空即红。这条用例同时守住「实体与迁移脚本漂移」。
- 反向自查：`grep -rE "[a-z](ID|URL|JSON|API|SQL)\b" server/src/main/java/**/entity/`，命中处逐个确认有没有 `@TableField`。
- 出处：从插件仓移植（`openget/docs/经验总结/插件仓移植/仅取片段-通用失败模式.md` §1，源 = sql-visualizer `project-db-schema-calibration.md`）。

相关：[[project-openget-multiclient]]。
