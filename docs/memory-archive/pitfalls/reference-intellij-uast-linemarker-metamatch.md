---
name: reference-intellij-uast-linemarker-metamatch
description: 平台 `language="UAST"` 的 lineMarkerProvider 会投递给 Java/Kotlin 文件——UAST 是 MetaLanguage（com.intellij.uast.UastMetaLanguage），LanguageExtension 会把 meta key 并入 base language 的收集集合；推翻「UAST 死注册、对方 Java 侧不渲染」的旧结论
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_7933450a-6d57-4756-a185-caac0d14c652
---

2026-11-24 反编译 IU-263.7307.200 实证。装置：IDEA 自带 `plugins/java-decompiler/lib/java-decompiler.jar`（不是 `-engine.jar`，入口 `org.jetbrains.java.decompiler.main.decompiler.ConsoleDecompiler`），用 `.../IntelliJ IDEA/jbr/bin/java` 跑；先 `unzip` 出目标 class 到临时目录再整目录反编译。

投递链（四层，最后一层是易漏的关键）：

1. `LineMarkersPass.doCollectMarkers`（`lib/intellij.platform.lang.impl.jar`）按**文件视图语言**取 provider：`for (Language language : viewProvider.getLanguages()) { providers = getMarkerProviders(language, project); }`。
2. `SingleRootFileViewProvider.getLanguages()`（`lib/intellij.platform.core.impl.jar`）返回 `Collections.singleton(getBaseLanguage())`——Java 文件只有 `[JAVA]`。
3. `LanguageExtension.allForLanguageOrAny(JAVA)` 沿 `getBaseLanguage()` 链收集 + `Language.ANY`。
4. **但 `LanguageExtension.buildExtensions(stringKey, JAVA)` 先看 `LanguageUtil.matchingMetaLanguages(JAVA)`；非空时把 meta language 的 key 并入收集键集合**。`com.intellij.uast.UastMetaLanguage`（`plugins/java/lib/modules/intellij.java.analysis.jar`）就是这样的 MetaLanguage：

```java
public final class UastMetaLanguage extends MetaLanguage {
   public static final UastMetaLanguage INSTANCE = new UastMetaLanguage();
   private UastMetaLanguage() { super("UAST"); }
   public boolean matchesLanguage(Language l) { return getUastMetaLanguages().contains(l); }
   public static final class Provider implements MetaLanguageProvider { ... }
}
```

⇒ `language="UAST"` 的 provider **会被 Java/Kotlin 文件的 LineMarkersPass 调用**。插件里把「UAST」当「Java+Kotlin 通吃的 line marker」写是有效的；MPJ 的 `view.A`（接口方法→XML）确实在画。

教训：判「对方某侧是否投递」不能停在 `allForLanguageOrAny` 的 base 链与「lib 里有没有 UastLineMarker*」——必须再查 `LanguageUtil.matchingMetaLanguages` 与是否存在对应 `MetaLanguage` 子类（jar 名与类名都不含 "Language" 前缀，容易漏）。

诊断两行：`python -I` 用 `zipfile` 扫 `lib/` 与 `plugins/*/lib/modules` 找 `MetaLanguage` 子类；`javap -p -c -cp <jar> com.intellij.uast.UastMetaLanguage` 看构造器 ID。

## 243 测试基座的非 GUI 复现（2026-11-24 子代理实测，6/6 绿）

- `LineMarkersPass.getMarkerProviders(JavaLanguage.INSTANCE, project)` 返回集合含注册在 UAST 键的 bean；`XMLLanguage` 集合不含（把注册键改成 ANY 后 XML 侧也出现 → 证明是 meta 匹配而非 ANY）。
- `myFixture.doHighlighting()` 会真实调用 UAST provider（计数器 > 0）。
- `LineMarkersPass.queryLineMarkers(PsiFile, Document)` **不能**在 light fixture 直调：内部要求 `DaemonProgressIndicator` 且 indicator 内已有 HighlightingSession（`GlobalInspectionContextBase.assertUnderDaemonProgress`），否则 `IllegalStateException`；改用「provider 集合 + doHighlighting + 按 `queryProviders` 同形手工分发」。
- 243 测试基座已加载本插件 `plugin.xml`（`plugins-test/mybatis-plus-sql-visualizer`）；再程序化注册我方 provider 会让同一行出现两枚我方图标（首轮读数 own=2 的假象）。
- 复现测试类 `MapperNavCoexistUastReproTest`（6 例）在仓内留役。

关联 [[reference-mpj-linemarker-providers-20261124]]、[[pitfall-yield-gate-plugin-level-vacuum]]、[[project-mapper-nav-yield-by-side-20261124]]。

## 2026-11-25 更正：投递机制存在 ≠ 对方一定产出

- 上面的 MetaLanguage 链与 243 测试复现仍然成立（UAST 键的 bean 会被 `getMarkerProviders(JAVA)` 拿到）。
- **但 2026.3 真机实测 MPJ（3.6.8~3.7.1，`view.A`）Java 侧始终不出图标**，XML 侧正常。用户 IDE 里 Java 方法行只有本插件 1 枚（不是 2 枚）。
- 判「让位后该行会不会空」不能只靠「注册 + 投递机制」推断，必须真机看：注册可能因 provider 内部条件（`E.a.a(...)` 查它自己的索引/Profile）而不产出。
- 结论口径：「UAST 注册会被投递」与「该 provider 实际产出 marker」是两件事，分开记。见 [[reference-mybatis-nav-peer-plugins-matrix-20261125]]。