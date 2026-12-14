package cn.song.mybatisplus.visualizer.update;

/*
 * 测试替身：2026.2 全线的来源工厂<b>文件门面</b>（真机 {@code PluginUpdateSourceServiceImplKt}，
 * 方法 {@code public static createRepository(String): PluginUpdateSourceId}，access_flags {@code 0x0019}）。
 *
 * <p>为什么单独一个文件：Kotlin 顶层函数在字节码里就是「文件门面类 + public static 方法」，
 * 与平台形态逐字同形；门面类名由<b>文件名</b>决定（本文件 → {@code FakeModernSourceFacadeKt}），
 * 被测代码正是按 FQN + 名字 + 形参类型反射命中的。Java 端口保持同一文件名（.java 编译出的
 * 类名 {@code FakeModernSourceFacadeKt} 不变），反射 FQN 契约不漂移。</p>
 *
 * <p><b>必须与真门面同构</b>：真门面有<b>两个</b> arity=1 的 {@code createRepository} 重载（{@code String} 与
 * {@code PluginUiModel}，262.11879.100 实测），这里也放两个——只放一个的话，「按名字 + 参数个数取
 * firstOrNull」这种写法在测试里恒绿，在真机上会随机绑错重载。</p>
 *
 * <p>造出来的来源对象按 host 自报 {@code isMarketplace()}（2026.2 全线 / 2026.3 的 {@code PluginUpdateSourceId}
 * 都有 {@code getHost()} 与 {@code isMarketplace()}），因此新形态的 marketplace 语义走的是平台口径而不是字符串比。</p>
 */
public final class FakeModernSourceFacadeKt {

    private FakeModernSourceFacadeKt() {
    }

    /**
     * 真门面上的<b>第二个</b> {@code createRepository} 重载（{@code PluginUiModel} 形参，262.11879.100 实测
     * {@code createRepository(Lcom/intellij/ide/plugins/newui/PluginUiModel;)}）。
     *
     * <p>故意排在 String 版<b>前面</b>且调用即抛：被测代码若退回「名字 + 参数个数」取 {@code firstOrNull}，
     * 就会绑到这个重载并在 {@code invoke(null, host)} 时抛 {@code argument type mismatch} —— 让守卫用例稳定变红，
     * 而不是依赖 {@code Class.getMethods()} 的偶然顺序。</p>
     */
    public static FakePluginUpdateSourceId createRepository(FakePluginUiModel model) {
        throw new IllegalStateException("绑错重载：createRepository 必须选 String 形参那个");
    }

    public static FakePluginUpdateSourceId createRepository(String host) {
        return new FakePluginUpdateSourceId(
            host,
            PluginUpdateSourceSync.sameHost(host, PluginUpdateSourceSync.MARKETPLACE_HOST));
    }
}

/** 真门面第二个重载的形参形状（{@code PluginUiModel} 替身）。 */
final class FakePluginUiModel {
    final String name;

    FakePluginUiModel(String name) {
        this.name = name;
    }
}
