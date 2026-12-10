package cn.song.mybatisplus.visualizer.update

/**
 * 测试替身：2026.2 全线的来源工厂**文件门面**（真机 `PluginUpdateSourceServiceImplKt`，
 * 方法 `public static createRepository(String): PluginUpdateSourceId`，access_flags `0x0019`）。
 *
 * 为什么单独一个文件：Kotlin 顶层函数在字节码里就是「文件门面类 + public static 方法」，
 * 与平台形态逐字同形；门面类名由**文件名**决定（本文件 → `FakeModernSourceFacadeKt`），
 * 被测代码正是按 FQN + 名字 + 参数个数反射命中的。
 *
 * 造出来的来源对象按 host 自报 `isMarketplace()`（2026.2 全线 / 2026.3 的 `PluginUpdateSourceId`
 * 都有 `getHost()` 与 `isMarketplace()`），因此新形态的 marketplace 语义走的是平台口径而不是字符串比。
 */
fun createRepository(host: String): FakePluginUpdateSourceId = FakePluginUpdateSourceId(
    host = host,
    marketplace = PluginUpdateSourceSync.sameHost(host, PluginUpdateSourceSync.MARKETPLACE_HOST),
)
