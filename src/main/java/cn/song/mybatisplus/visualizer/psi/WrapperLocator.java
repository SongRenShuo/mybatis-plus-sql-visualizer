package cn.song.mybatisplus.visualizer.psi;

import cn.song.mybatisplus.visualizer.model.ColumnInfo;
import cn.song.mybatisplus.visualizer.model.ConsumptionKind;
import cn.song.mybatisplus.visualizer.model.LimitClause;
import cn.song.mybatisplus.visualizer.model.SqlValue;
import cn.song.mybatisplus.visualizer.model.TableInfo;
import cn.song.mybatisplus.visualizer.model.WrapperCall;
import cn.song.mybatisplus.visualizer.model.WrapperChain;
import cn.song.mybatisplus.visualizer.model.WrapperConsumption;
import cn.song.mybatisplus.visualizer.model.WrapperEntityOrigin;
import cn.song.mybatisplus.visualizer.model.WrapperType;
import cn.song.mybatisplus.visualizer.util.NamingStrategy;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiAssignmentExpression;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassObjectAccessExpression;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiExpressionList;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiIfStatement;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiLocalVariable;
import com.intellij.psi.PsiLambdaExpression;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiMethodReferenceExpression;
import com.intellij.psi.PsiNewExpression;
import com.intellij.psi.PsiParameter;
import com.intellij.psi.PsiParameterList;
import com.intellij.psi.PsiReferenceExpression;
import com.intellij.psi.PsiReturnStatement;
import com.intellij.psi.PsiStatement;
import com.intellij.psi.PsiType;
import com.intellij.psi.PsiTypeParameter;
import com.intellij.psi.PsiVariable;
import com.intellij.psi.search.searches.ReferencesSearch;
import com.intellij.psi.util.PsiTreeUtil;
import kotlin.Pair;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Wrapper 定位器（M1-02，F-01 入口）：从光标所在元素定位 Wrapper 调用链。
 *
 * <p>支持三种写法（对照 docs/项目介绍.md）：</p>
 * <ol>
 *  <li>链式：{@code new LambdaQueryWrapper<Entity>().eq(...).like(...)}</li>
 *  <li>分步：{@code LambdaQueryWrapper<Entity> wrapper = new LambdaQueryWrapper<>(); wrapper.eq(...)}</li>
 *  <li>混合：初始化链 + 后续分步调用</li>
 * </ol>
 *
 * <p>当前实现聚焦 Java PSI（项目示例为 Java 代码）；Kotlin 文件支持列入后续里程碑。</p>
 */
public final class WrapperLocator {

    private WrapperLocator() {}

    /**
     * D264 修 4：链内出现「非条件方法」时的留痕通道。
     *
     * <p>只在预览链路（buildChain 等 private 收集函数）里写，不进 gutter 热路径；
     * 留痕的意义是让「某个调用被判定为伪条件而剔除」这件事可被查证——
     * 计划 §二 L16 指出核心四文件原本零 Logger，本轮在此开一个口子（仅 debug）。</p>
     */
    private static final com.intellij.openapi.diagnostic.Logger LOG =
        com.intellij.openapi.diagnostic.Logger.getInstance(WrapperLocator.class);

    /**
     * D264 修 1：跨方法展开（helper 递归 / return 裸变量 / 参数链递归）的<b>独立</b>深度上限。
     *
     * <p>与 {@code WRAPPER_SUPER_CHAIN_MAX_DEPTH}（类型父链语义，8）刻意分开：两者语义不同，
     * 复用会让类型链的调整牵制条件展开深度（计划 §六之二「低」区已点名）。
     * 量级对齐 {@code ExpressionEvaluator.MAX_TRACE_DEPTH} = 5。</p>
     */
    private static final int WRAPPER_CROSS_METHOD_MAX_DEPTH = 5;

    /**
     * D264：链上一条调用 + 它在<b>锚点文件坐标系</b>里的逻辑位置。
     *
     * <p>跨方法展开出来的调用，其 {@code textRange} 属于 helper 文件，与调用方的赋值点偏移<b>不可比</b>——
     * 这正是 R4 实测 {@code [ne]}、R8 实测 {@code []}（同语料只因类声明顺序不同而结果不同）的根因。
     * 因此所有排序与重新赋值分段一律用 {@link #orderOffset}/{@link #subOrder}（锚点文件的逻辑坐标），
     * 不用调用自身的源码偏移。</p>
     */
    private static final class ChainCallEntry {
        final PsiMethodCallExpression call;
        /** 逻辑位置：本地调用取其自身 endOffset，展开调用取 helper 调用点的 endOffset。 */
        final int orderOffset;
        /** 同一逻辑位置内的展开顺序（helper 体内「自上而下 + 递归就地插入」的序号）。 */
        final int subOrder;
        /** 展开路径留痕（{@code 调用点@offset>helper方法名/...}），仅用于排障与去重诊断。 */
        final String path;
        /** D315：本次展开携带的「形参 → 调用点实参」替换表（空 = 本地调用，零影响）。 */
        final Map<PsiParameter, PsiExpression> argSubstitutions;

        ChainCallEntry(PsiMethodCallExpression call, int orderOffset, int subOrder, String path) {
            this(call, orderOffset, subOrder, path, Map.of());
        }

        ChainCallEntry(PsiMethodCallExpression call, int orderOffset, int subOrder, String path,
                       Map<PsiParameter, PsiExpression> argSubstitutions) {
            this.call = call;
            this.orderOffset = orderOffset;
            this.subOrder = subOrder;
            this.path = path;
            this.argSubstitutions = argSubstitutions;
        }
    }

    /**
     * D316：lambda 体内的跨方法展开产物（供 {@link ArgResolver#resolveNestedLambda} 消费）。
     *
     * @param call          展开得到的 helper 方法体条件调用
     * @param substitutions 该调用携带的形参替换表（与 D315 同一套，helper 内的列/值形参同样能回填）
     * @param helperCall    展开入口——lambda 体内那次「把形参交给工具方法」的调用。
     *                      它不是条件：表达式体 lambda 里它会被当成链收进来，消费方按身份剔除。
     */
    static final class ExpandedFlowCall {
        final PsiMethodCallExpression call;
        final Map<PsiParameter, PsiExpression> substitutions;
        final PsiMethodCallExpression helperCall;

        ExpandedFlowCall(PsiMethodCallExpression call, Map<PsiParameter, PsiExpression> substitutions,
                         PsiMethodCallExpression helperCall) {
            this.call = call;
            this.substitutions = substitutions;
            this.helperCall = helperCall;
        }
    }

    // ------------------------------------------------------------------
    // 定位入口
    // ------------------------------------------------------------------

    /**
     * 从锚点元素定位并解析 Wrapper 调用链。
     *
     * @param anchor 光标所在元素（编辑器 PSI 元素）
     * @return 调用链模型；未找到 Wrapper 或类型不支持时返回 null
     */
    public static WrapperChain locate(PsiElement anchor) {
        LocatedWrapper located = locateWithTable(anchor);
        return located != null ? located.getChain() : null;
    }

    /**
     * 定位并同时返回实体表信息（供 converter 全链路使用）。
     *
     * <p>支持三类 Wrapper 来源：</p>
     * <ul>
     *  <li>变量声明（{@code LambdaQueryWrapper<X> w = ...}，含分步续链）</li>
     *  <li>内联 new 表达式（{@code list(new MPJLambdaQueryWrapper<X>().select(...).eq(...))}，无变量）</li>
     *  <li>Wrappers 静态工厂 / 服务链（{@code Wrappers.<X>lambdaQuery()...} / {@code service.lambdaQuery()...}）</li>
     * </ul>
     * T-M23.7：末尾追加 {@link #locateFromChainCall} 兜底——链中/链尾（eq/list 调用处）任意位置定位。
     */
    /**
     * 旧 2 参形态（T-PreviewStmtTypeScope 前签名，存量调用点兼容）：委托新 3 参传 {@code null}。
     */
    public static LocatedWrapper locateWithTable(PsiElement anchor, boolean resolveVariables) {
        return locateWithTable(anchor, resolveVariables, null);
    }

    /**
     * 定位并同时返回实体表信息（T-PreviewStmtTypeScope 新签名）。
     *
     * @param preferredConsumption T-PreviewStmtTypeScope D-3：强制档位（面板「预览目标」切换用）；
     *                             null = 按 D-2 判型（锚点位置选判型依据）
     */
    public static LocatedWrapper locateWithTable(PsiElement anchor, boolean resolveVariables,
                                                 ConsumptionKind preferredConsumption) {
        // Kotlin 文本检测不产出可生成 SQL 的链（无可靠表名与列/值实参），直接短路
        String fileExtension = null;
        if (anchor.getContainingFile() != null && anchor.getContainingFile().getVirtualFile() != null) {
            fileExtension = anchor.getContainingFile().getVirtualFile().getExtension();
        }
        if ("kt".equals(fileExtension) || "kts".equals(fileExtension)) return null;

        PsiVariable variable = findWrapperVariable(anchor);
        if (variable != null) return buildChain(variable, resolveVariables, anchor, preferredConsumption);
        PsiNewExpression newExpr = findWrapperNewExpression(anchor);
        if (newExpr != null) return buildChainFromNew(newExpr, resolveVariables, anchor, preferredConsumption);
        PsiMethodCallExpression factoryCall = findWrapperFactoryCall(anchor);
        if (factoryCall != null) return buildChainFromFactory(factoryCall, resolveVariables, anchor, preferredConsumption);
        return locateFromChainCall(anchor, resolveVariables, preferredConsumption);
    }

    /** 1 参便利重载（Kotlin 默认参数 {@code resolveVariables = true}）。 */
    public static LocatedWrapper locateWithTable(PsiElement anchor) {
        return locateWithTable(anchor, true);
    }

    // ------------------------------------------------------------------
    // T-M23.7：链中/链尾任意位置定位（eq/list 调用处）与选择区扫描
    // ------------------------------------------------------------------

    /**
     * 从<b>任意相关位置</b>定位 wrapper 链（用户需求：光标在 {@code eq} 调用处、{@code .list()} 调用处等
     * 链中/链尾也可触发）：
     * <ol>
     *  <li>沿 parent 链找<b>最近的方法调用</b>（含锚点自身）；</li>
     *  <li>沿 {@code methodExpression.qualifierExpression} <b>回溯到链首</b>（与工厂链收集同构）；</li>
     *  <li>链首判定（{@link #isChainHeadCall}）：new wrapper 构造 → {@link #buildChainFromNew}；
     *      Wrappers 工厂/服务链 → {@link #buildChainFromFactory}；</li>
     *  <li>非 wrapper 链首（普通方法调用，如 {@code helper.applyFilter(w)}）→ null（防误伤）。</li>
     * </ol>
     *
     * <p>仅用户显式触发（快捷键/右键）时调用，无 M10 daemon 性能红线。</p>
     */
    /** 旧 2 参形态（T-PreviewStmtTypeScope 前签名）：委托新 3 参传 {@code null}。 */
    private static LocatedWrapper locateFromChainCall(PsiElement anchor, boolean resolveVariables) {
        return locateFromChainCall(anchor, resolveVariables, null);
    }

    /**
     * T-PreviewStmtTypeScope 新签名。
     *
     * @param preferredConsumption D-3 强制档位；null = 按 D-2 判型
     */
    private static LocatedWrapper locateFromChainCall(PsiElement anchor, boolean resolveVariables,
                                                      ConsumptionKind preferredConsumption) {
        PsiMethodCallExpression call = null;
        for (PsiElement cur = anchor; cur != null; cur = cur.getParent()) {
            if (cur instanceof PsiMethodCallExpression) {
                call = (PsiMethodCallExpression) cur;
                break;
            }
        }
        if (call == null) return null;
        // 回溯到链首（qualifier 不再是方法调用为止）；至少含 call 自身，兜底自身
        PsiMethodCallExpression chainHead = call;
        while (true) {
            PsiExpression qualifier = chainHead.getMethodExpression().getQualifierExpression();
            if (qualifier instanceof PsiMethodCallExpression) {
                chainHead = (PsiMethodCallExpression) qualifier;
            } else {
                break;
            }
        }
        PsiExpression headQualifier = chainHead.getMethodExpression().getQualifierExpression();
        if (headQualifier instanceof PsiNewExpression) {
            PsiNewExpression newExpr = (PsiNewExpression) headQualifier;
            if (detectWrapperTypeDeep(newExpr.getType()) != null) {
                return buildChainFromNew(newExpr, resolveVariables, anchor, preferredConsumption);
            }
            return null;
        }
        if (isWrapperFactoryCall(chainHead)) {
            return buildChainFromFactory(chainHead, resolveVariables, anchor, preferredConsumption);
        }
        return null;
    }

    /**
     * T-M23.7：调用是否为 wrapper <b>链首</b>（new wrapper 构造链首 / 工厂·服务链首）。
     * 供选择区扫描（{@link #isSqlCandidate}）与 ConvertToSqlAction 复用（原 Kotlin internal）。
     */
    public static boolean isChainHeadCall(PsiMethodCallExpression call) {
        PsiExpression qualifier = call.getMethodExpression().getQualifierExpression();
        return (qualifier instanceof PsiNewExpression && detectWrapperTypeDeep(qualifier.getType()) != null)
            || isWrapperFactoryCall(call);
    }

    /** T-M23.7：链首 wrapper 类型（new 构造 → 构造类型；工厂/服务链 → 工厂类型）；非链首 null。 */
    private static WrapperType wrapperTypeOfChainHead(PsiMethodCallExpression call) {
        PsiExpression qualifier = call.getMethodExpression().getQualifierExpression();
        if (qualifier instanceof PsiNewExpression) {
            return detectWrapperTypeDeep(qualifier.getType());
        }
        if (isWrapperFactoryCall(call)) return factoryWrapperType(call);
        return null;
    }

    /**
     * T-M23.7：调用是否为 SQL 候选——<b>wrapper 链首</b> 或 <b>批量操作方法调用</b>
     * （{@code getById}/{@code save}/{@code removeById}/{@code selectAll} 等，注册表
     * {@link BatchOperationConverter} 批量方法名；用户实测：选择区含 {@code bannerService.getById(id)}
     * 时也应进多 SQL 选择列表）。供选择区扫描与 ConvertToSqlAction 复用（原 Kotlin internal）。
     * T-WriteFamily（R4）：写族新增的 {@code delete}/{@code update}/{@code remove} 措辞与链工厂/终结点撞名，
     * 须叠加「空 Wrapper 精确形态 + MP receiver」门（{@link BatchOperationConverter#isBatchOperationCall}），
     * 否则 {@code redisTemplate.delete(null)} / {@code list.remove(0)} 会进候选列表。
     */
    public static boolean isSqlCandidate(PsiMethodCallExpression call) {
        return isChainHeadCall(call) || BatchOperationConverter.isBatchOperationCall(call)
            || isMpjJoinConsumerCall(call);
    }

    /**
     * D256 M2：MPJ join 消费族方法名（{@code JoinMapper} / {@code MPJBaseService} 与自研 Service 封装的同名转发）。
     *
     * <p>这批名字<b>不进</b> {@link BatchOperationConverter} 的批量注册表——批量 SELECT 模板会拿首参
     * {@code XxxDTO.class} 当实体、产出 {@code WHERE id IN (?, ?, ...)} 的错误 SQL（M3 守卫兜底）；
     * 它们的 SQL 由 wrapper 链路径渲染，本集合只用于<b>锚点/候选入口</b>。
     * {@code selectJoinMaps} / {@code selectJoinMapsPage} 已在批量注册表且既有独立锚点契约，不在此列。</p>
     */
    public static final Set<String> MPJ_JOIN_CONSUMER_METHOD_NAMES =
        Set.of("selectJoinList", "selectJoinOne", "selectJoinMap", "selectJoinCount");

    /**
     * D256 M2：调用是否为 MPJ join 消费入口（锚点 / 选择区候选共用同一判定）。
     *
     * <p>三道门：方法名在 {@link #MPJ_JOIN_CONSUMER_METHOD_NAMES}、实参非空（无实参没有 SQL 可预览）、
     * receiver 属 MP Service/Mapper 家族（复用 {@link BatchOperationConverter#hasMpCrudReceiver}，
     * 普通类同名方法不亮）。</p>
     */
    public static boolean isMpjJoinConsumerCall(PsiMethodCallExpression call) {
        String name = call.getMethodExpression().getReferenceName();
        if (name == null || !MPJ_JOIN_CONSUMER_METHOD_NAMES.contains(name)) return false;
        if (call.getArgumentList().getExpressions().length == 0) return false;
        return BatchOperationConverter.hasMpCrudReceiver(call);
    }

    /**
     * T-M23.7：扫描选择区（offset 范围）内全部 SQL 候选调用（wrapper 链首 + 批量操作方法，
     * 按 offset 去重排序）——同一链的 eq/list 多处只计 1 个；批量方法（getById 等）单调用各计 1；
     * 嵌套子查询链首在实参子树内为独立链首（合理行为，文档化）。
     *
     * @param file  目标文件
     * @param start 选择区起始 offset（含）
     * @param end   选择区结束 offset（不含）
     */
    public static List<PsiMethodCallExpression> sqlCandidatesInRange(PsiFile file, int start, int end) {
        LinkedHashSet<Integer> seen = new LinkedHashSet<>();
        List<PsiMethodCallExpression> result = new ArrayList<>();
        List<PsiMethodCallExpression> calls = new ArrayList<>(
            PsiTreeUtil.collectElementsOfType(file, PsiMethodCallExpression.class));
        calls.sort(Comparator.comparingInt(c -> c.getTextRange().getStartOffset()));
        for (PsiMethodCallExpression call : calls) {
            int offset = call.getTextRange().getStartOffset();
            if (offset >= start && offset < end && isSqlCandidate(call) && seen.add(offset)) {
                result.add(call);
            }
        }
        return result;
    }

    /**
     * T-M23.7：多 SQL 选择列表项摘要：{@code L{行号} {Wrapper 类型} {表名}}（wrapper 链首）/
     * {@code L{行号} {方法名}}（批量方法调用，如 {@code L18 getById}）。行号按文档行（1-based）。
     */
    public static String sqlCandidateSummary(PsiMethodCallExpression call) {
        int line = 0;
        try {
            var doc = PsiDocumentManager.getInstance(call.getProject()).getDocument(call.getContainingFile());
            if (doc != null) line = doc.getLineNumber(call.getTextRange().getStartOffset()) + 1;
        } catch (Throwable ignored) {
            // 兜底 0
        }
        if (isChainHeadCall(call)) {
            WrapperType type = wrapperTypeOfChainHead(call);
            String typeName = type != null ? type.name() : "?";
            LocatedWrapper located = locateWithTable(call);
            String tableName = located != null && located.getTable() != null ? located.getTable().getTableName() : null;
            return "L" + line + " " + typeName + (tableName != null ? "  " + tableName : "");
        }
        String refName = call.getMethodExpression().getReferenceName();
        return "L" + line + " " + (refName != null ? refName : "?");
    }

    /**
     * T-M23.8：候选调用所在<b>代码行完整文本</b>（trim；选择弹窗第二行预览）。
     * 文档不可得时返回空串（兜底，不抛异常）。
     */
    public static String sqlCandidateLineText(PsiMethodCallExpression call) {
        var doc = PsiDocumentManager.getInstance(call.getProject()).getDocument(call.getContainingFile());
        if (doc == null) return "";
        int line = doc.getLineNumber(call.getTextRange().getStartOffset());
        return doc.getText(new TextRange(doc.getLineStartOffset(line), doc.getLineEndOffset(line))).trim();
    }

    /**
     * T-M23.8：候选元素所在行的 {@code (行首, 行尾)} offset（编辑器定位跳转用——
     * 光标到行首 + 整行选中；T-M29.6 泛化支持任意 PSI 元素：Wrapper 链首/XML 语句/注解）。
     * 文档不可得时回退元素自身范围（兜底）。
     */
    public static Pair<Integer, Integer> lineOffsetsOf(PsiElement element) {
        var doc = PsiDocumentManager.getInstance(element.getProject()).getDocument(element.getContainingFile());
        if (doc == null) {
            return new Pair<>(element.getTextRange().getStartOffset(), element.getTextRange().getEndOffset());
        }
        int line = doc.getLineNumber(element.getTextRange().getStartOffset());
        return new Pair<>(doc.getLineStartOffset(line), doc.getLineEndOffset(line));
    }

    // ------------------------------------------------------------------
    // 定位 Wrapper 变量
    // ------------------------------------------------------------------

    /**
     * 从锚点向上查找 Wrapper 类型变量。
     *
     * <p>查找路径：</p>
     * <ul>
     *  <li>锚点本身/父链上的局部变量或字段（类型为 Wrapper）</li>
     *  <li>锚点在方法调用上时，其 qualifier 引用的变量</li>
     * </ul>
     */
    private static PsiVariable findWrapperVariable(PsiElement anchor) {
        PsiElement current = anchor;
        while (current != null) {
            if (current instanceof PsiLocalVariable) {
                if (isWrapperVariable((PsiVariable) current)) return (PsiVariable) current;
            } else if (current instanceof PsiField) {
                if (isWrapperVariable((PsiVariable) current)) return (PsiVariable) current;
            } else if (current instanceof PsiParameter) {
                if (isWrapperVariable((PsiVariable) current)) return (PsiVariable) current;
            } else if (current instanceof PsiAssignmentExpression) {
                // T-PreviewStmtTypeScope：赋值表达式右侧的 wrapper 构造/工厂链（`w = new LambdaQueryWrapper<>()`
                // 的 new 锚点、`w = Wrappers.lambdaQuery()...`）按目标变量走变量路径——buildChainFromNew /
                // buildChainFromFactory 只收集赋值表达式内部的链，会丢掉该变量后续的 .eq 语句与消费调用
                // （demo 语料 WrapperReuseRepro 重新赋值行实测：预览退化成无 WHERE 的 SELECT）。
                // LHS 不是 wrapper 变量时不命中，继续向上（不拦截普通赋值）。
                PsiElement lExpression = ((PsiAssignmentExpression) current).getLExpression();
                PsiVariable assignmentTarget = lExpression instanceof PsiReferenceExpression
                    ? asPsiVariable(((PsiReferenceExpression) lExpression).resolve()) : null;
                if (assignmentTarget != null && isWrapperVariable(assignmentTarget)) return assignmentTarget;
            } else if (current instanceof PsiReferenceExpression) {
                // 实参位置的 wrapper 引用（`update(null, wrapper)` / `selectCount(wrapper)`，U08，T-M15-05）：
                // 直接 resolve 引用到 wrapper 变量即命中（isWrapperVariable 类型检查兜底，不会误判普通变量）
                PsiVariable resolved = asPsiVariable(((PsiReferenceExpression) current).resolve());
                if (resolved != null && isWrapperVariable(resolved)) return resolved;
            } else if (current instanceof PsiMethodCallExpression) {
                PsiMethodCallExpression call = (PsiMethodCallExpression) current;
                // ① 直接 qualifier 引用：wrapper.eq(...) / wrapper.lambda()
                PsiExpression qualifier = call.getMethodExpression().getQualifierExpression();
                PsiVariable resolved = qualifier instanceof PsiReferenceExpression
                    ? asPsiVariable(((PsiReferenceExpression) qualifier).resolve()) : null;
                if (resolved != null && isWrapperVariable(resolved)) return resolved;
                // ② 链式中间节点：set(...) 的 qualifier 是 eq 调用——沿 qualifier 回溯到链首
                //    （`wrapper.lambda().eq(...).set(...)` 的 lambda()，U09-④），仅在当前表达式内，不会跨方法误命中
                PsiMethodCallExpression chainHead = call;
                while (true) {
                    PsiExpression q = chainHead.getMethodExpression().getQualifierExpression();
                    if (q instanceof PsiMethodCallExpression) {
                        chainHead = (PsiMethodCallExpression) q;
                    } else {
                        break;
                    }
                }
                PsiExpression headQualifier = chainHead.getMethodExpression().getQualifierExpression();
                PsiVariable headResolved = headQualifier instanceof PsiReferenceExpression
                    ? asPsiVariable(((PsiReferenceExpression) headQualifier).resolve()) : null;
                if (headResolved != null && isWrapperVariable(headResolved)) return headResolved;
                // ③ 实参位置的 wrapper（`update(null, wrapper)` / `selectCount(wrapper)`，U08，T-M15-05）：
                //    只查<b>直接实参</b>的引用（不递归嵌套调用，避免跨方法误命中；内联工厂走 findWrapperFactoryCall）
                for (PsiExpression arg : call.getArgumentList().getExpressions()) {
                    if (arg instanceof PsiReferenceExpression) {
                        PsiVariable argResolved = asPsiVariable(((PsiReferenceExpression) arg).resolve());
                        if (argResolved != null && isWrapperVariable(argResolved)) return argResolved;
                    }
                }
            }
            current = current.getParent();
        }
        return null;
    }

    private static PsiVariable asPsiVariable(com.intellij.psi.PsiElement element) {
        return element instanceof PsiVariable ? (PsiVariable) element : null;
    }

    /**
     * 变量是否为 Wrapper（含基类型降级）：类型直接是具体 Wrapper，或类型为抽象基类
     * （{@code Wrapper<X>} / {@code AbstractWrapper<X>}）但初始化表达式链首是具体 Wrapper 构造 / Wrappers 工厂。
     *
     * <p>降级必须限定基类型（T-M15-01 回归）：{@code long total = service.lambdaQuery()...count()} 的 total
     * 类型不是 Wrapper 基类，若仅按 initializer 链首判断会被误判为 wrapper 变量（链被截断、table 为 null）。</p>
     *
     * <p>O-8（缺陷 A）：{@code var} 声明（LightPlatform 下类型推断不可靠，常落 Object/未知类型）——
     * initializer 链头为 wrapper 构造/工厂 <b>且链上无终结消费方法</b> 时接受为 wrapper 变量，
     * 使 var 形态走变量路径（ReferencesSearch 消费检测天然生效：{@code service.remove(w)} 等不再整体丢失）。
     * 终结点黑名单守卫（{@link #initializerIsWrapperChainWithoutTerminal}，单一来源 {@link #CHAIN_TERMINAL_METHOD_NAMES}）
     * 保住 T-M15-01/T-M19.5 反向语义：{@code var d = service.lambdaQuery()...one()} 的结果变量仍被拒绝。</p>
     *
     * <p>M19.5（T-M19.5-01a）起为 internal（Java public static）：供 {@link WrapperAnchorDetector} 复用
     * （结果变量赋值形态不应抑制服务链锚点，见 20260813-1536 开发计划）。判定为 O(1) 纯语法
     * （文本匹配 + initializer 链首回溯，无 resolve），符合 M10 性能红线。</p>
     */
    public static boolean isWrapperVariable(PsiVariable variable) {
        // T-ServiceJoinWrapperPreview（D256 M1）：自研 Wrapper 子类（声明类型不在浅层白名单）走父链识别。
        // 名字前门 + 类级缓存见 {@link #detectWrapperTypeDeep}（gutter 热路径性能口径与 BATCH_CHAIN_COLLISION 例外同源）。
        if (detectWrapperTypeDeep(variable.getType()) != null) return true;
        // var 声明的语法判定走 typeElement 文本（不依赖 getType() 推断成败，O(1) 纯文本）；
        // var 仅限局部变量，字段/形参不可能命中
        if (variable instanceof PsiLocalVariable) {
            PsiElement typeElement = ((PsiLocalVariable) variable).getTypeElement();
            if (typeElement != null && "var".equals(typeElement.getText())) {
                return initializerIsWrapperChainWithoutTerminal(variable.getInitializer());
            }
        }
        String typeName = variable.getType() instanceof PsiClassType ? ((PsiClassType) variable.getType()).getClassName() : null;
        if (typeName != null && WRAPPER_BASE_TYPE_NAMES.contains(typeName)) {
            return detectWrapperTypeFromInitializer(variable.getInitializer()) != null;
        }
        // T-ServiceJoinWrapperPreview（D256 M1 规则 4）：名字像 Wrapper（`*Wrapper`/`*Join`/`*Chain`）
        // 但父链完全接不到 MP/MPJ（内部复制改名库、依赖未索引）→ 用链方法启发兜底。
        // 只在名字前门命中后执行，普通类型零成本。
        if (typeName == null) return false;
        if (looksLikeWrapperName(typeName)) return wrapperTypeFromChainMethods(variable) != null;
        return false;
    }

    /**
     * O-8（缺陷 A）：从 initializer 链头推断 Wrapper 类型（var 推断形态专用，仅 {@link #buildChain} 的
     * var 分支调用，不改变非 var 声明的既有判定）。
     * 与 {@link #detectWrapperTypeFromInitializer} 的差异：<b>工厂调用自身即链首</b>——
     * {@code Wrappers.<Device>query().eq(...)} 沿 qualifier 回溯的终点是 Wrappers 引用（非调用/new），
     * 原实现落 {@code else -> null} 恒不识别工厂链头；本实现取链上<b>最后一次调用</b>为链首候选
     * （isWrapperFactoryCall 门控，与 {@link #findWrapperFactoryCall} 同一判定），new 构造链头同 {@link #detectWrapperTypeFromInitializer}。
     */
    private static WrapperType wrapperTypeFromInitializerChain(PsiElement init) {
        if (init == null) return null;
        PsiElement expr = init;
        PsiMethodCallExpression lastCall = null;
        while (expr instanceof PsiMethodCallExpression) {
            lastCall = (PsiMethodCallExpression) expr;
            expr = lastCall.getMethodExpression().getQualifierExpression();
        }
        if (expr instanceof PsiNewExpression) {
            return detectWrapperTypeDeep(((PsiNewExpression) expr).getType());
        }
        if (lastCall != null && isWrapperFactoryCall(lastCall)) {
            return factoryWrapperType(lastCall);
        }
        return null;
    }

    /**
     * initializer 是否为「无终结消费方法」的 wrapper 构造/工厂链（O-8 缺陷 A 接受门）：
     * 链头经 {@link #wrapperTypeFromInitializerChain} 判为 wrapper，且链上任一调用都不在
     * {@link #CHAIN_TERMINAL_METHOD_NAMES}（one/list/count/remove 等消费终结点）——
     * 链含终结点即为消费结果赋值（{@code var d = service.lambdaQuery()...one()}），不是 wrapper 变量。
     */
    private static boolean initializerIsWrapperChainWithoutTerminal(PsiElement init) {
        if (init == null) return false;
        PsiElement expr = init;
        while (expr instanceof PsiMethodCallExpression) {
            PsiMethodCallExpression call = (PsiMethodCallExpression) expr;
            String referenceName = call.getMethodExpression().getReferenceName();
            // T-ExistsChainTerminal：带参 exists 是条件方法（非终结点），不得据此拒收 wrapper 变量
            if (referenceName != null && CHAIN_TERMINAL_METHOD_NAMES.contains(referenceName)
                    && !isExistsConditionCall(call)) return false;
            expr = call.getMethodExpression().getQualifierExpression();
        }
        return wrapperTypeFromInitializerChain(init) != null;
    }

    /** Wrapper 抽象基类型（基类型声明降级仅限这两类，见 {@link #isWrapperVariable}）。 */
    private static final Set<String> WRAPPER_BASE_TYPE_NAMES = Set.of("Wrapper", "AbstractWrapper");

    /**
     * 从初始化表达式链首推断 Wrapper 类型（基类型声明降级用）：
     * 沿 {@code methodExpression.qualifierExpression} 回溯到链起点，返回其 wrapper 类型。
     */
    private static WrapperType detectWrapperTypeFromInitializer(PsiElement init) {
        if (init == null) return null;
        PsiElement expr = init;
        while (expr instanceof PsiMethodCallExpression) {
            expr = ((PsiMethodCallExpression) expr).getMethodExpression().getQualifierExpression();
        }
        if (expr instanceof PsiNewExpression) {
            return detectWrapperTypeDeep(((PsiNewExpression) expr).getType());
        }
        if (expr instanceof PsiMethodCallExpression) {
            return factoryWrapperType((PsiMethodCallExpression) expr);
        }
        return null;
    }

    /**
     * 表达式链首的最近消费调用：向上找到第一个实参列表（{@code PsiExpressionList}）的父方法调用。
     * 用于判断 wrapper 作为实参传给了哪个方法（{@code service.remove(new W()...)} 取 remove 而非更外层）。
     */
    private static PsiMethodCallExpression consumingCall(PsiElement element) {
        PsiElement cursor = element.getParent();
        while (cursor != null) {
            if (cursor instanceof PsiExpressionList) {
                return cursor.getParent() instanceof PsiMethodCallExpression
                    ? (PsiMethodCallExpression) cursor.getParent() : null;
            }
            if (cursor instanceof PsiStatement || cursor instanceof PsiMethod || cursor instanceof PsiClass) {
                return null;
            }
            cursor = cursor.getParent();
        }
        return null;
    }

    /**
     * 从锚点查找内联 Wrapper 构造表达式（{@code list(new MPJLambdaQueryWrapper<X>().eq(...))}，清单 P17）。
     *
     * <p>定位策略（防跨方法误命中）：</p>
     * <ul>
     *  <li>向下扫锚点<b>子树</b>只在锚点初始位置执行一次（锚点可能是包裹调用，如 {@code list(new W()...)}）；</li>
     *  <li>沿祖先链只检查元素<b>自身</b>是否为 wrapper new 表达式——绝不能每层都向下扫，
     *      否则走到 PsiClass 级别会命中类内其他方法的 wrapper（回归：删除/修改被串成查询，2026-08-12）。</li>
     * </ul>
     */
    private static PsiNewExpression findWrapperNewExpression(PsiElement anchor) {
        // T-M29-03：扫锚点子树全部 new 表达式取<b>首个 wrapper 构造</b>（原 findChildOfType 只取第一个——
        // `selectPage(new Page<>(...), new LambdaQueryWrapper<>()...)` 的 Page 先于 wrapper 时漏检）
        for (PsiNewExpression newExpr : PsiTreeUtil.collectElementsOfType(anchor, PsiNewExpression.class)) {
            if (detectWrapperTypeDeep(newExpr.getType()) != null) return newExpr;
        }
        PsiElement current = anchor;
        while (current != null) {
            if (current instanceof PsiNewExpression && detectWrapperTypeDeep(((PsiNewExpression) current).getType()) != null) {
                return (PsiNewExpression) current;
            }
            current = current.getParent();
        }
        return null;
    }

    /**
     * 从内联 new 表达式构建调用链（无变量声明场景）。
     *
     * <p>收集以该 new 表达式为链起点的所有链式调用（{@code new W().select(...).eq(...)}），
     * 按源码结束位置排序。</p>
     */
    /** 旧 2 参形态（T-PreviewStmtTypeScope 前签名）：委托新 4 参传 {@code null}。 */
    private static LocatedWrapper buildChainFromNew(PsiNewExpression newExpr, boolean resolveVariables) {
        return buildChainFromNew(newExpr, resolveVariables, null, null);
    }

    /**
     * T-PreviewStmtTypeScope 新签名。
     *
     * @param anchor 触发预览的锚点（D-2 按它选判型依据）；null = 无锚点上下文
     * @param preferredConsumption D-3 强制档位（面板「预览目标」切换用）；null = 按 D-2 判
     */
    private static LocatedWrapper buildChainFromNew(PsiNewExpression newExpr, boolean resolveVariables,
                                                    PsiElement anchor, ConsumptionKind preferredConsumption) {
        // T-ServiceJoinWrapperPreview（D256 M1）：内联 new 的自研子类（`new CustomJoinWrapper<>()`）走父链识别
        WrapperType wrapperType = detectWrapperTypeDeep(newExpr.getType());
        if (wrapperType == null) return null;
        // T-M20-03：`new MPJLambdaWrapper<>(userEntity)` 菱形 + 实体变量实参（无泛型实参，
        // entityInfoFromType 解析不到实体）时，从构造第一参表达式类型解析实体；
        // (Class) / (Class, alias) 构造（第一参 PsiClassObjectAccessExpression）不受影响
        EntityInfo info = entityInfoFromType(newExpr.getType());
        PsiClass entityFromArg = info.entityClass == null ? entityClassFromConstructorArg(newExpr) : null;
        // 实参解析出的实体（T-M20-03）与类型实参解析结果一致地参与 table/chain 全链路
        PsiClass resolvedEntity = info.entityClass != null ? info.entityClass : entityFromArg;
        String typeArgName = info.typeArgName != null ? info.typeArgName
            : (resolvedEntity != null ? resolvedEntity.getName() : null);
        // T-TS-07：兜底推断显式传本 new 表达式所属项目（多项目同开时不再受「首个打开项目」影响）
        TableInfo table = resolveTableInfo(resolvedEntity, typeArgName, newExpr.getProject());
        String constructorAlias = extractConstructorAlias(newExpr);

        // 宿主 = 包含该 new 表达式的最外层表达式（如 list(new W().select(...).eq(...)) 的整个调用）
        PsiElement host = newExpr;
        for (PsiElement cursor = newExpr.getParent(); cursor != null; cursor = cursor.getParent()) {
            if (cursor instanceof PsiExpression) host = cursor;
        }
        List<PsiMethodCallExpression> chainCalls = new ArrayList<>();
        List<PsiMethodCallExpression> hostCalls = new ArrayList<>(
            PsiTreeUtil.collectElementsOfType(host, PsiMethodCallExpression.class));
        // 去重 + 按源码结束位置排序
        LinkedHashSet<Integer> seenEnds = new LinkedHashSet<>();
        for (PsiMethodCallExpression call : hostCalls) {
            if (PsiTreeUtil.getParentOfType(call, PsiLambdaExpression.class) != null) continue;
            // 链首的 qualifier 是 newExpr（即以该 new 为起点的 wrapper 链）
            List<PsiMethodCallExpression> chain = ArgResolver.collectCallChain(call);
            if (chain.isEmpty()) continue;
            if (chain.get(0).getMethodExpression().getQualifierExpression() != newExpr) continue;
            if (!seenEnds.add(call.getTextRange().getEndOffset())) continue;
            chainCalls.add(call);
        }
        chainCalls.sort(Comparator.comparingInt(c -> c.getTextRange().getEndOffset()));
        List<WrapperCall> wrapperCalls = new ArrayList<>();
        for (PsiMethodCallExpression call : chainCalls) {
            wrapperCalls.add(ArgResolver.toWrapperCall(call, table,
                resolvedEntity != null ? resolvedEntity.getName() : null, resolveVariables));
        }

        // 消费识别：wrapper 作为实参传给删除/计数/exists/实体更新方法（`service.remove(new W()...)` / `service.count(...)` / `service.exists(...)` / `service.update(entity, ...)`）
        // T-PreviewStmtTypeScope：先记**证据**（档位 + 方法名 + 行号 + 语句区间），再由 decideConsumption
        // 按锚点位置选出一条决定语句类型——旧口径「该 wrapper 任意一处被消费即改判」在「同一 wrapper
        // 多处消费」时会让判型与用户正在看的语句脱钩（真机报障：查询链预览出 UPDATE/DELETE）。
        PsiMethodCallExpression consuming = consumingCall(newExpr);
        List<WrapperConsumption> consumptions = new ArrayList<>();
        if (consuming != null) {
            WrapperConsumption evidence = consumptionOf(newExpr, consuming);
            if (evidence != null) consumptions.add(evidence);
        }
        WrapperConsumption deciding = decideConsumption(consumptions, anchorOffsetOf(anchor), preferredConsumption);
        // T-M29-02/03：分页消费（`service.page(page, new W()...)`）——Page 实参解析为 LIMIT 子句
        // R12 T-PaginationSim：连同 searchCount 标志一并解析（D3=A）
        PageArg pageArg = consuming != null
            && PAGE_CONSUMER_METHOD_NAMES.contains(consuming.getMethodExpression().getReferenceName())
            ? parsePageArg(consuming) : null;

        WrapperChain chain = new WrapperChain(wrapperType, resolvedEntity != null ? resolvedEntity.getName() : null,
            wrapperCalls, constructorAlias,
            deciding != null && deciding.kind() == ConsumptionKind.DELETE,
            deciding != null && deciding.kind() == ConsumptionKind.COUNT,
            deciding != null && deciding.kind() == ConsumptionKind.EXISTS,
            deciding != null && deciding.kind() == ConsumptionKind.UPDATE_ENTITY,
            pageArg != null ? pageArg.limit : null,
            pageArg != null ? pageArg.searchCount : true,
            deciding, consumptionsSortedByReferenceOffset(consumptions));
        return new LocatedWrapper(chain, table, resolvedEntity != null ? resolvedEntity.getContainingFile() : null);
    }

    // ------------------------------------------------------------------
    // Wrappers 静态工厂链（getOne(Wrappers.<T>lambdaQuery().select(...).eq(...)) 等）
    // ------------------------------------------------------------------

    /**
     * 从锚点查找内联 Wrapper 工厂调用（{@code getOne(Wrappers.<T>lambdaQuery().select(...).eq(...))}）。
     *
     * <p>{@code Wrappers.<T>lambdaQuery()} 是静态工厂调用，不产生 {@code new} 表达式、也不一定绑定 Wrapper 类型变量。
     * 定位策略同 {@link #findWrapperNewExpression}：向下扫子树只在锚点初始位置一次，向上只检查元素自身，
     * 避免走到类级别时误命中其他方法的工厂调用。</p>
     */
    private static PsiMethodCallExpression findWrapperFactoryCall(PsiElement anchor) {
        for (PsiMethodCallExpression call : PsiTreeUtil.collectElementsOfType(anchor, PsiMethodCallExpression.class)) {
            if (isWrapperFactoryCall(call) || isWrapperReturningToolCall(call)) return call;
        }
        PsiElement current = anchor;
        while (current != null) {
            if (current instanceof PsiMethodCallExpression) {
                PsiMethodCallExpression call = (PsiMethodCallExpression) current;
                if (isWrapperFactoryCall(call) || isWrapperReturningToolCall(call)) return call;
            }
            current = current.getParent();
        }
        return null;
    }

    /**
     * D264 修 2（R6 形态）：调用是否为「返回 Wrapper 的工具方法」——{@code mapper.selectList(FilterUtil.buildQuery(1))}
     * 的内联消费，工具调用本身不落变量、方法名也不在工厂名集合内，旧逻辑四顺位全落空 → 整链不可预览。
     *
     * <p>判定必须靠<b>返回类型</b>（不是方法名启发）：返回类型经 {@link #detectWrapperTypeDeep} 认作 Wrapper 才算。
     * 这条只在 {@link #findWrapperFactoryCall}（预览路径）里用，不进 isSqlCandidate/isChainHeadCall
     * 等入口判定——那四处一动就会破 {@code testPlainMethodChainNotMisdetected} 与候选数断言（计划 §六之二 高区）。</p>
     */
    private static boolean isWrapperReturningToolCall(PsiMethodCallExpression call) {
        if (isWrapperFactoryCall(call)) return false;
        // 必须排除「链的延续」——链上条件/结构/联表/终结点方法返回的也是 Wrapper 本身，它们不是
        // 待展开的工具方法。误认的后果不是少一个条件，而是整链归零：buildChainFromFactory 里
        // toolCall=true → 改走 expandWrapperToolCall 展开该方法体内的链，而
        // `ChainWrappers.lambdaQueryChain(m).eq(...).one()` 的 `eq` 体内没有链 → 条件全丢。
        // D264 集成实证：锚点在 `one`/`eq` 时 findWrapperFactoryCall 先命中 `eq`
        // （返回 LambdaQueryChainWrapper），整条 SELECT 变无条件（CI 分片 2/3/4 红）。
        String name = call.getMethodExpression().getReferenceName();
        if (name == null) return false;
        if (CONDITION_CHAIN_METHOD_NAMES.contains(name)) return false;
        if (JOIN_CHAIN_METHOD_NAMES.contains(name)) return false;
        if (MPJ_STRUCTURE_METHOD_NAMES.contains(name)) return false;
        if (CHAIN_TERMINAL_METHOD_NAMES.contains(name)) return false;
        // 自研链方法（`w.statusEq(1)`）名字白名单挡不住，靠 qualifier 静态类型兜：是 Wrapper 即链延续。
        // 工具调用的 qualifier 是工具类/工具实例，不会命中。
        PsiExpression qualifier = call.getMethodExpression().getQualifierExpression();
        if (qualifier != null) {
            PsiType qualifierType = null;
            try {
                qualifierType = qualifier.getType();
            } catch (Throwable e) {
                // runCatching 语义
            }
            if (detectWrapperTypeDeep(qualifierType) != null) return false;
        }
        PsiType returnType = null;
        try {
            returnType = call.getType();
        } catch (Throwable e) {
            return false;
        }
        return detectWrapperTypeDeep(returnType) != null;
    }

    /**
     * D264 修 2（R2/R5/R10 形态）：{@code w = FilterUtil.decorate(w, 1)} / {@code LambdaQueryWrapper<X> w = FilterUtil.buildQuery(1)}
     * 的工具调用展开——把工具方法体里的条件链（含 {@code return q} 裸变量）并进主链。
     *
     * <p>与 {@link #expandFactoryCalls} 的差别只在<b>入口判定</b>：那条路要求 qualifier 为 null（裸调用），
     * 这条路接受带 qualifier 的工具调用（{@code FilterUtil.buildQuery(...)}），靠返回类型确认。
     * 内部完全复用同一套 return 链解析与深度/环防护。</p>
     */
    private static List<PsiMethodCallExpression> expandWrapperToolCall(PsiMethodCallExpression call) {
        if (!isWrapperReturningToolCall(call)) return List.of();
        PsiMethod method = call.resolveMethod();
        if (method == null) return List.of();
        Set<PsiMethod> visited = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        if (!visited.add(method)) return List.of();
        return findFactoryReturnChain(method, 0, visited);
    }

    /**
     * 从内联工厂调用构建调用链（无变量声明场景）。
     *
     * <p>收集以该工厂调用为链起点的所有链式调用（{@code Wrappers.<T>lambdaQuery().select(...).eq(...)}、
     * {@code service.lambdaQuery()...one()} 服务链，T-M15-01），按源码结束位置排序；
     * 工厂调用自身（非 Wrapper 操作）不入链；链式终结点（one/list/count/update/remove 等）识别消费语义后剔除。</p>
     */
    /** 旧 2 参形态（T-PreviewStmtTypeScope 前签名）：委托新 4 参传 {@code null}。 */
    private static LocatedWrapper buildChainFromFactory(PsiMethodCallExpression factoryCall, boolean resolveVariables) {
        return buildChainFromFactory(factoryCall, resolveVariables, null, null);
    }

    /**
     * T-PreviewStmtTypeScope 新签名。
     *
     * @param anchor 触发预览的锚点（D-2 按它选判型依据）；null = 无锚点上下文
     * @param preferredConsumption D-3 强制档位（面板「预览目标」切换用）；null = 按 D-2 判
     */
    private static LocatedWrapper buildChainFromFactory(PsiMethodCallExpression factoryCall, boolean resolveVariables,
                                                        PsiElement anchor, ConsumptionKind preferredConsumption) {
        // D264 修 2（R6）：`mapper.selectList(FilterUtil.buildQuery(1))` —— 工厂调用实为「返回 Wrapper 的工具方法」，
        // 类型从返回类型取（方法名不在工厂名集合里，factoryWrapperType 会返回 null）
        boolean toolCall = isWrapperReturningToolCall(factoryCall);
        WrapperType wrapperType = toolCall
            ? detectWrapperTypeDeep(factoryCall.getType())
            : factoryWrapperType(factoryCall);
        if (wrapperType == null) return null;
        // 实体类优先取显式类型实参（`Wrappers.<MerchantEntity>lambdaQuery()`），失败时用类名按命名策略兜底；
        // 服务链（`service.lambdaQuery()`，无类型实参）回退到调用表达式返回类型（LambdaQueryChainWrapper<T>），
        // 仍失败时从链内首个「首参方法引用」推断（T-M15-01）；
        // O-8（缺陷 B）第三通道：服务链 qualifier 变量的服务类型泛型实参（`DeviceService extends IService<Device>`）
        PsiType[] typeArguments = factoryCall.getTypeArguments();
        PsiClassType typeArg = typeArguments.length > 0 && typeArguments[0] instanceof PsiClassType
            ? (PsiClassType) typeArguments[0] : null;
        // XB（M44）：xbatis 工厂实体**优先取 Class 字面量实参**（`QueryChain.of(mapper, User.class)`，
        // javap 实证签名）——stub/LightPlatform 下返回类型泛型常为未推断的类型形参 T，不可作实体
        PsiClass entityClass;
        if (wrapperType == WrapperType.XBATIS) {
            entityClass = entityClassFromFactoryArgs(factoryCall);
            if (entityClass == null && typeArg != null && typeArg.resolve() != null
                    && !(typeArg.resolve() instanceof com.intellij.psi.PsiTypeParameter)) {
                entityClass = typeArg.resolve();
            }
            if (entityClass == null) {
                entityClass = resolveEntityClass(factoryCall.getType());
            }
        } else {
            entityClass = typeArg != null ? typeArg.resolve() : null;
            if (entityClass == null) {
                entityClass = resolveEntityClass(factoryCall.getType());
                if (entityClass == null) {
                    entityClass = entityClassFromFactoryArgs(factoryCall);
                }
                if (entityClass == null) {
                    entityClass = entityClassFromServiceQualifier(factoryCall);
                }
            }
        }
        String typeArgName = typeArg != null ? typeArg.getClassName() : null;
        // XB（M44）：xbatis 链实体解析——xbatis @Table 注解实体走 JpaEntityResolver
        // （@Table value / @TableField / @TableId / @Ignore 轨），MP 兼容注解实体走既有 MP EntityResolver
        // T-TS-07：兜底推断显式传工厂调用所属项目（多项目同开时不再受「首个打开项目」影响）
        TableInfo table = wrapperType == WrapperType.XBATIS
                ? resolveTableInfoForXbatis(entityClass, typeArgName, factoryCall.getProject())
                : resolveTableInfo(entityClass, typeArgName, factoryCall.getProject());
        if (table == null) {
            table = inferEntityFromChain(factoryCall);
        }

        // 宿主 = 包含该工厂调用的最外层表达式（如 getOne(Wrappers.<T>lambdaQuery()...) 的整个调用）
        PsiElement host = factoryCall;
        for (PsiElement cursor = factoryCall.getParent(); cursor != null; cursor = cursor.getParent()) {
            if (cursor instanceof PsiExpression) host = cursor;
        }
        List<PsiMethodCallExpression> chainCalls = new ArrayList<>();
        LinkedHashSet<Integer> seenEnds = new LinkedHashSet<>();
        for (PsiMethodCallExpression call : PsiTreeUtil.collectElementsOfType(host, PsiMethodCallExpression.class)) {
            if (PsiTreeUtil.getParentOfType(call, PsiLambdaExpression.class) != null) continue;
            // 链起点是工厂调用（沿 qualifier 回溯命中）；排除工厂调用自身
            if (call == factoryCall) continue;
            if (!ArgResolver.collectCallChain(call).contains(factoryCall)) continue;
            if (!seenEnds.add(call.getTextRange().getEndOffset())) continue;
            chainCalls.add(call);
        }
        chainCalls.sort(Comparator.comparingInt(c -> c.getTextRange().getEndOffset()));
        // D264 修 2（R6）：工具方法返回 Wrapper 且内联消费时，链在工具方法体内（`return q` / `return w.eq()`），
        // 把该链展开前置——否则 `mapper.selectList(buildQuery(1))` 整条链为空
        if (toolCall) {
            List<PsiMethodCallExpression> toolChain = expandWrapperToolCall(factoryCall);
            List<PsiMethodCallExpression> merged = new ArrayList<>(toolChain);
            merged.addAll(chainCalls);
            chainCalls = merged;
        }

        // 链式终结点（Q17/U07-④⑤/U11-⑤，T-M15-01）：`service.lambdaQuery()...one()` / `service.lambdaUpdate()...remove()`。
        // 终结点是链的消费方法（非 Wrapper 操作），从链中剔除并记录消费语义。
        // M19.6：wrapper.clear() 截断（MP 语义清空全部条件）——遇 clear 丢弃此前收集（与 buildChain 一致）
        List<PsiMethodCallExpression> clearedCalls = new ArrayList<>();
        for (PsiMethodCallExpression call : chainCalls) {
            if (CLEAR_METHOD.equals(call.getMethodExpression().getReferenceName())) {
                clearedCalls.clear();
            } else {
                clearedCalls.add(call);
            }
        }
        PsiMethodCallExpression terminal = null;
        // T-ExistsChainTerminal：终结点判定排除「带参 exists」——它是条件方法而非终结点。裸工厂链直接作
        // service 实参时链内无真终结点，旧判定会选中带参 exists → 条件丢失 + 整链误包 SELECT EXISTS
        for (int i = clearedCalls.size() - 1; i >= 0; i--) {
            PsiMethodCallExpression candidate = clearedCalls.get(i);
            String candidateName = candidate.getMethodExpression().getReferenceName();
            if (candidateName != null && CHAIN_TERMINAL_METHOD_NAMES.contains(candidateName)
                    && !isExistsConditionCall(candidate)) {
                terminal = candidate;
                break;
            }
        }
        List<PsiMethodCallExpression> nonTerminalCalls = new ArrayList<>(clearedCalls);
        if (terminal != null) nonTerminalCalls.remove(terminal);
        String terminalName = terminal != null ? terminal.getMethodExpression().getReferenceName() : null;
        // XB（M44）：DeleteChain 条件链转 DELETE 语义（无 set 调用，终结点 execute 已入终结名单剔除）
        boolean chainDeleteConsumed = REMOVE_TERMINAL.equals(terminalName)
                || XBATIS_DELETE_CHAIN.equals(xbatisChainFamilyOf(factoryCall));
        boolean chainCountConsumed = COUNT_TERMINAL.equals(terminalName);
        boolean chainExistsConsumed = EXISTS_TERMINAL.equals(terminalName);
        // P1-04（M19.5）：链上 `update(entity)` 终结点（带实参）——实体字段展开 SET
        // （复用 SqlPreviewService.updateEntityConsumed 分支：实体全列 SET + 主键进 WHERE）
        boolean chainUpdateEntity = UPDATE_TERMINAL.equals(terminalName)
            && terminal != null && terminal.getArgumentList().getExpressions().length > 0;
        // T-M29-02/03：链式分页终结点（`service.lambdaQuery()...page(new Page<>(...))`）——Page 实参解析为 LIMIT
        // R12 T-PaginationSim：连同 searchCount 标志一并解析（D3=A）
        PageArg chainPageArg = PAGE_TERMINAL.equals(terminalName) ? parsePageArg(terminal) : null;

        List<WrapperCall> wrapperCalls = new ArrayList<>();
        for (PsiMethodCallExpression call : nonTerminalCalls) {
            wrapperCalls.add(ArgResolver.toWrapperCall(call, table,
                entityClass != null ? entityClass.getName() : null, resolveVariables));
        }

        // 消费识别：wrapper 作为实参传给删除/计数/exists/实体更新方法（`service.remove(Wrappers.<T>lambdaQuery()...)` 等）
        // T-PreviewStmtTypeScope：链式终结点（`...remove()`）与实参形态（`service.remove(链)`）都先记成证据，
        // 再由 decideConsumption 按锚点位置推出决定语句类型的那一条。
        PsiMethodCallExpression consuming = consumingCall(factoryCall);
        List<WrapperConsumption> consumptions = new ArrayList<>();
        if (terminal != null) {
            ConsumptionKind terminalKind;
            if (chainDeleteConsumed) terminalKind = ConsumptionKind.DELETE;
            else if (chainCountConsumed) terminalKind = ConsumptionKind.COUNT;
            else if (chainExistsConsumed) terminalKind = ConsumptionKind.EXISTS;
            else if (chainUpdateEntity) terminalKind = ConsumptionKind.UPDATE_ENTITY;
            else if (PAGE_TERMINAL.equals(terminalName)) terminalKind = ConsumptionKind.PAGE;
            else terminalKind = null;
            if (terminalKind != null) {
                String terminalMethodName = terminal.getMethodExpression().getReferenceName();
                consumptions.add(consumptionEvidence(terminal, terminalKind,
                    terminalMethodName != null ? terminalMethodName : "", terminal));
            }
        }
        // XB（M44）：DeleteChain 工厂链没有 remove 终结点，删除语义来自链类型本身——按链首位置记为证据，
        // 锚点落在链内任意位置（同一条语句）即命中。
        if (XBATIS_DELETE_CHAIN.equals(xbatisChainFamilyOf(factoryCall))) {
            boolean alreadyHasDelete = false;
            for (WrapperConsumption existing : consumptions) {
                if (existing.kind() == ConsumptionKind.DELETE) {
                    alreadyHasDelete = true;
                    break;
                }
            }
            if (!alreadyHasDelete) {
                consumptions.add(consumptionEvidence(factoryCall, ConsumptionKind.DELETE,
                    XBATIS_DELETE_CHAIN, factoryCall));
            }
        }
        if (consuming != null) {
            WrapperConsumption evidence = consumptionOf(factoryCall, consuming);
            if (evidence != null) consumptions.add(evidence);
        }
        WrapperConsumption deciding = decideConsumption(consumptions, anchorOffsetOf(anchor), preferredConsumption);
        // T-M29-02/03：分页消费（链式终结点 page / `service.page(page, Wrappers.lambdaQuery()...)` 实参形态）
        // R12 T-PaginationSim：链式终结点优先，实参形态次之；searchCount 取命中形态的解析值
        // （分页只影响 LIMIT/COUNT 包裹，不参与语句类型判型，故不走 decideConsumption）
        PageArg pageArg = chainPageArg;
        if (pageArg == null && consuming != null
            && PAGE_CONSUMER_METHOD_NAMES.contains(consuming.getMethodExpression().getReferenceName())) {
            pageArg = parsePageArg(consuming);
        }
        LimitClause pageLimit = pageArg != null ? pageArg.limit : null;

        String entityName = table != null && table.getEntityClassName() != null
            ? table.getEntityClassName() : (entityClass != null ? entityClass.getName() : null);
        WrapperChain chain = new WrapperChain(wrapperType, entityName, wrapperCalls, null,
            deciding != null && deciding.kind() == ConsumptionKind.DELETE,
            deciding != null && deciding.kind() == ConsumptionKind.COUNT,
            deciding != null && deciding.kind() == ConsumptionKind.EXISTS,
            deciding != null && deciding.kind() == ConsumptionKind.UPDATE_ENTITY,
            pageLimit,
            pageArg != null ? pageArg.searchCount : true,
            deciding, consumptionsSortedByReferenceOffset(consumptions));

        // O-8（缺陷 B）：字符串服务链实体解析失败标记（preview 侧显式降级，不再静默 null）——
        // 仅服务链形态（接收者非静态工厂类：Wrappers/ChainWrappers/MPJ/Db 解析为 PsiClass 排除，
        // this/无 qualifier 服务链同按服务链计），工厂形态维持既有 null 语义
        PsiElement qualifierResolve = factoryCall.getMethodExpression().getQualifierExpression() instanceof PsiReferenceExpression
            ? ((PsiReferenceExpression) factoryCall.getMethodExpression().getQualifierExpression()).resolve() : null;
        String factoryRefName = factoryCall.getMethodExpression().getReferenceName();
        boolean serviceChainEntityUnresolved = table == null
            && factoryRefName != null && SERVICE_CHAIN_METHOD_NAMES.contains(factoryRefName)
            && !(qualifierResolve instanceof PsiClass);

        return new LocatedWrapper(chain, table, entityClass != null ? entityClass.getContainingFile() : null,
            serviceChainEntityUnresolved);
    }

    /**
     * O-8（缺陷 B）第三通道：服务链 qualifier 变量的服务类型泛型实参 → 实体 PsiClass。
     * {@code service.query()} 的 service 引用 resolve 到变量 → 其类型（{@code DeviceService}）→
     * 父接口/父类泛型实参（{@code IService<Device>}）→ 实体。真实 PSI 解析，LightPlatform 可测
     * （fixture 内声明 {@code interface IService<T>} 与 {@code interface DeviceService extends IService<Device>} 桩即可）。
     *
     * <p>实体取<b>末位</b>泛型实参：MP 惯例实体在末位（{@code IService<T>} 单参、{@code ServiceImpl<M, T>} 双参，
     * 首参可能是 Mapper）；类型自身已有泛型实参（{@code IService<Device> service} 形态）时优先。
     * PsiTypeParameter 守卫（宁可不识别不出错表），全失败返回 null 交由降级/推断链兜底。</p>
     */
    private static PsiClass entityClassFromServiceQualifier(PsiMethodCallExpression factoryCall) {
        PsiExpression qualifier = factoryCall.getMethodExpression().getQualifierExpression();
        if (!(qualifier instanceof PsiReferenceExpression)) return null;
        PsiElement resolved = ((PsiReferenceExpression) qualifier).resolve();
        if (!(resolved instanceof PsiVariable)) return null;
        PsiType serviceTypeRaw = ((PsiVariable) resolved).getType();
        if (!(serviceTypeRaw instanceof PsiClassType)) return null;
        PsiClassType serviceType = (PsiClassType) serviceTypeRaw;
        PsiClass serviceClass = serviceType.resolve();
        if (serviceClass == null) return null;
        // ① 服务类型自身泛型实参（`IService<Device> service` 参数直以接口类型声明）
        PsiClass selfEntity = lastEntityOf(serviceType);
        if (selfEntity != null) return selfEntity;
        // ② 父接口/父类泛型实参（`DeviceService extends IService<Device>`，接口 extends 与类 implements 皆扫）
        List<PsiClassType> supers = new ArrayList<>();
        if (serviceClass.getExtendsList() != null) {
            for (PsiClassType t : serviceClass.getExtendsList().getReferencedTypes()) supers.add(t);
        }
        if (serviceClass.getImplementsList() != null) {
            for (PsiClassType t : serviceClass.getImplementsList().getReferencedTypes()) supers.add(t);
        }
        for (PsiClassType superType : supers) {
            PsiClass entity = lastEntityOf(superType);
            if (entity != null) return entity;
        }
        return null;
    }

    /** Kotlin 局部函数 lastEntityOf：类型末位泛型实参 → 实体 PsiClass（PsiTypeParameter 守卫）。 */
    private static PsiClass lastEntityOf(PsiClassType type) {
        PsiType[] parameters = type.getParameters();
        if (parameters.length == 0) return null;
        PsiType last = parameters[parameters.length - 1];
        if (!(last instanceof PsiClassType)) return null;
        PsiClass resolved = ((PsiClassType) last).resolve();
        return resolved instanceof com.intellij.psi.PsiTypeParameter ? null : resolved;
    }

    /**
     * 服务链实体推断（T-M15-01）：{@code service.lambdaQuery()} 无类型实参时，从链内调用<b>首参</b>的方法引用
     * （{@code eq(Entity::getX, v)} / {@code set(Entity::getX, v)} 的列位置）推断实体与列。
     *
     * <p>优先 resolve 方法引用的所属类（真实 IDE 环境）；resolve 不可用时（LightPlatform 测试环境
     * 方法引用 resolve 返回 null，与既有「类型参数类名兜底」同一原则）按
     * qualifier 文本类名 + getter 反解属性列兜底。</p>
     */
    private static TableInfo inferEntityFromChain(PsiMethodCallExpression chainHead) {
        PsiElement host = chainHead;
        for (PsiElement cursor = chainHead.getParent(); cursor != null; cursor = cursor.getParent()) {
            if (cursor instanceof PsiExpression) host = cursor;
        }

        PsiClass resolvedClass = null;
        // (类名文本, 属性名) 对，按收集顺序
        List<String[]> refs = new ArrayList<>();
        List<PsiMethodCallExpression> calls = new ArrayList<>(
            PsiTreeUtil.collectElementsOfType(host, PsiMethodCallExpression.class));
        // collectElementsOfType 为 pre-order（外层调用先于内层 qualifier 链）；
        // 链式调用各节点 textOffset 均指向链起点，须按 endOffset 恢复源码顺序（同 buildChainFromFactory）
        calls.sort(Comparator.comparingInt(c -> c.getTextRange().getEndOffset()));
        for (PsiMethodCallExpression call : calls) {
            if (call == chainHead) continue;
            if (!ArgResolver.collectCallChain(call).contains(chainHead)) continue;
            PsiExpression[] expressions = call.getArgumentList().getExpressions();
            for (int index = 0; index < expressions.length; index++) {
                PsiExpression expr = expressions[index];
                if (!(expr instanceof PsiMethodReferenceExpression)) continue;
                PsiMethodReferenceExpression ref = (PsiMethodReferenceExpression) expr;
                // 仅列位置：首参（eq/set/orderBy 等）+ select 的任意位置；selectAs 第二参（VO 字段）跳过
                if (index != 0 && !"select".equals(call.getMethodExpression().getReferenceName())) continue;
                String refName = ref.getReferenceName();
                if (refName == null) continue;
                String property = getterToProperty(refName);
                if (property == null) continue;
                if (resolvedClass == null && ref.resolve() instanceof PsiMethod) {
                    resolvedClass = ((PsiMethod) ref.resolve()).getContainingClass();
                }
                PsiExpression qualifierExpr = ref.getQualifierExpression();
                String qualifierName = qualifierExpr instanceof PsiReferenceExpression
                    ? ((PsiReferenceExpression) qualifierExpr).getReferenceName() : null;
                if (qualifierName != null) refs.add(new String[]{qualifierName, property});
            }
        }
        if (refs.isEmpty()) return null;

        // resolve 优先（真实 IDE）：@TableName/@TableField 注解解析
        if (resolvedClass != null) return new EntityResolver().resolve(resolvedClass);

        // T-M23.10：方法引用 resolve 不可用时（LightPlatform 测试环境），按类名文本在**宿主文件**内
        // 解析 PsiClass（嵌套 static class 可解析；类声明不在表达式子树内，须以文件为遍历根），
        // 使 @TableLogic/@Version 等注解在 JoinWrappers.update/delete 等工厂形态同样生效；
        // 解析失败退回纯文本兜底（既有行为）
        String className = refs.get(0)[0];
        if (host.getContainingFile() != null) {
            for (PsiClass clazz : PsiTreeUtil.collectElementsOfType(host.getContainingFile(), PsiClass.class)) {
                if (className.equals(clazz.getName())) return new EntityResolver().resolve(clazz);
            }
        }

        // 文本兜底：类名推断表名（走统一推断策略 + 修饰链，T-M19.4 全局语义）+ getter 属性列（与既有命名策略兜底一致）
        // T-TS-07：显式传宿主表达式所属项目——多项目同开且项目级表配置不同时，兜底推断不再
        // 受「首个打开项目」影响（宿主是 PSI，project 必可得）
        LinkedHashSet<String> distinctProps = new LinkedHashSet<>();
        for (String[] ref : refs) distinctProps.add(ref[1]);
        List<ColumnInfo> columns = new ArrayList<>();
        for (String prop : distinctProps) {
            columns.add(new ColumnInfo(prop, NamingStrategy.INSTANCE.toSnakeCase(prop),
                false, false, null, null, null, null));
        }
        return new TableInfo(className, EntityResolver.inferDecoratedTableName(className, host.getProject()),
            columns, null, null, null, List.of());
    }

    /** getter 方法名转属性名（{@code getStationId} → {@code stationId}，{@code isEnabled} → {@code enabled}）；非 getter/is 前缀返回 null。 */
    private static String getterToProperty(String methodName) {
        String prefix;
        if (methodName.startsWith("get") && methodName.length() > 3) prefix = "get";
        else if (methodName.startsWith("is") && methodName.length() > 2) prefix = "is";
        else return null;
        String rest = methodName.substring(prefix.length());
        return Character.toLowerCase(rest.charAt(0)) + rest.substring(1);
    }

    /**
     * 识别 Wrapper 工厂/链起点调用：
     * <ul>
     *  <li>{@code Wrappers.<T>lambdaQuery()} 静态工厂 / {@code ChainWrappers.lambdaQueryChain(Class)} 等
     *      （P1-05，qualifier 指向工具类）；</li>
     *  <li>{@code service.lambdaQuery()} / {@code service.lambdaUpdate()} 服务链（T-M15-01，qualifier 为任意
     *      service 引用或隐式 this 无 qualifier）；仅放行 {@link #SERVICE_CHAIN_METHOD_NAMES}，避免把
     *      {@code service.update(wrapper)} 等消费调用误判为链起点（P1-03：query/update 为歧义方法，
     *      需 {@link #isServiceChainStart} 守卫）。</li>
     * </ul>
     */
    private static boolean isWrapperFactoryCall(PsiMethodCallExpression call) {
        // XB（M44）：xbatis 双坐标静态工厂（QueryChain.of/create 等）优先识别
        if (isXbatisFactoryCall(call)) return true;
        String methodName = call.getMethodExpression().getReferenceName();
        if (methodName == null || !WRAPPER_FACTORY_METHOD_NAMES.contains(methodName)) return false;
        PsiExpression qualifierExpr = call.getMethodExpression().getQualifierExpression();
        if (!(qualifierExpr instanceof PsiReferenceExpression)) {
            return SERVICE_CHAIN_METHOD_NAMES.contains(methodName) && isServiceChainStart(call);
        }
        PsiReferenceExpression qualifier = (PsiReferenceExpression) qualifierExpr;
        com.intellij.psi.PsiElement resolved = qualifier.resolve();
        if (resolved instanceof PsiClass) {
            return ((PsiClass) resolved).getName() != null
                && WRAPPER_FACTORY_CLASS_NAMES.contains(((PsiClass) resolved).getName());
        }
        return qualifier.getReferenceName() != null && WRAPPER_FACTORY_CLASS_NAMES.contains(qualifier.getReferenceName())
            || (SERVICE_CHAIN_METHOD_NAMES.contains(methodName) && isServiceChainStart(call));
    }

    /**
     * 服务链起点守卫（P1-03，M19.5）：{@code lambdaQuery}/{@code lambdaUpdate} 恒为链起点；
     * {@code query}/{@code update} 同时是<b>消费方法名</b>（{@code service.update(wrapper)}）——仅当调用<b>无实参</b>
     * 且存在<b>后续链调用</b>（该调用是某外层方法调用的 qualifier）时才按链起点识别。
     * 纯语法 O(1)（不 resolve），符合 M10 性能红线；供 {@link WrapperAnchorDetector} 复用（原 Kotlin internal）。
     */
    public static boolean isServiceChainStart(PsiMethodCallExpression call) {
        String methodName = call.getMethodExpression().getReferenceName();
        if (methodName == null || !AMBIGUOUS_SERVICE_CHAIN_METHODS.contains(methodName)) return true;
        if (call.getArgumentList().getExpressions().length > 0) return false;
        PsiElement parent = call.getParent();
        return parent instanceof PsiReferenceExpression && parent.getParent() instanceof PsiMethodCallExpression;
    }

    /** 与消费方法名冲突的服务链起点方法（需 {@link #isServiceChainStart} 守卫）。 */
    private static final Set<String> AMBIGUOUS_SERVICE_CHAIN_METHODS = Set.of("query", "update");

    /** MPJ 官方/旧工厂类名（T-M20-02）：JoinWrappers（com.github.yulichang.toolkit）与 MPJWrappers——
     *  query/update/lambda 的映射语义与 Wrappers/ChainWrappers 不同，需按 qualifier 区分。 */
    private static final Set<String> MPJ_FACTORY_CLASS_NAMES = Set.of("JoinWrappers", "MPJWrappers");

    // ------------------------------------------------------------------
    // XB（M44 其他 ORM 第一批）：xbatis（原 mybatis-mp）双坐标链识别
    // ------------------------------------------------------------------

    /**
     * xbatis 链类 FQN 前缀（双坐标）：新版 {@code cn.xbatis.}（1.10.8）与旧版 {@code cn.mybatis.mp.}
     * （坐标 cn.mybatis-mp，冻结 1.8.1-RC3——javap 实证 Java 包名为 cn.mybatis.mp）。
     * 变量/工厂类型的 canonicalText 前缀匹配即可区分，
     * 防与 MP {@code QueryWrapper} 等同名类混淆（按 FQN 前缀而非短名）。
     */
    private static final List<String> XBATIS_FQN_PREFIXES = List.of("cn.xbatis.", "cn.mybatis.mp.");

    /**
     * xbatis 工厂/链类简单名（javap cn.xbatis.core.sql.executor.chain 实证：QueryChain/UpdateChain/
     * DeleteChain/InsertChain；1.x 系无 QueryWrapper 类，QueryWrapper/UpdateWrapper 为防御性超集，
     * 仅在静态工厂形态 {@code Xxx.of(...)} 下生效——MP 的 QueryWrapper 无静态 of/create，不产生误判）。
     */
    private static final Set<String> XBATIS_FACTORY_CLASS_NAMES = Set.of(
            "QueryChain", "UpdateChain", "DeleteChain", "InsertChain", "QueryWrapper", "UpdateWrapper");

    /** xbatis 工厂/链类简单名（锚点快速路径 O(1) 文本匹配用；语义见上）。 */
    static final Set<String> xbatisFactoryClassNames = XBATIS_FACTORY_CLASS_NAMES;

    /** xbatis 静态工厂方法名（javap 实证：`QueryChain.of(mapper, Class)` / `QueryChain.create()`）。 */
    private static final Set<String> XBATIS_FACTORY_METHOD_NAMES = Set.of("of", "create");

    /** xbatis 静态工厂方法名（锚点快速路径 O(1) 文本匹配用）。 */
    static final Set<String> xbatisFactoryMethodNames = XBATIS_FACTORY_METHOD_NAMES;

    /** xbatis 链家族（XbatisConverter UPDATE/DELETE 语义分派用）。 */
    private static final String XBATIS_DELETE_CHAIN = "DeleteChain";

    /**
     * XB：调用是否为 xbatis 静态工厂（`QueryChain.of(userDao, UserEntity.class)` /
     * `QueryChain.create()`，双坐标同形）。qualifier 简名 + 工厂方法名双重门控——
     * `Optional.of` / `Map.of` 等通用 `of` 调用因 qualifier 不在 XBATIS_FACTORY_CLASS_NAMES 而天然排除。
     */
    static boolean isXbatisFactoryCall(PsiMethodCallExpression call) {
        String methodName = call.getMethodExpression().getReferenceName();
        if (methodName == null || !XBATIS_FACTORY_METHOD_NAMES.contains(methodName)) return false;
        PsiExpression qualifierExpr = call.getMethodExpression().getQualifierExpression();
        String qualifierName = qualifierExpr instanceof PsiReferenceExpression
                ? ((PsiReferenceExpression) qualifierExpr).getReferenceName() : null;
        return qualifierName != null && XBATIS_FACTORY_CLASS_NAMES.contains(qualifierName);
    }

    /** XB：类型是否为 xbatis 链类（canonicalText 按双坐标 FQN 前缀判定，不 resolve）。 */
    private static boolean isXbatisType(PsiType type) {
        if (type == null) return false;
        try {
            String canonical = type.getCanonicalText();
            for (String prefix : XBATIS_FQN_PREFIXES) {
                if (canonical.startsWith(prefix)) return true;
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 工厂/链起点调用 → Wrapper 类型映射（T-M20-02 起按 (qualifier 类名, 方法名) 映射，
     * 不能只按方法名——{@code Wrappers.query()} → QUERY 而 {@code JoinWrappers.query()} → MPJ_QUERY）：
     * <ul>
     *  <li>Wrappers / ChainWrappers 静态工厂（P1-05）：lambdaQuery → LAMBDA_QUERY、query → QUERY 等；</li>
     *  <li>MPJ 工厂（JoinWrappers / MPJWrappers）：{@code lambda()} / {@code lambdaJoin()} → MPJ_LAMBDA、
     *      {@code query()} / {@code queryJoin()} → MPJ_QUERY；{@code delete()} / {@code update()} 返回
     *      DeleteJoinWrapper / UpdateJoinWrapper（T-M21-08，原 P3-01 提前：UPDATE_JOIN/DELETE_JOIN）；</li>
     *  <li>服务链（{@code service.lambdaQuery()} 等，T-M15-01，qualifier 非工厂类）：按方法名映射。</li>
     * </ul>
     * qualifier 取引用文本（referenceName）即可分辨，无需 resolve（LightPlatform 无 MPJ classpath 也生效）。
     */
    private static WrapperType factoryWrapperType(PsiMethodCallExpression call) {
        String methodName = call.getMethodExpression().getReferenceName();
        PsiExpression qualifierExpr = call.getMethodExpression().getQualifierExpression();
        String qualifierName = qualifierExpr instanceof PsiReferenceExpression
            ? ((PsiReferenceExpression) qualifierExpr).getReferenceName() : null;
        // XB（M44）：xbatis 双坐标工厂（QueryChain/UpdateChain/DeleteChain/InsertChain 的 of/create）→ XBATIS，
        // 先于 MP 分支——"of"/"create" 不在 MP 工厂映射内，避免落到服务链兜底返回 null
        if (qualifierName != null && XBATIS_FACTORY_CLASS_NAMES.contains(qualifierName)
                && methodName != null && XBATIS_FACTORY_METHOD_NAMES.contains(methodName)) {
            return WrapperType.XBATIS;
        }
        if (qualifierName != null && WRAPPER_FACTORY_CLASS_NAMES.contains(qualifierName)) {
            if (methodName == null) return null;
            switch (methodName) {
                case "lambdaQuery": return WrapperType.LAMBDA_QUERY;
                case "lambdaUpdate": return WrapperType.LAMBDA_UPDATE;
                case "lambdaDelete": return WrapperType.LAMBDA_DELETE;
                case "query": return MPJ_FACTORY_CLASS_NAMES.contains(qualifierName) ? WrapperType.MPJ_QUERY : WrapperType.QUERY;
                // T-M21-08：JoinWrappers.update(Class) → UpdateJoinWrapper（UPDATE_JOIN）；
                // Wrappers.update()（字符串版 UpdateWrapper 工厂）仍为 UPDATE
                case "update": return MPJ_FACTORY_CLASS_NAMES.contains(qualifierName) ? WrapperType.UPDATE_JOIN : WrapperType.UPDATE;
                // ChainWrappers 静态工厂（MP 官方 API，P1-05）
                case "queryChain": return WrapperType.QUERY;
                case "lambdaQueryChain": return WrapperType.LAMBDA_QUERY;
                case "lambdaUpdateChain": return WrapperType.LAMBDA_UPDATE;
                case "lambdaDeleteChain": return WrapperType.LAMBDA_DELETE;
                case "updateChain": return WrapperType.UPDATE;
                case "deleteChain": return WrapperType.LAMBDA_DELETE;
                // T-M20-02：MPJ 工厂方法（lambda/lambdaJoin/queryJoin 仅 JoinWrappers/MPJWrappers 收录）
                case "lambda":
                case "lambdaJoin":
                    return MPJ_FACTORY_CLASS_NAMES.contains(qualifierName) ? WrapperType.MPJ_LAMBDA : null;
                case "queryJoin":
                    return MPJ_FACTORY_CLASS_NAMES.contains(qualifierName) ? WrapperType.MPJ_QUERY : null;
                // T-M21-08：JoinWrappers.delete(Class) → DeleteJoinWrapper（DELETE_JOIN）；
                // 非 MPJ 工厂无 delete 静态工厂方法 → null
                case "delete":
                    return MPJ_FACTORY_CLASS_NAMES.contains(qualifierName) ? WrapperType.DELETE_JOIN : null;
                default: return null;
            }
        }
        // 服务链（service.lambdaQuery() / service.lambdaUpdate()，T-M15-01）按方法名映射
        if (methodName == null) return null;
        switch (methodName) {
            case "lambdaQuery": return WrapperType.LAMBDA_QUERY;
            case "lambdaUpdate": return WrapperType.LAMBDA_UPDATE;
            case "query": return WrapperType.QUERY;
            case "update": return WrapperType.UPDATE;
            default: return null;
        }
    }

    // ------------------------------------------------------------------
    // 构建调用链
    // ------------------------------------------------------------------

    /**
     * D264 修 1：wrapper 作为实参传入自定义 helper 方法
     * （{@code applyBusinessOpenInfoFilter(wrapper, dto)}，清单 P16 "wrapper 作为方法入参就地修改"形态）——
     * 展开方法体内对该形参的链式调用并入主链，并<b>递归</b>跟进到更深的方法边界。
     *
     * <p>相比 M19.6 的「只展开一层」，本次补三件事（用户反馈「跳转到其他方法就被舍弃」）：</p>
     * <ul>
     *  <li>递归：helper 体内把 wrapper 继续传给另一个方法时，跟进那个方法体（{@code applyStatus → applyTenantScope}）；</li>
     *  <li>别名：helper 体内 {@code target = w} 的直接赋值视为形参别名（只跳一层，不追多层变换）；</li>
     *  <li>防护：深度上限 {@link #WRAPPER_CROSS_METHOD_MAX_DEPTH} + 方法身份 visited 门，互递归 helper 有限步终止。</li>
     * </ul>
     *
     * <p>成本口径（M10 性能红线）：只被 {@code buildChain}（预览路径）调用；每次展开对方法体做一次
     * {@code collectElementsOfType}，visited 门保证同一方法体只遍历一次，故总遍历次数上界 = 不同方法数。
     * 不引入 {@code ReferencesSearch}，递归链不进入 gutter 热路径。</p>
     *
     * @param callSiteOffset 调用点在<b>锚点文件</b>里的逻辑位置（展开结果全部锚定在此，不取 helper 内偏移）
     */
    private static List<ChainCallEntry> expandHelperCalls(PsiMethodCallExpression call, PsiReferenceExpression ref,
                                                          int callSiteOffset) {
        PsiExpression[] expressions = call.getArgumentList().getExpressions();
        int paramIndex = -1;
        for (int i = 0; i < expressions.length; i++) {
            if (expressions[i] == ref) {
                paramIndex = i;
                break;
            }
        }
        if (paramIndex < 0) return List.of();
        PsiMethod method = call.resolveMethod();
        if (method == null) return List.of();
        PsiParameter[] parameters = method.getParameterList().getParameters();
        if (paramIndex >= parameters.length) return List.of();
        PsiParameter param = parameters[paramIndex];
        List<ChainCallEntry> out = new ArrayList<>();
        collectWrapperFlow(method, param, 0,
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()),
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()),
            callSiteOffset,
            (call.getMethodExpression().getReferenceName() != null ? call.getMethodExpression().getReferenceName() : "?")
                + "@" + callSiteOffset,
            paramSubstitutions(method, call),
            out);
        return out;
    }

    /**
     * D315：把调用点实参按位置绑定到被调方法的形参
     * （{@code applyNotIn(wrapper, Entity::getStationId, arr)} → {@code {column=Entity::getStationId, values=arr}}）。
     *
     * <p>这张表就是「工具类的列/值形参」能被解析的唯一来源：helper 体内的 {@code notIn(column, …)} 里
     * {@code column} 恒为 {@code PsiParameter}，没有替换表时 ArgResolver 求不出列，条件整条丢（RQ9）。</p>
     *
     * <p>口径：只认 {@link PsiParameter} <b>身份</b>，不认名字；变长参数位（形参少于实参）逐个绑到
     * <b>最后一个</b>（varargs）形参，同一位多次写入取最后一次；继承表（{@code inherited}）先作用一层。</p>
     */
    private static Map<PsiParameter, PsiExpression> paramSubstitutions(PsiMethod method, PsiMethodCallExpression call) {
        return paramSubstitutions(method, call, Map.of());
    }

    private static Map<PsiParameter, PsiExpression> paramSubstitutions(PsiMethod method, PsiMethodCallExpression call,
                                                                       Map<PsiParameter, PsiExpression> inherited) {
        PsiExpression[] args = call.getArgumentList().getExpressions();
        PsiParameter[] params = method.getParameterList().getParameters();
        if (args.length == 0 || params.length == 0) return Map.of();
        Map<PsiParameter, PsiExpression> substitutions = new LinkedHashMap<>();
        for (int index = 0; index < args.length; index++) {
            PsiParameter param;
            if (index < params.length) {
                param = params[index];
            } else if (params[params.length - 1].isVarArgs()) {
                param = params[params.length - 1];
            } else {
                continue;
            }
            substitutions.put(param, ArgResolver.substituteParameter(args[index], inherited));
        }
        return substitutions;
    }

    /**
     * D316：lambda 体内的跨方法展开——与 {@link #collectWrapperFlow} <b>同源</b>（同一实参判据、同一深度上限、
     * 同一方法身份 visited 门），不另写一套判据。
     *
     * <p>形态：{@code wrapper.and(nested -> WrapperStaticHelpers.applyStationOnBase(nested, stationId));}
     * ——lambda 体把形参继续交给工具方法。旧实现只把 lambda 体当链收（表达式体 collectCallChain /
     * 块体 collectBlockBodyCalls），这条调用于是变成「未知链方法」被丢弃（D264 计划 §四 已登记的旁路）。</p>
     *
     * <p>判据与 {@code collectWrapperFlow} 的实参分支一字不差：调用实参里有<b>裸引用</b>解析到本 lambda 形参。
     * 嵌套 lambda 子树整棵跳过——它的条件归它自己的 NestedArg，本层再收一遍会重复。</p>
     */
    static List<ExpandedFlowCall> expandLambdaHelperFlows(PsiLambdaExpression lambda) {
        PsiElement body = lambda.getBody();
        if (body == null) return List.of();
        PsiParameter[] params = lambda.getParameterList().getParameters();
        if (params.length == 0) return List.of();
        List<PsiMethodCallExpression> calls = new ArrayList<>();
        for (PsiMethodCallExpression call : PsiTreeUtil.collectElementsOfType(body, PsiMethodCallExpression.class)) {
            if (PsiTreeUtil.getParentOfType(call, PsiLambdaExpression.class) != lambda) continue;
            calls.add(call);
        }
        calls.sort(Comparator.comparingInt(call -> call.getTextRange().getStartOffset()));
        List<ExpandedFlowCall> out = new ArrayList<>();
        for (PsiMethodCallExpression call : calls) {
            int argIndex = -1;
            PsiExpression[] args = call.getArgumentList().getExpressions();
            for (int i = 0; i < args.length; i++) {
                if (!(args[i] instanceof PsiReferenceExpression reference)) continue;
                if (reference.getQualifierExpression() != null) continue;
                com.intellij.psi.PsiElement target;
                try {
                    target = reference.resolve();
                } catch (Throwable e) {
                    continue;
                }
                if (target == null) continue;
                boolean hits = false;
                for (PsiParameter param : params) {
                    if (param == target) {
                        hits = true;
                        break;
                    }
                }
                if (hits) {
                    argIndex = i;
                    break;
                }
            }
            if (argIndex < 0) continue;
            PsiMethod method = call.resolveMethod();
            if (method == null) continue;
            PsiParameter[] methodParams = method.getParameterList().getParameters();
            if (argIndex >= methodParams.length) continue;
            PsiParameter param = methodParams[argIndex];
            List<ChainCallEntry> entries = new ArrayList<>();
            collectWrapperFlow(method, param, 0,
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()),
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()),
                call.getTextRange().getStartOffset(),
                (call.getMethodExpression().getReferenceName() != null ? call.getMethodExpression().getReferenceName() : "?")
                    + "@" + call.getTextRange().getStartOffset(),
                paramSubstitutions(method, call),
                entries);
            for (ChainCallEntry entry : entries) {
                out.add(new ExpandedFlowCall(entry.call, entry.argSubstitutions, call));
            }
        }
        return out;
    }

    /**
     * D264 修 1：在 {@code method} 方法体内收集「wrapper 变量 {@code wrapperVar} 上发生的条件调用」，
     * 并对「把 wrapper 继续传给另一个方法」的调用递归展开。
     *
     * <p>三条收集规则：</p>
     * <ol>
     *  <li>链首 qualifier resolve 到 {@code wrapperVar}（或其别名）→ 收集整条链（{@code w.eq(a).like(b)} 全收）；</li>
     *  <li>{@code wrapperVar} 出现在某调用的<b>直接实参</b>里 → 递归展开该调用的对应形参；</li>
     *  <li>其它调用（{@code log.info(...)} / 纯计算）不收集——伪条件的过滤另由 {@link #isPseudoConditionCall} 兜底。</li>
     * </ol>
     *
     * <p>lambda 体内的调用不在本函数收（由 ArgResolver.resolveNestedLambda 负责），
     * 否则 {@code w.and(x -> x.eq(...))} 会被重复计入。</p>
     */
    private static void collectWrapperFlow(PsiMethod method, PsiVariable wrapperVar, int depth,
                                           Set<PsiMethod> visitedMethods, Set<PsiVariable> visitedVars,
                                           int callSiteOffset, String path,
                                           Map<PsiParameter, PsiExpression> substitutions,
                                           List<ChainCallEntry> out) {
        // 环防护：add 的返回值即门——重入直接返回，方法体遍历次数严格等于「不同 method 数」
        if (!visitedMethods.add(method)) return;
        if (depth >= WRAPPER_CROSS_METHOD_MAX_DEPTH) return;
        PsiElement body = method.getBody();
        if (body == null) return;

        List<PsiVariable> aliases = directAliasesOf(body, wrapperVar);
        List<PsiMethodCallExpression> bodyCalls = new ArrayList<>();
        for (PsiMethodCallExpression call : PsiTreeUtil.collectElementsOfType(body, PsiMethodCallExpression.class)) {
            if (PsiTreeUtil.getParentOfType(call, PsiLambdaExpression.class) != null) continue;
            bodyCalls.add(call);
        }
        bodyCalls.sort(Comparator.comparingInt(call -> call.getTextRange().getStartOffset()));

        Set<PsiMethodCallExpression> emitted =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        String bodyPath = path + "/" + method.getName();
        for (PsiMethodCallExpression bodyCall : bodyCalls) {
            if (emitted.contains(bodyCall)) continue;
            // ① wrapper 变量（或别名）上的条件链
            List<PsiMethodCallExpression> chain = ArgResolver.collectCallChain(bodyCall);
            PsiMethodCallExpression head = chain.isEmpty() ? null : chain.get(0);
            PsiExpression headQualifier = head != null ? head.getMethodExpression().getQualifierExpression() : null;
            com.intellij.psi.PsiElement headTarget = null;
            if (headQualifier instanceof PsiReferenceExpression) {
                try {
                    headTarget = ((PsiReferenceExpression) headQualifier).resolve();
                } catch (Throwable e) {
                    headTarget = null;
                }
            }
            if (headTarget != null && isFlowTarget(headTarget, wrapperVar, aliases)) {
                for (PsiMethodCallExpression wrapperCall : collectExtendingChain(bodyCall)) {
                    if (emitted.add(wrapperCall)) {
                        out.add(new ChainCallEntry(wrapperCall, callSiteOffset, out.size(), bodyPath, substitutions));
                    }
                }
                continue;
            }
            // ② wrapper 继续传给另一个方法 → 递归（先判深度，再 resolve）
            int argIndex = -1;
            PsiExpression[] args = bodyCall.getArgumentList().getExpressions();
            for (int i = 0; i < args.length; i++) {
                if (!(args[i] instanceof PsiReferenceExpression reference)) continue;
                com.intellij.psi.PsiElement target;
                try {
                    target = reference.resolve();
                } catch (Throwable e) {
                    continue;
                }
                if (target != null && isFlowTarget(target, wrapperVar, aliases)) {
                    argIndex = i;
                    break;
                }
            }
            if (argIndex >= 0) {
                if (depth + 1 >= WRAPPER_CROSS_METHOD_MAX_DEPTH) continue;
                PsiMethod nested = bodyCall.resolveMethod();
                if (nested == null) continue;
                PsiParameter[] nestedParams = nested.getParameterList().getParameters();
                if (argIndex >= nestedParams.length) continue;
                collectWrapperFlow(nested, nestedParams[argIndex], depth + 1, visitedMethods, visitedVars,
                    callSiteOffset, bodyPath,
                    // D315：内层替换表就地展开外层形参，解析期因此只需做一层替换
                    paramSubstitutions(nested, bodyCall, substitutions), out);
            }
        }
    }

    /** D264 修 1：{@code target} 是否就是 {@code wrapperVar} 本身或其<b>直接</b>别名（身份比较）。 */
    private static boolean isFlowTarget(com.intellij.psi.PsiElement target, PsiVariable wrapperVar,
                                        List<PsiVariable> aliases) {
        if (target == wrapperVar) return true;
        for (PsiVariable alias : aliases) {
            if (alias == target) return true;
        }
        return false;
    }

    /**
     * D264 修 1：方法体内由 {@code wrapperVar} <b>直接</b>赋值的局部别名（{@code W target = w;} / {@code target = w;}）。
     * 只跳一层——{@code target2 = target} 这种多层别名变换不追，避免过度推断把无关变量卷进链。
     */
    private static List<PsiVariable> directAliasesOf(PsiElement body, PsiVariable wrapperVar) {
        List<PsiVariable> aliases = new ArrayList<>();
        for (PsiLocalVariable local : PsiTreeUtil.collectElementsOfType(body, PsiLocalVariable.class)) {
            if (!(local.getInitializer() instanceof PsiReferenceExpression init)) continue;
            com.intellij.psi.PsiElement resolved;
            try {
                resolved = init.resolve();
            } catch (Throwable e) {
                continue;
            }
            if (resolved == wrapperVar) aliases.add(local);
        }
        for (PsiAssignmentExpression assign : PsiTreeUtil.collectElementsOfType(body, PsiAssignmentExpression.class)) {
            if (!(assign.getRExpression() instanceof PsiReferenceExpression rhs)) continue;
            com.intellij.psi.PsiElement resolved;
            try {
                resolved = rhs.resolve();
            } catch (Throwable e) {
                continue;
            }
            if (resolved != wrapperVar) continue;
            if (assign.getLExpression() instanceof PsiReferenceExpression lhsRef) {
                com.intellij.psi.PsiElement lhs;
                try {
                    lhs = lhsRef.resolve();
                } catch (Throwable e) {
                    continue;
                }
                if (lhs instanceof PsiVariable lhsVar) aliases.add(lhsVar);
            }
        }
        return aliases;
    }

    /**
     * 从 Wrapper 变量构建完整调用链。
     *
     * <p>调用来源（按源码 offset 合并排序、去重）：</p>
     * <ul>
     *  <li>变量初始化表达式中的链式调用（new W().eq(...)）</li>
     *  <li>变量后续引用上的方法调用（wrapper.eq(...)）</li>
     * </ul>
     */
    /** 旧 2 参形态（T-PreviewStmtTypeScope 前签名）：委托新 4 参传 {@code null}。 */
    private static LocatedWrapper buildChain(PsiVariable variable, boolean resolveVariables) {
        return buildChain(variable, resolveVariables, null, null);
    }

    /**
     * T-PreviewStmtTypeScope 新签名。
     *
     * @param anchor 触发预览的锚点（D-2 按它选判型依据）；null = 无锚点上下文
     * @param preferredConsumption D-3 强制档位（面板「预览目标」切换用）；null = 按 D-2 判
     */
    private static LocatedWrapper buildChain(PsiVariable variable, boolean resolveVariables,
                                             PsiElement anchor, ConsumptionKind preferredConsumption) {
        // 基类型声明降级：类型不是具体 Wrapper 时从初始化表达式链首推断（`Wrapper<X> w = new LambdaQueryWrapper<X>()...`）；
        // O-8（缺陷 A）：var 推断形态（typeElement 文本 "var"）工厂链头原实现不识别，补第三顺位
        PsiElement varTypeElement = variable instanceof PsiLocalVariable
            ? ((PsiLocalVariable) variable).getTypeElement() : null;
        boolean isVarDeclaration = varTypeElement != null && "var".equals(varTypeElement.getText());
        // T-ServiceJoinWrapperPreview（D256 M1）：第一顺位走父链识别（自研 Wrapper 子类），后两顺位保持浅层
        WrapperType wrapperType = detectWrapperTypeDeep(variable.getType());
        if (wrapperType == null) wrapperType = detectWrapperTypeFromInitializer(variable.getInitializer());
        if (wrapperType == null && isVarDeclaration) wrapperType = wrapperTypeFromInitializerChain(variable.getInitializer());
        // D256 M1 规则 4：父链全断时的链方法启发（与 isWrapperVariable 同源）
        if (wrapperType == null) wrapperType = wrapperTypeFromChainMethods(variable);
        if (wrapperType == null) return null;
        // O-8（缺陷 A）：var/推断形态声明类型不可识别 → 泛型实参解析不到实体，
        // 从 initializer 链头补实体解析（`var w = Wrappers.<Device>query()` 显式类型实参 /
        // `var w = new QueryWrapper<Device>()` 构造类型），与工厂路径实体解析同源
        EntityInfo info = entityInfoFromType(variable.getType());
        PsiClass entityClass = info.entityClass;
        String typeArgName = info.typeArgName;
        // T-RawWrapperEntity P0：声明类型**没有泛型实参**（裸 `QueryWrapper qw = new QueryWrapper<User>()`）
        // 时也要走构造链兜底。原门只判 `detectWrapperType(variable.type) == null`——裸 `QueryWrapper`
        // 本身是**能识别**的（非 null），于是整段兜底被跳过，构造上写的 `<User>` 永远读不到
        // （FR-0055 夹具 E：声明裸、构造带泛型 ⇒ 定位成功但 table=null、预览只剩归因 warning）。
        // 门收窄到「声明类型无类型实参」：`QueryWrapper<User> qw = new QueryWrapper<>()` 声明已有实参，
        // 不进兜底（既有行为逐字不变，夹具 C 由 WrapperLocatorTest 钉住）。
        PsiClassType variableClassType = variable.getType() instanceof PsiClassType
                ? (PsiClassType) variable.getType() : null;
        boolean declaredWithoutTypeArg = variableClassType == null
                || variableClassType.getParameters().length == 0;
        if (entityClass == null && typeArgName == null
                && (detectWrapperType(variable.getType()) == null || declaredWithoutTypeArg)) {
            EntityInfo initInfo = entityInfoFromInitializerChain(variable.getInitializer());
            entityClass = initInfo.entityClass;
            typeArgName = initInfo.typeArgName;
        }
        // XB（M44）：xbatis 变量声明形态实体解析与工厂形态同轨（xbatis @Table → JpaEntityResolver）
        // T-TS-07：兜底推断显式传变量所属项目（多项目同开时不再受「首个打开项目」影响）
        TableInfo declaredTable = tableInfoFor(wrapperType, entityClass, typeArgName, variable.getProject());
        // T-RawWrapperEntity P1（D331-D3 / T4 实体回推）：声明与构造**都没写泛型**时，实体只能从
        // 消费方法形参读出来（`List<Map> search(@Param(Constants.WRAPPER) QueryWrapper<XxEntity> wrapper)`）。
        // 证据就在下面第 2 段遍历里（`consumerCallOf` 已经找到「这个 wrapper 交给了谁」），这里只负责收。
        // 刻意**不**在遍历中途改写 table：那会让先收集的调用用 null 表、后收集的用真表，
        // ArgResolver 两套口径产出同一条链里混着两种列解析结果。
        List<ParamEntityHit> paramEntityHits = new ArrayList<>();
        String constructorAlias = extractConstructorAlias(variable.getInitializer());

        // D264：条目化链收集（调用 + 锚点文件坐标系的逻辑位置 + 形参替换表）
        List<ChainCallEntry> callElements = new ArrayList<>();
        // T-PreviewStmtTypeScope：消费识别产物是**证据清单**（档位 + 方法名 + 行号 + 语句区间），四个标志
        // 由 decideConsumption 按锚点位置单点决定，见循环内注释。
        List<WrapperConsumption> consumptions = new ArrayList<>();
        // T-PreviewStmtTypeScope：重新赋值点（赋值 LHS 是该变量）——wrapper 被重新赋值即开启一段新的
        // 条件生命周期，filterCallsToAnchorSegment 据此只收锚点所在段的链上调用。
        List<Integer> assignmentOffsets = new ArrayList<>();
        // D264 修 3：`w = decorate(w, ...)` 这类**自引用赋值**（RHS 引用了 LHS 同一个变量）不是生命周期重置——
        // 它是对同一 wrapper 的继续加工，若按重置切段会把此前的 eq 全滤掉（R4 实测从 [eq,ne] 变 [ne]）。
        // 只放行自引用赋值，不放宽到所有赋值：`w = new LambdaQueryWrapper<>()` 必须仍然切段
        // （PreviewStmtTypeScopeTest:168/218/226 钉住「delete 段不得带 update 段条件」）。
        Set<Integer> selfRefAssignments = new java.util.HashSet<>();
        // XB（M44）：DeleteChain 变量分步形态（`DeleteChain c = DeleteChain.of(mapper, X.class); c.eq(...)`)
        // → DELETE 语义（XbatisConverter 按 deleteConsumed 分派）；删除语义来自链类型本身而非引用消费，
        // 按变量声明位置记为证据（锚点在声明语句内即命中）。
        if (variable.getType() instanceof PsiClassType
                && "DeleteChain".equals(((PsiClassType) variable.getType()).getClassName())) {
            consumptions.add(consumptionEvidence(variable, ConsumptionKind.DELETE, XBATIS_DELETE_CHAIN));
        }
        // T-M29-02/03：分页消费（`service.page(new Page<>(...), wrapper)`）→ Page 实参解析的 LIMIT 子句
        // R12 T-PaginationSim：连同 searchCount 标志一并解析（D3=A，默认 true 对齐 MP Page 默认）
        LimitClause pageLimit = null;
        boolean pageSearchCount = true;
        com.intellij.psi.PsiFile anchorFile = variable.getContainingFile();

        // 1. 初始化表达式中的链式调用；若链首为工厂方法调用（baseJoinWrapper()），展开其方法体内的 wrapper 链（P03）；
        //    Wrappers 静态工厂调用（Wrappers.<T>lambdaQuery()）不是 Wrapper 操作，从链中剔除。
        //    D264 修 2：`LambdaQueryWrapper<X> w = FilterUtil.buildQuery(1)` 这类「工具方法返回 wrapper」
        //    的初始化（qualifier 非 null，expandFactoryCalls 够不着）改走 expandWrapperToolCall。
        if (variable.getInitializer() != null) {
            PsiExpression init = variable.getInitializer();
            List<PsiMethodCallExpression> initCalls =
                ArgResolver.collectChainFromInitializer(init);
            // dropWhile { isWrapperFactoryCall(it) }
            int start = 0;
            while (start < initCalls.size() && isWrapperFactoryCall(initCalls.get(start))) start++;
            List<PsiMethodCallExpression> restCalls = initCalls.size() > start
                ? initCalls.subList(start, initCalls.size()) : java.util.List.of();
            List<PsiMethodCallExpression> toolChain = null;
            if (init instanceof PsiMethodCallExpression && isWrapperReturningToolCall((PsiMethodCallExpression) init)) {
                toolChain = expandWrapperToolCall((PsiMethodCallExpression) init);
            }
            List<PsiMethodCallExpression> expanded =
                (toolChain != null && !toolChain.isEmpty()) ? toolChain : expandFactoryCalls(restCalls);
            Integer anchorOffset = initCalls.isEmpty() ? null : initCalls.get(0).getTextRange().getEndOffset();
            for (PsiMethodCallExpression call : expanded) {
                // 跨文件展开（工厂方法在别的文件）锚定在调用点；本地链沿用自身偏移（与赋值点同坐标系）
                Integer offset = call.getContainingFile() == anchorFile
                    ? call.getTextRange().getEndOffset() : anchorOffset;
                callElements.add(new ChainCallEntry(call, offset != null ? offset : 0, callElements.size(), "init"));
            }
        }

        // 2. 变量引用上的方法调用（分步写法）+ 消费识别（`service.remove(wrapper)` / `service.count(wrapper)` 等）
        // T-PreviewStmtTypeScope：消费不再「任意一处即置标志」，而是收进证据清单——作用域收窄见 decideConsumption
        for (com.intellij.psi.PsiReference psiRef : ReferencesSearch.search(variable)) {
            if (!(psiRef.getElement() instanceof PsiReferenceExpression)) continue;
            PsiReferenceExpression refExpression = (PsiReferenceExpression) psiRef.getElement();
            // T-PreviewStmtTypeScope：重新赋值点记录（`w = new LambdaQueryWrapper<>()` 的 LHS 引用）
            PsiElement refParent = refExpression.getParent();
            if (refParent instanceof PsiAssignmentExpression
                    && ((PsiAssignmentExpression) refParent).getLExpression() == refExpression) {
                int offset = refExpression.getTextRange().getStartOffset();
                assignmentOffsets.add(offset);
                if (assignmentRhsReferences((PsiAssignmentExpression) refParent, variable)) {
                    selfRefAssignments.add(offset);
                }
            }
            PsiMethodCallExpression consumerCall = consumerCallOf(refExpression);
            if (consumerCall != null) {
                WrapperConsumption evidence = consumptionOf(refExpression, consumerCall);
                if (evidence != null) consumptions.add(evidence);
            }
            // T-RawWrapperEntity P1：实体回推——声明/构造都取不到实体时，看这次消费的**形参类型**。
            // 只在声明侧确实没有表时付出 resolve 成本（`declaredTable == null` 是窄路径）。
            if (declaredTable == null && consumerCall != null) {
                ParamEntityHit hit = consumedParamEntity(consumerCall, refExpression, wrapperType,
                        variable.getProject());
                if (hit != null) paramEntityHits.add(hit);
            }
            // T-M29-02：分页消费（`service.page(page, wrapper)` / `mapper.selectPage(page, wrapper)`）
            if (pageLimit == null) {
                PsiMethodCallExpression pageCall = pageConsumingCall(refExpression);
                if (pageCall != null) {
                    PageArg arg = parsePageArg(pageCall);
                    if (arg != null) {
                        pageLimit = arg.limit;
                        pageSearchCount = arg.searchCount;
                    }
                }
            }
            // w 引用的 PSI 结构：w.eq(...) 中 w 引用 → methodExpression(eq 引用) → PsiMethodCallExpression
            // 向上遍历找最近的调用表达式
            PsiMethodCallExpression call = null;
            for (PsiElement cur = refExpression.getParent(); cur != null; cur = cur.getParent()) {
                if (cur instanceof PsiMethodCallExpression) {
                    call = (PsiMethodCallExpression) cur;
                    break;
                }
            }
            if (call == null) continue;
            // 仅收集 qualifier 是该引用的调用（wrapper.eq(...) 而非方法实参中的引用）；
            // 链式延续（`wrapper.set(a).set(b)` 的 set(b) / `wrapper.lambda().eq(...)` 的 eq）不直接引用
            // wrapper——由首个直接调用扩展收集整条延续链（T-M15-05/U09-④）
            PsiExpression qualifier = call.getMethodExpression().getQualifierExpression();
            boolean isDirect = qualifier == refExpression;
            if (isDirect) {
                int anchorOffset = call.getTextRange().getEndOffset();
                for (PsiMethodCallExpression c : collectExtendingChain(call)) {
                    callElements.add(new ChainCallEntry(c, anchorOffset, callElements.size(), "direct"));
                }
            }
            boolean isLambdaConverted = qualifier instanceof PsiMethodCallExpression
                && "lambda".equals(((PsiMethodCallExpression) qualifier).getMethodExpression().getReferenceName())
                && ((PsiMethodCallExpression) qualifier).getMethodExpression().getQualifierExpression() == refExpression;
            if (isLambdaConverted) {
                callElements.add(new ChainCallEntry(call, call.getTextRange().getEndOffset(), callElements.size(), "lambda"));
            }
            // M19.6（2026-08-13 用户实测）/ D264 修 1：wrapper 作为实参传入自定义 helper 方法
            // （`applyBusinessOpenInfoFilter(wrapper, dto)`，清单 P16）——递归展开方法体内对该形参的链式调用；
            // 展开调用一律锚定在 helper 调用点（逻辑顺序，源码偏移可能属于别的文件）
            for (PsiExpression arg : call.getArgumentList().getExpressions()) {
                if (arg == refExpression) {
                    callElements.addAll(expandHelperCalls(call, refExpression, call.getTextRange().getEndOffset()));
                    break;
                }
            }
        }

        // 合并去重：D264 起按（文件, 调用表达式）身份去重——distinctBy(endOffset) 不含文件判定，
        // 跨文件展开时两条不同调用可能因 endOffset 相同而互相挤掉（条件永久消失）。
        // 展开路径（ChainCallEntry.path）刻意不进键：同一 helper 对同一变量调两次时，方法体内的调用
        // 表达式是同一个 PSI 元素，按路径分会重复计入（V6 要求 P1/P2 的收集结果不变）。
        Set<String> seenCallKeys = new java.util.HashSet<>();
        List<ChainCallEntry> distinctElements = new ArrayList<>();
        for (ChainCallEntry entry : callElements) {
            String key = (entry.call.getContainingFile() != null ? entry.call.getContainingFile().getName() : "?")
                + "@" + entry.call.getTextRange().getStartOffset() + "-" + entry.call.getTextRange().getEndOffset();
            if (seenCallKeys.add(key)) distinctElements.add(entry);
        }
        List<ChainCallEntry> sortedCalls = new ArrayList<>(distinctElements);
        sortedCalls.sort(Comparator
            .comparingInt((ChainCallEntry e) -> e.orderOffset)
            .thenComparingInt(e -> e.subOrder));

        // M19.6（2026-08-13 用户实测）：wrapper.clear() 截断——MP 语义清空全部条件；
        // 按源码顺序遇 clear() 丢弃此前已收集的调用（clear 自身不入链）
        List<ChainCallEntry> truncatedCalls = new ArrayList<>();
        for (ChainCallEntry entry : sortedCalls) {
            if (CLEAR_METHOD.equals(entry.call.getMethodExpression().getReferenceName())) {
                truncatedCalls.clear();
            } else {
                truncatedCalls.add(entry);
            }
        }

        // D264 修 4：伪条件守卫——非条件/非结构/非工厂方法不得静默入链（R5 的 `[buildQuery]`：
        // 工具方法名被 ArgResolver 当成 wrapper 条件方法，属「宁可不识别，不可出错误 SQL」的违例）。
        // 自研链方法（`w.statusEq(...)`）的 qualifier 解析到 wrapper 变量，属真条件，放行。
        List<ChainCallEntry> conditionCalls = new ArrayList<>();
        for (ChainCallEntry entry : truncatedCalls) {
            if (isPseudoConditionCall(entry.call)) {
                LOG.debug("D264 剔除伪条件调用: " + entry.call.getText() + " @"
                    + (entry.call.getContainingFile() != null ? entry.call.getContainingFile().getName() : "?"));
            } else {
                conditionCalls.add(entry);
            }
        }

        // P15（T-M15-05）/ D264 修 6：if/else 互斥分支——同一 if 语句内只保留锚点所在分支的调用
        // （锚点不在该 if 内时沿用源码序第一分支的既有口径）。同分支内的多个调用必须全部保留——
        // 旧实现是「同一 if 只留源码序第一个调用」，会杀掉 `if (x) { w.eq(a); w.ne(b); }` 的 ne。
        List<ChainCallEntry> dedupedCalls = dedupeIfBranches(conditionCalls, anchor);

        // T-PreviewStmtTypeScope：重新赋值分段——锚点落在哪一段条件生命周期，就只收那一段的链上调用
        // （demo 语料 WrapperReuseRepro：重新赋值行的锚点若收全量，DELETE 会带上 update 段的 user_id/status）
        List<Integer> filteredAssignments = new ArrayList<>();
        for (Integer offset : assignmentOffsets) {
            if (!selfRefAssignments.contains(offset)) filteredAssignments.add(offset);
        }
        List<ChainCallEntry> segmentCalls =
            filterEntriesToAnchorSegment(dedupedCalls, filteredAssignments, anchorOffsetOf(anchor));
        // T-RawWrapperEntity P1：形参回推收口——**多处消费给出不同实体**时不替用户挑一个
        // （裸 `QueryWrapper` 可以同时喂给 `wrapper(User)` 与 `wrapper(Order)`，挑谁都是错表名）。
        // 宁可不出表，保留 SqlPreviewService 的可见归因（L164：推断不到 ≠ 真的没有）。
        ParamEntityHit backfilled = null;
        if (!paramEntityHits.isEmpty()) {
            Set<String> distinctEntityNames = new java.util.LinkedHashSet<>();
            for (ParamEntityHit hit : paramEntityHits) distinctEntityNames.add(hit.origin.getEntityName());
            if (distinctEntityNames.size() == 1) backfilled = paramEntityHits.get(0);
        }
        TableInfo table = declaredTable != null ? declaredTable : (backfilled != null ? backfilled.table : null);
        // 实体名与表同源：回推成功时 wrapper 链上的实体也换成形参给出的那个（converter 按它挑列/判 JPA 家族）
        String entityName = entityClass != null ? entityClass.getName()
            : (backfilled != null && backfilled.origin != null ? backfilled.origin.getEntityName() : null);
        // D315：展开调用带着「形参 → 调用点实参」替换表进解析层，工具类的列/值形参据此回填
        List<WrapperCall> wrapperCalls = new ArrayList<>();
        for (ChainCallEntry entry : segmentCalls) {
            wrapperCalls.add(ArgResolver.toWrapperCall(entry.call, table, entityName, resolveVariables,
                entry.argSubstitutions));
        }
        // T-PreviewStmtTypeScope M2（D-2）：从全部消费证据里按锚点位置选一条决定语句类型；
        // D-3 的强制档位（面板切换）优先于 D-2。
        WrapperConsumption deciding = decideConsumption(consumptions, anchorOffsetOf(anchor), preferredConsumption);
        WrapperChain chain = new WrapperChain(wrapperType,
            entityName,
            wrapperCalls, constructorAlias,
            deciding != null && deciding.kind() == ConsumptionKind.DELETE,
            deciding != null && deciding.kind() == ConsumptionKind.COUNT,
            deciding != null && deciding.kind() == ConsumptionKind.EXISTS,
            deciding != null && deciding.kind() == ConsumptionKind.UPDATE_ENTITY,
            pageLimit, pageSearchCount,
            deciding, consumptionsSortedByReferenceOffset(consumptions));
        // P1 红线①（可解释性）：实体取自方法形参时随结果留痕，面板 meta 行明示，
        // 不让用户以为「表名是自己写的泛型推出来的」。
        return new LocatedWrapper(chain, table, null, false, backfilled != null ? backfilled.origin : null);
    }

    /**
     * 收集调用之后的整条链式延续（T-M15-05）：{@code wrapper.set(a).set(b)} 中 set(b) 不直接引用 wrapper 变量，
     * 由首个直接调用（set(a)）向上延伸「作为外层调用 qualifier 的延续链」后回溯收集。
     *
     * <p>仅当调用是外层调用的 qualifierExpression 时才延伸（链式延续）；
     * 实参容器（{@code service.list(wrapper.eq(a))} 的 list）不延伸，避免跨方法误收集。</p>
     */
    private static List<PsiMethodCallExpression> collectExtendingChain(PsiMethodCallExpression call) {
        PsiMethodCallExpression outermost = call;
        PsiElement cursor = call.getParent();
        while (cursor != null) {
            if (cursor instanceof PsiMethodCallExpression
                && ((PsiMethodCallExpression) cursor).getMethodExpression().getQualifierExpression() == outermost) {
                // 链式延续：外层调用，其 qualifier 是当前链尾（wrapper.set(a).set(b)）
                outermost = (PsiMethodCallExpression) cursor;
                cursor = cursor.getParent();
            } else if (cursor instanceof PsiReferenceExpression
                && ((PsiReferenceExpression) cursor).getQualifierExpression() == outermost) {
                // 引用层延续：`wrapper.lambda().eq(...)` 中 lambda() 的父是 eq 的 methodExpression 引用
                // （其 qualifier 是当前链尾）→ 延伸到引用所属的调用
                if (!(cursor.getParent() instanceof PsiMethodCallExpression)) break;
                PsiMethodCallExpression next = (PsiMethodCallExpression) cursor.getParent();
                outermost = next;
                cursor = next.getParent();
            } else {
                break;
            }
        }
        return ArgResolver.collectCallChain(outermost);
    }

    // ------------------------------------------------------------------
    // T-PreviewStmtTypeScope：消费证据（判型依据）与 D-2 作用域收窄
    // ------------------------------------------------------------------

    /** 实体更新消费方法名（`service.update(entity, wrapper)` 双参形态；updateJoin/updateJoinAndNull 为 MPJ 官方联表更新，M15 增补；
     *  T-M20-10：`saveOrUpdate(entity, wrapper)` 双参按实体字段展开 UPDATE（近似 MP 先更新语义，upsert 预览以 UPDATE 呈现））。 */
    private static final Set<String> UPDATE_CONSUMER_METHODS = Set.of("update", "updateJoin", "updateJoinAndNull", "saveOrUpdate");

    /**
     * 引用所在<b>消费调用的实参列表父调用</b>（wrapper 作为实参传给谁）；引用不在实参位置
     * （链上 qualifier / 非调用上下文）返回 null。旧 isConsumerArgument / isEntityUpdateArgument /
     * pageConsumingCall 三处同构向上遍历收口于此。
     */
    private static PsiMethodCallExpression consumerCallOf(PsiReferenceExpression ref) {
        PsiElement cursor = ref.getParent();
        while (cursor != null) {
            if (cursor instanceof PsiExpressionList) {
                return cursor.getParent() instanceof PsiMethodCallExpression
                    ? (PsiMethodCallExpression) cursor.getParent() : null;
            }
            // 引用是链调用的 qualifier / 语句 / 方法 / 类边界，不是消费实参
            if (cursor instanceof PsiMethodCallExpression || cursor instanceof PsiStatement
                || cursor instanceof PsiMethod || cursor instanceof PsiClass) return null;
            cursor = cursor.getParent();
        }
        return null;
    }

    /**
     * T-M29-02：引用是否作为<b>分页消费方法</b>的实参（{@code service.page(page, wrapper)} / {@code selectPage} 等）；
     * 命中返回消费调用（{@link #parsePageLimit} 从其实参解析 Page），否则 null。
     */
    private static PsiMethodCallExpression pageConsumingCall(PsiReferenceExpression ref) {
        PsiMethodCallExpression call = consumerCallOf(ref);
        if (call == null) return null;
        return PAGE_CONSUMER_METHOD_NAMES.contains(call.getMethodExpression().getReferenceName()) ? call : null;
    }

    /**
     * T-PreviewStmtTypeScope：一处消费表达式的<b>档位</b>判定——方法名落在消费集合内 + 档位形态 + M3 接收者负门；
     * 不是消费返回 null。
     *
     * @param wrapperExpr 该 wrapper 在实参中的表达式（引用 / 内联链表达式），UPDATE 档位据它判「wrapper 非首参」
     */
    private static ConsumptionKind consumptionKindOf(PsiMethodCallExpression call, PsiElement wrapperExpr) {
        String name = call.getMethodExpression().getReferenceName();
        if (name == null) return null;
        ConsumptionKind kind;
        if (UPDATE_CONSUMER_METHODS.contains(name)) kind = ConsumptionKind.UPDATE_ENTITY;
        else if (DELETE_CONSUMER_METHOD_NAMES.contains(name)) kind = ConsumptionKind.DELETE;
        else if (COUNT_CONSUMER_METHOD_NAMES.contains(name)) kind = ConsumptionKind.COUNT;
        else if (EXISTS_CONSUMER.equals(name)) kind = ConsumptionKind.EXISTS;
        else if (PAGE_CONSUMER_METHOD_NAMES.contains(name)) kind = ConsumptionKind.PAGE;
        else return null;
        if (hasNonDbReceiver(call)) return null;
        if (kind == ConsumptionKind.UPDATE_ENTITY && !isEntityUpdateShape(call, wrapperExpr)) return null;
        return kind;
    }

    /**
     * 实体更新消费形态（U07-②，T-M15-04）：实参 &gt;= 2、wrapper 位于<b>非首参</b>子树内（entity 在前、
     * wrapper 在后；{@code update(null, wrapper)} 首参 null 字面量为 mapper 批量更新，不算实体更新）。
     * 引用形态与内联链表达式共用同一判据。
     */
    private static boolean isEntityUpdateShape(PsiMethodCallExpression call, PsiElement wrapperExpr) {
        PsiExpression[] args = call.getArgumentList().getExpressions();
        if (args.length < 2) return false;
        if (args[0] instanceof PsiLiteralExpression && ((PsiLiteralExpression) args[0]).getValue() == null) return false;
        for (int i = 1; i < args.length; i++) {
            if (PsiTreeUtil.isAncestor(args[i], wrapperExpr, false)) return true;
        }
        return false;
    }

    /** 消费表达式 → 证据（不是消费返回 null）。 */
    private static WrapperConsumption consumptionOf(PsiElement wrapperExpr, PsiMethodCallExpression call) {
        ConsumptionKind kind = consumptionKindOf(call, wrapperExpr);
        if (kind == null) return null;
        // T-PreviewStmtTypeScope：实体更新档位带上**实体实参文本**（`update(patch, w)` 的 `patch`），
        // 让 SET 占位符能逐列生成参数来源（`patch.order_no`）而不是整列共用一个来源。
        String detail = "";
        if (kind == ConsumptionKind.UPDATE_ENTITY) {
            PsiExpression[] args = call.getArgumentList().getExpressions();
            if (args.length > 0) {
                String text = args[0].getText();
                if (text != null && !text.isBlank() && text.length() <= ENTITY_ARG_TEXT_LIMIT) detail = text;
            }
        }
        String methodName = call.getMethodExpression().getReferenceName();
        return consumptionEvidence(wrapperExpr, kind, methodName != null ? methodName : "", call, detail);
    }

    /** 实体实参文本上限（超出则不作为参数来源前缀，回落「实体」兜底文案）。 */
    private static final int ENTITY_ARG_TEXT_LIMIT = 60;

    /**
     * T-PreviewStmtTypeScope：构造一条消费证据（M1 展示载体 + D-2 排序依据）。
     *
     * @param offsetSource 偏移/行号取谁（引用优先；内联链取链首表达式）
     * @param kind         档位
     * @param methodName   方法名留痕；空串时回落到调用的方法名（DeleteChain 这类链类型事实需显式给）
     * @param call         消费调用；null 表示「不是调用形态」（如 DeleteChain 链类型事实）
     * @param detail       档位补充事实（实体更新档位＝实体实参文本，见 {@link #consumptionOf}）
     */
    private static WrapperConsumption consumptionEvidence(PsiElement offsetSource, ConsumptionKind kind,
                                                          String methodName, PsiMethodCallExpression call,
                                                          String detail) {
        PsiStatement statement = PsiTreeUtil.getParentOfType(offsetSource, PsiStatement.class, false);
        WrapperConsumption.IntRangeLike statementRange = WrapperConsumption.IntRangeLike.EMPTY;
        if (statement != null) {
            statementRange = new WrapperConsumption.IntRangeLike(
                statement.getTextRange().getStartOffset(), statement.getTextRange().getEndOffset() - 1);
        }
        int line = lineNumberOf(offsetSource);
        String resolvedMethodName = methodName != null && !methodName.isBlank()
            ? methodName
            : (call != null && call.getMethodExpression().getReferenceName() != null
                ? call.getMethodExpression().getReferenceName() : "");
        PsiFile containingFile = offsetSource.getContainingFile();
        return new WrapperConsumption(kind, resolvedMethodName, offsetSource.getTextRange().getStartOffset(),
            statementRange, line, containingFile != null ? containingFile.getName() : "",
            detail != null ? detail : "");
    }

    /** 便利重载：非调用形态证据（如 DeleteChain 链类型事实，call = null、detail 空串）。 */
    private static WrapperConsumption consumptionEvidence(PsiElement offsetSource, ConsumptionKind kind,
                                                          String methodName) {
        return consumptionEvidence(offsetSource, kind, methodName, null, "");
    }

    /** 便利重载：调用形态证据（detail 空串）。 */
    private static WrapperConsumption consumptionEvidence(PsiElement offsetSource, ConsumptionKind kind,
                                                          String methodName, PsiMethodCallExpression call) {
        return consumptionEvidence(offsetSource, kind, methodName, call, "");
    }

    /** 锚点偏移（D-2 判型用）；无锚点上下文返回 null（decideConsumption 退回档位优先级口径）。 */
    private static Integer anchorOffsetOf(PsiElement anchor) {
        return anchor != null ? anchor.getTextRange().getStartOffset() : null;
    }
    /**
     * D264 修 3：赋值表达式是否为**自引用**（`w = decorate(w, 1)` 的 RHS 引用了 LHS 的同一个变量）。
     *
     * <p>只认「RHS 子树里出现解析到 {@code variable} 的引用」，且排除 LHS 自身那次引用。
     * 用于把这类赋值从「生命周期重置点」里摘出来——它是对同一 wrapper 的继续加工，
     * 而不是换了一个新 wrapper。{@code w = new LambdaQueryWrapper<>()}（RHS 无线索）仍然算重置。</p>
     */
    private static boolean assignmentRhsReferences(PsiAssignmentExpression assign, PsiVariable variable) {
        PsiExpression rhs = assign.getRExpression();
        if (rhs == null) return false;
        for (PsiElement element : PsiTreeUtil.collectElementsOfType(rhs, PsiReferenceExpression.class)) {
            PsiReferenceExpression ref = (PsiReferenceExpression) element;
            com.intellij.psi.PsiElement resolved;
            try {
                resolved = ref.resolve();
            } catch (Throwable e) {
                resolved = null; // runCatching.getOrNull 语义
            }
            if (resolved == variable) return true;
        }
        return false;
    }

    /**
     * D264 修 6：if/else 互斥分支去重——同一 if 语句内保留**锚点所在分支**的调用，
     * 同分支内的多个调用全部保留。
     *
     * <p>规则：
     *  - 锚点落在该 if 的某一分支内 → 只保留那一分支的调用（`if (x) { w.eq(a); w.ne(b); }` 两条都留）；
     *  - 锚点不在该 if 内 → 沿用旧口径（源码序第一分支），保住
     *    {@code SqlPreviewServiceUpdateTest.testIfElseBranchesKeepFirstBranchOnly} 的既有语义；
     *  - 无外层 if 的调用不受影响。</p>
     */
    private static List<ChainCallEntry> dedupeIfBranches(List<ChainCallEntry> entries, PsiElement anchor) {
        if (entries.isEmpty()) return entries;
        // 锚点所在的分支链：从锚点向上每个 if 语句，记「锚点落在 then 还是 else」。
        Map<PsiIfStatement, Boolean> anchorBranchOfIf = new java.util.IdentityHashMap<>();
        PsiElement cursor = anchor;
        while (cursor != null) {
            if (cursor instanceof PsiIfStatement && anchor != null) {
                PsiIfStatement ifStmt = (PsiIfStatement) cursor;
                PsiStatement thenBranch = ifStmt.getThenBranch();
                PsiStatement elseBranch = ifStmt.getElseBranch();
                if (thenBranch != null && PsiTreeUtil.isAncestor(thenBranch, anchor, true)) {
                    anchorBranchOfIf.put(ifStmt, true);
                } else if (elseBranch != null && PsiTreeUtil.isAncestor(elseBranch, anchor, true)) {
                    anchorBranchOfIf.put(ifStmt, false);
                }
            }
            cursor = cursor.getParent();
        }
        Map<PsiIfStatement, Boolean> chosenBranch = new java.util.IdentityHashMap<>();
        List<ChainCallEntry> out = new ArrayList<>();
        for (ChainCallEntry entry : entries) {
            PsiIfStatement enclosingIf =
                PsiTreeUtil.getParentOfType(entry.call, PsiIfStatement.class, false);
            if (enclosingIf == null) { out.add(entry); continue; }
            Boolean wantThenBoxed = anchorBranchOfIf.get(enclosingIf);
            boolean wantThen;
            if (wantThenBoxed != null) {
                wantThen = wantThenBoxed;
            } else {
                Boolean memo = chosenBranch.get(enclosingIf);
                if (memo != null) {
                    wantThen = memo;
                } else {
                    // 锚点不在该 if 内：旧口径——源码序第一分支（then 有调用即选 then）
                    boolean firstThen = false;
                    for (ChainCallEntry candidate : entries) {
                        PsiIfStatement owner =
                            PsiTreeUtil.getParentOfType(candidate.call, PsiIfStatement.class, false);
                        if (owner == enclosingIf && enclosingIf.getThenBranch() != null
                                && PsiTreeUtil.isAncestor(enclosingIf.getThenBranch(), candidate.call, true)) {
                            firstThen = true;
                            break;
                        }
                    }
                    chosenBranch.put(enclosingIf, firstThen);
                    wantThen = firstThen;
                }
            }
            PsiStatement branch = wantThen ? enclosingIf.getThenBranch() : enclosingIf.getElseBranch();
            if (branch != null && PsiTreeUtil.isAncestor(branch, entry.call, true)) out.add(entry);
        }
        return out;
    }

    /**
     * D264 修 4：伪条件守卫——链内调用既不是已知条件/结构方法、也不在工厂方法名集合内时，
     * 判定为**不能进链**（R5 的 {@code [buildQuery]} 就是这类：工具方法名被当成条件方法渲染）。
     *
     * <p>例外（都属真条件，必须放行）：
     *  - qualifier resolve 到 wrapper 变量本身或 wrapper 类型的表达式 → 自研链方法
     *    （`w.statusEq(1)`，P5 实测其方法体内的 eq 已能落条件），按条件处理；
     *  - 链式延续里的中间方法名由 {@link #CONDITION_CHAIN_METHOD_NAMES} 覆盖（`and`/`or`/`nested`/`func` 等）。</p>
     */
    private static boolean isPseudoConditionCall(PsiMethodCallExpression call) {
        String name = call.getMethodExpression().getReferenceName();
        if (name == null) return true;
        if (CONDITION_CHAIN_METHOD_NAMES.contains(name)) return false;
        // 条件族的**变体后缀**（MPJ 官方 API）：`eqIfExists` / `inIfNotEmpty` 等。
        // 解析侧 QueryWrapperParser 用 endsWith("IfExists")/endsWith("IfNotEmpty") 剥后缀归一化到
        // 基底条件方法，收集侧若只枚举基底名就会把整个变体族当伪条件剔除——
        // D264 集成实证：`eqIfExists(...)`/`likeRightIfExists(...)` 被剔 → WHERE 里两条 `AND` 静默消失。
        // 判定必须与解析侧同源（同一条后缀规则），不能靠再枚举一遍变体名。
        if (CONDITION_CHAIN_METHOD_NAMES.contains(stripConditionVariantSuffix(name))) return false;
        if (JOIN_CHAIN_METHOD_NAMES.contains(name)) return false;
        if (WRAPPER_FACTORY_METHOD_NAMES.contains(name)) return false;
        if (MPJ_STRUCTURE_METHOD_NAMES.contains(name)) return false;
        // 自研链方法：qualifier 是 Wrapper 类型（变量声明类型 / 表达式类型均可判定）
        PsiExpression qualifier = call.getMethodExpression().getQualifierExpression();
        if (qualifier == null) return false;
        PsiType qualifierType;
        try {
            qualifierType = qualifier.getType();
        } catch (Throwable e) {
            qualifierType = null; // runCatching.getOrNull 语义
        }
        return detectWrapperTypeDeep(qualifierType) == null;
    }

    /**
     * 剥离条件变体的运行时存在性后缀，返回基底条件方法名。
     *
     * <p>单一来源约束：后缀集合必须与 {@code QueryWrapperParser} 的归一化分支一致
     * （`endsWith("IfExists")` / `endsWith("IfNotEmpty")`）。两侧漂移会让「解析器认识、收集器不认识」
     * 的方法在链上被静默剔除——这正是 D264 集成期两例红的形态。</p>
     */
    private static String stripConditionVariantSuffix(String name) {
        if (name.endsWith("IfExists")) return name.substring(0, name.length() - "IfExists".length());
        if (name.endsWith("IfNotEmpty")) return name.substring(0, name.length() - "IfNotEmpty".length());
        return name;
    }

    /**
     * D264 修 5：把链上调用收窄到锚点所在的赋值生命周期段。
     *
     * <p>比较基准是 {@code ChainCallEntry.orderOffset}（**锚点文件**坐标系），不是调用自身的 textRange：
     * 跨文件展开出来的调用，其 textRange 属于 helper 文件，与调用方赋值点偏移不可比
     * （R4 实测 {@code [ne]}、R8 实测 {@code []} 就是这套位置机制打架的直接后果）。</p>
     */
    private static List<ChainCallEntry> filterEntriesToAnchorSegment(
            List<ChainCallEntry> entries, List<Integer> assignmentOffsets, Integer anchorOffset) {
        if (assignmentOffsets.isEmpty() || anchorOffset == null) return entries;
        Integer segmentStart = null;
        for (Integer offset : assignmentOffsets) {
            if (offset <= anchorOffset && (segmentStart == null || offset > segmentStart)) {
                segmentStart = offset;
            }
        }
        List<ChainCallEntry> out = new ArrayList<>();
        if (segmentStart != null) {
            for (ChainCallEntry entry : entries) {
                if (entry.orderOffset > segmentStart) out.add(entry);
            }
        } else {
            Integer firstAssignment = null;
            for (Integer offset : assignmentOffsets) {
                if (firstAssignment == null || offset < firstAssignment) firstAssignment = offset;
            }
            if (firstAssignment == null) return entries;
            for (ChainCallEntry entry : entries) {
                if (entry.orderOffset < firstAssignment) out.add(entry);
            }
        }
        return out;
    }

    /**
     * MPJ / MP 结构方法（既非条件也非工厂，但属于链结构，必须允许入链——
     * 剔除它们会把 {@code selectAs} / {@code leftJoin} / {@code selectFilter} 这类真结构从链里挖掉）。
     */
    private static final Set<String> MPJ_STRUCTURE_METHOD_NAMES = Set.of(
        "selectAs", "selectAsClass", "selectSub", "selectCollection", "selectAssociation",
        "selectFilter", "selectFunc", "selectIgnore", "selectString", "selectMaps", "selectObjs",
        "selectLen", "allEq", "setEntity", "eqOrIsNull", "applyFunc",
        "groupByStr", "orderByStr", "first", "lambda",
        // D296：MPJ Str 族的另两个别名（`FuncStr.java` :359 / :394，语义同 orderByStr 的
        // `isAsc=true` / `isAsc=false`）。漏了它们 → isPseudoConditionCall 会把调用当伪条件剔除，
        // 表现为「解析器没实现」的假象：链上根本没有这条调用（不是解析失败，是定位不到）。
        "orderByAscStr", "orderByDescStr",
        "leftJoin", "rightJoin", "innerJoin", "fullJoin", "join", "on",
        "of", "create", "execute", "updateAndNull", "getOptional", "paging", "cursor"
    );


    /**
     * T-PreviewStmtTypeScope M2（D-2）：从全部消费证据里选出<b>决定语句类型</b>的那一条。
     *
     * <ol>
     *  <li>锚点所在语句里命中消费 → 取该语句内的消费（同语句多条按档位优先级 COUNT &gt; EXISTS &gt; UPDATE &gt;
     *      DELETE &gt; PAGE）；</li>
     *  <li>否则取<b>锚点之后最近</b>的一条（保住 {@code w = new ...; service.remove(w);} 这类声明与消费分离的写法）；</li>
     *  <li>都没有 → null，语句类型维持默认 SELECT。</li>
     * </ol>
     *
     * <p>旧口径是「该 wrapper 任意一处被消费即改判」——同一 wrapper 在方法里被多处消费时，判型与用户
     * 正在看的那条语句脱钩（真机报障：查询链预览出 UPDATE/DELETE，见 20261112-1740 开发计划 §二）。</p>
     *
     * @param anchorOffset 触发预览的锚点偏移；null = 无锚点上下文，退回旧口径（按档位优先级取一条）
     * @param preferred    D-3 强制档位（面板「预览目标」切换）：命中该档时优先于下面的位置判定；
     *                     该档没有证据时回落 D-2（防御：UI 只会给出现过的档位，正常不会走到）
     */
    public static WrapperConsumption decideConsumption(List<WrapperConsumption> consumptions,
                                                       Integer anchorOffset, ConsumptionKind preferred) {
        if (consumptions.isEmpty()) return null;
        if (preferred != null) {
            List<WrapperConsumption> pool = new ArrayList<>();
            for (WrapperConsumption candidate : consumptions) {
                if (candidate.kind() == preferred) pool.add(candidate);
            }
            if (!pool.isEmpty()) {
                // 同档多条写法：锚点之后最近的一条优先（与 D-2 同口径），否则取最早的一条
                if (anchorOffset != null) {
                    WrapperConsumption afterAnchor = null;
                    for (WrapperConsumption candidate : pool) {
                        if (candidate.referenceOffset() >= anchorOffset
                                && (afterAnchor == null
                                    || candidate.referenceOffset() < afterAnchor.referenceOffset())) {
                            afterAnchor = candidate;
                        }
                    }
                    if (afterAnchor != null) return afterAnchor;
                }
                WrapperConsumption earliest = null;
                for (WrapperConsumption candidate : pool) {
                    if (earliest == null || candidate.referenceOffset() < earliest.referenceOffset()) earliest = candidate;
                }
                return earliest;
            }
        }
        if (anchorOffset == null) return byPriority(consumptions);
        List<WrapperConsumption> inStatement = new ArrayList<>();
        for (WrapperConsumption candidate : consumptions) {
            if (candidate.statementRange().contains(anchorOffset)) inStatement.add(candidate);
        }
        WrapperConsumption inStatementDecision = byPriority(inStatement);
        if (inStatementDecision != null) return inStatementDecision;
        WrapperConsumption afterAnchor = null;
        for (WrapperConsumption candidate : consumptions) {
            if (candidate.referenceOffset() >= anchorOffset
                    && (afterAnchor == null || candidate.referenceOffset() < afterAnchor.referenceOffset())) {
                afterAnchor = candidate;
            }
        }
        return afterAnchor;
    }

    /** 2 参便利重载（无 D-3 强制档位）。 */
    public static WrapperConsumption decideConsumption(List<WrapperConsumption> consumptions, Integer anchorOffset) {
        return decideConsumption(consumptions, anchorOffset, null);
    }

    /** 档位优先级取一条（同档多条按 referenceOffset 最早）。 */
    private static WrapperConsumption byPriority(List<WrapperConsumption> consumptions) {
        if (consumptions.isEmpty()) return null;
        WrapperConsumption best = null;
        for (WrapperConsumption candidate : consumptions) {
            if (best == null) {
                best = candidate;
                continue;
            }
            int candidatePriority = CONSUMPTION_PRIORITY.indexOf(candidate.kind());
            int bestPriority = CONSUMPTION_PRIORITY.indexOf(best.kind());
            if (candidatePriority < bestPriority
                    || (candidatePriority == bestPriority
                        && candidate.referenceOffset() < best.referenceOffset())) {
                best = candidate;
            }
        }
        return best;
    }

    /**
     * T-PreviewStmtTypeScope：重新赋值分段——wrapper 变量被重新赋值后，赋值点即新一段条件生命周期的起点；
     * 锚点落在哪一段，就只收那一段的链上调用。
     *
     * <ul>
     *  <li>锚点在某次重新赋值之后 → 只收该赋值之后的调用（{@code w = new ...; w.eq(b); delete(w)} 的锚点
     *      不再带上前一段的 {@code w.eq(a)}）；</li>
     *  <li>锚点在第一次重新赋值之前（含变量声明行）→ 只收该赋值之前的调用（声明段的链）；</li>
     *  <li>无重新赋值 / 无锚点 → 全量（存量行为零变化）。</li>
     * </ul>
     *
     * <p>消费证据<b>不在此过滤</b>：D-3 的「预览目标」切换需要全部档位（update 段的证据在 delete 段的
     * 锚点上仍要能切到）。纯函数，单测直接驱动。</p>
     */
    public static List<PsiMethodCallExpression> filterCallsToAnchorSegment(
            List<PsiMethodCallExpression> calls, List<Integer> assignmentOffsets, Integer anchorOffset) {
        if (assignmentOffsets.isEmpty() || anchorOffset == null) return calls;
        Integer segmentStart = null;
        for (int offset : assignmentOffsets) {
            if (offset <= anchorOffset && (segmentStart == null || offset > segmentStart)) segmentStart = offset;
        }
        List<PsiMethodCallExpression> result = new ArrayList<>();
        if (segmentStart != null) {
            for (PsiMethodCallExpression call : calls) {
                if (call.getTextRange().getStartOffset() > segmentStart) result.add(call);
            }
            return result;
        }
        Integer firstAssignment = null;
        for (int offset : assignmentOffsets) {
            if (firstAssignment == null || offset < firstAssignment) firstAssignment = offset;
        }
        if (firstAssignment == null) return calls;
        for (PsiMethodCallExpression call : calls) {
            if (call.getTextRange().getStartOffset() < firstAssignment) result.add(call);
        }
        return result;
    }

    /** 消费档位优先级（与 SqlPreviewService 分派顺序同源：count &gt; exists &gt; update &gt; delete &gt; page）。 */
    private static final List<ConsumptionKind> CONSUMPTION_PRIORITY = List.of(
        ConsumptionKind.COUNT, ConsumptionKind.EXISTS, ConsumptionKind.UPDATE_ENTITY,
        ConsumptionKind.DELETE, ConsumptionKind.PAGE);

    /** 证据清单按引用偏移升序（12 参 WrapperChain 的 allConsumptions 形态）。 */
    private static List<WrapperConsumption> consumptionsSortedByReferenceOffset(List<WrapperConsumption> consumptions) {
        List<WrapperConsumption> sorted = new ArrayList<>(consumptions);
        sorted.sort(Comparator.comparingInt(WrapperConsumption::referenceOffset));
        return sorted;
    }

    /**
     * T-PreviewStmtTypeScope M3：接收者负门——{@code list.remove(wrapper)} / {@code map.remove(k, wrapper)} 这类
     * JDK 容器/常见非 DB 类型上的同名调用不是 SQL 消费语义，不该把查询链改判成删除/更新
     * （判型侧此前只看方法名字符串，与锚点侧带家族判定的口径不一致）。
     *
     * <p>取<b>负门</b>而非「正向要求 MP CRUD 家族」是有意的：正向白名单（WrapperAnchorDetector 侧
     * {@code hasMpCrudReceiver} 的口径）要求接收者类型能解析到 BaseMapper/IService 家族，而真实工程与测试语料
     * 大量使用「未接入依赖的自有 Service 桩 / 自有 Component 中间层」，正向判定会把它们的
     * {@code service.remove(w)} / {@code service.update(entity, w)} 一并否掉（存量语义大面积回退）。
     * 负门只切掉「明确不是 DB 接收者」的那一小撮，宁缺毋滥的方向与锚点侧一致。</p>
     */
    private static boolean hasNonDbReceiver(PsiMethodCallExpression call) {
        PsiExpression qualifier = call.getMethodExpression().getQualifierExpression();
        if (!(qualifier instanceof PsiReferenceExpression)) return false;
        PsiType receiverType;
        try {
            receiverType = qualifier.getType();
        } catch (Throwable ignored) {
            return false;
        }
        if (!(receiverType instanceof PsiClassType)) return false;
        return isNonDbReceiverType((PsiClassType) receiverType, 0);
    }

    /** 类型父链（含自身，深度上限 {@link #NON_DB_RECEIVER_DEPTH}）是否命中 JDK 容器/常见非 DB 类型。 */
    private static boolean isNonDbReceiverType(PsiClassType type, int depth) {
        if (depth > NON_DB_RECEIVER_DEPTH) return false;
        String resolvedQualifiedName;
        try {
            PsiClass resolved = type.resolve();
            resolvedQualifiedName = resolved != null ? resolved.getQualifiedName() : null;
        } catch (Throwable ignored) {
            resolvedQualifiedName = null;
        }
        if (resolvedQualifiedName != null) {
            if (NON_DB_RECEIVER_FQNS.contains(resolvedQualifiedName)) return true;
        } else {
            // 类型不可解析（依赖未索引 / 桩语料）时按简单名兜底：裸 `List` / `Map` 不可能是工程自有 DB 类型
            String canonical;
            try {
                canonical = type.getCanonicalText();
            } catch (Throwable ignored) {
                canonical = "";
            }
            String simpleName = canonical;
            int genericStart = simpleName.indexOf('<');
            if (genericStart >= 0) simpleName = simpleName.substring(0, genericStart);
            int lastDot = simpleName.lastIndexOf('.');
            if (lastDot >= 0) simpleName = simpleName.substring(lastDot + 1);
            if (NON_DB_RECEIVER_SIMPLE_NAMES.contains(simpleName)) return true;
        }
        PsiType[] superTypes;
        try {
            superTypes = type.getSuperTypes();
        } catch (Throwable ignored) {
            superTypes = null;
        }
        if (superTypes != null) {
            for (PsiType superType : superTypes) {
                if (superType instanceof PsiClassType && isNonDbReceiverType((PsiClassType) superType, depth + 1)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** JDK 容器/常见非 DB 接收者类型（解析成功时按全限定名判定）。 */
    private static final Set<String> NON_DB_RECEIVER_FQNS = Set.of(
        "java.util.Collection", "java.util.List", "java.util.Set", "java.util.Map",
        "java.util.Iterator", "java.lang.Iterable", "java.util.Optional",
        "java.util.stream.Stream", "java.lang.CharSequence", "java.lang.String",
        "java.lang.StringBuilder", "java.lang.StringBuffer", "java.lang.Class",
        "java.lang.Thread", "java.lang.ThreadLocal", "java.io.Writer", "java.io.OutputStream");

    /** 类型不可解析时的简单名兜底集合（与 {@link #NON_DB_RECEIVER_FQNS} 同口径）。 */
    private static final Set<String> NON_DB_RECEIVER_SIMPLE_NAMES;
    static {
        Set<String> simpleNames = new java.util.HashSet<>();
        for (String fqn : NON_DB_RECEIVER_FQNS) {
            simpleNames.add(fqn.substring(fqn.lastIndexOf('.') + 1));
        }
        NON_DB_RECEIVER_SIMPLE_NAMES = Set.copyOf(simpleNames);
    }

    /** 类型父链遍历深度上限（接收者至多几跳；防病态继承链的无界递归）。 */
    private static final int NON_DB_RECEIVER_DEPTH = 4;

    /**
     * T-M29-03：解析分页消费调用的 Page 实参（{@code new Page<>(current, size)}）为 {@link LimitClause}。
     *
     * <ul>
     *  <li>Page 实参：直接 new 表达式，或可解析到 new Page 初始化表达式的变量引用（分步写法）；</li>
     *  <li>空构造 {@code new Page<>()} → 默认 current=1、size=10（对齐 MP 默认）；</li>
     *  <li>current/size 字面量 → 直接计算 offset=(current-1)*size（current&lt;=0 按 0，对齐 MP getOffet）；</li>
     *  <li>任一为运行时值 → {@code ?} 占位（offset 来源标注计算公式，面板回填后即真实偏移）；</li>
     *  <li>解析失败（Page 变量不可解析 / 非 Page 类型等）→ null（不渲染 LIMIT，维持现状）。</li>
     * </ul>
     */
    private static LimitClause parsePageLimit(PsiMethodCallExpression call) {
        PageArg arg = parsePageArg(call);
        return arg != null ? arg.limit : null;
    }

    /**
     * R12 T-PaginationSim：解析分页消费调用的 Page 实参全量（LIMIT 子句 + searchCount 标志）。
     *
     * <p>searchCount 判定（D3=A）：Page 构造器第 3/4 参的布尔字面量（MP 3.5.17 反编译实证构造器全集
     * {@code (long,long)} / {@code (long,long,long)} / {@code (long,long,boolean)} / {@code (long,long,long,boolean)}，
     * boolean 位于下标 2 或 3）；布尔字面量缺失（无此参 / 变量实参静态不可判）→ 保守 true
     * （对齐 MP {@code Page()} 默认 searchCount=true，宁多勿少）。</p>
     */
    private static PageArg parsePageArg(PsiMethodCallExpression call) {
        PsiNewExpression pageExpr = null;
        for (PsiExpression arg : call.getArgumentList().getExpressions()) {
            pageExpr = resolvePageNewExpression(arg);
            if (pageExpr != null) break;
        }
        if (pageExpr == null) return null;
        PsiExpression[] args = pageExpr.getArgumentList() != null
            ? pageExpr.getArgumentList().getExpressions() : new PsiExpression[0];
        SqlValue current = args.length > 0 ? ExpressionEvaluator.evaluate(args[0]) : null;
        if (current == null) current = new SqlValue.Literal("1");
        SqlValue size = args.length > 1 ? ExpressionEvaluator.evaluate(args[1]) : null;
        if (size == null) size = new SqlValue.Literal("10");
        SqlValue offset;
        if (current instanceof SqlValue.Literal && size instanceof SqlValue.Literal) {
            Long c = asLong(((SqlValue.Literal) current).getUnquoted());
            Long s = asLong(((SqlValue.Literal) size).getUnquoted());
            if (c != null && s != null) {
                long off = c > 0 ? (c - 1) * s : 0L;
                offset = new SqlValue.Literal(String.valueOf(off));
            } else {
                offset = pageOffsetPlaceholder(current, size);
            }
        } else {
            offset = pageOffsetPlaceholder(current, size);
        }
        boolean searchCount = true;
        for (int i = 2; i < args.length; i++) {
            if (args[i] instanceof PsiLiteralExpression) {
                Object value = ((PsiLiteralExpression) args[i]).getValue();
                if (value instanceof Boolean) {
                    searchCount = (Boolean) value;
                    break;
                }
            }
        }
        return new PageArg(new LimitClause(offset, size), searchCount);
    }

    /** Page 实参解析产物（R12 T-PaginationSim）：LIMIT 子句 + searchCount 标志（见 {@link #parsePageArg}）。 */
    private record PageArg(LimitClause limit, boolean searchCount) {
    }

    private static Long asLong(String text) {
        if (text == null) return null;
        try {
            return Long.parseLong(text.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** new Page 表达式解析：直接 new 表达式，或变量引用 → 初始化表达式（分步写法 `Page p = new Page<>(...); service.page(p, w)`）。 */
    private static PsiNewExpression resolvePageNewExpression(PsiExpression expr) {
        if (expr instanceof PsiNewExpression && isPageType((PsiNewExpression) expr)) return (PsiNewExpression) expr;
        if (expr instanceof PsiReferenceExpression) {
            PsiVariable variable = asPsiVariable(((PsiReferenceExpression) expr).resolve());
            if (variable == null) return null;
            if (!(variable.getInitializer() instanceof PsiNewExpression)) return null;
            PsiNewExpression init = (PsiNewExpression) variable.getInitializer();
            return isPageType(init) ? init : null;
        }
        return null;
    }

    /** Page 类型判定（Page / PageImpl 简单类名，不 resolve——LightPlatform 无 MP classpath 也生效）。 */
    private static boolean isPageType(PsiNewExpression newExpr) {
        String className = newExpr.getType() instanceof PsiClassType
            ? ((PsiClassType) newExpr.getType()).getClassName() : null;
        return "Page".equals(className) || "PageImpl".equals(className);
    }

    /** 分页 offset 运行时占位来源：`(current - 1) * size` 计算公式文本（对齐 MP getOffet 语义）。 */
    private static SqlValue pageOffsetPlaceholder(SqlValue current, SqlValue size) {
        String currentText = current instanceof SqlValue.Literal
            ? ((SqlValue.Literal) current).getUnquoted() : ((SqlValue.Placeholder) current).getSource();
        String sizeText = size instanceof SqlValue.Literal
            ? ((SqlValue.Literal) size).getUnquoted() : ((SqlValue.Placeholder) size).getSource();
        return new SqlValue.Placeholder("(" + currentText + " - 1) * " + sizeText);
    }

    /**
     * 提取表别名构造的别名（清单 C4/P11）：`new MPJLambdaWrapper<>(Entity.class, "apply_info")` 的第二参。
     * 非两参构造或无字符串第二参时返回 null（使用默认主表别名）。
     */
    private static String extractConstructorAlias(PsiElement initializer) {
        PsiNewExpression newExpr;
        if (initializer instanceof PsiNewExpression) {
            newExpr = (PsiNewExpression) initializer;
        } else if (initializer != null) {
            newExpr = PsiTreeUtil.findChildOfType(initializer, PsiNewExpression.class);
        } else {
            return null;
        }
        if (newExpr == null || newExpr.getArgumentList() == null) return null;
        PsiExpression[] args = newExpr.getArgumentList().getExpressions();
        if (args.length < 2) return null;
        if (!(args[1] instanceof PsiLiteralExpression)) return null;
        Object value = ((PsiLiteralExpression) args[1]).getValue();
        if (!(value instanceof String)) return null;
        String alias = (String) value;
        return alias.isEmpty() ? null : alias;
    }

    /**
     * 从构造实参第一参解析实体类（T-M20-03）：`new MPJLambdaWrapper<>(userEntity)` 菱形 + 实体变量实参
     * （无泛型实参，{@link #entityInfoFromType} 解析为 null）时，从第一参表达式类型
     * （PsiClassType → resolve → PsiClass）解析实体，供 {@link #resolveTableInfo} 走既有流程接表名。
     * `(Class)` / `(Class, alias)` 构造的第一参是 PsiClassObjectAccessExpression（类字面量，非实体实例）→
     * 返回 null；字面量实参（字符串等）同理跳过。
     */
    private static PsiClass entityClassFromConstructorArg(PsiNewExpression newExpr) {
        if (newExpr.getArgumentList() == null) return null;
        PsiExpression[] args = newExpr.getArgumentList().getExpressions();
        if (args.length == 0) return null;
        PsiExpression firstArg = args[0];
        if (firstArg instanceof PsiClassObjectAccessExpression || firstArg instanceof PsiLiteralExpression) return null;
        return firstArg.getType() instanceof PsiClassType ? ((PsiClassType) firstArg.getType()).resolve() : null;
    }

    /**
     * XB（M44）：从工厂调用实参解析实体类——扫描全部实参取首个 Class 字面量
     * （`QueryChain.of(userDao, UserEntity.class)` 的第二参，javap 实证签名）。
     * 与 {@link #entityClassFromConstructorArg} 相反：Class 字面量即目标，其余实参跳过。
     */
    private static PsiClass entityClassFromFactoryArgs(PsiMethodCallExpression call) {
        for (PsiExpression arg : call.getArgumentList().getExpressions()) {
            if (arg instanceof PsiClassObjectAccessExpression classArg
                    && classArg.getOperand() != null
                    && classArg.getOperand().getType() instanceof PsiClassType classType) {
                PsiClass resolved = classType.resolve();
                if (resolved != null) return resolved;
            }
        }
        return null;
    }

    /**
     * XB（M44）：xbatis 链家族语义分派——qualifier 类名 → "delete"（DeleteChain 条件链转 DELETE）；
     * QueryChain/UpdateChain 返回 null（SELECT 由 XbatisConverter 默认、UPDATE 由 set 家族调用判定）。
     */
    private static String xbatisChainFamilyOf(PsiMethodCallExpression call) {
        PsiExpression qualifierExpr = call.getMethodExpression().getQualifierExpression();
        String qualifierName = qualifierExpr instanceof PsiReferenceExpression
                ? ((PsiReferenceExpression) qualifierExpr).getReferenceName() : null;
        if (XBATIS_DELETE_CHAIN.equals(qualifierName) || "UpdateChain".equals(qualifierName)) {
            return qualifierName;
        }
        return null;
    }

    /**
     * XB（M44）：xbatis 链实体表解析。实体类标注 xbatis @Table → JpaEntityResolver
     * （@Table value / @TableField / @TableId / @Ignore 轨）；MP 兼容注解（@TableName）实体
     * → 既有 MP EntityResolver。实体类缺失时类型参数类名按命名策略兜底（与 resolveTableInfo 一致）。
     *
     * @param project 调用方 PSI 元素所属项目（T-TS-07）；null = 未提供，兜底推断沿用
     *                「首个打开项目」的既有语义（纯单测/无 PSI 上下文）
     */
    private static TableInfo resolveTableInfoForXbatis(PsiClass entityClass, String typeArgName, Project project) {
        // PsiTypeParameter 守卫：变量声明 `QueryChain<T>` 等未推断泛型场景下实体解析到类型形参，
        // 不可作实体（推断表名 "t"、列清单空——宁缺不可错）
        if (entityClass == null || entityClass instanceof com.intellij.psi.PsiTypeParameter) {
            String name = typeArgName;
            if (name == null || (entityClass != null && name.equals(entityClass.getName()))) return null;
            return new TableInfo(name, EntityResolver.inferDecoratedTableName(name, project),
                    List.of());
        }
        if (cn.song.mybatisplus.visualizer.psi.jpa.JpaMetadataReader.findFlex(entityClass,
                cn.song.mybatisplus.visualizer.psi.jpa.JpaMetadataReader.FQN_XBATIS_TABLE) != null) {
            return new cn.song.mybatisplus.visualizer.psi.jpa.JpaEntityResolver().resolve(entityClass);
        }
        return new EntityResolver().resolve(entityClass);
    }

    /** Kotlin 默认参数等价重载：{@code resolveTableInfoForXbatis(entityClass, typeArgName)}（project = null）。 */
    private static TableInfo resolveTableInfoForXbatis(PsiClass entityClass, String typeArgName) {
        return resolveTableInfoForXbatis(entityClass, typeArgName, null);
    }

    // ------------------------------------------------------------------
    // 跨方法工厂链（清单 P03/P16）：baseJoinWrapper() 返回 wrapper，调用方继续续链
    // ------------------------------------------------------------------

    /**
     * 展开工厂方法调用：当初始化链首元素是「非构造的独立方法调用」（如 `baseJoinWrapper()`）时，
     * 通过 {@link PsiMethodCallExpression#resolveMethod} 找到方法定义，解析其 `return` 表达式中的 wrapper 链，
     * 返回「工厂内部链 + 续链」的完整调用列表。
     *
     * <p>非工厂调用（new 构造链）或解析失败时原样返回。</p>
     */
    private static List<PsiMethodCallExpression> expandFactoryCalls(List<PsiMethodCallExpression> calls) {
        if (calls.isEmpty()) return calls;
        PsiMethodCallExpression first = calls.get(0);
        PsiExpression qualifier = first.getMethodExpression().getQualifierExpression();
        boolean isFactoryCall = qualifier == null
            && first.getMethodExpression().getReferenceName() != null
            && !(first instanceof PsiNewExpression);
        if (!isFactoryCall) return calls;

        PsiMethod method = first.resolveMethod();
        if (method == null) return calls;
        List<PsiMethodCallExpression> factoryChain = findFactoryReturnChain(method);
        if (factoryChain.isEmpty()) return calls;
        // P03 3 级链（T-M15-05）：工厂方法 return 链首的 qualifier 是**方法参数**
        // （`applyWithdrawFilters(baseWithdrawQueryWrapper(), dto)` 中 return `wrapper.like(...)`）时，
        // 把调用点对应实参（baseWithdrawQueryWrapper()）的初始链递归展开并前置
        List<PsiMethodCallExpression> argumentChain = resolveFactoryArgumentChain(first, method);
        List<PsiMethodCallExpression> result = new ArrayList<>(argumentChain);
        result.addAll(factoryChain);
        result.addAll(calls.size() > 1 ? calls.subList(1, calls.size()) : java.util.List.of());
        return result;
    }

    /**
     * 解析工厂方法「参数 wrapper 实参」的初始链（P03 3 级链，T-M15-05）：
     * `applyWithdrawFilters(baseWithdrawQueryWrapper(), dto)` 的 return 链首 `wrapper.like(...)` 的 qualifier
     * 是方法参数 wrapper —— 取调用点对应位置的实参（baseWithdrawQueryWrapper()），
     * 若实参本身是工厂调用则递归展开其 return 链（参数链前置到方法内部链之前）。
     */
    private static List<PsiMethodCallExpression> resolveFactoryArgumentChain(PsiMethodCallExpression call, PsiMethod method) {
        List<PsiMethodCallExpression> returnChain = findFactoryReturnChain(method);
        if (returnChain.isEmpty()) return List.of();
        PsiExpression headQualifier = returnChain.get(0).getMethodExpression().getQualifierExpression();
        if (!(headQualifier instanceof PsiReferenceExpression)) return List.of();
        com.intellij.psi.PsiElement resolved = ((PsiReferenceExpression) headQualifier).resolve();
        if (!(resolved instanceof PsiParameter)) return List.of();
        PsiParameter param = (PsiParameter) resolved;
        if (!(param.getParent() instanceof PsiParameterList)) return List.of();
        PsiParameterList paramList = (PsiParameterList) param.getParent();
        if (paramList.getParent() != method.getParameterList().getParent()) return List.of();
        PsiExpression[] args = call.getArgumentList().getExpressions();
        int paramIndex = paramList.getParameterIndex(param);
        if (paramIndex < 0 || paramIndex >= args.length) return List.of();
        if (!(args[paramIndex] instanceof PsiMethodCallExpression)) return List.of();
        PsiMethodCallExpression argCall = (PsiMethodCallExpression) args[paramIndex];
        // 递归展开实参工厂；过滤掉工厂调用自身（其 return 链并入）
        List<PsiMethodCallExpression> expanded = expandFactoryCalls(List.of(argCall));
        List<PsiMethodCallExpression> result = new ArrayList<>();
        for (PsiMethodCallExpression c : expanded) {
            if (c != argCall) result.add(c);
        }
        return result;
    }

    /**
     * 解析工厂方法体 `return` 表达式中的 wrapper 构造链。
     * 如 `return new MPJLambdaWrapper<>().selectAll(...).leftJoin(...)` → [new, selectAll, leftJoin]。
     */
    /** Kotlin 默认参数等价重载（master 同形：depth/visitedMethods 有默认值）。 */
    private static List<PsiMethodCallExpression> findFactoryReturnChain(PsiMethod method) {
        return findFactoryReturnChain(method, 0,
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()));
    }

    /**
     * D264 修 2 的 return 链解析（master 2160 同语义）：多 return 分支按「方法名序列」一致性收，
     * 不一致即放弃；只收本方法自身的 return（排除嵌套方法 / lambda 体内的）。
     * 既有单 return 快路径（{@link #findFactoryReturnChain(PsiMethod)} 等价旧实现）由
     * {@link #findFactoryReturnChainLegacy} 承载——两者入口按 visitedMethods 是否为空分派。
     */
    private static List<PsiMethodCallExpression> findFactoryReturnChain(
            PsiMethod method, int depth, Set<PsiMethod> visitedMethods) {
        if (depth == 0 && visitedMethods.isEmpty()) {
            // 兼容旧入口行为：D264 前既有调用点语义零变化（单 return + ArgResolver 链收集）
            List<PsiMethodCallExpression> legacy = findFactoryReturnChainLegacy(method);
            if (!legacy.isEmpty()) return legacy;
        }
        if (method.getBody() == null) return List.of();
        List<PsiReturnStatement> returns = new ArrayList<>();
        for (PsiReturnStatement stmt : PsiTreeUtil.collectElementsOfType(
                method.getBody(), PsiReturnStatement.class)) {
            if (PsiTreeUtil.getParentOfType(stmt, PsiMethod.class) == method
                    && PsiTreeUtil.getParentOfType(stmt, PsiLambdaExpression.class, true) == null) {
                returns.add(stmt);
            }
        }
        if (returns.isEmpty()) return List.of();
        List<List<PsiMethodCallExpression>> chains = new ArrayList<>();
        for (PsiReturnStatement stmt : returns) {
            PsiExpression expr = stmt.getReturnValue();
            if (expr == null) continue;
            // master collectReturnChain：裸变量 `return q;` 要沿 ReferencesSearch 收该变量上的条件调用，
            // 不能只把引用表达式丢给 collectChainFromInitializer（那条路恒空 → 工具类链条件全丢）。
            List<PsiMethodCallExpression> chain = collectReturnChain(expr, depth, visitedMethods);
            if (chain != null && !chain.isEmpty()) chains.add(chain);
        }
        if (chains.isEmpty()) return List.of();
        // 多 return 一致性：按「方法名序列」比对，不一致即放弃（不猜哪条分支）
        java.util.Set<String> signatures = new java.util.LinkedHashSet<>();
        for (List<PsiMethodCallExpression> chain : chains) {
            StringBuilder sb = new StringBuilder();
            for (PsiMethodCallExpression call : chain) {
                sb.append(call.getMethodExpression().getReferenceName()).append(">");
            }
            signatures.add(sb.toString());
        }
        if (signatures.size() != 1) {
            LOG.debug("D264 多 return 分支不一致，放弃展开: " + method.getName());
            return List.of();
        }
        return chains.get(0);
    }

    /** 单个 return 表达式的链收集（master WrapperLocator.collectReturnChain 直译）。 */
    private static List<PsiMethodCallExpression> collectReturnChain(PsiExpression expr, int depth,
                                                                   Set<PsiMethod> visitedMethods) {
        if (!(expr instanceof PsiReferenceExpression)) return ArgResolver.collectChainFromInitializer(expr);
        PsiVariable target;
        try {
            target = asPsiVariable(((PsiReferenceExpression) expr).resolve());
        } catch (Throwable ignored) {
            target = null;
        }
        if (target == null || detectWrapperTypeDeep(target.getType()) == null) return List.of();
        if (depth + 1 >= WRAPPER_CROSS_METHOD_MAX_DEPTH) return List.of();
        List<PsiMethodCallExpression> collected = new ArrayList<>();
        if (target.getInitializer() != null) {
            List<PsiMethodCallExpression> initCalls = ArgResolver.collectChainFromInitializer(target.getInitializer());
            int start = 0;
            while (start < initCalls.size() && isWrapperFactoryCall(initCalls.get(start))) start++;
            collected.addAll(initCalls.subList(start, initCalls.size()));
        }
        try {
            ReferencesSearch.search(target).forEach(ref -> {
                if (!(ref.getElement() instanceof PsiReferenceExpression refExpr)) return;
                PsiElement parent = refExpr.getParent();
                while (parent != null && !(parent instanceof PsiMethodCallExpression)) parent = parent.getParent();
                if (parent instanceof PsiMethodCallExpression call
                        && call.getMethodExpression().getQualifierExpression() == refExpr) {
                    collected.addAll(collectExtendingChain(call));
                }
            });
        } catch (Throwable ignored) {
            // 索引未就绪时按已收集部分继续（master runCatching 语义）
        }
        Set<String> seen = new java.util.HashSet<>();
        List<PsiMethodCallExpression> distinct = new ArrayList<>();
        for (PsiMethodCallExpression call : collected) {
            PsiFile file = call.getContainingFile();
            String key = (file != null ? file.getName() : "") + ":" + call.getTextRange().getStartOffset()
                    + ":" + call.getTextRange().getEndOffset();
            if (seen.add(key)) distinct.add(call);
        }
        distinct.sort(java.util.Comparator.comparingInt(c -> c.getTextRange().getEndOffset()));
        return distinct;
    }

    /** 旧实现（单 return + ArgResolver 收链）：既有调用点语义保留。 */
    private static List<PsiMethodCallExpression> findFactoryReturnChainLegacy(PsiMethod method) {
        if (method.getBody() == null) return List.of();
        PsiReturnStatement returnStatement =
            PsiTreeUtil.findChildOfType(method.getBody(), PsiReturnStatement.class);
        if (returnStatement == null) return List.of();
        PsiExpression expr = PsiTreeUtil.getChildOfType(returnStatement, PsiExpression.class);
        if (expr == null) return List.of();
        return ArgResolver.collectChainFromInitializer(expr);
    }

    // ------------------------------------------------------------------
    // 类型识别
    // ------------------------------------------------------------------

    /** Wrappers 静态工厂方法名（`Wrappers.<T>lambdaQuery()` 等）。M10 起供 {@link WrapperAnchorDetector} 复用（原 Kotlin internal）。
     *  P1-05（M19.5）：ChainWrappers 工厂方法（queryChain/lambdaQueryChain 等）一并收录。
     *  T-M20-02：MPJ 官方工厂 JoinWrappers（lambda/delete；query/update 已在集合中，映射按 qualifier 区分）
     *  与旧工厂 MPJWrappers（lambdaJoin/queryJoin）方法名一并收录。 */
    public static final Set<String> WRAPPER_FACTORY_METHOD_NAMES = Set.of(
        "lambdaQuery", "lambdaUpdate", "lambdaDelete", "query", "update",
        "queryChain", "lambdaQueryChain", "lambdaUpdateChain", "lambdaDeleteChain", "updateChain", "deleteChain",
        "lambda", "delete", "lambdaJoin", "queryJoin"
    );

    /**
     * Wrappers / ChainWrappers 静态工厂类名（P1-05，M19.5）；
     * T-M20-02：MPJ 官方工厂 JoinWrappers（com.github.yulichang.toolkit）与旧工厂 MPJWrappers 一并收录。
     * T-M22-04：Db kit（com.baomidou.mybatisplus.extension.toolkit.Db 静态工具）——
     * `Db.lambdaQuery(User.class)...` 与 Wrappers 同映射（lambdaQuery → LAMBDA_QUERY，
     * factoryWrapperType 的 qualifier 分支恒映射；实体从链内方法引用推断）。
     * M10 起供 {@link WrapperAnchorDetector} 复用（gutter 锚点快速路径文本匹配，原 Kotlin internal）。
     */
    public static final Set<String> WRAPPER_FACTORY_CLASS_NAMES =
        Set.of("Wrappers", "ChainWrappers", "JoinWrappers", "MPJWrappers", "Db");

    /**
     * 服务链起点方法名（`service.lambdaQuery()` / `service.lambdaUpdate()`，T-M15-01；
     * P1-03 扩展 `service.query()` / `service.update()` 字符串链——歧义方法经 {@link #isServiceChainStart} 守卫）。
     * 与 {@link #WRAPPER_FACTORY_METHOD_NAMES} 不同：只放行这些方法（`service.update(wrapper)` 等消费调用
     * 不在此列，避免误判为链起点）。
     */
    public static final Set<String> SERVICE_CHAIN_METHOD_NAMES = Set.of("lambdaQuery", "lambdaUpdate", "query", "update");

    /**
     * 链式 wrapper 终结点（消费方法，非 Wrapper 操作，T-M15-01）：
     * `service.lambdaQuery()...one()/.list()/.count()/.exists()/.page()` 与
     * `service.lambdaUpdate()...update()/.remove()`。
     * 官方 API 补充（M15-P0）：MPJ Chain 的 `first`（取首条）与 `mapOne/mapFirst/mapList/mapPage`（Map 结果）。
     * T-M20-06：ChainQuery（MP 3.5.4+）的 `getObj()`（取单条字段值）补注册为终结点——
     * 消费方法全集核对发现缺口（此前按普通链调用入链，被解析器静默忽略）。
     * T-M21-08：UpdateJoin 链终结点 `updateAndNull()` / `updateAndNull(T)`（MPJ 1.4.10+，
     * 含 null 字段一并 set 的联表更新）——与 `update`/`update(T)` 同列剔除出链。
     */
    private static final Set<String> CHAIN_TERMINAL_METHOD_NAMES = Set.of(
        "one", "oneOpt", "list", "count", "exists", "page",
        "getOne", "getMap", "listMaps", "listObjs", "getObj", "map",
        "first", "mapOne", "mapFirst", "mapList", "mapPage",
        "update", "updateAndNull", "remove",
        // XB（M44）：xbatis 链终结点（javap QueryChain/UpdateChain/DeleteChain 实证）——
        // get/getOptional/list/cursor/count/exists/paging（查询）、execute（更新/删除）。
        // 仅在已识别的 wrapper 链内参与终结判定，普通 Stream/map 调用不受影响
        "get", "getOptional", "paging", "cursor", "execute"
    );

    private static final String REMOVE_TERMINAL = "remove";
    private static final String COUNT_TERMINAL = "count";
    private static final String EXISTS_TERMINAL = "exists";
    private static final String UPDATE_TERMINAL = "update";
    /** T-M29-02：链式分页终结点（`service.lambdaQuery()...page(Page)`）。 */
    private static final String PAGE_TERMINAL = "page";
    private static final String CLEAR_METHOD = "clear";

    /**
     * exists 双语义守卫（T-ExistsChainTerminal）：`exists` 在 MP 里同时是**条件方法**与**链终结点**——
     * `AbstractWrapper.exists(boolean, String, Object...)` 是条件（Q14-①，javap 实证 3.5.7/3.5.15/3.5.17 均只有带参形态），
     * `ChainQuery.exists()` 无参才是终结点（Q14-③）。二者落在链尾时结构完全同形，**只能按实参个数区分**。
     *
     * <p>带参形态被当终结点会同时错两处（裸工厂链直接作 service 实参、链内无真终结点时暴露）：
     * ①该调用被剔除 → `EXISTS (...)` 条件整条丢失；②`existsConsumed` 置位 → 整链被误包成 `SELECT EXISTS (...)`。</p>
     *
     * <p>单一来源：终结点筛选（{@link #buildChainFromFactory}）与 wrapper 变量接受门
     * （{@link #initializerIsWrapperChainWithoutTerminal}）共用，避免同一语义两处各判一遍。</p>
     */
    private static boolean isExistsConditionCall(PsiMethodCallExpression call) {
        return EXISTS_TERMINAL.equals(call.getMethodExpression().getReferenceName())
            && call.getArgumentList().getExpressions().length > 0;
    }

    /** 删除类消费方法：wrapper 作为实参传入时，即使类型为查询类也应转 DELETE（MP 惯用删除写法；
     *  deleteJoin 为 MPJ 官方联表删除，M15 增补）。原 Kotlin internal `deleteConsumerMethodNames`。 */
    public static final Set<String> DELETE_CONSUMER_METHOD_NAMES = Set.of("remove", "delete", "deleteJoin");

    /**
     * T-M29-02：分页类消费方法——wrapper 作为实参传入时查询转分页渲染（LIMIT 子句）：
     * `IService.page(Page, wrapper)` / `BaseMapper.selectPage(Page, wrapper)` / MPJ `selectJoinPage` /
     * `Db.page(Page, wrapper)`（链式 `lambdaQuery()...page(...)` 终结点由 {@link #PAGE_TERMINAL} 单独识别）。
     *
     * <p>R12 T-PaginationSim：补注册 BaseMapper 3.5.17 的 IPage 重载族（本地 jar 反编译实证全集 =
     * selectList(IPage,Wrapper) / selectMaps(IPage,Wrapper) / selectPage / selectMapsPage，
     * <b>无 selectObjs(IPage,...) 重载故不收</b>）——`mapper.selectList(page, w)` 此前按无分页
     * SELECT 渲染（LIMIT 缺失）。原 Kotlin internal `pageConsumerMethodNames`。</p>
     */
    public static final Set<String> PAGE_CONSUMER_METHOD_NAMES =
        Set.of("page", "selectPage", "selectJoinPage", "selectJoinMapsPage", "selectList", "selectMaps", "selectMapsPage");

    /**
     * 计数类消费方法：wrapper 作为实参传入时，查询类 wrapper 转 `SELECT COUNT(*) FROM ...`。
     * T-M20-06：BaseMapper.selectCount(wrapper) 补注册（消费方法全集核对缺口——
     * 此前 selectCount 消费被默认 SELECT 分支吞掉，SQL 形态错误）。
     * 原 Kotlin internal `countConsumerMethodNames`。
     */
    public static final Set<String> COUNT_CONSUMER_METHOD_NAMES = Set.of("count", "selectJoinCount", "selectCount");

    /** exists 消费方法（Q14-②，T-M15-03）：`service.exists(wrapper)` / `mapper.exists(wrapper)` → `SELECT EXISTS (...)`。 */
    private static final String EXISTS_CONSUMER = "exists";

    /**
     * 识别 PsiType 对应的 Wrapper 类型（按简单类名匹配）。
     *
     * <p>注意：不能用 {@code canonicalText.substringAfterLast('.')} 提取类名——当泛型实参带包名时
     * （真实项目常态，如 {@code LambdaQueryWrapper<com.biz.BikeDeviceProductInfoEntity>}），
     * 最后一个 {@code .} 会落在泛型参数内导致提取错误（回归：M10 gutter 图标 + WrapperLocator 定位）。
     * {@code PsiClassType.getClassName()} 在第一个 {@code <} 之前取末段，语义正确且无需 resolve（快速路径安全）。</p>
     *
     * <p>M10 起供 {@link WrapperAnchorDetector} 复用（gutter 锚点判定，快速路径
     * 只做 canonicalText 文本匹配，不 resolve，原 Kotlin internal），保证 Wrapper 类名集合单一来源。</p>
     */
    public static WrapperType detectWrapperType(PsiType type) {
        if (!(type instanceof PsiClassType)) return null;
        String simpleName = ((PsiClassType) type).getClassName();
        if (simpleName == null) return null;
        // XB（M44）：双坐标 FQN 前缀识别（cn.xbatis. / cn.mybatis-mp.）——QueryChain/UpdateChain/
        // DeleteChain/InsertChain 变量声明；防与 MP QueryWrapper 撞类名（canonicalText 文本匹配，不 resolve）。
        // 前缀命中后须叠加链类简单名白名单：用户工程 cn.xbatis.* 包下的任意类（实体/DAO/枚举等）
        // 均命中前缀，若仅凭前缀会把「like(LikeMode.LEFT, ...) 实参解析到的字段变量」等非链类型
        // 误判为链变量（实证：字段类型 cn.xbatis.core.LikeMode → 变量路径抢跑 → table=null）
        if (isXbatisType(type) && XBATIS_FACTORY_CLASS_NAMES.contains(simpleName)) return WrapperType.XBATIS;
        switch (simpleName) {
            case "LambdaQueryWrapper": return WrapperType.LAMBDA_QUERY;
            case "LambdaUpdateWrapper": return WrapperType.LAMBDA_UPDATE;
            case "LambdaDeleteWrapper": return WrapperType.LAMBDA_DELETE;
            case "MPJLambdaWrapper": return WrapperType.MPJ_LAMBDA;
            case "MPJQueryWrapper": return WrapperType.MPJ_QUERY;
            case "MPJLambdaQueryWrapper": return WrapperType.MPJ_LAMBDA_QUERY;
            case "QueryWrapper": return WrapperType.QUERY;
            case "UpdateWrapper": return WrapperType.UPDATE;
            // T-M21-08：MPJ 官方联表更新/删除 wrapper（1.4.5+，UpdateJoinWrapper / DeleteJoinWrapper）
            case "UpdateJoinWrapper": return WrapperType.UPDATE_JOIN;
            case "DeleteJoinWrapper": return WrapperType.DELETE_JOIN;
            // 链式 wrapper 显式声明（`LambdaQueryChainWrapper<X> w = lambdaQuery()...`，Q17，T-M15-01）
            case "LambdaQueryChainWrapper": return WrapperType.LAMBDA_QUERY;
            case "LambdaUpdateChainWrapper": return WrapperType.LAMBDA_UPDATE;
            default: return null;
        }
    }

    // ------------------------------------------------------------------
    // T-ServiceJoinWrapperPreview（D256 M1）：Wrapper 类型父链识别
    // ------------------------------------------------------------------

    /** MPJ 官方包前缀——父链命中该族任何类型/接口即联表 wrapper（最强证据）。 */
    private static final String MPJ_FQN_PREFIX = "com.github.yulichang.";

    /** MyBatis-Plus 官方包前缀——父链命中共根基类/接口，确认 MP 家族后再细分。 */
    private static final String MP_FQN_PREFIX = "com.baomidou.mybatisplus.";

    /** 父链识别深度上限：F13 实测用户四层自研 + MPJ 基类链路为 0~6 跳，留一档余量。 */
    private static final int WRAPPER_SUPER_CHAIN_MAX_DEPTH = 8;

    /** 父链遍历节点上限（防御性：宽接口 / 异常 PSI 下避免遍历爆炸）。 */
    private static final int WRAPPER_SUPER_CHAIN_MAX_NODES = 64;

    /**
     * 父链识别结果<b>类级缓存</b>：键 = resolve 后的 {@link PsiClass}。
     *
     * <p>用 {@link WeakHashMap} 而非项目级 / PSI 版本缓存：键随类 PSI 释放自动回收，改文件后旧
     * {@code PsiClass} 实例被新实例取代、旧条目自然失效（L64 口径：反查类缓存别挂
     * {@code PsiModificationTracker}；本链路的键本身就是 PSI 元素，失效随重建发生）。
     * {@code WeakHashMap} 不保存 null 值，故用 {@link Optional} 包一层，使「确认不是 Wrapper」的否定结果
     * 也能缓存（自研子类常见：名字像 Wrapper 但父链不接 MP/MPJ，每次重复 resolve 无意义）。</p>
     */
    private static final WeakHashMap<PsiClass, Optional<WrapperType>> WRAPPER_SUPER_CHAIN_CACHE = new WeakHashMap<>();
    private static final Object WRAPPER_SUPER_CHAIN_CACHE_LOCK = new Object();

    /**
     * 链方法启发（D256 M1 规则 4）的<b>变量级 memo</b>（T-PerfSweep36 券02）：键 = {@link PsiVariable}。
     *
     * <p>形态照 {@link #WRAPPER_SUPER_CHAIN_CACHE}：弱键随变量 PSI 释放自动回收；否定结果也缓存
     * （gutter 快趟对前门命中变量的否定询问同样是每 daemon 趟重问）。</p>
     *
     * <p>失效策略（T-PerfSweep36 券02）：条目记写入时的 {@code PsiModificationTracker.modificationCount}
     * 快照，命中时<b>比对现值</b>——不一致即视为陈旧重算（短期 memo 语义）：
     * <ul>
     *  <li>PSI 一动（含本插件自己写临时 SQL 文档，L64 场景）计数即涨 ⇒ 条目立即失效，
     *      不存在「改了代码还看旧判定」的窗口（准确优先于省钱）；</li>
     *  <li>插件自写 PSI 会让 memo 失配，但失配的后果只是回到现状（重付一次单变量引用搜索），
     *      不是 L64 里「全库反查缓存挂 PSI 版本退化成每次重扫」的病态；daemon 趟的常态
     *      （两次击键之间的连续高亮/滚动重绘）正是本 memo 要兜的主场景。</li>
     * </ul>
     *
     * <p>容量帽 {@link #CHAIN_METHOD_MEMO_MAX_ENTRIES}：超帽整包清空（不设 LRU：条目极轻，清空比重排便宜，
     * 同 {@code HqlForwardedParamIndex} 口径）。变量数级上界，正常工程远达不到。</p>
     */
    private static final class ChainMethodMemoEntry {
        final long psiModCount;
        final WrapperType type;

        ChainMethodMemoEntry(long psiModCount, WrapperType type) {
            this.psiModCount = psiModCount;
            this.type = type;
        }
    }

    private static final WeakHashMap<PsiVariable, ChainMethodMemoEntry> chainMethodMemo = new WeakHashMap<>();
    private static final Object chainMethodMemoLock = new Object();

    /** memo 容量帽：超过即整包清空（条目极轻，清空比重排便宜）。 */
    private static final int CHAIN_METHOD_MEMO_MAX_ENTRIES = 256;

    /** 测试缝（T-PerfSweep36 券02）：计算体执行次数——同修改计数内的重复询问应命中 memo 不再执行。 */
    public static int chainMethodMemoComputeCountForTest = 0;

    /** 测试缝（T-PerfSweep36 券02）：清空 memo 与计数（{@code BasePlatformTestCase} 复用 project 会跨用例串缓存）。 */
    public static void resetChainMethodMemoForTest() {
        synchronized (chainMethodMemoLock) {
            chainMethodMemo.clear();
        }
        chainMethodMemoComputeCountForTest = 0;
    }

    /**
     * 父链 DFS 收集节点：祖先/接口的 canonicalText + 简单名（简单名可 null——resolve 失败时仍保留文本线索）。
     *
     * <p>原 Kotlin {@code Pair<String, String?>}；Java 侧落私有 record，字段名与语义一一对应
     * （{@code canonical} 判 FQN 前缀、{@code simpleName} 判家族细分与接口同名组合）。</p>
     */
    private record SuperChainNode(String canonical, String simpleName) {
    }

    /**
     * T-ServiceJoinWrapperPreview（D256 M1）：Wrapper 类型识别——先走浅层白名单
     * （{@link #detectWrapperType}，命中时零额外成本），未命中时按<b>父链</b>识别，覆盖自研子类
     * （{@code CustomJoinWrapper extends ... -> MPJLambdaWrapper}）。
     *
     * <p>性能红线（M10）：只有简单名以 {@code Wrapper} / {@code Join} / {@code Chain} 结尾才 resolve
     * （O(1) 文本前门），其余类型直接返回 null——gutter / 预览每次判型都会经过这里，不能对任意类型做
     * {@code resolve()}。与 {@link WrapperAnchorDetector} 的 {@code BATCH_CHAIN_COLLISION_NAMES}
     * 例外同款口径：名字前门 + 类级缓存。</p>
     *
     * <p>接入范围：仅预览定位链路（{@link #buildChain} 三顺位、{@link #isWrapperVariable}、内联 new 判定）；
     * {@link #detectWrapperType} 保持浅层语义，供补全 / 锚点快速路径复用。</p>
     */
    public static WrapperType detectWrapperTypeDeep(PsiType type) {
        WrapperType shallow = detectWrapperType(type);
        if (shallow != null) return shallow;
        String className = type instanceof PsiClassType ? ((PsiClassType) type).getClassName() : null;
        if (className == null || !looksLikeWrapperName(className)) return null;
        try {
            return wrapperTypeFromSuperChain(type);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 名字前门：只对「像 Wrapper 的简单名」付出 resolve 成本（见 {@link #detectWrapperTypeDeep}）。 */
    private static boolean looksLikeWrapperName(String simpleName) {
        return simpleName.endsWith("Wrapper") || simpleName.endsWith("Join") || simpleName.endsWith("Chain");
    }

    /**
     * 沿 {@code PsiClass.superTypes} 递归识别 Wrapper 家族（深度上限 {@link #WRAPPER_SUPER_CHAIN_MAX_DEPTH}）。
     * {@code superTypes} 同时含 extends 类与 implements 接口，故「自研类继承自研抽象类、抽象类实现
     * MPJ 接口」这类链路可见。resolve 失败按未命中处理（try/catch，索引未就绪不抛）。
     * 结果按类缓存（含否定结果），见 {@link #WRAPPER_SUPER_CHAIN_CACHE}。
     */
    private static WrapperType wrapperTypeFromSuperChain(PsiType type) {
        if (!(type instanceof PsiClassType classType)) return null;
        PsiClass root = classType.resolve();
        if (root == null) return null;
        synchronized (WRAPPER_SUPER_CHAIN_CACHE_LOCK) {
            Optional<WrapperType> cached = WRAPPER_SUPER_CHAIN_CACHE.get(root);
            if (cached != null) return cached.orElse(null);
        }
        WrapperType result;
        try {
            result = classifySuperChain(root);
        } catch (Throwable ignored) {
            result = null;
        }
        synchronized (WRAPPER_SUPER_CHAIN_CACHE_LOCK) {
            WRAPPER_SUPER_CHAIN_CACHE.put(root, Optional.ofNullable(result));
        }
        return result;
    }

    /**
     * 收集 root 自身与全部祖先/接口（canonicalText + 简单名），按固定优先级判定：
     * <ol>
     *   <li>任一祖先/接口 canonicalText 以 {@code com.github.yulichang.} 开头 → {@link WrapperType#MPJ_LAMBDA}；</li>
     *   <li>接口同名组合 {@code QueryJoin} + ({@code Chain} | {@code SelectWrapper} | {@code MPJBaseJoin}) → MPJ_LAMBDA
     *       （复制改名内部库的兜底；单个 {@code Query} / {@code Chain} 属泛名，不认）；</li>
     *   <li>命中 {@code com.baomidou.mybatisplus.} 的 {@code *Wrapper} / {@code *Abstract*} → MP 家族确认，细分：
     *       链上有简单名含 {@code Join} → MPJ_LAMBDA；含 {@code Lambda} → {@link WrapperType#LAMBDA_QUERY}；
     *       否则 {@link WrapperType#QUERY}；</li>
     *   <li>全落空 → null。</li>
     * </ol>
     *
     * <p>第 2 步先于第 3 步：用户自研最底层 {@code Wrapper}（F12/F14）若 {@code implements com.baomidou...Wrapper}，
     * 仅按 MP 家族细分只能得到 QUERY，会丢掉联表语义；而 {@code QueryJoin} + {@code Chain}/{@code SelectWrapper}
     * 组合是该内部库确认联表家族的更强证据。第 3 步细分按 {@code Join} 优先于 {@code Lambda}
     * （用户链上 {@code AbstractLambdaJoinBaseWrapper} 两者都含，Join 才是家族信号）。</p>
     */
    private static WrapperType classifySuperChain(PsiClass root) {
        List<SuperChainNode> ancestors = new ArrayList<>();
        collectSuperChain(root, 0, new HashSet<>(), ancestors);
        Set<String> simpleNames = new HashSet<>();
        for (SuperChainNode node : ancestors) {
            if (node.simpleName() != null) simpleNames.add(node.simpleName());
        }
        for (SuperChainNode node : ancestors) {
            if (node.canonical().startsWith(MPJ_FQN_PREFIX)) return WrapperType.MPJ_LAMBDA;
        }
        boolean interfaceCombo = simpleNames.contains("QueryJoin")
                && (simpleNames.contains("Chain")
                    || simpleNames.contains("SelectWrapper")
                    || simpleNames.contains("MPJBaseJoin"));
        if (interfaceCombo) return WrapperType.MPJ_LAMBDA;
        boolean hasMpFamily = false;
        for (SuperChainNode node : ancestors) {
            if (node.canonical().startsWith(MP_FQN_PREFIX)
                    && node.simpleName() != null
                    && (node.simpleName().contains("Wrapper") || node.simpleName().contains("Abstract"))) {
                hasMpFamily = true;
                break;
            }
        }
        if (!hasMpFamily) return null;
        for (String simple : simpleNames) {
            if (simple.contains("Join")) return WrapperType.MPJ_LAMBDA;
        }
        for (String simple : simpleNames) {
            if (simple.contains("Lambda")) return WrapperType.LAMBDA_QUERY;
        }
        return WrapperType.QUERY;
    }

    /**
     * DFS 收集 root 及其祖先/接口（含 resolve 失败父类型的<b>文本</b> canonicalText / 简单名——
     * 源码里的名字仍可为接口同名组合提供线索）。
     *
     * @param depth 当前节点深度（root = 0）；达到 {@link #WRAPPER_SUPER_CHAIN_MAX_DEPTH} 后不再展开
     */
    private static void collectSuperChain(
            PsiClass clazz, int depth, Set<PsiClass> visited, List<SuperChainNode> out) {
        if (visited.size() >= WRAPPER_SUPER_CHAIN_MAX_NODES) return;
        if (!visited.add(clazz)) return;
        String simpleName = clazz.getName();
        String qualified;
        try {
            qualified = clazz.getQualifiedName();
        } catch (Throwable ignored) {
            qualified = null;
        }
        if (qualified == null) qualified = simpleName != null ? simpleName : "";
        out.add(new SuperChainNode(qualified, simpleName));
        if (depth >= WRAPPER_SUPER_CHAIN_MAX_DEPTH) return;
        // getSuperTypes() 返回 PsiClassType[]（extends 类与 implements 接口同列）
        for (PsiClassType superType : clazz.getSuperTypes()) {
            String canonical;
            try {
                canonical = superType.getCanonicalText();
            } catch (Throwable ignored) {
                canonical = null;
            }
            if (canonical != null) {
                out.add(new SuperChainNode(canonical, superType.getClassName()));
            }
            PsiClass resolved;
            try {
                resolved = superType.resolve();
            } catch (Throwable ignored) {
                resolved = null;
            }
            if (resolved == null) continue;
            collectSuperChain(resolved, depth + 1, visited, out);
        }
    }

    /**
     * D256 M1 规则 4：<b>链方法启发</b>——父链完全接不到 MP/MPJ（内部复制改名库、依赖未索引）时的最后兜底。
     *
     * <p>判据（严格，只在前置名字前门 {@code *Wrapper} / {@code *Join} / {@code *Chain} 命中后执行）：</p>
     * <ul>
     *   <li>链（<b>初始化表达式 + 变量引用上的分步调用</b>，如 {@code w = new X(); w.leftJoin(...)}）含任一联表方法
     *       （{@code leftJoin}/{@code rightJoin}/{@code innerJoin}/{@code selectAs}/{@code selectCollection}/{@code on}）
     *       → MPJ_LAMBDA；</li>
     *   <li>否则链非空、<b>每个</b>方法名都在已知条件/结构方法集合内，且该变量被已知 MP 消费方法
     *       （{@code selectList}/{@code list}/{@code page} 等，receiver 属 MP Service/Mapper 家族）引用 → LAMBDA_QUERY；</li>
     *   <li>其它（链上有未知方法名 / 无消费引用）→ null，宁可不识别不可误判。</li>
     * </ul>
     *
     * <p>成本：只在名字前门命中且父链失败的兜底路径执行；需要一次 {@code ReferencesSearch} 收集分步调用
     * （用户现场 {@code w = new CustomJoinWrapper<>(); w.eq(...)} 的链在后续语句，只看 initializer 会漏）。
     * 与 {@link WrapperAnchorDetector} 的 {@code BATCH_CHAIN_COLLISION_NAMES} 变量 resolve 同款文档化例外；
     * 预览链路 {@link #buildChain} 本就要为同一变量做一次引用扫描，实际增量有限。</p>
     *
     * <p>T-PerfSweep36 券02：gutter 快趟（{@code WrapperAnchorDetector.anchorElement} 场景 B）经
     * {@link #isWrapperVariable} 对前门命中变量每个 daemon 趟都会走到这里，引用搜索从「预览一次」
     * 变成「每趟重付」——现按 variable + psiModCount 加短期 memo（形态与失效策略见
     * {@link #chainMethodMemo}），daemon 趟只在 PSI 变化后的第一趟付费，其余趟命中缓存。</p>
     */
    private static WrapperType wrapperTypeFromChainMethods(PsiVariable variable) {
        // T-PerfSweep36 券02：先查变量级 memo（命中即免掉 ReferencesSearch + initializer 遍历）。
        // 取不到项目（纯单测/无 PSI 上下文）或读不到计数 ⇒ 无失效基准，退化为不缓存直接算。
        Long psiModCount;
        try {
            psiModCount = com.intellij.psi.util.PsiModificationTracker
                .getInstance(variable.getProject()).getModificationCount();
        } catch (Throwable ignored) {
            psiModCount = null;
        }
        if (psiModCount == null) return computeWrapperTypeFromChainMethods(variable);
        synchronized (chainMethodMemoLock) {
            ChainMethodMemoEntry entry = chainMethodMemo.get(variable);
            if (entry != null && entry.psiModCount == psiModCount) return entry.type;
        }
        WrapperType result = computeWrapperTypeFromChainMethods(variable);
        chainMethodMemoComputeCountForTest++;
        synchronized (chainMethodMemoLock) {
            if (chainMethodMemo.size() >= CHAIN_METHOD_MEMO_MAX_ENTRIES) chainMethodMemo.clear();
            chainMethodMemo.put(variable, new ChainMethodMemoEntry(psiModCount, result));
        }
        return result;
    }

    /** {@link #wrapperTypeFromChainMethods} 的计算体（memo 未命中时执行；T-PerfSweep36 券02 拆出）。 */
    private static WrapperType computeWrapperTypeFromChainMethods(PsiVariable variable) {
        Set<String> methodNames = new HashSet<>();
        // ① 初始化表达式内的链（`new X().eq(...)` / `Wrappers.lambdaQuery()...`）
        PsiElement initializer = variable.getInitializer();
        if (initializer != null) {
            List<PsiMethodCallExpression> initCalls;
            try {
                initCalls = ArgResolver.collectChainFromInitializer(initializer);
            } catch (Throwable ignored) {
                initCalls = null;
            }
            if (initCalls != null) {
                for (PsiMethodCallExpression call : initCalls) {
                    String referenceName = call.getMethodExpression().getReferenceName();
                    if (referenceName != null) methodNames.add(referenceName);
                }
            }
        }
        // ② 变量引用上的分步调用（`w.eq(...)` / `w.leftJoin(...)`）——现场主形态
        try {
            for (com.intellij.psi.PsiReference ref : ReferencesSearch.search(variable).findAll()) {
                if (!(ref.getElement() instanceof PsiReferenceExpression refExpression)) continue;
                PsiMethodCallExpression call = enclosingMethodCall(refExpression);
                if (call == null) continue;
                if (call.getMethodExpression().getQualifierExpression() != refExpression) continue;
                String referenceName = call.getMethodExpression().getReferenceName();
                if (referenceName != null) methodNames.add(referenceName);
            }
        } catch (Throwable ignored) {
            // 索引未就绪 / PSI 已释放：按未命中处理（降级，不产出错误识别）
        }
        if (methodNames.isEmpty()) return null;
        for (String name : methodNames) {
            if (JOIN_CHAIN_METHOD_NAMES.contains(name)) return WrapperType.MPJ_LAMBDA;
        }
        for (String name : methodNames) {
            if (!CONDITION_CHAIN_METHOD_NAMES.contains(name)) return null;
        }
        return isReferencedByMpConsumer(variable) ? WrapperType.LAMBDA_QUERY : null;
    }

    /**
     * 向上取最近的 {@link PsiMethodCallExpression}（原 Kotlin
     * {@code generateSequence(ref.parent){it.parent}.filterIsInstance<PsiMethodCallExpression>().firstOrNull()}）。
     */
    private static PsiMethodCallExpression enclosingMethodCall(PsiElement start) {
        PsiElement cursor = start;
        while (cursor != null) {
            if (cursor instanceof PsiMethodCallExpression call) return call;
            cursor = cursor.getParent();
        }
        return null;
    }

    /** 变量是否被已知 MP 消费方法引用（实参位置 + receiver 属 MP 家族）——规则 4 第二半的证据门。 */
    private static boolean isReferencedByMpConsumer(PsiVariable variable) {
        try {
            for (com.intellij.psi.PsiReference ref : ReferencesSearch.search(variable).findAll()) {
                if (!(ref.getElement() instanceof PsiReferenceExpression refExpression)) continue;
                PsiMethodCallExpression call = consumerCallOf(refExpression);
                if (call == null) continue;
                String referenceName = call.getMethodExpression().getReferenceName();
                if (referenceName != null && MP_CONSUMER_METHOD_NAMES.contains(referenceName)
                        && BatchOperationConverter.hasMpCrudReceiver(call)) {
                    return true;
                }
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 联表链方法（规则 4 第一判据）：出现任一即视为 MPJ 语义。 */
    private static final Set<String> JOIN_CHAIN_METHOD_NAMES = Set.of(
        "leftJoin", "rightJoin", "innerJoin", "fullJoin", "join",
        "selectAs", "selectAsClass", "selectCollection", "selectAssociation", "on");

    /**
     * 已知条件 / 结构方法（规则 4 第二判据的闭集）：链上方法名全落此集合、且被 MP 消费方法引用，
     * 才认作普通 lambda wrapper。<b>不做「未知方法也算」</b>——那是误判源头。
     */
    private static final Set<String> CONDITION_CHAIN_METHOD_NAMES = Set.of(
        "eq", "ne", "gt", "ge", "lt", "le", "like", "notLike", "likeLeft", "likeRight",
        "notLikeLeft", "notLikeRight", "in", "notIn", "between", "notBetween", "isNull", "isNotNull",
        "orderBy", "orderByAsc", "orderByDesc", "groupBy", "having", "exists", "notExists",
        "and", "or", "nested", "not", "func", "last", "set", "select", "selectAll", "distinct",
        "selectCount", "selectSum", "selectMax", "selectMin", "selectAvg",
        "eqSql", "gtSql", "geSql", "ltSql", "leSql", "inSql", "notInSql", "apply", "comment",
        // D264 集成期补全（对齐 master 同源白名单，缺一项即被 isPseudoConditionCall 剔出链）：
        // UPDATE 族、MPJ 逻辑删除六方法、union/xbatis 结构与分页别名。
        "setSql", "setIncrBy", "setDecrBy",
        "disableLogicDel", "enableLogicDel", "disableSubLogicDel", "enableSubLogicDel",
        "logicDelToOn", "logicDelToWhere",
        "union", "unionAll", "fill", "setTableName", "pageByMain",
        "from", "around", "deleteAll");

    /**
     * MP 消费方法（规则 4 第二判据的消费侧门）。
     *
     * <p>含 <b>MPJ join 消费族</b>（{@code selectJoin*}）：用户现场的 wrapper 只被
     * {@code repository.selectJoinList(Dto.class, w)} 消费，漏掉这一族会让规则 4 在自研封装场景失效
     * （D256 实施期实测：{@code WrapperTypeSuperChainTest} 绿而 {@code CustomWrapperServicePreviewTest} 四条红）。</p>
     */
    private static final Set<String> MP_CONSUMER_METHOD_NAMES = Set.of(
        "selectList", "selectOne", "selectMaps", "selectObjs", "selectById", "selectCount", "selectPage",
        "list", "listByIds", "getOne", "getById", "getOptById", "page", "one", "oneOpt", "count",
        "remove", "delete", "update",
        "selectJoinList", "selectJoinOne", "selectJoinMap", "selectJoinCount",
        "selectJoinMaps", "selectJoinMapsPage", "selectJoinPage");

    /**
     * 从 Wrapper 泛型参数解析实体类：`LambdaQueryWrapper<DeviceInfoEntity>` → PsiClass。
     */
    private static PsiClass resolveEntityClass(PsiType type) {
        if (!(type instanceof PsiClassType)) return null;
        PsiClassType classType = (PsiClassType) type;
        PsiType[] parameters = classType.getParameters();
        if (parameters.length == 0) return null;
        if (!(parameters[0] instanceof PsiClassType)) return null;
        // PsiTypeParameter 守卫（XB/M44）：LightPlatform/stub 下 `QueryChain<T>` 的泛型参数可能
        // 仍为类型形参 T（未被推断替换），resolve() 返回 PsiTypeParameter（PsiClass 子类）——
        // 若当实体解析，表名推断成 "t"、列清单为空（宁可不识别不可出错误 SQL）
        PsiClass resolved = ((PsiClassType) parameters[0]).resolve();
        return resolved instanceof com.intellij.psi.PsiTypeParameter ? null : resolved;
    }

    /**
     * 从 Wrapper 类型解析 (实体类, 类型参数类名)。
     *
     * <p>实体类可能不可解析（如粘贴片段无实体类定义）：此时类型参数类名仍可获取，
     * 供 {@link #resolveTableInfo} 按命名策略兜底推断表名。</p>
     */
    private static EntityInfo entityInfoFromType(PsiType type) {
        if (!(type instanceof PsiClassType)) return new EntityInfo(null, null);
        PsiClassType param = null;
        PsiType[] parameters = ((PsiClassType) type).getParameters();
        if (parameters.length > 0 && parameters[0] instanceof PsiClassType) {
            param = (PsiClassType) parameters[0];
        }
        if (param == null) return new EntityInfo(null, null);
        return new EntityInfo(param.resolve(), param.getClassName());
    }

    /** (实体类, 类型参数类名) 二元组（替代 Kotlin 解构）。 */
    private static final class EntityInfo {
        final PsiClass entityClass;
        final String typeArgName;

        EntityInfo(PsiClass entityClass, String typeArgName) {
            this.entityClass = entityClass;
            this.typeArgName = typeArgName;
        }
    }

    /**
     * O-8（缺陷 A）：从 initializer 链头解析 (实体类, 类型参数类名)——var/推断形态变量声明类型
     * 无泛型实参可取。链头是 wrapper 构造（{@code new QueryWrapper<Device>()}）时取构造类型泛型；
     * 链头是工厂调用（{@code Wrappers.<Device>query()}）时取显式类型实参——链首候选为链上<b>最后一次调用</b>
     * （qualifier 回溯终点是引用，工厂调用自身即链首，同 {@link #wrapperTypeFromInitializerChain}），
     * 解析顺位与 {@link #buildChainFromFactory} 同源（显式类型实参 → Class 字面量实参 → 调用返回类型）。
     */
    private static EntityInfo entityInfoFromInitializerChain(PsiElement init) {
        if (init == null) return new EntityInfo(null, null);
        PsiElement expr = init;
        PsiMethodCallExpression lastCall = null;
        while (expr instanceof PsiMethodCallExpression) {
            lastCall = (PsiMethodCallExpression) expr;
            expr = lastCall.getMethodExpression().getQualifierExpression();
        }
        if (expr instanceof PsiNewExpression) {
            return entityInfoFromType(((PsiNewExpression) expr).getType());
        }
        if (lastCall != null) {
            PsiType[] typeArguments = lastCall.getTypeArguments();
            PsiClassType typeArg = typeArguments.length > 0 && typeArguments[0] instanceof PsiClassType
                ? (PsiClassType) typeArguments[0] : null;
            PsiClass resolvedTypeArg = typeArg != null ? typeArg.resolve() : null;
            PsiClass entityClass;
            if (resolvedTypeArg != null && !(resolvedTypeArg instanceof com.intellij.psi.PsiTypeParameter)) {
                entityClass = resolvedTypeArg;
            } else {
                entityClass = entityClassFromFactoryArgs(lastCall);
                if (entityClass == null) {
                    entityClass = resolveEntityClass(lastCall.getType());
                }
            }
            return new EntityInfo(entityClass, typeArg != null ? typeArg.getClassName() : null);
        }
        return new EntityInfo(null, null);
    }

    /**
     * 实体 → 表信息：XB（M44）与 MP 两条解析轨道的<b>单点</b>分派。
     *
     * <p>T-RawWrapperEntity P1：声明路径与形参回推路径必须走同一口径——否则回推到的 xbatis 链会掉进
     * MP 的 @TableName 解析器（xbatis 用 @Table），表名凭空变空。</p>
     */
    private static TableInfo tableInfoFor(WrapperType wrapperType, PsiClass entityClass, String typeArgName,
                                          Project project) {
        return wrapperType == WrapperType.XBATIS
            ? resolveTableInfoForXbatis(entityClass, typeArgName, project)
            : resolveTableInfo(entityClass, typeArgName, project);
    }

    /** T-RawWrapperEntity P1：形参回推命中的一组事实（表 + 来历）。 */
    private static final class ParamEntityHit {
        final TableInfo table;
        final WrapperEntityOrigin origin;

        ParamEntityHit(TableInfo table, WrapperEntityOrigin origin) {
            this.table = table;
            this.origin = origin;
        }
    }

    /**
     * T-RawWrapperEntity P1（D331-D3 / T4 实体回推）：从<b>消费方法形参</b>的泛型回推实体。
     *
     * <p>用户原形（FR-0055）：
     * <pre>
     * QueryWrapper queryWrapper = new QueryWrapper();   // 声明裸、构造也裸——泛型只写在消费侧
     * queryWrapper.le("pr.date", date);
     * mapper.search(queryWrapper);
     * // List&lt;Map&gt; search(@Param(Constants.WRAPPER) QueryWrapper&lt;XxEntity&gt; wrapper);
     * </pre>
     * 运行时 MyBatis-Plus 正是按 {@code search} 的形参泛型取表，所以「从形参回推」不是猜，是<b>对齐运行时</b>。</p>
     *
     * <p>三道门（宁可不识别，不可出错误 SQL）：
     * <ol>
     *  <li><b>形参类型必须是 MP Wrapper</b>（{@link #detectWrapperTypeDeep}：类名白名单 + 父链，命中白名单时零 resolve）——
     *      {@code Map} / {@code Object} / {@code List} 这类泛型容器上的第一个类型实参是<b>载荷类型</b>不是实体，放进来会推出
     *      {@code FROM string} / {@code FROM object} 这种错表；</li>
     *  <li><b>类型实参必须已绑定</b>（不是 {@code PsiTypeParameter}）——泛型基类/接口上的 {@code Wrapper<T>} 未经代换，
     *      把 {@code T} 当实体会推出表名 {@code t}（与 {@link #resolveEntityClass} 的类型形参守卫同款）；</li>
     *  <li><b>方法名不设门</b>：证据是形参类型本身，不是方法名——用户的 {@code search} 不在任何消费方法名集合里，
     *      按方法名设门就正好把它挡在外面（这正是本条反馈的原始形态）。</li>
     * </ol>
     *
     * <p>只在<b>实体解析已失败</b>时调用（调用点在 buildChain 的引用遍历里由 {@code declaredTable == null} 守门），
     * 正常链路零成本。</p>
     *
     * @param call 消费调用（wrapper 作为它的实参）
     * @param ref  该 wrapper 的那处引用（定位它落在第几个实参 → 取对应形参）
     */
    private static ParamEntityHit consumedParamEntity(PsiMethodCallExpression call,
                                                      PsiReferenceExpression ref, WrapperType wrapperType,
                                                      Project project) {
        PsiMethod method;
        try {
            PsiElement resolvedMethod = call.getMethodExpression().resolve();
            method = resolvedMethod instanceof PsiMethod pm ? pm : null;
        } catch (Throwable ignored) {
            method = null;
        }
        if (method == null) return null;
        List<PsiExpression> args = List.of(call.getArgumentList().getExpressions());
        // 引用所在实参下标（`search(dto, qw)` 取 1；引用自身或嵌在实参子树里都算）
        int index = -1;
        for (int i = 0; i < args.size(); i++) {
            PsiExpression arg = args.get(i);
            if (arg == ref || PsiTreeUtil.isAncestor(arg, ref, false)) {
                index = i;
                break;
            }
        }
        if (index < 0) return null;
        PsiParameter[] parameters = method.getParameterList().getParameters();
        if (index >= parameters.length) return null;
        PsiParameter parameter = parameters[index];
        if (!(parameter.getType() instanceof PsiClassType)) return null;
        PsiClassType paramType = (PsiClassType) parameter.getType();
        if (detectWrapperTypeDeep(paramType) == null) return null;
        PsiType[] typeArgs = paramType.getParameters();
        if (typeArgs.length == 0 || !(typeArgs[0] instanceof PsiClassType)) return null;
        PsiClassType typeArg = (PsiClassType) typeArgs[0];
        PsiClass resolvedEntity;
        try {
            resolvedEntity = typeArg.resolve();
        } catch (Throwable ignored) {
            resolvedEntity = null;
        }
        if (resolvedEntity instanceof PsiTypeParameter) return null;
        String referenceName = call.getMethodExpression().getReferenceName();
        PsiFile callFile = call.getContainingFile();
        return new ParamEntityHit(
            tableInfoFor(wrapperType, resolvedEntity, typeArg.getClassName(), project),
            new WrapperEntityOrigin(
                referenceName != null ? referenceName : "",
                paramType.getPresentableText(),
                typeArg.getClassName(),
                lineNumberOf(call),
                callFile != null ? callFile.getName() : ""));
    }

    /** 元素所在行号（1-based）；文档不可得返回 0（不显示「第 0 行」这种噪声）。 */
    private static int lineNumberOf(PsiElement element) {
        try {
            PsiFile file = element.getContainingFile();
            if (file == null) return 0;
            com.intellij.openapi.editor.Document document =
                PsiDocumentManager.getInstance(element.getProject()).getDocument(file);
            if (document == null) return 0;
            return document.getLineNumber(element.getTextRange().getStartOffset()) + 1;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /**
     * 解析实体表信息；实体类不可解析时，用类型参数类名按命名策略推断表名
     * （列名由 getter → 命名策略兜底，见 {@link ArgResolver} 的 lambda 列解析）。
     * T-M19.4：兜底推断走统一入口（策略 + 修饰链，全局语义，与 {@link EntityResolver#resolve} 一致）。
     *
     * @param project 调用方 PSI 元素所属项目（T-TS-07）；null = 未提供，兜底推断沿用
     *                「首个打开项目」的既有语义（纯单测/无 PSI 上下文）
     */
    private static TableInfo resolveTableInfo(PsiClass entityClass, String typeArgName, Project project) {
        if (entityClass != null) return new EntityResolver().resolve(entityClass);
        if (typeArgName == null) return null;
        return new TableInfo(typeArgName, EntityResolver.inferDecoratedTableName(typeArgName, project),
            List.of(), null, null, null, List.of());
    }

    /** Kotlin 默认参数等价重载：{@code resolveTableInfo(entityClass, typeArgName)}（project = null）。 */
    private static TableInfo resolveTableInfo(PsiClass entityClass, String typeArgName) {
        return resolveTableInfo(entityClass, typeArgName, null);
    }
}
