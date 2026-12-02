---
name: reference-mapper-jump-icons-identical-to-mpj
description: 本插件 Mapper 跳转图标与 MyBatisCodeHelperPro 用的是同一套图形（我方 mapperMethod.svg ≡ MPJ icon/mybatis_java.svg、mapperStatement.svg ≡ mybatis_xml.svg），导致共存时用户无法按外观分辨来源——让位/不让位都会被误读成「重复」或「对方没渲染」
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_7933450a-6d57-4756-a185-caac0d14c652
---

2026-11-24 实测（MPJ 3.7.0+2321 包内 `icon/` vs 仓内 `src/main/resources/icons/toolbar/`）：

| 图标 | path 数 | 颜色 | 说明 |
|---|---|---|---|
| 我方 `mapperMethod.svg` | 11 | `#D40000` / `#1A1A1A` / `#FFFFFF` | Java 侧 |
| MPJ `icon/mybatis_java.svg` | 11 | 同上 | Java 侧 |
| 我方 `mapperStatement.svg` | 11 | `#00CBCC` | XML 侧 |
| MPJ `icon/mybatis_xml.svg` | 11 | 同上 | XML 侧 |

图形路径序列一致，只差 SVG 包裹头注释（长度 7521 vs 7559）。MPJ 的图标由 `com.ccnode.codegenerator.ah.r.b()` 取 `s.a` 的默认档 `("default", "/icon/mybatis_java.svg", "/icon/mybatis_xml.svg")` 再 `IconLoader.findIcon` 加载。

影响（血泪点）：两枚同款图标并排时，用户会读成「我方重复绘制」；让位后剩的那枚是对方的，用户会读成「我方图标没渲染 / 让位没生效」。判来源只能靠 tooltip（我方 `跳转到 Mapper XML 语句`、对方 `navigation to mapper class/method`）或临时禁用一方。

修法方向：给我方 Java/XML 图标加可辨角标（右下角小青方块最优，16px 下清楚且不压主体；右上角圆点压鸟头、整体细环在 16px 下不可见），详见 [[reference-gutter-icon-16px-badge-preview]]。

关联 [[reference-mpj-linemarker-providers-20261124]]、[[pitfall-yield-gate-plugin-level-vacuum]]。