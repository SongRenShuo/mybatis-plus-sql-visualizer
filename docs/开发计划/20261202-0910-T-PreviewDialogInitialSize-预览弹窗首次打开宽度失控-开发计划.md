# T-PreviewDialogInitialSize —— 预览弹窗首次打开宽度失控（`initialSize()` 成了死代码）

- 任务编号：T-PreviewDialogInitialSize
- 立项时间：2026-12-02 09:10
- 触发：用户 2026-12-02 09:0x 报「为什么首次打开预览面板这么宽」，附两张截图：弹窗横向铺满、**右侧「执行计划/刷新/更多」一排按钮被屏幕边缘裁掉**，meta 行的「未绑定数据源（…」也被截断
- 关联：T-M14-01~06（弹窗自适应，`894563511`）、T-DialogPasteReparse（`4504bc0d8`，本次回归的引入点）

---

## 一、取证

1. `initialSize()` **定义了但全仓没有调用点**：

```bash
grep -n "initialSize" src/main/kotlin/cn/song/mybatisplus/visualizer/ui/SqlPreviewDialog.kt
# 391:        internal fun initialSize(screenWidth: Int = screenWidthOf(), ...): Dimension   ← 只有定义
```

2. `git log -S"initialSize"` 给出引入与删除两笔：

| 提交 | 动作 |
|---|---|
| `894563511`（T-M14-01~06 弹窗自适应） | **新增** `val size = initialSize()` + `setSize(size.width, size.height)` |
| `4504bc0d8`（T-DialogPasteReparse） | **删掉这两行**，替换成 `if (autoParseOnPaste) armPasteReparse()` |

`4504bc0d8` 的 diff 原文（`SqlPreviewDialog.kt`）：

```diff
         // 弹窗默认尺寸（按屏幕比例自适应；环境异常兜底）
-        val size = initialSize()
-        setSize(size.width, size.height)
+        // 字体/尺寸兜底后进入「贴入即识别」待命（必须在 showResult 之后：面板编辑器此时才就位
+        if (autoParseOnPaste) armPasteReparse()
```

注释「弹窗默认尺寸（按屏幕比例自适应）」**留在原地**，实现没了——注释与代码不符，所以后续读代码的人看不出这里少了两行。

## 二、根因

`DialogWrapper` 在没有任何 `setSize` 时按**内容首选尺寸** pack。本弹窗内容的首选宽度由两处撑大：

- meta 行（`方言: MySQL… 调用栈: org.mybatis.spring.SqlSessionTemplate$SqlSessionInterceptor#invoke:425<-…` 这一长串）；
- 工具栏一排按钮（压缩 / 格式化 / 关键字换行 / 竖向排列 / 执行计划 / 刷新 / 更多）。

⇒ 首次打开 = 按内容 pack = 宽度可能超过屏幕 → 居中后**右侧被裁**（截图里按钮被切掉正是这个形态）。

而 `getDimensionServiceKey()` 非空（`cn.song.mybatisplus.visualizer.SqlPreviewDialog`）⇒ 平台用 `DimensionService` 记住用户拉伸后的尺寸，**第二次起就用记忆值**——这正是「只有首次打开这么宽」的原因。

## 三、方案

### S1 恢复尺寸应用（一行级修复）

在 `init` 里、`armPasteReparse()` 之前补回：

```kotlin
        // 弹窗默认尺寸（按屏幕比例自适应；环境异常兜底）
        val size = initialSize()
        setSize(size.width, size.height)
```

顺序要求：必须在 `init()`（DialogWrapper 初始化）之后、`armPasteReparse()` 之前——与原实现同序，避免又被动过。

### S2 回归守卫（防止再次被顺手删掉）

新增 `src/test/kotlin/.../ui/SqlPreviewDialogSizeGuardTest.kt`（源码扫描型）：

- `SqlPreviewDialog.kt` 里 `initialSize(` 的出现次数 **≥ 2**（1 处定义 + 至少 1 处调用）；
- 且存在 `setSize(` 且其参数来自 `initialSize()` 的返回值（同一函数体内两者共存即可，别写脆的正则）；
- 失败信息写明「`initialSize()` 是纯函数，删掉调用点会退回按内容 pack，首次打开会超屏」。

### S3 反向验证

把补回的 `setSize(size.width, size.height)` 删掉 → `SqlPreviewDialogSizeGuardTest` 必红；读数入计划册 §五。

### S4 账

`CHANGELOG.md` `[Unreleased]` → `Fixed` 一条（带哈希）；计划册实施记录 + 索引状态。

## 四、待验证前提

- **P-1（不阻塞本次）**：`screenWidthOf()` 用 `Toolkit.getDefaultToolkit().screenSize`。HiDPI（125%/150%）下该值可能是**物理**像素而 Swing 坐标是**逻辑**像素，会让 62% 被放大。本次只恢复调用、不改取值口径；若用户机器是缩放屏且恢复后仍偏宽，再改用 `JBUIScale.screenWidth()`（平台逻辑像素口径）并补单测。
- **P-2**：`MIN_WIDTH/MIN_HEIGHT = 640/420` 与 `initialSize` 的夹取区间不冲突（`fitWithin` 已有下限 900×600）。

## 五、验收判据

1. **首次打开**（清掉 `DimensionService` 里 `cn.song.mybatisplus.visualizer.SqlPreviewDialog` 的条目，或全新配置）：弹窗尺寸 ≈ 屏幕 62% × 65%，**不超屏**，右侧按钮完整可见。
2. **二次打开**：沿用用户上次拉伸后的尺寸（记忆语义不变）。
3. 守卫：`SqlPreviewDialogSizeGuardTest` 绿；反向删 `setSize` 必红。
4. 不回归：既有 `SqlPreviewDialog*` 相关定向用例全绿。

## 六、不做 / 边界

- 不改 62%/65% 的比例常量（那是 T-M14 拍板的设计值），只把调用接回去。
- 不动 `DimensionService` 记忆语义。
- 不顺手改 HiDPI 取值口径（P-1 单列，等实测反馈）。

## 七、实施记录（待填）
