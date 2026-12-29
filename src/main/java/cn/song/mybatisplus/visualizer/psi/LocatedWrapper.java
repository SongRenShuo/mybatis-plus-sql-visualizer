package cn.song.mybatisplus.visualizer.psi;

import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.WrapperChain;
import cn.song.mybatisplus.visualizer.model.WrapperEntityOrigin;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.Nullable;

/**
 * 定位结果：调用链 + 实体表信息（原 Kotlin data class）。
 *
 * @param chain      Wrapper 调用链
 * @param table      实体解析的表信息（实体类缺失时为 null）
 * @param entityFile 实体类所在文件（@TableName/@TableField 注解来源；文本兜底无实体类时为 null）
 * @param entityResolutionFailed O-8（缺陷 B）：字符串服务链实体解析失败标记——三通道（类型实参/调用返回类型/服务泛型实参）
 *                               与链内方法引用推断全失败（table=null）。preview 侧据此返回显式降级警示而非静默 null；
 *                               仅服务链形态置位（{@code WrapperLocator.buildChainFromFactory}），工厂/Kotlin/构造形态维持 null 语义。
 * @param entityOrigin T-RawWrapperEntity P1（D331-D3 / T4 实体回推）：{@code table} 里的实体是<b>从消费方法形参回推</b>来的
 *                     （变量声明与构造都没写泛型）。null = 实体来自源码里明写的泛型（声明/构造/工厂），既有语义。
 *                     只在 {@code WrapperLocator.buildChain} 的变量路径置位——那里才有「同方法里这个 wrapper 被谁消费」这层事实。
 */
public final class LocatedWrapper {

    private final WrapperChain chain;
    private final TableInfo table;
    private final PsiFile entityFile;
    private final boolean entityResolutionFailed;
    private final WrapperEntityOrigin entityOrigin;

    /** T-M19.4：解析时的实体文件修改戳——缓存命中时校验（实体文件变更即失效重算）。 */
    private final long entityFileStamp;

    public LocatedWrapper(WrapperChain chain, TableInfo table, PsiFile entityFile, boolean entityResolutionFailed,
                          @Nullable WrapperEntityOrigin entityOrigin) {
        this.chain = chain;
        this.table = table;
        this.entityFile = entityFile;
        this.entityResolutionFailed = entityResolutionFailed;
        this.entityOrigin = entityOrigin;
        this.entityFileStamp = entityFile != null ? entityFile.getModificationStamp() : -1L;
    }

    /** Kotlin 默认参数等价重载：{@code entityOrigin} 缺省 null。 */
    public LocatedWrapper(WrapperChain chain, TableInfo table, PsiFile entityFile, boolean entityResolutionFailed) {
        this(chain, table, entityFile, entityResolutionFailed, null);
    }

    /** Kotlin 默认参数等价重载：{@code entityResolutionFailed} 缺省 false。 */
    public LocatedWrapper(WrapperChain chain, TableInfo table, PsiFile entityFile) {
        this(chain, table, entityFile, false, null);
    }

    public LocatedWrapper(WrapperChain chain, TableInfo table) {
        this(chain, table, null, false, null);
    }

    public WrapperChain getChain() {
        return chain;
    }

    public TableInfo getTable() {
        return table;
    }

    public PsiFile getEntityFile() {
        return entityFile;
    }

    public boolean entityResolutionFailed() {
        return entityResolutionFailed;
    }

    /** Kotlin 组件访问器形态（record 风格无 get 前缀），与 {@link #entityResolutionFailed()} 同口径。 */
    @Nullable
    public WrapperEntityOrigin entityOrigin() {
        return entityOrigin;
    }

    @Nullable
    public WrapperEntityOrigin getEntityOrigin() {
        return entityOrigin;
    }

    public long getEntityFileStamp() {
        return entityFileStamp;
    }

    /**
     * T-M19.4（用户实测：实体文件新增/修改 @TableName 后预览不生效——缓存按<b>锚点文件</b>戳失效、
     * 实体文件变化不触发）：实体文件是否仍与解析时一致；无实体类（文本兜底）视为有效。
     */
    public boolean entityFileValid() {
        return entityFile == null || entityFile.getModificationStamp() == entityFileStamp;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof LocatedWrapper)) return false;
        LocatedWrapper other = (LocatedWrapper) o;
        return entityFileStamp == other.entityFileStamp
            && entityResolutionFailed == other.entityResolutionFailed
            && java.util.Objects.equals(chain, other.chain)
            && java.util.Objects.equals(table, other.table)
            && java.util.Objects.equals(entityFile, other.entityFile)
            && java.util.Objects.equals(entityOrigin, other.entityOrigin);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(chain, table, entityFile, entityResolutionFailed, entityOrigin,
            entityFileStamp);
    }

    @Override
    public String toString() {
        return "LocatedWrapper(chain=" + chain + ", table=" + table + ", entityFile=" + entityFile
            + ", entityResolutionFailed=" + entityResolutionFailed + ", entityOrigin=" + entityOrigin
            + ", entityFileStamp=" + entityFileStamp + ")";
    }
}
