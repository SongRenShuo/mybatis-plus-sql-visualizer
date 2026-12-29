// T-SyncK2JMaster309 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/mcp/SqlVisualizerMapperCheckTool.kt 移植；T-SyncK2JMaster183 对齐 master 19cd0e81d（D3 信封出口 + computeReadAction）
package cn.song.mybatisplus.visualizer.mcp;

import cn.song.mybatisplus.visualizer.execute.UnboundedWriteDetector;
import cn.song.mybatisplus.visualizer.sql.Dialect;
import cn.song.mybatisplus.visualizer.sql.DialectRegistry;
import cn.song.mybatisplus.visualizer.sql.SqlPerfAnalyzer;
import cn.song.mybatisplus.visualizer.util.MpSqlVisualizerBundle;
import cn.song.mybatisplus.visualizer.util.ReadActionCompatKt;
import cn.song.mybatisplus.visualizer.xml.XmlMapperParser;
import cn.song.mybatisplus.visualizer.xml.XmlMapperModel;
import cn.song.mybatisplus.visualizer.xml.XmlParseException;
import cn.song.mybatisplus.visualizer.xml.XmlPreviewModel;
import cn.song.mybatisplus.visualizer.xml.XmlStatement;
import cn.song.mybatisplus.visualizer.xml.RenderedXmlSql;
import com.intellij.mcpserver.annotations.McpDescription;
import com.intellij.mcpserver.annotations.McpTool;
import com.intellij.mcpserver.annotations.McpToolHintValue;
import com.intellij.mcpserver.annotations.McpToolHints;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.vfs.VirtualFile;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * sqlv_mapper_check 工具（T-McpToolset2 / T-MTS2-03，R2）：mapper XML 静态契约核查。
 *
 * 两层产出（N-16 位差落点——CodeHelperPro validate_mybatis_mapper 校验静态文本，
 * 本工具校验的是<b>渲染后的真实 SQL</b>）：
 *  1. 契约层：XmlMapperParser 解析错误 + 语句清单（id/kind/parameterType/`#{}` 参数数/`${}` 直替数）；
 *  2. 渲染层（simulate=true）：空模拟参数渲染 → 渲染产物逐条过 UnboundedWriteDetector + SqlPerfAnalyzer。
 *
 * simulate 的空参数上下文（`&lt;if&gt;` 全关 → 空语句）是正常态不算 finding，输出注明语境。
 * 逻辑分层同 {@link SqlVisualizerCheckSqlTool}：{@link #mapperCheck} 纯函数可测，挂起方法只做文本定位 + audit 包装。
 *
 * 移植注记：xmlSnippet/filePath/simulate 的 Kotlin 默认值改为调用方必传（平台对 Java 方法无默认
 * 参数机制），内部空值/分支语义与原实现一致。
 */
public class SqlVisualizerMapperCheckTool extends McpToolsetSupport {

    public SqlVisualizerMapperCheckTool() {
        super("sqlv_mapper_check");
    }

    @McpTool(name = "sqlv_mapper_check", title = "Static contract check for a mapper XML")
    @McpDescription(
        description = "Check a MyBatis mapper XML: parse errors, statement inventory "
            + "(id, kind, parameterType, #{} parameter counts, \\${} direct-substitution counts — the "
            + "injection surface). With simulate=true, additionally renders every statement with empty "
            + "simulation parameters and runs write-risk and performance analysis on the RENDERED SQL — "
            + "validators return a confidence score; this returns deterministic evidence a static-only "
            + "validator cannot produce (rendering is this plugin's core). Pass 'xmlSnippet' (mapper XML "
            + "text) or 'filePath' (project-relative to the project root, or an absolute path inside "
            + "the project; paths outside the project are rejected). "
            + "Read-only: analysis only — never executes SQL."
    )
    @McpToolHints(
        readOnlyHint = McpToolHintValue.TRUE,
        destructiveHint = McpToolHintValue.FALSE,
        idempotentHint = McpToolHintValue.TRUE
    )
    public McpToolTextResult sqlv_mapper_check(String xmlSnippet, String filePath, boolean simulate) {
        return audit("sqlv_mapper_check", () -> {
            String text;
            if (!xmlSnippet.isBlank()) {
                text = xmlSnippet;
            } else if (!filePath.isBlank()) {
                Project project = requireProject();
                String read = ReadActionCompatKt.computeReadAction(() -> {
                    // T-McpFilePathUnify（O-70）：路径经 McpFilePathResolver 统一（项目相对 / 项目内绝对）
                    VirtualFile vFile = McpFilePathResolver.resolveFile(project, filePath);
                    if (vFile == null) {
                        return null;
                    }
                    try (var in = vFile.getInputStream()) {
                        return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    } catch (Throwable ignored) {
                        return null;
                    }
                });
                if (read == null) {
                    throwExpected(
                        McpToolErrors.code(
                            McpToolErrors.SOURCE_NOT_FOUND,
                            "file not found or unreadable: " + filePath + " (pass a project-relative path, "
                                + "or an absolute path inside the project)."
                        )
                    );
                }
                text = read;
            } else {
                throwExpected(
                    McpToolErrors.code(McpToolErrors.INVALID_ARGUMENT, "provide xmlSnippet or filePath.")
                );
                return null; // 不可达：throwExpected 必抛
            }
            String checked = mapperCheck(text, simulate, resolveDialectOrNull());
            // T-McpEnvelope（D3）：纯函数只吐文本，按**既有输出标记**判置信度——XML 解析报错段或语句
            // 渲染报错行意味着部分语句没能如实展开 ⇒ partial；两者皆无即 exact。标记字面量取自
            // mapperCheck 的 append，改文案时两处必须同改。
            if (checked.contains("\nparse errors:") || checked.contains("    render note: ")) {
                return McpEnvelope.partial(checked);
            }
            return McpEnvelope.exact(checked);
        });
    }

    /**
     * 解析当前 MCP 调用绑定项目的方言（T-DialectQuoteWarn）；无项目上下文 → null（方言感知规则
     * 自动不判，**不**硬编码 MySQL）。master 形态经
     * {@code McpExpectedBridge.currentProjectOrNull(coroutineContext)} 取框架注入项目——k2j 无续体
     * 访问通道（见 {@link McpToolsetSupport} 类头移植注记），按 requireProject 同口径取「唯一打开
     * 项目」；此处不抛：无/多个打开项目 → null（方言规则不判）。
     */
    private Dialect resolveDialectOrNull() {
        Project project;
        try {
            Project[] openProjects = ProjectManager.getInstance().getOpenProjects();
            project = openProjects.length == 1 ? openProjects[0] : null;
        } catch (Throwable ignored) {
            return null; // getOrNull 语义
        }
        if (project == null) return null;
        try {
            return DialectRegistry.INSTANCE.effective(project);
        } catch (Throwable ignored) {
            return null; // getOrNull 语义
        }
    }

    /** {@link #mapperCheck(String, boolean, Dialect)} 的方言未知形态（Kotlin 默认参数重载链）。 */
    public String mapperCheck(String text, boolean simulate) {
        return mapperCheck(text, simulate, null);
    }

    /**
     * 纯函数核心（文本已在手的契约+渲染分析；XmlMapperParser/渲染链零 IDE fixture 依赖）。
     *
     * @param dialect 当前项目方言（T-DialectQuoteWarn）；null 时方言感知规则不判（默认 null 保持既有测试可编译）。
     */
    public String mapperCheck(String text, boolean simulate, Dialect dialect) {
        if (text.isBlank()) {
            throwExpected(McpToolErrors.code(McpToolErrors.INVALID_ARGUMENT, "xmlSnippet/filePath is empty."));
        }
        // XML 解析异常（非法 XML/非 mapper 根元素）转 agent 可读错误——原始异常不是 MCP 契约
        XmlMapperModel parsed;
        try {
            parsed = new XmlMapperParser().parse(text);
        } catch (XmlParseException e) {
            throwExpected(
                McpToolErrors.code(McpToolErrors.INVALID_ARGUMENT,
                    "not a valid MyBatis mapper XML: " + e.getMessage())
            );
            return null; // 不可达：throwExpected 必抛
        }
        if (parsed.statements().isEmpty()) {
            String errorSuffix = "";
            if (!parsed.errors().isEmpty()) {
                errorSuffix = " — " + String.join("; ", parsed.errors());
            }
            throwExpected(
                McpToolErrors.code(
                    McpToolErrors.INVALID_ARGUMENT,
                    "no <select|insert|update|delete> statements found" + errorSuffix
                )
            );
        }
        // D334 覆盖度：静态契约层恒执行；simulate 关时分析层整体跳过；开时空参模拟不枚举
        // 动态分支（`<if>/<choose>/<foreach>` 等），如实登记为跳过原因。
        java.util.List<String> executed = new java.util.ArrayList<>(java.util.List.of(
            McpCoverage.MAPPER_PARSE, McpCoverage.STATEMENT_INVENTORY,
            McpCoverage.PARAMETER_COUNT, McpCoverage.SQL_RENDER));
        java.util.List<McpCoverage.Skipped> skipped = new java.util.ArrayList<>();
        if (!simulate) {
            skipped.addAll(java.util.List.of(
                new McpCoverage.Skipped(McpCoverage.SIMULATE_RENDER, "simulate=false"),
                new McpCoverage.Skipped(McpCoverage.WRITE_RISK, "simulate=false"),
                new McpCoverage.Skipped(McpCoverage.PERF_ANALYSIS, "simulate=false")));
        } else if (java.util.regex.Pattern.compile("<(if|choose|when|otherwise|foreach)\\b",
                java.util.regex.Pattern.CASE_INSENSITIVE).matcher(text).find()) {
            skipped.add(new McpCoverage.Skipped(
                McpCoverage.DYNAMIC_BRANCH_ENUMERATION, "动态SQL分支无法静态穷举"));
        }
        int simulatedStatements = 0;
        StringBuilder out = new StringBuilder();
        out.append("statements: ").append(parsed.statements().size()).append('\n');
        if (!parsed.errors().isEmpty()) {
            out.append("parse errors:\n");
            for (String error : parsed.errors()) {
                out.append("- ").append(error).append('\n');
            }
        }
        for (int index = 0; index < parsed.statements().size(); index++) {
            XmlStatement statement = parsed.statements().get(index);
            XmlPreviewModel model = XmlPreviewModel.from(statement, parsed.errors());
            RenderedXmlSql rendered = model.renderSql();
            out.append('\n').append("-- statement #").append(index + 1)
                .append(": ").append(statement.id())
                .append(" [").append(statement.kind().name()).append("]");
            // T-StatementNaming（O-19）：语句前导注释名附注（无注释零差异）
            String statementName = cn.song.mybatisplus.visualizer.util.SqlStatementNamer.nameOf(rendered.sql());
            if (statementName != null) {
                out.append(" [").append(statementName).append("]");
            }
            if (statement.parameterType() != null) {
                out.append(" parameterType=").append(statement.parameterType());
            }
            out.append('\n');
            out.append("    #{} parameters: ").append(rendered.mappings().size())
                .append(", \\${} substitutions: ").append(rendered.dollarSubstitutions()).append('\n');
            if (!rendered.errors().isEmpty()) {
                for (String renderError : rendered.errors()) {
                    out.append("    render note: ").append(renderError).append('\n');
                }
            }
            if (simulate) {
                // 空模拟参数语境：`<if>` 可能全关 → 空/退化语句是正常态，仅如实呈现分析结果
                if (rendered.sql().isBlank()) {
                    out.append("    simulate: (empty under empty-parameter context — dynamic branches all closed)\n");
                } else {
                    simulatedStatements++;
                    UnboundedWriteDetector.WriteRisk risk = UnboundedWriteDetector.detect(rendered.sql());
                    out.append("    simulate sql: ")
                        .append(rendered.sql().replace('\n', ' ')).append('\n');
                    out.append("    simulate risk: ");
                    out.append(risk.isDangerous() ? "DANGEROUS" : "bounded");
                    for (UnboundedWriteDetector.FindingKind kind : risk.kinds()) {
                        out.append(' ').append(kind.name());
                    }
                    out.append('\n');
                    // T-McpWalkFindings S2：PARSE_FAILED 附 parser 报错 detail（Finding.detail
                    // 已截断 60 字符）——真机 20261005 实测空参模拟 6/10 fail closed 且输出零
                    // 归因线索，同文本折叠空白后喂 check_sql 却解析通过；detail 先行让每次
                    // PARSE_FAILED 自带归因线索，真因修复按 detail 落点另议（不预设）。
                    // k2j 保形注记：master 的 Finding.detail 是非空 String 默认 ""，本仓 record
                    // 一参构造落 null——null 按空串同口径过滤（isBlank 语义一致，不 NPE）。
                    for (UnboundedWriteDetector.Finding finding : risk.findings()) {
                        if (finding.kind() == UnboundedWriteDetector.FindingKind.PARSE_FAILED
                            && finding.detail() != null && !finding.detail().isBlank()) {
                            out.append("    simulate risk note: ").append(finding.detail()).append('\n');
                        }
                    }
                    // T-DialectQuoteWarn §十二：MCP 调用点无预览面板（无绑定数据源上下文），
                    // ANSI_QUOTES 传 null ＝未知 → 「MySQL 家族 + 双引号」这一档降级 WARN。
                    var perf = SqlPerfAnalyzer.analyze(rendered.sql(), dialect, null);
                    if (!perf.isEmpty()) {
                        out.append("    simulate perf:\n");
                        for (var warning : perf) {
                            out.append("      - [").append(warning.getSeverity()).append("] ").append(warning.getRuleId())
                                .append(": ").append(
                                    MpSqlVisualizerBundle.messageEn(
                                        warning.getMessageKey(), warning.getMessageArgs().toArray()
                                    )
                                ).append('\n');
                        }
                    }
                }
            }
            if (index < parsed.statements().size() - 1 && simulate) {
                out.append('\n');
            }
        }
        if (simulate && simulatedStatements > 0) {
            executed.addAll(List.of(McpCoverage.SIMULATE_RENDER, McpCoverage.WRITE_RISK, McpCoverage.PERF_ANALYSIS));
        }
        if (simulate && simulatedStatements == 0) {
            executed.removeAll(List.of(McpCoverage.SIMULATE_RENDER, McpCoverage.WRITE_RISK, McpCoverage.PERF_ANALYSIS));
            skipped.addAll(List.of(
                new McpCoverage.Skipped(McpCoverage.SIMULATE_RENDER, "空参数语境下语句全空"),
                new McpCoverage.Skipped(McpCoverage.WRITE_RISK, "空参数语境下语句全空"),
                new McpCoverage.Skipped(McpCoverage.PERF_ANALYSIS, "空参数语境下语句全空")));
        }
        if (simulate) {
            out.append("\n(simulation uses an empty-parameter context; pass real parameter forms via ");
            out.append("sqlv_render_sql for production-shaped evidence)");
        }
        String body = McpExplainFormatter.trimEnd(out.toString());
        return McpCoverage.append(body, executed, skipped);
    }
}
