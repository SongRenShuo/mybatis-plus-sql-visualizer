package cn.song.mybatisplus.visualizer.update;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.Type;
import java.util.Map;

/**
 * 更新清单（M28）：托管于发布仓库固定路径 `update/update.json`（Gitee raw URL，与仓库同源），
 * 发布时由 Gradle 任务 `writeUpdateManifest` 生成骨架、人工补 changeNotes（见 build.gradle.kts）。
 *
 * 字段约定：`version`/`downloadUrl` 必填（缺失即整份清单无效）；`changeNotes`/`publishDate`/
 * `sinceBuild` 可选（sinceBuild 高于当前 IDE 构建时仅提示不阻塞下载）；`source` 可选
 * （旧清单 JSON 缺省回落 {@link ManifestSource#GITEE}，市场胜出的载荷由 toManifest 显式置
 * {@link ManifestSource#MARKETPLACE}——见 {@link ManifestSource} 类文档）；`sha256` 可选（SEC-04，
 * 更新包 zip 的 64 位小写 hex 摘要——下载完成后由 {@code PluginUpdateRunner.verifySha256} 比对，
 * 不匹配即拒装；<b>缺失时跳过校验并 WARN 留痕</b>，兼容旧清单与市场包，摘要值大小写在比对时
 * 不敏感但发布口径恒为小写）。
 *
 * 解析集中在 {@link #parseManifest}（Gson，平台捆绑库），失败返回 null——调用方降级处理。
 *
 * @param version      新版插件版本号（`YYYY.M.D`，与清单自身语义一致）。
 * @param downloadUrl  新版插件包下载地址（Gitee Release 附件或 Marketplace 包，HTTPS）。
 * @param changeNotes  变更日志（纯文本，`\n` 多行）；null = 未提供。
 * @param publishDate  发布日期（`YYYY-MM-DD`）；null = 未提供。
 * @param sinceBuild   最低 IDE 构建号（如 `253`）；null = 未声明。
 * @param source       来源通道（通知/设置页「通道」后缀分流用）；缺省 GITEE，旧调用点与旧清单都不受影响。
 * @param sha256       更新包 zip 的 SHA-256 摘要（64 位小写 hex，SEC-04）；null = 清单未声明（跳过校验并 WARN）。
 * @param signature    更新包 zip 全体字节的 detached Ed25519 签名的 Base64（SEC-10，来源真实性层）；
 *                     null = 清单未声明——缺失走 WARN 放行（兼容旧清单/无自签的市场包），声明了却验签不符则拒装。
 */
public record UpdateManifest(
    String version,
    String downloadUrl,
    String changeNotes,
    String publishDate,
    String sinceBuild,
    ManifestSource source,
    String sha256,
    String signature
) {

    /** Kotlin 默认参数的显式重载：source 缺省 GITEE、sha256/signature 缺省 null。 */
    public UpdateManifest(String version, String downloadUrl, String changeNotes, String publishDate, String sinceBuild) {
        this(version, downloadUrl, changeNotes, publishDate, sinceBuild, ManifestSource.GITEE, null, null);
    }

    /** Kotlin 默认参数的显式重载：sha256/signature 缺省 null。 */
    public UpdateManifest(String version, String downloadUrl, String changeNotes, String publishDate, String sinceBuild,
                          ManifestSource source) {
        this(version, downloadUrl, changeNotes, publishDate, sinceBuild, source, null, null);
    }

    /** Kotlin 默认参数的显式重载：signature 缺省 null。 */
    public UpdateManifest(String version, String downloadUrl, String changeNotes, String publishDate, String sinceBuild,
                          ManifestSource source, String sha256) {
        this(version, downloadUrl, changeNotes, publishDate, sinceBuild, source, sha256, null);
    }

    /** sinceBuild 是否已声明且高于给定 IDE 构建号（不兼容提示用）。 */
    public boolean warnsIncompatible(Integer currentBuildMajor) {
        if (sinceBuild == null || currentBuildMajor == null) return false;
        Integer required = toIntOrNull(sinceBuild.trim());
        if (required == null) return false;
        return required > currentBuildMajor;
    }

    /**
     * 解析清单 JSON 文本；非法 JSON / 缺必填字段 / 类型不符 → null（调用方降级）。
     * 纯函数（内部可见，单测直接覆盖）。
     */
    public static UpdateManifest parseManifest(String json) {
        try {
            Type type = new TypeToken<Map<String, String>>() {}.getType();
            Map<String, String> map = new Gson().fromJson(json, type);
            if (map == null) return null;
            String version = map.get("version");
            if (version == null || version.isBlank()) return null;
            String downloadUrl = map.get("downloadUrl");
            if (downloadUrl == null || downloadUrl.isBlank()) return null;
            String changeNotesRaw = map.get("changeNotes");
            String publishDateRaw = map.get("publishDate");
            String sinceBuildRaw = map.get("sinceBuild");
            // 来源恒 GITEE：parseManifest 只服务 Gitee/预览清单（update/update.json），市场载荷
            // 由 toManifest 另行构造；旧清单无 source 字段也不受影响（显式传入而非依赖缺省）
            ManifestSource source = ManifestSource.GITEE;
            // sha256（SEC-04）：可选字段，空白视为未声明；格式（64 位 hex）不在解析期强校验——
            // 声明格式坏 = 安装期比对必不匹配而拒装，同属「拒装」结局，解析层不重复设卡
            String sha256Raw = map.get("sha256");
            // signature（SEC-10）：可选字段，空白视为未声明；Base64 合法性不在解析期校验——
            // 解不开 = 安装期验签 Unavailable 拒装，解析层不重复设卡
            String signatureRaw = map.get("signature");
            return new UpdateManifest(
                version,
                downloadUrl,
                (changeNotesRaw != null && !changeNotesRaw.isBlank()) ? changeNotesRaw : null,
                (publishDateRaw != null && !publishDateRaw.isBlank()) ? publishDateRaw : null,
                (sinceBuildRaw != null && !sinceBuildRaw.isBlank()) ? sinceBuildRaw : null,
                source,
                (sha256Raw != null && !sha256Raw.isBlank()) ? sha256Raw : null,
                (signatureRaw != null && !signatureRaw.isBlank()) ? signatureRaw : null
            );
        } catch (Exception e) {
            return null;
        }
    }

    /** Kotlin `String.toIntOrNull` 等价：无法解析时返回 null。 */
    private static Integer toIntOrNull(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
