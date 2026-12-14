import org.jetbrains.intellij.platform.gradle.extensions.intellijPlatform

rootProject.name = "mybatis-plus-sql-visualizer"

// 子项目统一收拢于 sub-projects/（目录约定：后续每个独立子项目一个同名目录）。
// 采用组合构建（include + projectDir 重定向）而非 Cool Request 式完全独立构建——
// 保住「buildPlugin 自动构建并内嵌 agent jar」的任务依赖链与增量检查。
//
// M56 T-M56-01：agent 字节码增强子项目（Java 8 字节码 fat jar，ASM shade relocate 自包含）。
// 产物 mps-sql-agent.jar 经根项目 embedAgentJar 任务拷入主插件资源 resources/agent/，
// 运行时解压落盘后经 attach loadAgent 挂载——不进插件 classloader，避免污染插件依赖面。
include(":sql-visualizer-agent")
project(":sql-visualizer-agent").projectDir = file("sub-projects/sql-visualizer-agent")

// T-SyncK2JMaster181（2026-11-26）：纯逻辑引擎导出模块（master `:engine-jar` 的 **Java 投影口径**）——
// 把 model / sql / xml / reverse / generator / psource / util / log / execute 中零平台渗透的部分
// 经 prepareEngineSources 机械投影成不含 IntelliJ 类型的 mpsv-engine jar，供非 IntelliJ 宿主
// （OpenIDEA / Rust 侧）经 JSON 门面 mpsv.engine.EngineApi 消费。
//
// 与 master 的口径差（移植核心）：master 从 `src/main/kotlin` 按 `.kt` 裁剪；k2j 生产树是
// 100% Java（`src/main/kotlin` 恒空），故源根改 `src/main/java` + `.java`，门面手写 Java。
// 零平台渗透守卫 verifyNoPlatformImports 与实现语言无关，原样保留。

include(":engine-jar")
project(":engine-jar").projectDir = file("sub-projects/engine-jar")

// T-TestPerf2（2026-09-15）：build cache 关闭改落 settings 层。gradle.properties 的
// org.gradle.caching=false 会被用户级 ~/.gradle/gradle.properties 的 caching=true 按 Gradle
// 属性优先级（GRADLE_USER_HOME > 项目根）覆盖而空转——实证：冷启动分片构建出现
// 「5 from cache」，且 daemon 实际按用户级 jvmargs（MaxMetaspaceSize=256m）运行；
// 即 T-TestPerf-01 的「关闭」自落地起在本机从未真正生效。此块优先级高于属性文件，
// 才把历史三次成片 NoSuchMethodError 假失败的根源（复用陈旧 compileTestKotlin 产物）真正关死。
buildCache {
    local {
        isEnabled = false
    }
}

pluginManagement {
    // T-MirrorAccel（2026-12-11）：插件 marker 走阿里云 gradle-plugin 仓（本机实测 IPGP 2.18.1
    // marker 0.095s/200），gradlePluginPortal 保留兜底——mirror 缺 marker 时能回源。
    repositories {
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        gradlePluginPortal()
    }
    plugins {
        id("org.jetbrains.kotlin.jvm") version "2.3.20"
        id("org.jetbrains.changelog") version "2.5.0"
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
    // ⚠️ 升级本行 IPGP 版本时，必须同步 dev-support/verifier-cli-version.txt（当前 1.411）：
    // CI 的 verify / marketplace 六条腿按该文件里的版本从 Maven Central 取 verifier-cli，
    // 不同步就会**静默用旧版 verifier 跑判定**（不报错、门禁照绿）。步骤见
    // docs/发行说明/T-ReleaseChecklist-发行检查清单.md 的 RC-P2c；改完跑
    // VerifierCliVersionGuardTest 确认（本机缓存有 jar 时生效，CI 上会 skip）。
    id("org.jetbrains.intellij.platform.settings") version "2.18.1"
}

dependencyResolutionManagement {
    // Configure all projects' repositories
    repositories {
        // T-MirrorAccel（2026-12-11）：华为仓置顶——实测它同时镜像了 Central 依赖和 JetBrains
        // 平台包（ideaIU 2024.3.7.1 pom 0.126s/200），且是本机唯一直连可达的快源（128MB 抽样
        // 15.2MB/s，对比当前代理链路 1.94MB/s）。原顺序里它在第三位，JetBrains 坐标要先经
        // 阿里云/腾讯云轮询，首次 runIde 因此 36 分钟才拉完并卡在 kotlin-compiler jar 的 TLS 握手。
        // 保留 mavenCentral() 兜底，坐标版本不变。
        maven("https://repo.huaweicloud.com/repository/maven/")
        // P-立项-05：阿里云公共镜像（Central 全量镜像），代理失效时解析新增测试依赖（H2 等）。
        maven("https://maven.aliyun.com/repository/public")
        // 2026-12-03：CI 实测 Central 对部分 runner IP 返 429，补腾讯备胎；本机实测腾讯对
        // JetBrains 坐标延迟 5s（见下华为 0.126s），故降到华为之后，不再首轮轮询。
        maven("https://mirrors.cloud.tencent.com/nexus/repository/maven-public/")

        mavenCentral()

        // IntelliJ Platform Gradle Plugin Repositories Extension - read more: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-repositories-extension.html
        intellijPlatform {
            defaultRepositories()
        }
    }
}
