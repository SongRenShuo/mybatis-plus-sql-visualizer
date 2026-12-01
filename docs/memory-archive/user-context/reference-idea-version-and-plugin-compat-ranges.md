---
name: reference-idea-version-and-plugin-compat-ranges
description: IDE build 前缀映射（243=2024.3…263=2026.3）、查「当前正式版/EAP」的官方 releases
  接口，以及 2026-11-27 实查的八家 MyBatis 系插件兼容区间表与「两种错配」判读——区间是必要条件非充分条件（区间内仍可
  NoClassDefFoundError）、Versions 标签退版是可行路径；写兼容性内容前必须重采，别沿用旧稿数字
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_874d65ba-ca9a-4d5c-bdfa-f0337a0210bc
---

# IDE 版本与插件兼容区间（2026-11-27 实测）

## 一、build 前缀 ↔ IDE 版本

前两位年份、第三位大版本：`243`=2024.3，`251/252/253`=2025.1/2/3，`261/262`=2026.1/2，`263`=2026.3。

## 二、查「当前正式版是哪一版」（写内容前必做）

```
https://data.services.jetbrains.com/products/releases?code=IIU&latest=true&type=release
https://data.services.jetbrains.com/products/releases?code=IIU&latest=true&type=eap
```

2026-11-27 读数：**2026.3.0.1 / 263.7307.353 / 2026-11-24 已是正式版**；EAP 是 2026.3.1 / 263.8311.30。

**教训**：旧稿把「263 当前为 EAP，正式版预计 11 月」写进了前提，整篇立论（老版本用户没地方去）因此是单边的；实测 11-24 已 GA，真正的结构是「版本两端同时错配」。凡涉及 IDE 版本状态，先打这个接口再落笔。

## 三、区间怎么读

`since-build` / `until-build` 两个字段；**空 `until` = 无上限**。取数走 `/api/plugins/{id}/updates?size=N`（见 [[reference-marketplace-api-quirks]]）。

## 四、八家实查（2026-11-27，全部来自 updates 端点）

| 插件 | 最新版本（发布日） | 区间 | 累计下载 | 2026.3 | 2024.3~2025.x |
|---|---|---|---|---|---|
| MyBatisX 10119 | 1.7.9（11-18） | 251–263 | 566 万 | 能 | 2025.1 起能 |
| MyBatis Log Free 17898 | 1.3.1（07-27） | 262+ | 55.9 万 | 能 | 不能 |
| MybatisLogFormat 14292 | 2.4.8（07-19） | 233–262 | 18.5 万 | 不能 | 能 |
| MyBatis Log Ultra 26550 | 4.0.20（05-25） | 222–263 | 4,952 | 能 | 能（4.0.20 后停更） |
| Mybatis-Flex-Helper 22165 | 1.8（04-11） | 261–262 | 1.8 万 | 不能 | 不能（只剩 2026.1/2026.2） |
| Jtools-Mybatis-Log 26195 | 1.1.3（09-24） | 171–265 | 1,318 | 能 | 能（区间最宽） |
| MybatisLogFree fork 33100 | 2.0.6（09-17） | 251+ | 390 | 能 | 2025.1 起能 |
| 本插件 33633 | 2026.11.27（11-27） | 243 无上限 | 1,394 | 能 | 能 |

## 五、两种错配（写这类内容的骨架）

- **上限停在旧版**：MybatisLogFormat 262、Mybatis-Flex-Helper 261–262 → 2026.3 装不上。
- **下限抬到新版**：MyBatis Log Free 262+ → 2026.1 及以下全装不上。
- 结论：同一个生态里两种错配同时存在，「哪个插件好用」离开 IDE 版本没有意义。

## 六、区间是必要条件，不是充分条件

2026-09-09 一条 5★ 评论（MybatisLogFormat）：在 `IU-262.10315.125` 上抛 `java.lang.NoClassDefFoundError: org/apache/commons/collections/CollectionUtils`——区间写着支持 262，跑起来仍类加载失败。跨大版本时类被移除、包改名、可选依赖不再打包，都会让「区间内」变成「装得上但用不了」。

## 七、退版是可行路径（Versions 标签）

- MyBatis Log Free 1.3.0（2022-03，since 183）在 2024.3 上照样能装。
- MybatisLogFormat 2.4.8 上限 262 → 退 2.4.7（上限 261）或 2.4.6（上限 253）。

代价是功能冻结、后续修复拿不到，只适合过渡。

## 八、本插件口径

33633，`since 243` / `until` 空，2026.11.27 已在架（1,394 下载）；每次发行在 243/253/262 三目标跑 verifyGate。

关联：[[reference-marketplace-api-quirks]]、[[reference-supported-orm-matrix]]、[[reference-mybatis-nav-peer-plugins-matrix-20261125]]、[[project-competitive-r45-chp-threat-shift-20261126]]
