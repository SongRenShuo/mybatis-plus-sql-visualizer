---
name: reference-intellij-renderer-fragment-tag-hit-test
description: 列表单元渲染器里的「可点击文本片段」命中判定法——SimpleColoredComponent.append(text, attrs,
  tag) + getFragmentTagAt(x)，共享渲染器须按被点行重渲染一次，tag 要随裁剪保留
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_a383805c-722d-4353-8ff2-a7e7a0f56f84
---

# 渲染器内文本片段的点击命中（IntelliJ 平台）

场景：JBList 的行由自绘 `ListCellRenderer` 画成多段彩色文本（元信息行里的徽章），需要「点徽章」而不是「点整行」触发动作。

**做法（D235 实测落地形态）**：

1. **打标**：渲染时给目标片段挂 tag —— `SimpleColoredComponent.append(text, attributes, tag)`（tag 是 `Any?`，
   本仓用字符串常量 `NPLUS_ONE_BADGE_TAG`）。片段模型 `SqlTextFragment` 要带 `tag` 字段并一路透传，
   **裁剪函数必须保留 tag**（被裁短的徽章仍要能命中——tag 是片段身份，与文本长度无关）。
2. **命中**：`header.getFragmentTagAt(xInComponent)` 返回该 x 处的片段 tag。
3. **坐标换算**：`yInCell = point.y - cellBounds.y`；先用「元信息行首选高 + 几 px 容差」限制纵向带
   （SQL 区点击让给既有单击预览职责）；`xInHeader = point.x - cellBounds.x - insets.left - 左侧色条宽`。
4. **共享渲染器只持有最后渲染的那一行** —— 命中判定前必须对被点条目**重新调一次
   `getListCellRendererComponent(list, entry, index, selected, false)`** 再读 `getFragmentTagAt`，
   否则读到的是别的行的片段布局。
5. `append(String, SimpleTextAttributes, Object)` 与 `getFragmentTagAt(int)` 在 ideaIU 2024.3.7.1
   编译基线（243）均存在（javap 实证）；平台没有现成的「片段点击」封装，这是最薄的等价实现。

**反例（计划册曾写错的前提）**：以为徽章画在左侧 rail 上是独立矩形、可以按矩形判命中——实际是
元信息行里的文本片段，rail 只有色条。多锚点类前提动手前先用渲染代码证伪。

相关：[[project-pending-plans]]
