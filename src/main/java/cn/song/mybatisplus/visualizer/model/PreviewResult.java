package cn.song.mybatisplus.visualizer.model;

import cn.song.mybatisplus.visualizer.sql.Dialect;
import cn.song.mybatisplus.visualizer.sql.DialectDecisionEngine;
import cn.song.mybatisplus.visualizer.sql.ParamHint;
import cn.song.mybatisplus.visualizer.sql.RuntimeSlot;
import cn.song.mybatisplus.visualizer.sql.perf.PerfWarning;
import cn.song.mybatisplus.visualizer.xml.PagesColumn;
import cn.song.mybatisplus.visualizer.xml.XmlPreviewModel;
import cn.song.mybatisplus.visualizer.xml.ibatis.IbatisParamModel;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
/**
 * 预览结果（M3-01 整合层产物）：一次 Wrapper 转换的完整展示数据。
 *
 * @param sql              多行格式化 SQL（主展示）
 * @param compactSql       压缩 SQL（F-03 视图切换备用）
 * @param unresolvedParams 未解析参数来源（F-02 对照表，顺序对应 SQL 中 ?）
 * @param paramTable       参数对照表文本（-- 参数对照: [...]，无参数为 null）
 * @param wrapperType      Wrapper 类型（UI 可展示类型标签）
 * @param tableName        目标表名（UI 可展示）
 * @param warning          风险警示（如 UPDATE/DELETE 无 WHERE 条件），null 表示无
 * @param columns          实体列名（snake_case，M9 补全上下文用）
 * @param columnComments   列注释（columnName → comment，M16：补全 tailText 与关键词检索）
 * @param tableComment     表注释（M16：表名补全 tailText 与关键词检索）
 * @param previewModel     预览模型（M12）：语句模型 + 动态条件行，供面板勾选时模型级重生成；
 *                         null 表示无可勾选动态条件（批量操作等走旧文本渲染路径）
 * @param paramHints       与 unresolvedParams 并行的回填提示（M13）：引号/LIKE 百分号，
 *                         旧文本路径（previewModel=null）回填用
 * @param candidateTables  联表候选表（@TableName 实体；预览补全表名候选来源）
 * @param batchModel       批量可选参数模型（T-M23-04）：INSERT/UPDATE/UPSERT 的列级勾选结构
 * @param xmlModel         XML 动态 SQL 预览模型（T-M24-04）
 * @param initialParamValues 参数行初始值预填（source → 初始值）
 * @param perfWarnings     SQL 性能分析警告列表（面板展示用）；null 表示未分析/无警告
 * @param fillClauses      fill 附加查询子句列表（MPJ 1.5.1+）；null 表示无 fill 调用
 * @param previousSql      会话级缓存的上一次预览 SQL（null = 首次预览，不显示差异）
 * @param pagesColumns     maintainPage 列元数据（F-45）
 * @param stackDigest      调用栈快照「类#方法:行 ← …」（栈顶在左；T-SourceJumpFunnel P2-2）；
 *                         null = 无（桥通道 / 旧条目），面板不显示栈节点
 * @param threadName       T-StackBizFrame S3：产生该 SQL 的线程名（agent 通道透传）。调用栈弹层标题展示，
 *                         让「调度线程 / 异步池 / 请求线程」一眼可辨。null = 未知（桥通道 / 旧条目），
 *                         标题退回纯「调用栈」
 * @param hasDollarRawSegments 本次预览语句含 ${} 原文拼接段（T-InjectionGate T-IG-01，解析期 token 事实）；
 *                         非 XML 链恒 false
 * @param placeholderParamNames JPA 命名参数占位符名序（T-JpaParamOrder F3，首现序与 SQL `?` 一一对应）；
 *                         空表 = 按序回填（既有语义）
 * @param duplicateParamNames  同名命名参数多次 setParameter 的参数名集合（T-JpaParamOrder F5，覆盖语义）；
 *                         空集 = 无重复
 * @param diagramStatement F-1 修复：JOIN 图标签页的<b>独立</b>语句载体（仅含 JOIN 的 SELECT 非 null）。
 *                         不能复用 {@code previewModel}——后者只在有动态条件视图时构造，无条件的联表链
 *                         为 null，而 {@code sql} 是纯文本、面板无从判断 JOIN；本字段把「是否画图」与
 *                         「是否走模型级重渲染」解耦。默认 null，既有构造点零影响
 * @param historyFingerprintSeed 参数历史缓存键的<b>稳定指纹种子</b>（注入拦截器子句之前的 SQL 文本）。
 *                         不能直接用 {@code sql} 当指纹——逻辑删除/多租户等拦截器模拟会在渲染前改写
 *                         SQL 文本，用户一开这些开关键就变、回填好的参数全部召回 miss；null = 回落
 *                         {@code sql}（存量行为零变化）
 */
public final class PreviewResult {
    private final String sql;
    private final String compactSql;
    private final List<String> unresolvedParams;
    private final String paramTable;
    private final WrapperType wrapperType;
    private final String tableName;
    private final String warning;
    private final List<String> columns;
    private final Map<String, String> columnComments;
    private final String tableComment;
    private final SqlPreviewModel previewModel;
    private final List<ParamHint> paramHints;
    private final List<TableInfo> candidateTables;
    private final BatchModel batchModel;
    private final XmlPreviewModel xmlModel;
    private final Map<String, String> initialParamValues;
    private final List<PerfWarning> perfWarnings;
    private final List<FillClause> fillClauses;
    private final String previousSql;
    private final List<PagesColumn> pagesColumns;
    /** JDBC 命名参数（NamedParameterJdbcTemplate `:name`）：参数名 → 引号提示；空 map = 纯 `?` 顺序回填。 */
    private final Map<String, ParamHint> namedParamHints;

    /**
     * T-PreviewOpenPerfM2 M9：本次预览因<b>索引未就绪</b>（dumb mode）跳过了 M2 调用点检索，
     * 这里是「索引就绪后重算一次」的闭包；面板据此挂 {@code DumbService.runWhenSmart} 自动刷新，
     * 让冷态首次打开既秒出骨架、又能在索引就绪后补上真实 Criterion。
     * null = 无需重试（未跳过 / 非 XML 链）。
     */
    private final Function0<PreviewResult> retryWhenIndexReady;

    /**
     * T-StartupReadLockFreeze §14.8：本次预览的 M2 调用点检索<b>转后台</b>了（首开同步走太慢，
     * 真机 2500 表工程一次检索 2.4s 且无法在引擎内部打断），这里是等待就绪的 key；
     * 面板据此挂 {@code MbgExampleCallResolver.whenResolved}，解析落地后重算并刷新。
     *
     * <p>与 retryWhenIndexReady 的区别：后者语义是「等 smart mode」（已就绪时会立即触发，
     * 拿来等 M2 会空转），前者等的是<b>具体一次解析完成</b>。null = 无需等待。</p>
     */
    private final String m2AwaitKey;

    /**
     * UI-001：warning 是否为<b>信息性说明</b>（非渲染失败）。
     *
     * <p>true 时面板横幅/元信息行用 ℹ 信息级前缀（panel.banner.renderNote），不再冒充
     * 「⚠ 预览未完整还原」。判据由产出链自证（iBatis 链：parameterMap 的「（引擎行为）」说明、
     * iterate 未供值的「待填值」降级提示）；其余链路默认 false，横幅语义零变化。</p>
     */
    private final boolean informationalWarning;

    /**
     * T-Ibatis2Gap 券 A：iBatis 语句的参数/条件行清单（IbatisParamModelBuilder 产物）。面板据此建
     * 条件开关行 / 参数值行 / iterate 值列表行 / {@code $x$} 风险行。
     * null = 非 iBatis 预览（MyBatis/Wrapper/JPA 链零感知）。
     */
    private final IbatisParamModel ibatisParamModel;

    /**
     * T-Ibatis2Gap 券 A：模型级重渲染回调（渲染接缝选型 A——面板参数/勾选变化时调用它拿新结果）。
     * 闭包由 ui/IbatisXmlPreviewService 用<b>同一 statement</b> 创建，装配 Map 后走既有
     * {@code SqlMapSqlRenderer.render(statement, params)}——渲染器与 MyBatis 链零改动。
     * null = 无模型级重渲染能力（既有构造点零影响）。
     */
    private final Function1<PreviewRerenderInput, PreviewResult> rerender;

    /**
     * T-PreviewStmtTypeScope：本次判型命中的消费调用——语句类型为什么是 UPDATE/DELETE/COUNT/EXISTS
     * 的来历。null = 该链上没有消费调用，按默认 SELECT 渲染。面板 meta 行据此显示
     * 「类型依据: remove() 第 120 行」，悬停列全部候选（otherConsumptions）。
     */
    private final WrapperConsumption decidingConsumption;

    /** T-PreviewStmtTypeScope：该 wrapper 上识别到的<b>全部</b>消费调用（D-2 作用域收窄前的候选集）。 */
    private final List<WrapperConsumption> otherConsumptions;

    /**
     * T-PreviewStmtTypeScope D-3：可切换的预览目标——该 wrapper 上出现过的消费档位（按分派优先级
     * 去重排序）。长度 ≥ 2 表示「同一段代码在运行时可能产出多种语句」；面板给出切换入口，
     * 默认落在判型依据命中的那一档（D-2），其余由用户按需切换。
     */
    private final List<ConsumptionKind> statementTypeOptions;

    /**
     * T-PreviewStmtTypeScope D-3：按指定档位重算本次预览（同一锚点、强制判型）。
     * 只有 statementTypeOptions 长度 ≥ 2 时才挂；闭包内做 PSI 读取，调用方必须经
     * previewAsync 在后台线程执行。返回 null = 该档位不可用（链/表不可解析）。
     */
    private final Function1<ConsumptionKind, PreviewResult> statementTypeSwitch;

    /**
     * T-SourceJumpFunnel P2-2：调用栈快照「类#方法:行 ← …」（栈顶在左；agent 通道产出，
     * 日志/历史条目双击预览透传）。null = 无（桥通道 / 旧条目），面板不显示栈节点。
     */
    private final String stackDigest;
    /**
     * T-StackBizFrame S3：产生该 SQL 的线程名（agent 通道透传）。调用栈弹层标题展示，
     * 让「调度线程 / 异步池 / 请求线程」一眼可辨。null = 未知（桥通道 / 旧条目），标题退回纯「调用栈」。
     */
    private final String threadName;
    /**
     * T-InjectionGate T-IG-01：本次预览语句含 `${}` 原文拼接段（XML/注解预览链，解析期 `${` token 事实，
     * 与替换是否成功无关——成功替换为模拟值后文本里已无 `${}` 痕迹）。面板执行/EXPLAIN 前据此弹确认闸门，
     * 复制可执行 SQL 据此给产物加标记注释。非 XML 链（Wrapper/JPA/日志还原）无 `${}` 语义恒 false。
     */
    private final boolean hasDollarRawSegments;
    /**
     * R12 T-PaginationSim：分页 COUNT 包裹 SQL（D1=A 预览附第二条语句，面板在主 SQL 后并列渲染；
     * D2=A 基础形态 {@code SELECT COUNT(*) FROM (原SQL) TOTAL}，MP 3.5.17 反编译逐字节形态）。
     * null = 无分页 COUNT（未分页 / count·exists 消费 / searchCount=false / 开关关闭）。
     */
    private final String countSql;
    /**
     * R12 T-PaginationSim：分页 LIMIT 行（{@code LIMIT ?, ?} 等方言形态，
     * {@link cn.song.mybatisplus.visualizer.sql.Dialect#renderLimit} 渲染产物）。面板勾选/参数变更走模型级
     * 重渲染（XmlPreviewModel.renderSql / SqlGenerator）时模型层 SQL 不含分页后处理，面板据此把 LIMIT 行
     * 带回主 SQL 尾部——服务端 sql/compactSql 已含该行，此字段仅供面板重渲染路径复用。
     * null = 无分页 LIMIT（未分页 / count·exists 消费 / 已含手写 LIMIT / 开关关闭）。
     */
    private final String paginationLimitLine;
    /**
     * T-JpaParamOrder F3：JPA 命名参数占位符名序（HQL {@code :name} 首现序，与转换后 SQL 中
     * {@code ?} 一一对应）。非空时渲染/复制按名回填（同名占位复用同值，JPA 命名参数语义），
     * 与 setParameter 书写顺序解耦；空表 = 维持按序回填（既有语义）。仅当全部 {@code ?}
     * 均来自命名参数替换时才置非空（位置参数混入时数量不齐，服务端置空回退按序），
     * 由 SqlPreviewService 出口保证。
     */
    private final List<String> placeholderParamNames;
    /**
     * T-JpaParamOrder F5：同名命名参数多次 setParameter 的参数名集合（JPA 覆盖语义，运行时以
     * 最后一次为准）。面板据此给「写重」轻提示；空集 = 无重复。
     */
    private final Set<String> duplicateParamNames;
    /**
     * F-1 修复：JOIN 图标签页的<b>独立</b>语句载体（仅含 JOIN 的 SELECT 非 null）。
     *
     * <p>为什么不能复用 {@code previewModel}：{@code previewModel} 只在有动态条件视图
     * （{@code collectConditionViews} 非空，即链里有 eq/like 等条件调用）时才构造——无条件的联表链
     * （如 MPJ 的 {@code selectAll + leftJoin + fill}）{@code previewModel} 为 null，而 {@code sql}
     * 是纯文本、面板无从判断 JOIN，导致这类链拿不到「JOIN 图」标签页。本字段把「是否画图」的判据与
     * 「是否走模型级重渲染」的判据解耦：有 JOIN 即非 null，与 {@code previewModel} 空否无关。
     * 默认 null，既有构造点零影响（向后兼容）。</p>
     */
    private final SelectStatement diagramStatement;
    /**
     * 参数历史缓存键的<b>稳定指纹种子</b>（注入拦截器子句之前的 SQL 文本）。
     *
     * <p>为什么不能直接用 {@code sql} 当指纹：历史键 = {@code 表名:SHA-256(SQL 全文)}，而逻辑删除 /
     * 多租户等拦截器模拟会在渲染前改写 SQL 文本（追加 {@code AND deleted = 0} / {@code AND tenant_id = ?}）——
     * 用户一开这些开关，键就变，此前回填好的参数全部召回 miss、退回占位符（且 500ms 防抖后
     * 新键还会以空值覆盖落库）。本字段承载「注入前」的语句文本，供面板算键时优先使用，
     * 使开关切换不再影响参数历史归属。null = 回落 {@code sql}（存量行为零变化）。</p>
     */
    private final String historyFingerprintSeed;
    /** 分页后处理新增占位的来源序列；与原 SQL 的位置映射分开保存，重渲染不得按名称去重。 */
    private final List<String> paginationParamSources;
    private final Dialect renderedDialect;
    private final DialectDecisionEngine.Decision dialectDecision;
    /** R90：本次预览实际入库条目，recordHistory 在返回结果前设置；副本保留，未知为空。 */
    private String historyEntryId = "";
    /** ShardingSphere 路由日志原文，只读附注，不参与 SQL 编辑、复制或执行。 */
    private String actualSql;
    /**
     * T-PresetMethodScope：参数预设/历史缓存键的<b>声明作用域</b>
     * （{@code cn.song.mybatisplus.visualizer.psi.PreviewOriginScope.of}）。
     *
     * <p>空串 = 无方法上下文（日志/历史双击、纯文本预览等），键退回「表名 + SQL 指纹」旧格式。
     * 非空时键尾追加 {@code |@<scope>}，同一段 SQL 写在两个方法里不再共享预设与参数历史。
     * 可变字段供 {@code cn.song.mybatisplus.visualizer.ui.SqlPreviewService} 的 recordHistory
     * 回写（同 {@link #historyEntryId}）。</p>
     */
    private String originScopeKey = "";
    /**
     * T-PagesHql：源语言（默认 {@link SourceLanguage#SQL} = 未发生语言转换）。
     *
     * <p>仅 {@code <pages>} 的 HQL 转换链会置 {@link SourceLanguage#HQL}；面板 meta 行据此展示
     * 「来源：HQL（已转换）」，让「插件到底转没转」可核对（用户投诉的一半是「不知道它做了什么」）。</p>
     */
    private final SourceLanguage sourceLanguage;
    /**
     * T-PagesHql：转换前的原文（仅 {@link #sourceLanguage} 非 SQL 时非空）；面板「原文」只读页签展示。
     */
    private final String originalSql;
    /**
     * T-PagesHql：转换降级清单（关联路径未映射 / 推断的 ON 条件 / 实体不可解析等）。
     * 空表 = 无降级。pages 链会把它压成一行并入 {@code warning}；其它 JPA 链路只携带不展示（惰性字段）。
     */
    private final List<String> degradations;
    /**
     * T-RuntimeSlotFill 券 A：本次预览里的<b>可回填运行期占位</b>（{@link RuntimeSlot}）。
     *
     * <p>每个元素对应 SQL 文本里一条带 id 的占位注释（{@code 运行时值: … · rtN}），承载类别、表达式摘要、
     * 展开模板与回填语义；面板据此建输入行（券 C），回填时按 {@code RuntimeSlot.token} 定位并整体替换
     * 那段注释（券 B）。空表 = 无运行期占位，或没有可填的值（纯说明性注释放不进本表）。</p>
     */
    private final List<RuntimeSlot> runtimeSlots;
    /**
     * T-DollarPlainSqlBanner D252：{@code ${}} raw 段的<b>站点计数</b>——裸 SQL 链（独立工作台/弹窗直贴
     * {@link cn.song.mybatisplus.visualizer.ui.standalone.StandaloneSqlSourceResolver}）由
     * {@code countDollarRawSegments} 填上（string-aware 口径：字符串字面量里的 {@code ${}} 是字面量不是占位，
     * {@code \${}} 转义不计——与既有 {@code ?}/{@code #{}} 扫描同口径）。横幅据此对非 XML 形态显示「含 N 处直替」。
     *
     * <p>与 XML 链的计数刻意不同源：XML/iBatis 引擎链「字符串字面量内同样计数」（渲染后字符串内
     * 同样直替），由面板渲染态 {@code xmlDollarSubstitutions} 承载，不走本字段——两链各自忠实各自引擎。
     * 其它链（Wrapper/JPA/日志/iBatis——iBatis 可见性走 {@code $x$} 风险行）恒 0，既有构造点零影响。</p>
     */
    private final int dollarRawCount;
    /**
     * T-PreviewActionRow D-4：本次 XML 预览里<b>引用但未定义</b>的 {@code <sql id>} 片段（按 id 排序）。
     *
     * <p>由文本来源解析链（{@link cn.song.mybatisplus.visualizer.ui.standalone.StandaloneSqlSourceResolver}）
     * 在解析时算出，面板据此在结果区给「缺少片段：X —— 点此补上内容」入口（T-PreviewActionRow D-5）。</p>
     *
     * <p>为什么放在载荷里而不是让面板自己扫：面板只有<b>渲染后的 SQL</b>（include 已被展开成 TODO 占位），
     * 原始 XML 只在产出侧手里；缺失事实必须随产物一起走，弹窗与工作台才能同源展示。
     * 空表 = 无缺失（真实文件来源通常由跨命名空间解析补齐，默认空表 ⇒ 既有链路零感知）。</p>
     */
    private final List<String> missingFragmentIds;

    /**
     * T-OracleLimitShape 第二步（D-5）：分页<b>模型</b>——面板重渲染时用它与当前方言重新渲染分页形态。
     *
     * <p>为什么不能只靠 {@link #paginationLimitLine}：Oracle 5.x / 已知 ≤11g 的 ROWNUM 形态是<b>整条语句包装</b>
     * （{@code SELECT * FROM ( ... ) WHERE ROWNUM <= n}），没有「一行尾段」可以带回来。故模型级重渲染
     * （XmlPreviewModel.renderSql / SqlGenerator 重建）后由面板用本字段 + 当前方言经
     * {@code cn.song.mybatisplus.visualizer.sql.Dialect#appendOrWrapLimit} 重新包装。</p>
     *
     * <p>尾段形态同样填本字段（面板优先用它，产物与 {@link #paginationLimitLine} 逐字一致——同一个
     * {@code LimitClause} + 同一方言的渲染结果）；null = 未分页 / 已含手写 LIMIT / 开关关闭。</p>
     */
    private final LimitClause paginationLimitClause;

    /**
     * D328 D3：注解链的 MP 占位<b>片段来源</b>摘要（{@code MP 片段: wrapper（已注入 N 段）} /
     * {@code MP 片段: wrapper 未产生此片段}）。
     *
     * <p>为什么需要它：注解链的状态行 {@code XML select: annotation} 对「注解直显（无片段来源）」与
     * 「注解 + wrapper 片段注入」两路<b>完全相同</b>，排障时看不出片段到底有没有进来（本缺陷就被
     * 这一点拖过一轮）。失败原因不在这里——它们走 {@link #warning} 横幅；本字段只回答「有没有注入」。</p>
     *
     * <p>null = 本链没有 MP 占位（XML/Wrapper/JPA 链一律 null，既有 meta 行逐字不变）。</p>
     */
    private final String ewFragmentSource;

    /**
     * T-RawWrapperEntity P1（D331-D3 / T4 实体回推）：表名里的实体是<b>从消费方法形参</b>读出来的
     * （{@code QueryWrapper qw = new QueryWrapper();} + {@code search(QueryWrapper<XxEntity> wrapper)}）。
     *
     * <p>为什么必须随结果走：这种表名<b>不是用户亲手写的泛型</b>，面板若只说「表: xx_entity」，
     * 用户无从判断插件是读对了形参还是在猜。meta 行据此出「实体来源: 方法形参 {@code QueryWrapper<XxEntity>}
     * （search 第 N 行）」，与 {@link #decidingConsumption}（判型依据）同一可解释性口径。</p>
     *
     * <p>null = 实体来自源码里明写的泛型（声明 / 构造 / 工厂），既有链路逐字不变。</p>
     */
    private final WrapperEntityOrigin entityOrigin;

    public PreviewResult(String sql, String compactSql, List<String> unresolvedParams, String paramTable,
                         WrapperType wrapperType, String tableName, String warning, List<String> columns,
                         Map<String, String> columnComments, String tableComment, SqlPreviewModel previewModel,
                         List<ParamHint> paramHints, List<TableInfo> candidateTables, BatchModel batchModel,
                         XmlPreviewModel xmlModel, Map<String, String> initialParamValues, List<PerfWarning> perfWarnings,
                         List<FillClause> fillClauses, String previousSql, List<PagesColumn> pagesColumns) {
        this(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning, columns,
                columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel, xmlModel,
                initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns, Map.of(), null, false,
                null, null, List.of(), Set.of());
    }

    public PreviewResult(String sql, String compactSql, List<String> unresolvedParams, String paramTable,
                         WrapperType wrapperType, String tableName, String warning, List<String> columns,
                         Map<String, String> columnComments, String tableComment, SqlPreviewModel previewModel,
                         List<ParamHint> paramHints, List<TableInfo> candidateTables, BatchModel batchModel,
                         XmlPreviewModel xmlModel, Map<String, String> initialParamValues, List<PerfWarning> perfWarnings,
                         List<FillClause> fillClauses, String previousSql, List<PagesColumn> pagesColumns,
                         Map<String, ParamHint> namedParamHints) {
        this(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning, columns,
                columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel, xmlModel,
                initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns,
                namedParamHints, null, false, null, null, List.of(), Set.of());
    }

    /**
     * K2J 互操作（T-RuntimeSlotFill 券 A）：JdbcTemplate 链路形态——21 参历史序 + runtimeSlots
     * 尾参（对应 master 具名实参 {@code runtimeSlots = collectRuntimeSlots(call)}；sourceLanguage/
     * originalSql/degradations 取默认）。
     */
    public PreviewResult(String sql, String compactSql, List<String> unresolvedParams, String paramTable,
                         WrapperType wrapperType, String tableName, String warning, List<String> columns,
                         Map<String, String> columnComments, String tableComment, SqlPreviewModel previewModel,
                         List<ParamHint> paramHints, List<TableInfo> candidateTables, BatchModel batchModel,
                         XmlPreviewModel xmlModel, Map<String, String> initialParamValues, List<PerfWarning> perfWarnings,
                         List<FillClause> fillClauses, String previousSql, List<PagesColumn> pagesColumns,
                         Map<String, ParamHint> namedParamHints, List<RuntimeSlot> runtimeSlots) {
        this(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning, columns,
                columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel, xmlModel,
                initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns,
                namedParamHints, null, null, false, null, null, List.of(), Set.of(),
                null, null, null, null, null, "", null,
                SourceLanguage.SQL, null, List.of(), runtimeSlots);
    }

    /**
     * K2J 互操作：master 侧 {@code placeholderParamNames}/{@code duplicateParamNames} 为带默认值的
     * 后置字段（Kotlin 默认参），历史 23 参构造形态在 Kotlin 调用方（测试树位置实参）天然合法——
     * Java 侧保留同形重载，新两参取默认空值（与 25 参规范构造器同为 {@code null} 归一语义）。
     */
    public PreviewResult(String sql, String compactSql, List<String> unresolvedParams, String paramTable,
                         WrapperType wrapperType, String tableName, String warning, List<String> columns,
                         Map<String, String> columnComments, String tableComment, SqlPreviewModel previewModel,
                         List<ParamHint> paramHints, List<TableInfo> candidateTables, BatchModel batchModel,
                         XmlPreviewModel xmlModel, Map<String, String> initialParamValues, List<PerfWarning> perfWarnings,
                         List<FillClause> fillClauses, String previousSql, List<PagesColumn> pagesColumns,
                         Map<String, ParamHint> namedParamHints, String stackDigest, boolean hasDollarRawSegments) {
        this(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning, columns,
                columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel, xmlModel,
                initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns,
                namedParamHints, stackDigest, hasDollarRawSegments, null, null, List.of(), Set.of());
    }

    /**
     * K2J 互操作：master 新增 {@code threadName}（T-StackBizFrame S3，Kotlin 声明序插在 stackDigest 与
     * hasDollarRawSegments 之间）取默认 null 的历史 34 参形态，委托规范构造器。
     */
    public PreviewResult(String sql, String compactSql, List<String> unresolvedParams, String paramTable,
                         WrapperType wrapperType, String tableName, String warning, List<String> columns,
                         Map<String, String> columnComments, String tableComment, SqlPreviewModel previewModel,
                         List<ParamHint> paramHints, List<TableInfo> candidateTables, BatchModel batchModel,
                         XmlPreviewModel xmlModel, Map<String, String> initialParamValues, List<PerfWarning> perfWarnings,
                         List<FillClause> fillClauses, String previousSql, List<PagesColumn> pagesColumns,
                         Map<String, ParamHint> namedParamHints, String stackDigest, boolean hasDollarRawSegments,
                         String countSql, String paginationLimitLine,
                         List<String> placeholderParamNames, Set<String> duplicateParamNames,
                         SelectStatement diagramStatement, String historyFingerprintSeed,
                         List<String> paginationParamSources, Dialect renderedDialect,
                         DialectDecisionEngine.Decision dialectDecision, String historyEntryId, String actualSql) {
        this(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning, columns,
                columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel, xmlModel,
                initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns,
                namedParamHints, stackDigest, null, hasDollarRawSegments, countSql, paginationLimitLine,
                placeholderParamNames, duplicateParamNames, diagramStatement, historyFingerprintSeed,
                paginationParamSources, renderedDialect, dialectDecision, historyEntryId, actualSql);
    }

    /**
     * K2J 互操作（T-PagesHql / T-RuntimeSlotFill 券 A）：master 在 {@code originScopeKey} 之后追加
     * {@code sourceLanguage}/{@code originalSql}/{@code degradations}/{@code runtimeSlots} 四个带默认值尾参，
     * Kotlin 调用方（具名实参）天然合法——Java 侧本 35 参历史形态保留，四新参取默认值
     * （SQL / null / 空表 / 空表，与 master 默认值等价）。
     */
    public PreviewResult(String sql, String compactSql, List<String> unresolvedParams, String paramTable,
                         WrapperType wrapperType, String tableName, String warning, List<String> columns,
                         Map<String, String> columnComments, String tableComment, SqlPreviewModel previewModel,
                         List<ParamHint> paramHints, List<TableInfo> candidateTables, BatchModel batchModel,
                         XmlPreviewModel xmlModel, Map<String, String> initialParamValues, List<PerfWarning> perfWarnings,
                         List<FillClause> fillClauses, String previousSql, List<PagesColumn> pagesColumns,
                         Map<String, ParamHint> namedParamHints, String stackDigest, String threadName,
                         boolean hasDollarRawSegments,
                         String countSql, String paginationLimitLine,
                         List<String> placeholderParamNames, Set<String> duplicateParamNames,
                         SelectStatement diagramStatement, String historyFingerprintSeed,
                         List<String> paginationParamSources, Dialect renderedDialect,
                         DialectDecisionEngine.Decision dialectDecision, String historyEntryId, String actualSql) {
        this(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning, columns,
                columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel, xmlModel,
                initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns,
                namedParamHints, stackDigest, threadName, hasDollarRawSegments, countSql, paginationLimitLine,
                placeholderParamNames, duplicateParamNames, diagramStatement, historyFingerprintSeed,
                paginationParamSources, renderedDialect, dialectDecision, historyEntryId, actualSql,
                SourceLanguage.SQL, null, List.of(), List.of());
    }

    /**
     * K2J 互操作：37 参形态（35 参 + sourceLanguage/originalSql；A2 波次 XmlInlineSqlPreviewService.
     * withHqlSource / PagesXmlPreviewService.withHqlMeta 两处单点引用），degradations/runtimeSlots
     * 取默认空表。
     */
    public PreviewResult(String sql, String compactSql, List<String> unresolvedParams, String paramTable,
                         WrapperType wrapperType, String tableName, String warning, List<String> columns,
                         Map<String, String> columnComments, String tableComment, SqlPreviewModel previewModel,
                         List<ParamHint> paramHints, List<TableInfo> candidateTables, BatchModel batchModel,
                         XmlPreviewModel xmlModel, Map<String, String> initialParamValues, List<PerfWarning> perfWarnings,
                         List<FillClause> fillClauses, String previousSql, List<PagesColumn> pagesColumns,
                         Map<String, ParamHint> namedParamHints, String stackDigest, String threadName,
                         boolean hasDollarRawSegments,
                         String countSql, String paginationLimitLine,
                         List<String> placeholderParamNames, Set<String> duplicateParamNames,
                         SelectStatement diagramStatement, String historyFingerprintSeed,
                         List<String> paginationParamSources, Dialect renderedDialect,
                         DialectDecisionEngine.Decision dialectDecision, String historyEntryId, String actualSql,
                         SourceLanguage sourceLanguage, String originalSql) {
        this(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning, columns,
                columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel, xmlModel,
                initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns,
                namedParamHints, stackDigest, threadName, hasDollarRawSegments, countSql, paginationLimitLine,
                placeholderParamNames, duplicateParamNames, diagramStatement, historyFingerprintSeed,
                paginationParamSources, renderedDialect, dialectDecision, historyEntryId, actualSql,
                sourceLanguage, originalSql, List.of(), List.of());
    }

    /**
     * 规范构造器（39 参）：35 参历史序 + 四个 T-PagesHql / T-RuntimeSlotFill 券 A 尾参
     * （sourceLanguage/originalSql/degradations/runtimeSlots）。K2J 侧 {@code threadName}/
     * {@code countSql}/{@code paginationLimitLine}/{@code diagramStatement}/{@code historyFingerprintSeed}
     * 为更早的带默认值后置字段（Kotlin 默认参），历史短参形态在 Kotlin 调用方天然合法——
     * Java 侧保留对应重载（见上/下）委托本构造器、新参取默认值（null，与 master 默认值等价）。
     */
    public PreviewResult(String sql, String compactSql, List<String> unresolvedParams, String paramTable,
                         WrapperType wrapperType, String tableName, String warning, List<String> columns,
                         Map<String, String> columnComments, String tableComment, SqlPreviewModel previewModel,
                         List<ParamHint> paramHints, List<TableInfo> candidateTables, BatchModel batchModel,
                         XmlPreviewModel xmlModel, Map<String, String> initialParamValues, List<PerfWarning> perfWarnings,
                         List<FillClause> fillClauses, String previousSql, List<PagesColumn> pagesColumns,
                         Map<String, ParamHint> namedParamHints, String stackDigest, String threadName,
                         boolean hasDollarRawSegments,
                         String countSql, String paginationLimitLine,
                         List<String> placeholderParamNames, Set<String> duplicateParamNames,
                         SelectStatement diagramStatement, String historyFingerprintSeed,
                         List<String> paginationParamSources, Dialect renderedDialect,
                         DialectDecisionEngine.Decision dialectDecision, String historyEntryId, String actualSql,
                         SourceLanguage sourceLanguage, String originalSql,
                         List<String> degradations, List<RuntimeSlot> runtimeSlots) {
        this(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning, columns,
                columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel, xmlModel,
                initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns,
                namedParamHints, stackDigest, threadName, hasDollarRawSegments, countSql, paginationLimitLine,
                placeholderParamNames, duplicateParamNames, diagramStatement, historyFingerprintSeed,
                paginationParamSources, renderedDialect, dialectDecision, historyEntryId, actualSql,
                sourceLanguage, originalSql, degradations, runtimeSlots,
                null, null, false, null, null, null, List.<WrapperConsumption>of(), List.<ConsumptionKind>of(), null);
    }

    /**
     * 全参规范构造器（50 参）：48 参历史序 + 本轮两个 T-DollarPlainSqlBanner / T-PreviewActionRow 尾参
     * （{@code dollarRawCount} / {@code missingFragmentIds}，Kotlin 默认参语义，既有调用点经 48 参重载
     * 取默认值零影响）。
     */
    public PreviewResult(String sql, String compactSql, List<String> unresolvedParams, String paramTable,
                         WrapperType wrapperType, String tableName, String warning, List<String> columns,
                         Map<String, String> columnComments, String tableComment, SqlPreviewModel previewModel,
                         List<ParamHint> paramHints, List<TableInfo> candidateTables, BatchModel batchModel,
                         XmlPreviewModel xmlModel, Map<String, String> initialParamValues, List<PerfWarning> perfWarnings,
                         List<FillClause> fillClauses, String previousSql, List<PagesColumn> pagesColumns,
                         Map<String, ParamHint> namedParamHints, String stackDigest, String threadName,
                         boolean hasDollarRawSegments,
                         String countSql, String paginationLimitLine,
                         List<String> placeholderParamNames, Set<String> duplicateParamNames,
                         SelectStatement diagramStatement, String historyFingerprintSeed,
                         List<String> paginationParamSources, Dialect renderedDialect,
                         DialectDecisionEngine.Decision dialectDecision, String historyEntryId, String actualSql,
                         SourceLanguage sourceLanguage, String originalSql,
                         List<String> degradations, List<RuntimeSlot> runtimeSlots,
                         Function0<PreviewResult> retryWhenIndexReady, String m2AwaitKey,
                         boolean informationalWarning,
                         IbatisParamModel ibatisParamModel,
                         Function1<PreviewRerenderInput, PreviewResult> rerender,
                         WrapperConsumption decidingConsumption,
                         List<WrapperConsumption> otherConsumptions,
                         List<ConsumptionKind> statementTypeOptions,
                         Function1<ConsumptionKind, PreviewResult> statementTypeSwitch,
                         int dollarRawCount, List<String> missingFragmentIds,
                         LimitClause paginationLimitClause, String ewFragmentSource,
                         WrapperEntityOrigin entityOrigin) {
        this.sql = sql;
        this.compactSql = compactSql;
        this.unresolvedParams = unresolvedParams;
        this.paramTable = paramTable;
        this.wrapperType = wrapperType;
        this.tableName = tableName;
        this.warning = warning;
        // K2J 对齐 master 的 Kotlin 默认参（emptyList/emptyMap）：Java 调用方显式传 null 时
        // 不可把非可空集合字段留成 null，否则面板/重渲染路径解引用即 NPE。
        this.columns = columns != null ? columns : List.of();
        this.columnComments = columnComments != null ? columnComments : Map.of();
        this.tableComment = tableComment;
        this.previewModel = previewModel;
        this.paramHints = paramHints != null ? paramHints : List.of();
        this.candidateTables = candidateTables != null ? candidateTables : List.of();
        this.batchModel = batchModel;
        this.xmlModel = xmlModel;
        this.initialParamValues = initialParamValues != null ? initialParamValues : Map.of();
        this.perfWarnings = perfWarnings;
        this.fillClauses = fillClauses;
        this.previousSql = previousSql;
        this.pagesColumns = pagesColumns;
        this.namedParamHints = namedParamHints != null ? namedParamHints : Map.of();
        this.stackDigest = stackDigest;
        this.threadName = threadName;
        this.hasDollarRawSegments = hasDollarRawSegments;
        this.countSql = countSql;
        this.paginationLimitLine = paginationLimitLine;
        this.placeholderParamNames = placeholderParamNames != null ? placeholderParamNames : List.of();
        this.duplicateParamNames = duplicateParamNames != null ? duplicateParamNames : Set.of();
        this.diagramStatement = diagramStatement;
        this.historyFingerprintSeed = historyFingerprintSeed;
        this.paginationParamSources = paginationParamSources != null ? paginationParamSources : List.of();
        this.renderedDialect = renderedDialect;
        this.dialectDecision = dialectDecision;
        this.historyEntryId = historyEntryId != null ? historyEntryId : "";
        this.actualSql = actualSql;
        this.sourceLanguage = sourceLanguage != null ? sourceLanguage : SourceLanguage.SQL;
        this.originalSql = originalSql;
        this.degradations = degradations != null ? degradations : List.of();
        this.runtimeSlots = runtimeSlots != null ? runtimeSlots : List.of();
        this.retryWhenIndexReady = retryWhenIndexReady;
        this.m2AwaitKey = m2AwaitKey;
        this.informationalWarning = informationalWarning;
        this.ibatisParamModel = ibatisParamModel;
        this.rerender = rerender;
        this.decidingConsumption = decidingConsumption;
        this.otherConsumptions = otherConsumptions != null ? List.copyOf(otherConsumptions) : List.of();
        this.statementTypeOptions = statementTypeOptions != null ? List.copyOf(statementTypeOptions) : List.of();
        this.statementTypeSwitch = statementTypeSwitch;
        this.dollarRawCount = Math.max(0, dollarRawCount);
        this.missingFragmentIds = missingFragmentIds != null ? List.copyOf(missingFragmentIds) : List.of();
        this.paginationLimitClause = paginationLimitClause;
        this.ewFragmentSource = ewFragmentSource;
        this.entityOrigin = entityOrigin;
    }

    /** 50 参全参形态（{@code dollarRawCount}/{@code missingFragmentIds} 显式传、clause/来源缺省 null）。 */
    public PreviewResult(String sql, String compactSql, List<String> unresolvedParams, String paramTable,
                         WrapperType wrapperType, String tableName, String warning, List<String> columns,
                         Map<String, String> columnComments, String tableComment, SqlPreviewModel previewModel,
                         List<ParamHint> paramHints, List<TableInfo> candidateTables, BatchModel batchModel,
                         XmlPreviewModel xmlModel, Map<String, String> initialParamValues, List<PerfWarning> perfWarnings,
                         List<FillClause> fillClauses, String previousSql, List<PagesColumn> pagesColumns,
                         Map<String, ParamHint> namedParamHints, String stackDigest, String threadName,
                         boolean hasDollarRawSegments,
                         String countSql, String paginationLimitLine,
                         List<String> placeholderParamNames, Set<String> duplicateParamNames,
                         SelectStatement diagramStatement, String historyFingerprintSeed,
                         List<String> paginationParamSources, Dialect renderedDialect,
                         DialectDecisionEngine.Decision dialectDecision, String historyEntryId, String actualSql,
                         SourceLanguage sourceLanguage, String originalSql,
                         List<String> degradations, List<RuntimeSlot> runtimeSlots,
                         Function0<PreviewResult> retryWhenIndexReady, String m2AwaitKey,
                         boolean informationalWarning,
                         IbatisParamModel ibatisParamModel,
                         Function1<PreviewRerenderInput, PreviewResult> rerender,
                         WrapperConsumption decidingConsumption,
                         List<WrapperConsumption> otherConsumptions,
                         List<ConsumptionKind> statementTypeOptions,
                         Function1<ConsumptionKind, PreviewResult> statementTypeSwitch,
                         int dollarRawCount, List<String> missingFragmentIds,
                         LimitClause paginationLimitClause, String ewFragmentSource) {
        this(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning, columns,
                columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel,
                xmlModel, initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns,
                namedParamHints, stackDigest, threadName, hasDollarRawSegments, countSql, paginationLimitLine,
                placeholderParamNames, duplicateParamNames, diagramStatement, historyFingerprintSeed,
                paginationParamSources, renderedDialect, dialectDecision, historyEntryId, actualSql,
                sourceLanguage, originalSql, degradations, runtimeSlots,
                retryWhenIndexReady, m2AwaitKey, informationalWarning,
                ibatisParamModel, rerender, decidingConsumption, otherConsumptions,
                statementTypeOptions, statementTypeSwitch, dollarRawCount, missingFragmentIds,
                paginationLimitClause, ewFragmentSource, null);
    }

    /**
     * K2J 互操作：48 参历史形态——本轮两个尾参（{@code dollarRawCount}/{@code missingFragmentIds}）
     * 取 master 默认值（0 / 空表），既有调用点零改动。
     */
    public PreviewResult(String sql, String compactSql, List<String> unresolvedParams, String paramTable,
                         WrapperType wrapperType, String tableName, String warning, List<String> columns,
                         Map<String, String> columnComments, String tableComment, SqlPreviewModel previewModel,
                         List<ParamHint> paramHints, List<TableInfo> candidateTables, BatchModel batchModel,
                         XmlPreviewModel xmlModel, Map<String, String> initialParamValues, List<PerfWarning> perfWarnings,
                         List<FillClause> fillClauses, String previousSql, List<PagesColumn> pagesColumns,
                         Map<String, ParamHint> namedParamHints, String stackDigest, String threadName,
                         boolean hasDollarRawSegments,
                         String countSql, String paginationLimitLine,
                         List<String> placeholderParamNames, Set<String> duplicateParamNames,
                         SelectStatement diagramStatement, String historyFingerprintSeed,
                         List<String> paginationParamSources, Dialect renderedDialect,
                         DialectDecisionEngine.Decision dialectDecision, String historyEntryId, String actualSql,
                         SourceLanguage sourceLanguage, String originalSql,
                         List<String> degradations, List<RuntimeSlot> runtimeSlots,
                         Function0<PreviewResult> retryWhenIndexReady, String m2AwaitKey,
                         boolean informationalWarning,
                         IbatisParamModel ibatisParamModel,
                         Function1<PreviewRerenderInput, PreviewResult> rerender,
                         WrapperConsumption decidingConsumption,
                         List<WrapperConsumption> otherConsumptions,
                         List<ConsumptionKind> statementTypeOptions,
                         Function1<ConsumptionKind, PreviewResult> statementTypeSwitch) {
        this(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning, columns,
                columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel, xmlModel,
                initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns,
                namedParamHints, stackDigest, threadName, hasDollarRawSegments, countSql, paginationLimitLine,
                placeholderParamNames, duplicateParamNames, diagramStatement, historyFingerprintSeed,
                paginationParamSources, renderedDialect, dialectDecision, historyEntryId, actualSql,
                sourceLanguage, originalSql, degradations, runtimeSlots,
                retryWhenIndexReady, m2AwaitKey, informationalWarning,
                ibatisParamModel, rerender, decidingConsumption, otherConsumptions,
                statementTypeOptions, statementTypeSwitch, 0, List.of(), null, null, null);
    }

    /** K2J 互操作：master 新五参取默认值的 29 参形态（既有调用点零改动）。 */
    public PreviewResult(String sql, String compactSql, List<String> unresolvedParams, String paramTable,
                         WrapperType wrapperType, String tableName, String warning, List<String> columns,
                         Map<String, String> columnComments, String tableComment, SqlPreviewModel previewModel,
                         List<ParamHint> paramHints, List<TableInfo> candidateTables, BatchModel batchModel,
                         XmlPreviewModel xmlModel, Map<String, String> initialParamValues, List<PerfWarning> perfWarnings,
                         List<FillClause> fillClauses, String previousSql, List<PagesColumn> pagesColumns,
                         Map<String, ParamHint> namedParamHints, String stackDigest, boolean hasDollarRawSegments,
                         String countSql, String paginationLimitLine,
                         List<String> placeholderParamNames, Set<String> duplicateParamNames,
                         SelectStatement diagramStatement, String historyFingerprintSeed) {
        this(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning, columns,
                columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel, xmlModel,
                initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns,
                namedParamHints, stackDigest, hasDollarRawSegments, countSql, paginationLimitLine,
                placeholderParamNames, duplicateParamNames, diagramStatement, historyFingerprintSeed,
                null, null, null, "", null);
    }

    /** K2J 互操作：master 新两参（diagramStatement/historyFingerprintSeed）取默认 null 的历史 27 参形态。 */
    public PreviewResult(String sql, String compactSql, List<String> unresolvedParams, String paramTable,
                         WrapperType wrapperType, String tableName, String warning, List<String> columns,
                         Map<String, String> columnComments, String tableComment, SqlPreviewModel previewModel,
                         List<ParamHint> paramHints, List<TableInfo> candidateTables, BatchModel batchModel,
                         XmlPreviewModel xmlModel, Map<String, String> initialParamValues, List<PerfWarning> perfWarnings,
                         List<FillClause> fillClauses, String previousSql, List<PagesColumn> pagesColumns,
                         Map<String, ParamHint> namedParamHints, String stackDigest, boolean hasDollarRawSegments,
                         String countSql, String paginationLimitLine,
                         List<String> placeholderParamNames, Set<String> duplicateParamNames) {
        this(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning, columns,
                columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel, xmlModel,
                initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns,
                namedParamHints, stackDigest, hasDollarRawSegments, countSql, paginationLimitLine,
                placeholderParamNames, duplicateParamNames, null, null);
    }

    /** K2J 互操作：master 新两参（countSql/paginationLimitLine）取默认 null 的历史 25 参形态。 */
    public PreviewResult(String sql, String compactSql, List<String> unresolvedParams, String paramTable,
                         WrapperType wrapperType, String tableName, String warning, List<String> columns,
                         Map<String, String> columnComments, String tableComment, SqlPreviewModel previewModel,
                         List<ParamHint> paramHints, List<TableInfo> candidateTables, BatchModel batchModel,
                         XmlPreviewModel xmlModel, Map<String, String> initialParamValues, List<PerfWarning> perfWarnings,
                         List<FillClause> fillClauses, String previousSql, List<PagesColumn> pagesColumns,
                         Map<String, ParamHint> namedParamHints, String stackDigest, boolean hasDollarRawSegments,
                         List<String> placeholderParamNames, Set<String> duplicateParamNames) {
        this(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning, columns,
                columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel, xmlModel,
                initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns,
                namedParamHints, stackDigest, hasDollarRawSegments, null, null,
                placeholderParamNames, duplicateParamNames);
    }

    public PreviewResult(String sql, String compactSql,
                         List<String> unresolvedParams,
                         String paramTable, WrapperType wrapperType,
                         String tableName, List<String> columns) {
        this(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, null, columns,
                Map.of(), null, null, List.of(), List.of(), null, null, Map.of(), null, null, null, null);
    }

    /** 日志识别通道便捷构造（T-HistParam F3 toPreviewResult：非默认字段显式传参，其余同 Kotlin data class 默认值）。 */
    public PreviewResult(String sql, String compactSql, List<String> unresolvedParams,
                         String paramTable, WrapperType wrapperType, String tableName, String warning,
                         List<ParamHint> paramHints, Map<String, String> initialParamValues) {
        this(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning,
                List.of(), Map.of(), null, null, paramHints, List.of(), null, null,
                initialParamValues, null, null, null, null);
    }

    public String getSql() {
        return sql;
    }

    public String getCompactSql() {
        return compactSql;
    }

    public List<String> getUnresolvedParams() {
        return unresolvedParams;
    }

    public String getParamTable() {
        return paramTable;
    }

    public WrapperType getWrapperType() {
        return wrapperType;
    }

    public String getTableName() {
        return tableName;
    }

    public String getWarning() {
        return warning;
    }

    public List<String> getColumns() {
        return columns;
    }

    public Map<String, String> getColumnComments() {
        return columnComments;
    }

    public String getTableComment() {
        return tableComment;
    }

    public SqlPreviewModel getPreviewModel() {
        return previewModel;
    }

    public List<ParamHint> getParamHints() {
        return paramHints;
    }

    public List<TableInfo> getCandidateTables() {
        return candidateTables;
    }

    public BatchModel getBatchModel() {
        return batchModel;
    }

    public XmlPreviewModel getXmlModel() {
        return xmlModel;
    }

    public Map<String, String> getInitialParamValues() {
        return initialParamValues;
    }

    public List<PerfWarning> getPerfWarnings() {
        return perfWarnings;
    }

    public List<FillClause> getFillClauses() {
        return fillClauses;
    }

    public String getPreviousSql() {
        return previousSql;
    }

    public List<PagesColumn> getPagesColumns() {
        return pagesColumns;
    }

    public Map<String, ParamHint> getNamedParamHints() {
        return namedParamHints;
    }

    public String getStackDigest() {
        return stackDigest;
    }

    /** T-StackBizFrame S3：产生该 SQL 的线程名（agent 通道透传；null = 未知，标题退回纯「调用栈」）。 */
    public String getThreadName() {
        return threadName;
    }

    public boolean isHasDollarRawSegments() {
        return hasDollarRawSegments;
    }

    public List<String> getPlaceholderParamNames() {
        return placeholderParamNames;
    }

    public Set<String> getDuplicateParamNames() {
        return duplicateParamNames;
    }

    /** R12 T-PaginationSim：分页 COUNT 包裹 SQL（null = 无）。 */
    public String getCountSql() {
        return countSql;
    }

    /** R12 T-PaginationSim：分页 LIMIT 行（null = 无；面板重渲染路径复用）。 */
    public String getPaginationLimitLine() {
        return paginationLimitLine;
    }

    /** T-OracleLimitShape D-5：分页模型（null = 未分页 / 已含手写 LIMIT / 开关关闭）。 */
    public LimitClause getPaginationLimitClause() {
        return paginationLimitClause;
    }

    /**
     * T-OracleLimitShape 第二步：本次预览是否带<b>分页后处理</b>（尾段行或包装模型任一非空）。
     *
     * <p>面板两处判据（{@code isDialectNeutralCarrier} 的载体判定、目标方言重渲染闸门）用的是
     * 「有没有分页后处理」这一事实，与形态无关——包装形态没有尾段行，收敛到本属性。</p>
     */
    public boolean isHasPaginationLimit() {
        return paginationLimitLine != null || paginationLimitClause != null;
    }

    /** F-1 修复：JOIN 图标签页的独立语句载体（null = 无 JOIN / 不画图）。 */
    public SelectStatement getDiagramStatement() {
        return diagramStatement;
    }

    /** 参数历史缓存键的稳定指纹种子（null = 回落 sql）。 */
    public String getHistoryFingerprintSeed() {
        return historyFingerprintSeed;
    }

    public List<String> getPaginationParamSources() {
        return paginationParamSources;
    }

    public Dialect getRenderedDialect() {
        return renderedDialect;
    }

    public DialectDecisionEngine.Decision getDialectDecision() {
        return dialectDecision;
    }

    public String getHistoryEntryId() {
        return historyEntryId;
    }

    public void setHistoryEntryId(String historyEntryId) {
        this.historyEntryId = historyEntryId != null ? historyEntryId : "";
    }

    public String getActualSql() {
        return actualSql;
    }

    public void setActualSql(String actualSql) {
        this.actualSql = actualSql;
    }

    public String getOriginScopeKey() {
        return originScopeKey;
    }

    public void setOriginScopeKey(String originScopeKey) {
        this.originScopeKey = originScopeKey != null ? originScopeKey : "";
    }

    /** T-PagesHql：源语言（默认 SQL = 未发生语言转换；HQL = 由 HQL 原文转换而来）。 */
    public SourceLanguage getSourceLanguage() {
        return sourceLanguage;
    }

    /** T-PagesHql：转换前的原文（仅 sourceLanguage 非 SQL 时非空）；面板「原文」只读页签展示。 */
    public String getOriginalSql() {
        return originalSql;
    }

    /** T-PagesHql：转换降级清单（空表 = 无降级）。 */
    public List<String> getDegradations() {
        return degradations;
    }

    /** T-RuntimeSlotFill 券 A：本次预览里的可回填运行期占位（空表 = 无运行期占位）。 */
    public List<RuntimeSlot> getRuntimeSlots() {
        return runtimeSlots;
    }

    /** T-DollarPlainSqlBanner D252：{@code ${}} raw 段站点计数（非 XML 形态横幅数据源；0 = 无直替）。 */
    public int getDollarRawCount() {
        return dollarRawCount;
    }

    /** T-PreviewActionRow D-4：引用但未定义的 {@code <sql id>} 片段（空表 = 无缺失）。 */
    public List<String> getMissingFragmentIds() {
        return missingFragmentIds;
    }

    /** D328 D3：注解链 MP 占位片段来源摘要（null = 本链没有 MP 占位）。 */
    public String getEwFragmentSource() {
        return ewFragmentSource;
    }

    /** T-RawWrapperEntity P1：消费方法形参回推的实体来源；见字段注。 */
    public WrapperEntityOrigin getEntityOrigin() {
        return entityOrigin;
    }

    /**
     * 本次预览是否带<b>分页后处理</b>（尾段行 {@link #paginationLimitLine} 或包装模型
     * {@link #paginationLimitClause} 任一非空）。
     *
     * <p>面板两处判据（{@code DialectGateRenderDialect.isDialectNeutralCarrier} 的载体判定、目标方言
     * 重渲染闸门）用的是「有没有分页后处理」这一事实，与「形态是尾段还是包装」无关——T-OracleLimitShape
     * 第二步起包装形态没有尾段行，故收敛到本属性，别在调用点各自拼 {@code != null}。</p>
     */
    public boolean hasPaginationLimit() {
        return paginationLimitLine != null || paginationLimitClause != null;
    }


    /**
     * Kotlin data class {@code copy(dollarRawCount = …)} 的全量保留等价——
     * {@link cn.song.mybatisplus.visualizer.ui.standalone.StandaloneSqlSourceResolver} 裸 SQL 链单点引用
     * （闸门信号已由 {@code hasDollarRawSegments} 先行给定）。
     */
    public PreviewResult withDollarRawCount(int newDollarRawCount) {
        return new PreviewResult(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning,
                columns, columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel,
                xmlModel, initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns,
                namedParamHints, stackDigest, threadName, hasDollarRawSegments, countSql, paginationLimitLine,
                placeholderParamNames, duplicateParamNames, diagramStatement, historyFingerprintSeed,
                paginationParamSources, renderedDialect, dialectDecision, historyEntryId, actualSql,
                sourceLanguage, originalSql, degradations, runtimeSlots,
                retryWhenIndexReady, m2AwaitKey, informationalWarning,
                ibatisParamModel, rerender, decidingConsumption, otherConsumptions,
                statementTypeOptions, statementTypeSwitch, newDollarRawCount, missingFragmentIds, paginationLimitClause, ewFragmentSource, entityOrigin);
    }

    /**
     * Kotlin data class {@code copy(missingFragmentIds = …)} 的全量保留等价——
     * {@code StandaloneSqlSourceResolver.withMissingFragments} 单点引用，其余字段逐项保留。
     */
    public PreviewResult withMissingFragmentIds(List<String> newMissingFragmentIds) {
        return new PreviewResult(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning,
                columns, columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel,
                xmlModel, initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns,
                namedParamHints, stackDigest, threadName, hasDollarRawSegments, countSql, paginationLimitLine,
                placeholderParamNames, duplicateParamNames, diagramStatement, historyFingerprintSeed,
                paginationParamSources, renderedDialect, dialectDecision, historyEntryId, actualSql,
                sourceLanguage, originalSql, degradations, runtimeSlots,
                retryWhenIndexReady, m2AwaitKey, informationalWarning,
                ibatisParamModel, rerender, decidingConsumption, otherConsumptions,
                statementTypeOptions, statementTypeSwitch, dollarRawCount, newMissingFragmentIds,
                paginationLimitClause, ewFragmentSource, entityOrigin);
    }

    /** effectiveDialect：previewModel/batchModel 方言优先，缺省取本次渲染瞬态方言。 */
    public Dialect getEffectiveDialect() {
        if (previewModel != null && previewModel.getDialect() != null) {
            return previewModel.getDialect();
        }
        if (batchModel != null && batchModel.getDialect() != null) {
            return batchModel.getDialect();
        }
        return renderedDialect;
    }

    public PreviewResult copy(String sql, String compactSql, List<String> unresolvedParams, String paramTable,
                              WrapperType wrapperType, String tableName, String warning, List<String> columns,
                              Map<String, String> columnComments, String tableComment, SqlPreviewModel previewModel,
                              List<ParamHint> paramHints, List<TableInfo> candidateTables, BatchModel batchModel,
                              XmlPreviewModel xmlModel, Map<String, String> initialParamValues,
                              List<PerfWarning> perfWarnings, List<FillClause> fillClauses, String previousSql,
                              List<PagesColumn> pagesColumns) {
        return new PreviewResult(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning, columns,
                columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel, xmlModel,
                initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns, namedParamHints,
                stackDigest, hasDollarRawSegments, countSql, paginationLimitLine, placeholderParamNames,
                duplicateParamNames, diagramStatement, historyFingerprintSeed);
    }

    public PreviewResult copy(String sql, String compactSql, List<String> unresolvedParams, String paramTable,
                              WrapperType wrapperType, String tableName, String warning, List<String> columns,
                              Map<String, String> columnComments, String tableComment, SqlPreviewModel previewModel,
                              List<ParamHint> paramHints, List<TableInfo> candidateTables, BatchModel batchModel,
                              XmlPreviewModel xmlModel, Map<String, String> initialParamValues,
                              List<PerfWarning> perfWarnings, List<FillClause> fillClauses, String previousSql,
                              List<PagesColumn> pagesColumns, Map<String, ParamHint> namedParamHints) {
        return new PreviewResult(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning, columns,
                columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel, xmlModel,
                initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns, namedParamHints,
                stackDigest, hasDollarRawSegments, countSql, paginationLimitLine, placeholderParamNames,
                duplicateParamNames, diagramStatement, historyFingerprintSeed);
    }

    // ------------------------------------------------------------------
    // 本轮新增字段的定向派生（Kotlin data class copy 的具名实参等价）
    // ------------------------------------------------------------------

    /**
     * T-Ibatis2Gap 券 A：挂 iBatis 参数模型与重渲染回调的派生（其余字段全量保留）。
     */
    public PreviewResult withIbatisExtras(IbatisParamModel paramModel,
                                          Function1<PreviewRerenderInput, PreviewResult> rerenderFn) {
        return new PreviewResult(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning,
                columns, columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel,
                xmlModel, initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns,
                namedParamHints, stackDigest, threadName, hasDollarRawSegments, countSql, paginationLimitLine,
                placeholderParamNames, duplicateParamNames, diagramStatement, historyFingerprintSeed,
                paginationParamSources, renderedDialect, dialectDecision, historyEntryId, actualSql,
                sourceLanguage, originalSql, degradations, runtimeSlots,
                retryWhenIndexReady, m2AwaitKey, informationalWarning,
                paramModel, rerenderFn, decidingConsumption, otherConsumptions,
                statementTypeOptions, statementTypeSwitch, dollarRawCount, missingFragmentIds, paginationLimitClause, ewFragmentSource, entityOrigin);
    }

    /**
     * UI-001：替换告警行并显式指定信息级档位的派生（T-IbatisFix2 修复三的失败档产物）。
     */
    /** E5：实体解析降级清单随结果透传（其余字段全量保留）。 */
    public PreviewResult withDegradations(java.util.List<String> newDegradations) {
        return new PreviewResult(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning,
                columns, columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel,
                xmlModel, initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns,
                namedParamHints, stackDigest, threadName, hasDollarRawSegments, countSql, paginationLimitLine,
                placeholderParamNames, duplicateParamNames, diagramStatement, historyFingerprintSeed,
                paginationParamSources, renderedDialect, dialectDecision, historyEntryId, actualSql,
                sourceLanguage, originalSql, newDegradations, runtimeSlots,
                retryWhenIndexReady, m2AwaitKey, informationalWarning,
                ibatisParamModel, rerender, decidingConsumption, otherConsumptions,
                statementTypeOptions, statementTypeSwitch, dollarRawCount, missingFragmentIds, paginationLimitClause, ewFragmentSource, entityOrigin);
    }

    public PreviewResult withWarning(String newWarning, boolean newInformational) {
        return new PreviewResult(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, newWarning,
                columns, columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel,
                xmlModel, initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns,
                namedParamHints, stackDigest, threadName, hasDollarRawSegments, countSql, paginationLimitLine,
                placeholderParamNames, duplicateParamNames, diagramStatement, historyFingerprintSeed,
                paginationParamSources, renderedDialect, dialectDecision, historyEntryId, actualSql,
                sourceLanguage, originalSql, degradations, runtimeSlots,
                retryWhenIndexReady, m2AwaitKey, newInformational,
                ibatisParamModel, rerender, decidingConsumption, otherConsumptions,
                statementTypeOptions, statementTypeSwitch, dollarRawCount, missingFragmentIds, paginationLimitClause, ewFragmentSource, entityOrigin);
    }

    /**
     * Kotlin data class {@code copy(perfWarnings = …)} 的全量保留等价（T-SqlPreviewStandalone：
     * 独立工作台「粘贴即体检」把静态性能检查结果并进预览产物）。
     */
    public PreviewResult withPerfWarnings(java.util.List<PerfWarning> newPerfWarnings) {
        return new PreviewResult(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning,
                columns, columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel,
                xmlModel, initialParamValues, newPerfWarnings, fillClauses, previousSql, pagesColumns,
                namedParamHints, stackDigest, threadName, hasDollarRawSegments, countSql, paginationLimitLine,
                placeholderParamNames, duplicateParamNames, diagramStatement, historyFingerprintSeed,
                paginationParamSources, renderedDialect, dialectDecision, historyEntryId, actualSql,
                sourceLanguage, originalSql, degradations, runtimeSlots,
                retryWhenIndexReady, m2AwaitKey, informationalWarning,
                ibatisParamModel, rerender, decidingConsumption, otherConsumptions,
                statementTypeOptions, statementTypeSwitch, dollarRawCount, missingFragmentIds, paginationLimitClause, ewFragmentSource, entityOrigin);
    }

    /**
     * Kotlin data class {@code copy(renderedDialect = …, dialectDecision = …)} 的全量保留等价——
     * 其余字段（含后加的 rerender/ibatisParamModel/informationalWarning/判型字段/源语言字段等）逐项保留。
     * 方言解析入口 ({@code PreviewDialectResolver.copyWith}) 必须走本方法，否则短参构造会丢掉这些尾字段。
     */
    public PreviewResult copyWithDialect(Dialect newDialect,
                                         DialectDecisionEngine.Decision newDecision) {
        return new PreviewResult(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning,
                columns, columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel,
                xmlModel, initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns,
                namedParamHints, stackDigest, threadName, hasDollarRawSegments, countSql, paginationLimitLine,
                placeholderParamNames, duplicateParamNames, diagramStatement, historyFingerprintSeed,
                paginationParamSources, newDialect, newDecision, historyEntryId, actualSql,
                sourceLanguage, originalSql, degradations, runtimeSlots,
                retryWhenIndexReady, m2AwaitKey, informationalWarning,
                ibatisParamModel, rerender, decidingConsumption, otherConsumptions,
                statementTypeOptions, statementTypeSwitch, dollarRawCount, missingFragmentIds, paginationLimitClause, ewFragmentSource, entityOrigin);
    }

    /**
     * T-PreviewStmtTypeScope：派生出携带判型依据 / 候选集 / 可切换档位的新结果
     * （Kotlin data class {@code copy(decidingConsumption, otherConsumptions, statementTypeOptions,
     * statementTypeSwitch = …)} 的 Java 等价），其余字段全量保留。
     */
    public PreviewResult withStatementTypeInfo(WrapperConsumption deciding,
                                                List<WrapperConsumption> others,
                                                List<ConsumptionKind> options,
                                                Function1<ConsumptionKind, PreviewResult> switcher) {
        return new PreviewResult(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning,
                columns, columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel,
                xmlModel, initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns,
                namedParamHints, stackDigest, threadName, hasDollarRawSegments, countSql, paginationLimitLine,
                placeholderParamNames, duplicateParamNames, diagramStatement, historyFingerprintSeed,
                paginationParamSources, renderedDialect, dialectDecision, historyEntryId, actualSql,
                sourceLanguage, originalSql, degradations, runtimeSlots,
                retryWhenIndexReady, m2AwaitKey, informationalWarning,
                ibatisParamModel, rerender, deciding, others, options, switcher,
                // sync183：尾字段补齐（原缺 → entityOrigin/dollarRawCount 等经本方法派生后丢失）
                dollarRawCount, missingFragmentIds, paginationLimitClause, ewFragmentSource, entityOrigin);
    }

    /** T-PreviewStmtTypeScope：派生出仅改写 sql/compactSql 的新结果（exists 外层包裹用），其余字段全量保留。 */
    public PreviewResult withSql(String newSql, String newCompactSql) {
        return new PreviewResult(newSql, newCompactSql, unresolvedParams, paramTable, wrapperType, tableName, warning,
                columns, columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel,
                xmlModel, initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns,
                namedParamHints, stackDigest, threadName, hasDollarRawSegments, countSql, paginationLimitLine,
                placeholderParamNames, duplicateParamNames, diagramStatement, historyFingerprintSeed,
                paginationParamSources, renderedDialect, dialectDecision, historyEntryId, actualSql,
                sourceLanguage, originalSql, degradations, runtimeSlots,
                retryWhenIndexReady, m2AwaitKey, informationalWarning,
                ibatisParamModel, rerender, decidingConsumption, otherConsumptions,
                statementTypeOptions, statementTypeSwitch, dollarRawCount, missingFragmentIds, paginationLimitClause, ewFragmentSource, entityOrigin);
    }

    /**
     * 本轮两个新尾字段（{@code paginationLimitClause} / {@code ewFragmentSource}）的定向派生
     * （Kotlin data class copy 具名实参等价），其余字段全量保留。
     */
    public PreviewResult withLimitClauseAndEwSource(LimitClause newLimitClause, String newEwFragmentSource) {
        return new PreviewResult(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning,
                columns, columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel,
                xmlModel, initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns,
                namedParamHints, stackDigest, threadName, hasDollarRawSegments, countSql, paginationLimitLine,
                placeholderParamNames, duplicateParamNames, diagramStatement, historyFingerprintSeed,
                paginationParamSources, renderedDialect, dialectDecision, historyEntryId, actualSql,
                sourceLanguage, originalSql, degradations, runtimeSlots,
                retryWhenIndexReady, m2AwaitKey, informationalWarning,
                ibatisParamModel, rerender, decidingConsumption, otherConsumptions,
                statementTypeOptions, statementTypeSwitch, dollarRawCount, missingFragmentIds,
                newLimitClause, newEwFragmentSource, entityOrigin);
    }

    /** T-PreviewOpenPerfM2 M9：索引未就绪时的重试闭包（null = 无需重试）。 */
    public Function0<PreviewResult> getRetryWhenIndexReady() {
        return retryWhenIndexReady;
    }

    /** T-StartupReadLockFreeze §14.8：M2 转后台的等待 key（null = 无需等待）。 */
    public String getM2AwaitKey() {
        return m2AwaitKey;
    }

    /** UI-001：warning 是否为信息性说明（非渲染失败）。 */
    public boolean isInformationalWarning() {
        return informationalWarning;
    }

    /** T-Ibatis2Gap 券 A：iBatis 参数/条件行清单（null = 非 iBatis 预览）。 */
    public IbatisParamModel getIbatisParamModel() {
        return ibatisParamModel;
    }

    /** T-Ibatis2Gap 券 A：模型级重渲染回调（null = 无该能力）。 */
    public Function1<PreviewRerenderInput, PreviewResult> getRerender() {
        return rerender;
    }

    /** T-PreviewStmtTypeScope：本次判型命中的消费调用（null = 该链上没有消费）。 */
    public WrapperConsumption getDecidingConsumption() {
        return decidingConsumption;
    }

    /** T-PreviewStmtTypeScope：全部消费调用候选集。 */
    public List<WrapperConsumption> getOtherConsumptions() {
        return otherConsumptions;
    }

    /** T-PreviewStmtTypeScope D-3：可切换的预览档位。 */
    public List<ConsumptionKind> getStatementTypeOptions() {
        return statementTypeOptions;
    }

    /** T-PreviewStmtTypeScope D-3：按档位重算的闭包（null = 不可切换）。 */
    public Function1<ConsumptionKind, PreviewResult> getStatementTypeSwitch() {
        return statementTypeSwitch;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof PreviewResult)) {
            return false;
        }
        PreviewResult that = (PreviewResult) o;
        return Objects.equals(sql, that.sql)
                && Objects.equals(compactSql, that.compactSql)
                && Objects.equals(unresolvedParams, that.unresolvedParams)
                && Objects.equals(paramTable, that.paramTable)
                && wrapperType == that.wrapperType
                && Objects.equals(tableName, that.tableName)
                && Objects.equals(warning, that.warning)
                && Objects.equals(columns, that.columns)
                && Objects.equals(columnComments, that.columnComments)
                && Objects.equals(tableComment, that.tableComment)
                && Objects.equals(previewModel, that.previewModel)
                && Objects.equals(paramHints, that.paramHints)
                && Objects.equals(candidateTables, that.candidateTables)
                && Objects.equals(batchModel, that.batchModel)
                && Objects.equals(xmlModel, that.xmlModel)
                && Objects.equals(initialParamValues, that.initialParamValues)
                && Objects.equals(perfWarnings, that.perfWarnings)
                && Objects.equals(fillClauses, that.fillClauses)
                && Objects.equals(previousSql, that.previousSql)
                && Objects.equals(pagesColumns, that.pagesColumns)
                && Objects.equals(namedParamHints, that.namedParamHints)
                && Objects.equals(stackDigest, that.stackDigest)
                && Objects.equals(threadName, that.threadName)
                && hasDollarRawSegments == that.hasDollarRawSegments
                && Objects.equals(countSql, that.countSql)
                && Objects.equals(paginationLimitLine, that.paginationLimitLine)
                && Objects.equals(paginationLimitClause, that.paginationLimitClause)
                && Objects.equals(placeholderParamNames, that.placeholderParamNames)
                && Objects.equals(ewFragmentSource, that.ewFragmentSource)
                && Objects.equals(duplicateParamNames, that.duplicateParamNames)
                && Objects.equals(diagramStatement, that.diagramStatement)
                && Objects.equals(historyFingerprintSeed, that.historyFingerprintSeed)
                && sourceLanguage == that.sourceLanguage
                && Objects.equals(originalSql, that.originalSql)
                && Objects.equals(degradations, that.degradations)
                && Objects.equals(runtimeSlots, that.runtimeSlots)
                && dollarRawCount == that.dollarRawCount
                && Objects.equals(missingFragmentIds, that.missingFragmentIds)
                && Objects.equals(paginationLimitClause, that.paginationLimitClause)
                && Objects.equals(ewFragmentSource, that.ewFragmentSource)
                && Objects.equals(entityOrigin, that.entityOrigin);
    }

    @Override
    public int hashCode() {
        return Objects.hash(sql, compactSql, unresolvedParams, paramTable, wrapperType, tableName, warning, columns,
                columnComments, tableComment, previewModel, paramHints, candidateTables, batchModel, xmlModel,
                initialParamValues, perfWarnings, fillClauses, previousSql, pagesColumns, namedParamHints,
                stackDigest, threadName, hasDollarRawSegments, countSql, paginationLimitLine, placeholderParamNames,
                duplicateParamNames, diagramStatement, historyFingerprintSeed,
                sourceLanguage, originalSql, degradations, runtimeSlots, dollarRawCount, missingFragmentIds,
                paginationLimitClause, ewFragmentSource, entityOrigin);
    }

    @Override
    public String toString() {
        return "PreviewResult(sql=" + sql + ", compactSql=" + compactSql + ", unresolvedParams=" + unresolvedParams
                + ", paramTable=" + paramTable + ", wrapperType=" + wrapperType + ", tableName=" + tableName
                + ", warning=" + warning + ", columns=" + columns + ", columnComments=" + columnComments
                + ", tableComment=" + tableComment + ", previewModel=" + previewModel + ", paramHints=" + paramHints
                + ", candidateTables=" + candidateTables + ", batchModel=" + batchModel + ", xmlModel=" + xmlModel
                + ", initialParamValues=" + initialParamValues + ", perfWarnings=" + perfWarnings + ", fillClauses="
                + fillClauses + ", previousSql=" + previousSql + ", pagesColumns=" + pagesColumns
                + ", namedParamHints=" + namedParamHints + ", stackDigest=" + stackDigest
                + ", threadName=" + threadName
                + ", hasDollarRawSegments=" + hasDollarRawSegments
                + ", countSql=" + countSql
                + ", paginationLimitLine=" + paginationLimitLine
                + ", paginationLimitClause=" + paginationLimitClause
                + ", placeholderParamNames=" + placeholderParamNames
                + ", duplicateParamNames=" + duplicateParamNames
                + ", diagramStatement=" + diagramStatement
                + ", historyFingerprintSeed=" + historyFingerprintSeed
                + ", sourceLanguage=" + sourceLanguage
                + ", originalSql=" + originalSql
                + ", degradations=" + degradations
                + ", runtimeSlots=" + runtimeSlots
                + ", dollarRawCount=" + dollarRawCount
                + ", missingFragmentIds=" + missingFragmentIds
                + ", paginationLimitClause=" + paginationLimitClause
                + ", ewFragmentSource=" + ewFragmentSource
                + ", entityOrigin=" + entityOrigin + ")";
    }
}
