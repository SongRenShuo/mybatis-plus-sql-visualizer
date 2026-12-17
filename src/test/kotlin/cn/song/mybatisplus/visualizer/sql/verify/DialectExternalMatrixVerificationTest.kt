package cn.song.mybatisplus.visualizer.sql.verify

import cn.song.mybatisplus.visualizer.sql.DialectRegistry
import cn.song.mybatisplus.visualizer.sql.verify.InstanceBudgetSupport.InstanceResult
import cn.song.mybatisplus.visualizer.sql.verify.InstanceBudgetSupport.MatrixSummary
import cn.song.mybatisplus.visualizer.sql.verify.InstanceBudgetSupport.Outcome
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager
import java.sql.Statement
import java.time.LocalDateTime
import java.util.Properties
import java.util.concurrent.Callable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * 真机方言验证：**外部实例矩阵**（发版门禁口径，无 Docker 依赖）。
 *
 * 与 [DialectDockerVerificationTest] 的分工：
 *  - 那边用 Testcontainers 拉容器，本机无 Docker 时整类静默跳过，且默认关
 *    （`-PmpvDockerTests=true` 才触达 daemon）——只在本地想验时手工开；
 *  - 这边连**测试服务器上已部署的实例**（DBX 清单里的同一批库），把插件渲染的 SQL 套件
 *    （[DialectVerifySupport.runTcSuite]）与全量保留字扫描在真实引擎上执行，产出 JUnit 计数，
 *    可重复跑、可进发版门禁。**门禁只认这一条路**（2026-10-31 用户定例：DBX 只做临时探测）。
 *
 * 入口：`./gradlew dialectExternalVerify`（矩阵文件默认 `.local/dialect-external-matrix.properties`，
 * 可用 `-PdialectExternalMatrix=<路径>` 覆盖；矩阵格式见 `dev-support/dialect-external/matrix.example.properties`）。
 *
 * 为什么矩阵放在 `.local/`：文件里有明文凭据，`.local/` 整目录已 gitignore；仓库里只留无凭据的模板。
 *
 * 判红底线（前四条来自既往假绿案例，逐字保留；第五条为实例级超时新增）：
 *  1. 方言名必须与 [DialectRegistry] **逐字**命中——`byName` 对未知名静默回退 MySQL，
 *     名字写错/中文被转码时会拿 MySQL 方言去跑别的库，全绿但验错了方言；
 *  2. 保留字词表 < 50 词即失败——词表没接上时扫描集合为空，`failures.isEmpty()` 必然成立（空扫即空绿）；
 *  3. 整轮至少产生一个 PASS——矩阵全被 optional 跳过时没有证据力，不能算通过；
 *  4. `skipWords`（T-IbatisPanwei，2026-11-06）必须配 `skipReason`，且词必须在方言词表里——
 *     它只用于「内核把该词当系统列/伪列」这类语义冲突（磐维 A 的 `rowid`），不用于掩盖渲染缺陷；
 *     缺理由或拼错词直接判红，例外因此永远可审计；
 *  5. **实例超时（T-MatrixInstanceTimeout，2026-11-06）= 判红**：超时既不是通过也不是跳过。实例在
 *     [InstanceBudgetSupport.resolveBudgetSeconds] 给出的预算内没进展即落 TIMEOUT 桶，summary 与
 *     JUnit 输出都点名，整轮照常继续跑下一个实例；确需容忍某实例挂起的唯一通道是在该矩阵条目写
 *     `optional=true`（降级行写作 `SKIP(超时)`，可审计）。
 *  6. **建连不可达（T-DialectUnavailableLenient，2026-12-06）默认不判红**：建连失败先按
 *     [InstanceConnectSupport] 的指数退避重试；仍不可达的实例落 UNAVAILABLE，summary 写
 *     `SKIP(不可达)` 并点名实例与错误，CI 侧再出 warning 注解。整轮仍要求至少一个 PASS，且
 *     套件/扫描执行期的失败照常 FAIL。需要强制真机可达时用
 *     `-Dmpvs.external.requireReachable=true` 或环境变量 `MPVS_EXTERNAL_REQUIRE_REACHABLE=true`
 *     （不可达重新判红）。
 *
 * 实例级预算（本轮新增，理由见计划册 §一）：原实现只有 `DriverManager.setLoginTimeout(20)`，它只管
 * **登录**；实例一旦挂在登录之后的 socket 读里（`PGStream.receiveChar` → `SocketDispatcher.read0`），
 * 既不抛也不返回，`catch` 永不进入，整轮无限期停在该实例上，只能人工杀——而强杀又曾打断共享 Gradle
 * transform 解包窗口、连带损坏构建缓存。现在每实例在独立 daemon 线程上跑，到点判 TIMEOUT 并按序处置
 * （`statement.cancel()` → `connection.close()` → `thread.interrupt()`，每步自带上限）。
 * 预算取值：实例条目 `timeoutSeconds` → `-Dmpvs.external.instanceTimeout`（秒）→ 默认 300s。
 *
 * k2j 移植注（生产为 Java）：注册表取 `DialectRegistry.INSTANCE`，其余支撑件留在 Kotlin 测试树，形态与 master 一致。
 */
class DialectExternalMatrixVerificationTest {

    private companion object {
        /** 保留字词表下限（现有 14 族最少 86 词，取 50 拦「词表没接上」）。 */
        const val MIN_RESERVED_WORDS = 50

        /** 单库登录超时（秒）；实例慢或网络差时由矩阵文件把该条标 optional。 */
        const val LOGIN_TIMEOUT_SECONDS = 20

        /** 无进展实例的结局行抬头（报告里按桶分区用）。 */
        const val BUCKET_TIMEOUT_NOTE = "超时 = 该实例未验证（既不计通过也不静默跳过；确需容忍请写 optional=true）"

        /** 实例并发默认上限（T-DialectSweepSpeed：墙钟≈max(单实例)，不再是 Σ）。 */
        const val DEFAULT_MAX_CONCURRENCY = 4

        /** 实例并发覆盖入口（优先于矩阵全局 `maxConcurrency`，便于一次性复跑与反向验证）。 */
        const val MAX_CONCURRENCY_PROPERTY = "mpvs.external.maxConcurrency"

        /**
         * 词级并行覆盖入口（T-DialectSweepSpeed2，2026-11-07）。
         *
         * 本属性与矩阵全局 `wordWorkers` 都是**上限**，每实例再与词数取 min；默认
         * [DialectVerifySupport.DEFAULT_WORD_WORKERS]。置 1 = 关掉词级并行（反向验证用），
         * 行为回到「单连接串行扫」。
         */
        const val WORD_WORKERS_PROPERTY = "mpvs.external.wordWorkers"

        /** 并发工作线程名前缀（与看门狗的 `mpv-matrix-<key>` 区分，报告取证用）。 */
        const val RUNNER_THREAD_PREFIX = "mpv-matrix-runner-"

        /**
         * 实例执行计划：声明期能判的（缺字段 / skipWords 无理由 / 方言名不逐字命中）在解析时就判红，
         * 其余进并发池。**两种都按声明下标回填结局**，输出顺序与完成顺序无关。
         */
        sealed interface InstancePlan {
            val key: String
            val optional: Boolean

            data class Run(
                override val key: String,
                override val optional: Boolean,
                val spec: DialectVerifySupport.EngineSpec,
                val url: String,
                val user: String?,
                val password: String?,
                val budgetSeconds: Long,
                val skipWords: Set<String>,
                /** 词级并行度上限（每实例再与词数取 min；1 = 关闭）。 */
                val wordWorkers: Int,
            ) : InstancePlan

            data class Reject(
                override val key: String,
                override val optional: Boolean,
                val result: InstanceResult,
            ) : InstancePlan
        }
    }

    /** 并发工作线程序号（线程名取证用）。 */
    private val runnerSeq = AtomicInteger()

    @Test
    fun `外部实例矩阵_方言套件与保留字扫描`() {
        val matrixPath = System.getProperty("mpvs.external.matrix")
        assumeTrue(
            "未提供 -Dmpvs.external.matrix，跳过外部实例矩阵验证（用 ./gradlew dialectExternalVerify 跑）",
            !matrixPath.isNullOrBlank(),
        )
        val file = File(matrixPath!!)
        assertTrue(
            "外部实例矩阵文件不存在：$matrixPath（模板见 dev-support/dialect-external/matrix.example.properties）",
            file.isFile,
        )
        val props = Properties().apply { file.reader(Charsets.UTF_8).use { load(it) } }
        val keys = (props.getProperty("instances") ?: "")
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        assertTrue("矩阵未声明任何实例（instances=a,b,...）", keys.isNotEmpty())

        DriverManager.setLoginTimeout(LOGIN_TIMEOUT_SECONDS)
        val summary = MatrixSummary()
        // T-DialectUnavailableLenient（2026-12-06）：建连重试与可达性策略都在这里解析一次，
        // 报告里逐行写明，避免「这轮到底有没有放宽」只能靠猜。
        val retryPolicy = InstanceConnectSupport.resolveRetryPolicy()
        val reachability = InstanceConnectSupport.resolveReachability()
        val globalBudget = InstanceBudgetSupport.resolveBudgetSeconds(null, System.getProperty(InstanceBudgetSupport.TIMEOUT_PROPERTY))
        // 预算说明按声明顺序生成（与 summary 同一口径，便于两处并排核对）
        val budgetNotes = keys.map { key ->
            val budget = InstanceBudgetSupport.resolveBudgetSeconds(
                prop(props, key, "timeoutSeconds"),
                System.getProperty(InstanceBudgetSupport.TIMEOUT_PROPERTY),
            )
            "$key  预算 ${budget.seconds}s（${budget.source}）"
        }

        // T-DialectSweepSpeed（2026-11-06）：实例并发执行。墙钟 ≈ max(单实例) 而不是 Σ，
        // 但**结局清单按 instances 声明下标回填**——顺序对不上时 summary 就不可与上一轮逐行比对。
        val (concurrency, concurrencyNote) = resolveConcurrency(props, keys.size)
        // T-DialectSweepSpeed2（2026-11-07）：实例内再按词并行；口径同上（上限 + 每实例与词数取 min）。
        val (wordWorkers, wordWorkersNote) = resolveWordWorkers(props)
        val outcomes = runPlans(keys.map { planOf(props, it) }, concurrency, retryPolicy)
        keys.indices.forEach { index ->
            summary.record(outcomes[index].first, outcomes[index].second, reachability.requireReachable)
        }

        // 反向验证 3 的钉子：桶内顺序必须是声明顺序。若把记账改成「完成即记账」，这里必红。
        val report = buildString {
            appendLine("# 外部实例方言验证 · ${LocalDateTime.now()}")
            appendLine()
            appendLine("矩阵：${file.absolutePath}")
            appendLine()
            appendLine("实例并发：$concurrencyNote")
            appendLine("词级并行：$wordWorkersNote")
            appendLine("建连重试：${retryPolicy.description}")
            appendLine("真机可达性：${reachability.description}")
            appendLine(
                "不可达口径：重试耗尽后记 `SKIP(不可达)`（summary 保留实例与错误，CI 出 warning 注解）；" +
                    "强制可达用 `-D${InstanceConnectSupport.REQUIRE_REACHABLE_PROPERTY}=true` 或环境变量 " +
                    "`${InstanceConnectSupport.REQUIRE_REACHABLE_ENV}=true`",
            )
            appendLine("实例级预算（超时看门狗）：默认 ${globalBudget.seconds}s（${globalBudget.source}）")
            budgetNotes.forEach { appendLine("- $it") }
            appendLine()
            appendLine("批处理：每个实例明细行带 `batch=on` / `batch=off(<引擎原话>)` / `batch=degraded(<原因>)`")
            appendLine("覆盖口径：每词执行「插件渲染的 SELECT / INSERT(带参) / UPDATE / UPSERT(带参)」；" +
                "字面量 INSERT 是夹具种子（并入批处理，不是渲染验证项），INSERT 渲染由 runTcSuite 覆盖")
            appendLine()
            appendLine(summary.countsLine())
            appendLine()
            appendLine("超时桶说明：$BUCKET_TIMEOUT_NOTE")
            appendLine()
            summary.allLines().forEach { appendLine("- $it") }
        }
        val summaryFile = System.getProperty("mpvs.external.summary")
            ?.let { File(it) }
            ?: File("build/reports/dialectExternalVerify/summary.md")
        summaryFile.parentFile?.mkdirs()
        summaryFile.writeText(report, Charsets.UTF_8)
        println(report)

        // 反向验证 3 的钉子：桶内顺序必须是声明顺序（把记账改成「完成即记账」时这里必红）。
        // 放在写 summary **之后**：顺序断言红了也要留得下当轮工件，否则只剩 JUnit 断言文本可查。
        assertBucketOrder(summary.passed, keys, "PASS")
        assertBucketOrder(summary.skipped, keys, "SKIP")
        assertBucketOrder(summary.timedOut, keys, "TIMEOUT")
        assertBucketOrder(summary.failed, keys, "FAIL")

        assertTrue("外部实例验证失败 ${summary.failed.size} 项：\n" + summary.failed.joinToString("\n"), summary.failed.isEmpty())
        assertTrue(
            "外部实例超时未验证 ${summary.timedOut.size} 项（超时不是通过，也不是跳过；" +
                "确需容忍请在该实例条目写 optional=true）：\n" + summary.timedOut.joinToString("\n"),
            summary.timedOut.isEmpty(),
        )
        assertTrue("矩阵未产生任何 PASS（全部被跳过，读数无证据力）", summary.hasPass)
    }

    /**
     * 矩阵条目 → 执行计划（声明期校验全部在这里完成；**不连库**）。
     *
     * 早退类判红（缺字段 / skipWords 无理由 / 方言名不逐字命中）都产出 [InstancePlan.Reject]，
     * 照样占一个声明下标——顺序与覆盖口径都不因并发而变。
     */
    private fun planOf(props: Properties, key: String): InstancePlan {
        val dialectName = prop(props, key, "dialect")
        val url = prop(props, key, "url")
        val optional = prop(props, key, "optional")?.toBooleanStrictOrNull() ?: false
        val budget = InstanceBudgetSupport.resolveBudgetSeconds(
            prop(props, key, "timeoutSeconds"),
            System.getProperty(InstanceBudgetSupport.TIMEOUT_PROPERTY),
        )
        if (dialectName == null || url == null) {
            return InstancePlan.Reject(key, optional, InstanceResult(key, Outcome.FAIL, "缺少 dialect / url", 0, budget.seconds))
        }
        val user = prop(props, key, "user")
        val password = prop(props, key, "password")
        val multiRowValues = prop(props, key, "multiRowValues")?.toBooleanStrictOrNull() ?: true
        // T-IbatisPanwei：按实例声明保留字扫描的**例外词**（只用于「内核把该词当系统列/伪列」这类
        // 语义冲突，不用于掩盖渲染缺陷）。例外必须带理由，否则等于静默放宽。
        val skipWords = prop(props, key, "skipWords")
            ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
            ?: emptySet()
        val skipReason = prop(props, key, "skipReason")?.trim().orEmpty()
        if (skipWords.isNotEmpty() && skipReason.isEmpty()) {
            return InstancePlan.Reject(
                key,
                optional,
                InstanceResult(
                    key,
                    Outcome.FAIL,
                    "skipWords 非空但未写 skipReason——例外必须可审计（写在矩阵文件里）",
                    0,
                    budget.seconds,
                ),
            )
        }

        val dialect = DialectRegistry.INSTANCE.byName(dialectName)
        if (dialect.name != dialectName) {
            return InstancePlan.Reject(
                key,
                optional,
                InstanceResult(
                    key,
                    Outcome.FAIL,
                    "方言名未逐字命中 DialectRegistry（会静默回退 MySQL，读数无效）" +
                        "——请求 [$dialectName] 实际 [${dialect.name}]",
                    0,
                    budget.seconds,
                ),
            )
        }

        return InstancePlan.Run(
            key = key,
            optional = optional,
            spec = DialectVerifySupport.EngineSpec(
                label = "$key ($dialectName external)",
                jdbcUrlTemplate = url,
                dialect = dialect,
                upsertMode = DialectVerifySupport.upsertModeOf(dialect),
                multiRowValues = multiRowValues,
            ),
            url = url,
            user = user,
            password = password,
            budgetSeconds = budget.seconds,
            skipWords = skipWords,
            wordWorkers = resolveWordWorkers(props).first,
        )
    }

    /**
     * 按实例并发执行，返回**声明顺序**的 (结局, optional) 清单。
     *
     * 并发度 = `min(上限, 实例数)`；上限取 `-Dmpvs.external.maxConcurrency` → 矩阵全局 `maxConcurrency`
     * → 默认 4。本池只负责「同时开跑」：每实例的预算看门狗仍由 [InstanceBudgetSupport.runWithBudget]
     * 自带的独立 daemon 线程负责，所以「到点判 TIMEOUT、坏实例不影响别的实例」语义一字不变。
     */
    private fun runPlans(
        plans: List<InstancePlan>,
        concurrency: Int,
        retryPolicy: InstanceConnectSupport.RetryPolicy,
    ): List<Pair<InstanceResult, Boolean>> {
        val results = arrayOfNulls<Pair<InstanceResult, Boolean>>(plans.size)
        val pool = Executors.newFixedThreadPool(concurrency) { runnable ->
            Thread(runnable, RUNNER_THREAD_PREFIX + runnerSeq.incrementAndGet()).apply { isDaemon = true }
        }
        try {
            val futures = plans.mapIndexed { index, plan ->
                index to pool.submit(Callable { executePlan(plan, retryPolicy) })
            }
            futures.forEach { (index, future) ->
                val plan = plans[index]
                results[index] = try {
                    future.get()
                } catch (e: Exception) {
                    // 池化层自己出问题（executePlan 已全捕获，理论上到不了）：按 FAIL 记账，别让整轮没有读数
                    InstanceResult(plan.key, Outcome.FAIL, "并发工作线程异常：${e.message}", 0, 0) to plan.optional
                }
            }
        } finally {
            pool.shutdownNow()
        }
        return results.mapIndexed { index, result ->
            result ?: (InstanceResult(plans[index].key, Outcome.FAIL, "未产出结局", 0, 0) to plans[index].optional)
        }
    }

    private fun executePlan(
        plan: InstancePlan,
        retryPolicy: InstanceConnectSupport.RetryPolicy,
    ): Pair<InstanceResult, Boolean> = when (plan) {
        is InstancePlan.Reject -> plan.result to plan.optional
        is InstancePlan.Run -> runInstance(plan, retryPolicy) to plan.optional
    }

    /** 单实例：连接 → 方言套件 → 保留字扫描（全程受实例级预算看门狗约束）。 */
    private fun runInstance(
        plan: InstancePlan.Run,
        retryPolicy: InstanceConnectSupport.RetryPolicy,
    ): InstanceResult {
        val dialectLabel = plan.spec.dialect.name
        // 句柄先发布再跑套件：看门狗线程靠 volatile 字段（而不是 worker 线程栈）拿到连接与正在执行的语句。
        val handle = InstanceJdbcHandle()
        return InstanceBudgetSupport.runWithBudget(
            key = plan.key,
            budgetSeconds = plan.budgetSeconds,
            cleanupSteps = listOf(
                "statement.cancel" to { handle.cancelCurrentStatement() },
                "connection.close" to { handle.closeConnection() },
            ),
        ) {
            // 批处理探测结论随明细进 summary：省了多少往返必须能取证（off 时带引擎原话）
            val notes = mutableListOf<String>()
            // 建连重试：只有建连失败会重试；耗尽后抛 InstanceUnavailableException，由
            // InstanceBudgetSupport 记 UNAVAILABLE（默认 SKIP(不可达)，严格开关下 FAIL）。
            val raw = InstanceConnectSupport.connectWithRetry(
                plan.url,
                plan.user,
                plan.password,
                retryPolicy,
            )
            val conn = handle.publish(raw)
            conn.use { c ->
                DialectVerifySupport.runTcSuite(c, plan.spec)
                val words = plan.spec.dialect.reservedWords
                val unknownSkips = plan.skipWords - words
                assertTrue(
                    "${plan.key}（$dialectLabel）skipWords 里的 $unknownSkips 不在该方言保留字表中" +
                        "（拼写错误或方言名不对）",
                    unknownSkips.isEmpty(),
                )
                val swept = words - plan.skipWords
                assertTrue(
                    "${plan.key}（$dialectLabel）保留字清单仅 ${swept.size} 个词（扣除 skipWords）" +
                        "——空扫即空绿，不能当证据",
                    swept.size >= MIN_RESERVED_WORDS,
                )
                // 词级并行：每 worker 一条独立连接（同一实例、同一 URL）；都经句柄发布，
                // 让超时处置（cancel → close）覆盖到并行连接，而不是只认套件那条。
                val sweepFailures = DialectVerifySupport.sweepReservedWords(
                    c,
                    plan.spec,
                    swept,
                    notes,
                    plan.wordWorkers,
                ) {
                    val workerRaw = InstanceConnectSupport.connectWithRetry(
                        plan.url,
                        plan.user,
                        plan.password,
                        retryPolicy,
                    )
                    handle.publish(workerRaw)
                }
                assertTrue(
                    "${plan.key}（$dialectLabel）保留字扫描失败 ${sweepFailures.size}/${swept.size} 个词:\n" +
                        sweepFailures.joinToString("\n"),
                    sweepFailures.isEmpty(),
                )
            }
            "$dialectLabel  words=${plan.spec.dialect.reservedWords.size}" +
                (if (plan.skipWords.isEmpty()) "" else "  skip=${plan.skipWords.size}(${plan.skipWords.joinToString(",")})") +
                (if (notes.isEmpty()) "" else "  " + notes.joinToString(" "))
        }
    }

    /** 并发度解析：上限 = 系统属性 → 矩阵全局 `maxConcurrency` → 默认 4；再与实例数取 min。 */
    private fun resolveConcurrency(props: Properties, instanceCount: Int): Pair<Int, String> {
        val bySystem = System.getProperty(MAX_CONCURRENCY_PROPERTY)?.trim()?.toIntOrNull()?.takeIf { it > 0 }
        val byMatrix = props.getProperty("maxConcurrency")?.trim()?.toIntOrNull()?.takeIf { it > 0 }
        val configured = bySystem ?: byMatrix ?: DEFAULT_MAX_CONCURRENCY
        val source = when {
            bySystem != null -> "系统属性 -D$MAX_CONCURRENCY_PROPERTY"
            byMatrix != null -> "矩阵全局 maxConcurrency"
            else -> "默认"
        }
        val effective = minOf(configured, maxOf(1, instanceCount))
        return effective to "$source=$configured；实例 $instanceCount 个 → 并发度 min(上限, 实例数) = $effective"
    }

    /**
     * 词级并行度解析（T-DialectSweepSpeed2）：上限 = 系统属性 `-Dmpvs.external.wordWorkers` → 矩阵全局
     * `wordWorkers` → 默认 [DialectVerifySupport.DEFAULT_WORD_WORKERS]。
     *
     * 返回的是**上限**，每实例再与自己的词数取 min（见 `DialectVerifySupport.sweepReservedWords`）——
     * 词数少于上限时不空转线程。置 1 即关闭词级并行（反向验证口径）。
     */
    private fun resolveWordWorkers(props: Properties): Pair<Int, String> {
        val bySystem = System.getProperty(WORD_WORKERS_PROPERTY)?.trim()?.toIntOrNull()?.takeIf { it > 0 }
        val byMatrix = props.getProperty("wordWorkers")?.trim()?.toIntOrNull()?.takeIf { it > 0 }
        val configured = bySystem ?: byMatrix ?: DialectVerifySupport.DEFAULT_WORD_WORKERS
        val source = when {
            bySystem != null -> "系统属性 -D$WORD_WORKERS_PROPERTY"
            byMatrix != null -> "矩阵全局 wordWorkers"
            else -> "默认"
        }
        return configured to "$source=$configured（每实例取 min(该值, 词数)；1 = 关闭）"
    }

    /**
     * 桶内顺序断言：明细必须按矩阵 `instances` 的声明顺序，而不是完成顺序。
     *
     * 行格式 `<桶名>  <key>  <明细>`，取第二段即 key；顺序要求「在声明里的下标单调不减」。
     * 串行跑时完成顺序恰等于声明顺序，所以这条断言在并发下才有牙齿（反向验证 3 用它）。
     */
    private fun assertBucketOrder(bucket: List<String>, keys: List<String>, bucketName: String) {
        if (bucket.isEmpty()) return
        val order = bucket.map { line -> keys.indexOf(line.split("  ").getOrElse(1) { line }) }
        assertTrue(
            "$bucketName 桶的输出顺序必须按矩阵 instances 声明顺序（不按完成顺序）：\n" +
                "实际：$bucket\n声明：$keys",
            order.none { it < 0 } && order == order.sorted(),
        )
    }

    private fun prop(props: Properties, key: String, name: String): String? =
        props.getProperty("$key.$name")?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * 当前实例的 JDBC 句柄（供**看门狗线程**在超时后按序处置）。
     *
     * 为什么需要代理：[DialectVerifySupport] 里的语句都是 `createStatement()`/`prepareStatement()` 即取即用、
     * `use {}` 里就地释放，句柄不外传——真挂起时那条语句只存在于 worker 线程的栈上，看门狗拿不到它，
     * `statement.cancel()` 这一步就无从下手。这里用动态代理截获连接工厂方法的返回值，把「正在执行的那条
     * 语句」记进 volatile 字段，让处置顺序（cancel → close → interrupt）中的第一步真正可达。
     *
     * 代理构建失败（驱动实现类带非公开接口等）时静默回退成原对象：宁可丢掉 cancel 这一步，也不能因为
     * 装了个看门狗就把真机读数弄坏。
     */
    private class InstanceJdbcHandle {
        /** 已发布的连接（T-DialectSweepSpeed2：词级并行后不止一条，故用并发列表）。 */
        private val connections = CopyOnWriteArrayList<Connection>()

        /** 在途语句（每 worker 一条，可能同时有多条）。 */
        private val activeStatements = CopyOnWriteArrayList<Statement>()

        /** 发布连接（另一线程可读）并返回给套件使用的代理连接。 */
        fun publish(raw: Connection): Connection {
            connections += raw
            return try {
                val interfaces = publicInterfacesOf(raw.javaClass)
                Proxy.newProxyInstance(InstanceJdbcHandle::class.java.classLoader, interfaces) { _, method, args ->
                    val result = invoke(raw, method, args)
                    if (result is Statement) track(result) else result
                } as Connection
            } catch (_: Throwable) {
                raw
            }
        }

        /**
         * 处置第 1 步：取消正在执行的语句（可能有多条：词级并行下每 worker 一条）。
         *
         * 超时点没有在执行的语句时**显式抛错**而不是静默成功——报告里的 `statement.cancel✗(…)` 与
         * `statement.cancel✓` 因此能区分「这一步真的做了」与「这一步没有对象可做」，
         * 免得把无操作读成「cancel 已经试过且有效」。
         */
        fun cancelCurrentStatement() {
            val snapshot = activeStatements.toList()
            if (snapshot.isEmpty()) {
                throw IllegalStateException("超时点无正在执行的语句（超时落在语句间隙）")
            }
            var cancelled = 0
            var firstError: Throwable? = null
            snapshot.forEach { statement ->
                try {
                    statement.cancel()
                    cancelled++
                } catch (t: Throwable) {
                    if (firstError == null) firstError = t
                }
            }
            if (cancelled == 0) throw firstError ?: IllegalStateException("所有在途语句取消失败")
        }

        /**
         * 处置第 2 步：关闭连接（pg 族关 socket 让阻塞读抛错返回；也是本层的主力手段）。
         *
         * 超时点尚未建立连接（例如挂在登录握手里）时显式抛错，理由同 [cancelCurrentStatement]。
         */
        fun closeConnection() {
            val snapshot = connections.toList()
            if (snapshot.isEmpty()) {
                throw IllegalStateException("超时点尚未建立连接（挂在登录握手里，由 loginTimeout 兜）")
            }
            var closed = 0
            var firstError: Throwable? = null
            snapshot.forEach { connection ->
                try {
                    connection.close()
                    closed++
                } catch (t: Throwable) {
                    if (firstError == null) firstError = t
                }
            }
            if (closed == 0) throw firstError ?: IllegalStateException("所有连接关闭失败")
        }

        private fun track(statement: Statement): Statement {
            activeStatements += statement
            return try {
                val interfaces = publicInterfacesOf(statement.javaClass)
                Proxy.newProxyInstance(InstanceJdbcHandle::class.java.classLoader, interfaces) { _, method, args ->
                    if (method.name == "close" && args.isNullOrEmpty()) {
                        activeStatements.remove(statement)
                    }
                    invoke(statement, method, args)
                } as Statement
            } catch (_: Throwable) {
                statement
            }
        }

        private fun invoke(target: Any, method: Method, args: Array<Any?>?): Any? =
            try {
                method.invoke(target, *(args ?: emptyArray()))
            } catch (e: InvocationTargetException) {
                throw e.targetException
            }

        /** JDBC 面向调用方的接口面（含父类声明的接口）；非公开接口会让 Proxy 直接拒绝，先滤掉。 */
        private fun publicInterfacesOf(type: Class<*>): Array<Class<*>> {
            val found = LinkedHashSet<Class<*>>()
            var current: Class<*>? = type
            while (current != null && current != Any::class.java) {
                current.interfaces.filterTo(found) { Modifier.isPublic(it.modifiers) }
                current = current.superclass
            }
            found += Connection::class.java
            found += Statement::class.java
            return found.toTypedArray()
        }
    }
}
