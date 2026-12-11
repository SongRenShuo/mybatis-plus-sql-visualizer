package cn.song.mybatisplus.visualizer.update

/*
 * 测试替身：2026.2 全线的来源工厂**文件门面**（真机 `PluginUpdateSourceServiceImplKt`，
 * 方法 `public static createRepository(String): PluginUpdateSourceId`，access_flags `0x0019`）。
 *
 * 为什么单独一个文件：Kotlin 顶层函数在字节码里就是「文件门面类 + public static 方法」，
 * 与平台形态逐字同形；门面类名由**文件名**决定（本文件 → `FakeModernSourceFacadeKt`），
 * 被测代码正是按 FQN + 名字 + 形参类型反射命中的。
 *
 * **必须与真门面同构**：真门面有**两个** arity=1 的 `createRepository` 重载（`String` 与
 * `PluginUiModel`，262.11879.100 实测），这里也放两个——只放一个的话，「按名字 + 参数个数取
 * firstOrNull」这种写法在测试里恒绿，在真机上会随机绑错重载。
 *
 * 造出来的来源对象按 host 自报 `isMarketplace()`（2026.2 全线 / 2026.3 的 `PluginUpdateSourceId`
 * 都有 `getHost()` 与 `isMarketplace()`），因此新形态的 marketplace 语义走的是平台口径而不是字符串比。
 */

/**
 * 真门面上的**第二个** `createRepository` 重载（`PluginUiModel` 形参，262.11879.100 实测
 * `createRepository(Lcom/intellij/ide/plugins/newui/PluginUiModel;)`）。
 *
 * 故意排在 String 版**前面**且调用即抛：被测代码若退回「名字 + 参数个数」取 `firstOrNull`，
 * 就会绑到这个重载并在 `invoke(null, host)` 时抛 `argument type mismatch` —— 让守卫用例稳定变红，
 * 而不是依赖 `Class.getMethods()` 的偶然顺序。
 */
class FakePluginUiModel(val name: String)

@Suppress("UNUSED_PARAMETER")
fun createRepository(model: FakePluginUiModel): FakePluginUpdateSourceId =
    throw IllegalStateException("绑错重载：createRepository 必须选 String 形参那个")

fun createRepository(host: String): FakePluginUpdateSourceId = FakePluginUpdateSourceId(
    host = host,
    marketplace = PluginUpdateSourceSync.sameHost(host, PluginUpdateSourceSync.MARKETPLACE_HOST),
)
