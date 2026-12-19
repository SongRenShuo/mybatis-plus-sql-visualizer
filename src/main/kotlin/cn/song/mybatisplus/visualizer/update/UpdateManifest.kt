package cn.song.mybatisplus.visualizer.update

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * 更新清单的来源通道（T-更新通知通道文案）：同一份 [UpdateManifest] 由两条路径产出——
 * Gitee 清单（[parseManifest]，`update/update.json`）恒为 [GITEE]；市场探测胜出时
 * [MarketplaceUpdateProbe.Release.toManifest] 置 [MARKETPLACE]。通知与设置页的「通道」
 * 文案据此分流，不再把市场包误标成 Gitee 通道（2026-12-15 真机截图实证）。
 */
enum class ManifestSource { GITEE, MARKETPLACE }

/**
 * 更新清单（M28）：托管于发布仓库固定路径 `update/update.json`（Gitee raw URL，与仓库同源），
 * 发布时由 Gradle 任务 `writeUpdateManifest` 生成骨架、人工补 changeNotes（见 build.gradle.kts）。
 *
 * 字段约定：`version`/`downloadUrl` 必填（缺失即整份清单无效）；`changeNotes`/`publishDate`/
 * `sinceBuild` 可选（sinceBuild 高于当前 IDE 构建时仅提示不阻塞下载）；`source` 可选
 * （旧清单 JSON 缺省回落 [ManifestSource.GITEE]，市场胜出的载荷由 toManifest 显式置
 * [ManifestSource.MARKETPLACE]——见 [ManifestSource] 类 KDoc）；`sha256` 可选（SEC-04，
 * 更新包 zip 的 64 位小写 hex 摘要——下载完成后由 [PluginUpdateRunner.verifySha256] 比对，
 * 不匹配即拒装；**缺失时跳过校验并 WARN 留痕**，兼容旧清单与市场包，摘要值大小写在比对时
 * 不敏感但发布口径恒为小写）。
 *
 * 解析集中在 [parseManifest]（Gson，平台捆绑库），失败返回 null——调用方降级处理。
 */
data class UpdateManifest(
    /** 新版插件版本号（`YYYY.M.D`，与清单自身语义一致）。 */
    val version: String,
    /** 新版插件包下载地址（Gitee Release 附件或 Marketplace 包，HTTPS）。 */
    val downloadUrl: String,
    /** 变更日志（纯文本，`\n` 多行）；null = 未提供。 */
    val changeNotes: String?,
    /** 发布日期（`YYYY-MM-DD`）；null = 未提供。 */
    val publishDate: String?,
    /** 最低 IDE 构建号（如 `253`）；null = 未声明。 */
    val sinceBuild: String?,
    /** 来源通道（通知/设置页「通道」后缀分流用）；缺省 GITEE，旧调用点与旧清单都不受影响。 */
    val source: ManifestSource = ManifestSource.GITEE,
    /** 更新包 zip 的 SHA-256 摘要（64 位小写 hex，SEC-04）；null = 清单未声明（跳过校验并 WARN）。 */
    val sha256: String? = null,
    /**
     * 更新包 zip 全体字节的 detached Ed25519 签名的 Base64（SEC-10，来源真实性层）；
     * null = 清单未声明——缺失走 WARN 放行（兼容旧清单/无自签的市场包），声明了却验签不符则拒装。
     */
    val signature: String? = null,
) {
    /** sinceBuild 是否已声明且高于给定 IDE 构建号（不兼容提示用）。 */
    fun warnsIncompatible(currentBuildMajor: Int?): Boolean {
        if (sinceBuild == null || currentBuildMajor == null) return false
        val required = sinceBuild.trim().toIntOrNull() ?: return false
        return required > currentBuildMajor
    }
}

/**
 * 解析清单 JSON 文本；非法 JSON / 缺必填字段 / 类型不符 → null（调用方降级）。
 * 纯函数（内部可见，单测直接覆盖）。
 */
internal fun parseManifest(json: String): UpdateManifest? = runCatching {
    val map: Map<String, String>? = Gson().fromJson(json, object : TypeToken<Map<String, String>>() {}.type)
    val version = map?.get("version")?.takeIf { it.isNotBlank() } ?: return null
    val downloadUrl = map["downloadUrl"]?.takeIf { it.isNotBlank() } ?: return null
    UpdateManifest(
        version = version,
        downloadUrl = downloadUrl,
        changeNotes = map["changeNotes"]?.takeIf { it.isNotBlank() },
        publishDate = map["publishDate"]?.takeIf { it.isNotBlank() },
        sinceBuild = map["sinceBuild"]?.takeIf { it.isNotBlank() },
        // 来源恒 GITEE：parseManifest 只服务 Gitee/预览清单（update/update.json），市场载荷
        // 由 toManifest 另行构造；旧清单无 source 字段也不受影响（显式传入而非依赖缺省）
        source = ManifestSource.GITEE,
        // sha256（SEC-04）：可选字段，空白视为未声明；格式（64 位 hex）不在解析期强校验——
        // 声明格式坏 = 安装期比对必不匹配而拒装，同属「拒装」结局，解析层不重复设卡
        sha256 = map["sha256"]?.takeIf { it.isNotBlank() },
        // signature（SEC-10）：可选字段，空白视为未声明；Base64 合法性不在解析期校验——
        // 解不开 = 安装期验签 Unavailable 拒装，解析层不重复设卡
        signature = map["signature"]?.takeIf { it.isNotBlank() },
    )
}.getOrNull()
