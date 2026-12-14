---
name: pitfall-marketplace-desc-table-valign-strip
description: 插件描述区并排二维码「一大一小」的真身是右码整体下移 7px——`valign`/`align` 都被平台白名单剥掉、默认 middle 让两列各自垂直居中，而两列说明文字行数不同；且 `td width` 在 IDE 侧跨 JDK 行为分裂（JBR25 生效、JDK8 把右码挤出可视区），不可再依赖。修法＝表格只放图片、说明文字移到表格外
metadata:
  node_type: memory
  type: project
  originSessionId: sess_ca57b2f5-386d-4362-a5cf-c29c14337b20
---

# 插件描述区表格的垂直对齐只能靠「内容等高」，属性一个都留不住（2026-11-27 实测，D263）

## 症状与误判

用户报「两张二维码还是没对齐，上次修复了一版没生效」，截图看着像「一大一小」。
对截图做纯码带（`y=447..614`）列投影实测：

| | 宽度 | 高度 | 起点 y |
|---|---|---|---|
| 左（微信绿码） | 178 | 175 | **440** |
| 右（交流群黑码） | 179 | 173 | **447** |

**宽度本来就相等**（差 1px 是源图内容 bbox 取整），`<td width="200">` 也确实生效
（两列起点间距实测 206px ≈ 200 + 边框）。真正的问题是**右码整体下移 7px**。
「一大一小」是错位叠加视觉密度差（绿码点阵稀疏、黑码几乎满格）造成的错觉。

## 根因链

```
<td width="200" align="center" valign="top">   本地 plugin.xml 写法
        ↓ 平台白名单剥离（jsoup Safelist.relaxed：td 只允许 abbr/axis/colspan/rowspan/width）
<td width="200">                                线上 API 实际返回值（curl 核实）
        ↓ align/valign 全没了，默认 vertical-align: middle
两列内容高度不同：左列说明 3 行、右列 2 行
        ↓ 内容少的那列整体向下居中
右码起点下移 7px
```

上一轮（20261103）只补了 `td width`——那是**水平轴**的修法，垂直轴从头到尾没被触及。
「修复失效」不是回归，是修了另一个轴。归档档见 [[pitfall-marketplace-description-css-overrides-img-width]]。

## 连带事实：`td width` 在 IDE 侧跨 JDK 行为分裂

IDE 插件页（Settings → Plugins → 概览）与 Marketplace 网页是两套渲染器。用 Swing
`JEditorPane + HTMLEditorKit` 复现同一份线上 description：

| 运行时 | `<td width="200">` 下 |
|---|---|
| JBR 25（IDE 2026.2 自带，`OpenJDK 25.0.4.1`） | 两列等宽 177/179，右码下移 6px —— 与用户截图吻合 |
| JDK 8（`D:/HuanJing/Java/jdk1.8.0_181`） | **右码被整个挤出可视区**，只剩文字 |

⇒ 布局不能再依赖 `td width`：它在其中一档是隐患。

## 修法：表格只放图片，说明文字移到表格外

```html
<table><tr>
  <td><img src="…/wechat-qr.jpg" width="180" height="180" alt="作者微信二维码"></td>
  <td><img src="…/group-qr.jpg"  width="180" height="180" alt="交流群二维码"></td>
</tr></table>
<p><b>作者微信</b>：扫码添加…</p>
<p><b>交流群</b>：扫码加入…</p>
```

两列内容都只有一张同样高的图 ⇒ 行高相同 ⇒ 天然顶对齐；宽度也只由图片唯一决定。
Swing 侧（td 里只有 img(180×180)）与浏览器侧（`img{width:100%}` 与固有宽 220 循环依赖，
浏览器取 220）都得到两列相等。**不再依赖 `td width` / `align` / `valign` 任何一个**。
JBR 25 实测通过（两码顶边 y 相同、宽度相同）。

## 复现装置（Swing 渲染描述并像素量测）

`JEditorPane + HTMLEditorKit` → `pane.paint(g)` 到 `BufferedImage` → PNG → PIL 量测。三个必踩点：

1. **必须先预加载图片**：Swing 默认 `AsyncImage` 取图，不等加载完就 paint 只会得到空图
   （绿码像素只剩零星几百个）。正解＝对 HTML 里每个 `<img src>` 先
   `Toolkit.getDefaultToolkit().getImage(url)` + `MediaTracker.waitForAll()` 预热同一 URL 的缓存。
2. **`View.layout(int,int,int,int)` 不存在**（JDK8/JBR25 皆无），别想着直接调布局；
   走 `pane.setSize()` + `pane.paint()` 这条路。
3. 描述里的图片 URL 换成本地 `file:///` 更稳（绕开网络与代理）。
   装置落在 `.local/probe/`（gitignored），不进版本控制。

## 守卫与验收

既有守卫「二维码卡片两列须显式等宽」断言两个 `<td>` 都有 `width` 且与 `<img width>` 一致——
新结构 td 不再有 width，**不改这条必红**。改写方向：断言两个 `<img>` 的 width/height 显式且相等、
`<td>` 内**不得再出现说明文字**（这是本次根因的定点回归）、描述里不出现 `align`/`valign`。
反向验证三形态各须恰 1 红：去掉 `img height`、两图尺寸改不等、把文字塞回 td。

关联 [[reference-marketplace-api-quirks]]、[[pitfall-marketplace-description-css-overrides-img-width]]。
