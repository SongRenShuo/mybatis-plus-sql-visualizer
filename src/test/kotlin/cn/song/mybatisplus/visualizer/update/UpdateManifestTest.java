package cn.song.mybatisplus.visualizer.update;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import org.junit.Test;

/**
 * 更新清单解析单测（T-M28-01）：Gson 解析 + 必填字段校验 + 非法降级，纯 JUnit。
 */
public class UpdateManifestTest {

    @Test
    public void parseFullValid() throws Exception {
        UpdateManifest m = UpdateManifest.parseManifest("""
                {
                  "version": "2026.8.15",
                  "downloadUrl": "https://gitee.com/songrenshuo/mybatis-plus-sql-visualizer/releases/download/v2026.8.15/mybatis-plus-sql-visualizer-2026.8.15.zip",
                  "changeNotes": "line1\\nline2",
                  "publishDate": "2026-08-15",
                  "sinceBuild": "243",
                  "sha256": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
                }
                """.stripTrailing());
        assertEquals("2026.8.15", m.version());
        assertEquals("https://gitee.com/songrenshuo/mybatis-plus-sql-visualizer/releases/download/v2026.8.15/mybatis-plus-sql-visualizer-2026.8.15.zip", m.downloadUrl());
        assertEquals("line1\nline2", m.changeNotes());
        assertEquals("2026-08-15", m.publishDate());
        assertEquals("243", m.sinceBuild());
        assertEquals("b".repeat(64), m.sha256());
    }

    @Test
    public void parseMinimal() throws Exception {
        UpdateManifest m = UpdateManifest.parseManifest("{\"version\":\"2026.8.14\",\"downloadUrl\":\"https://x/y.zip\"}");
        assertEquals("2026.8.14", m.version());
        assertEquals("https://x/y.zip", m.downloadUrl());
        assertNull(m.changeNotes());
        assertNull(m.publishDate());
        assertNull(m.sinceBuild());
        assertNull("旧清单无 sha256 字段必须解析为 null（SEC-04 跳过校验面）", m.sha256());
    }

    @Test
    public void parseSha256Field() throws Exception {
        // SEC-04：sha256 为可选字段，64 位 hex 原样透传；格式校验不在解析层（安装期比对兜底）
        String sha = "a".repeat(64);
        UpdateManifest m = UpdateManifest.parseManifest(
                "{\"version\":\"2026.8.14\",\"downloadUrl\":\"https://x/y.zip\",\"sha256\":\"" + sha + "\"}");
        assertEquals(sha, m.sha256());

        // 空白视为未声明
        UpdateManifest blank = UpdateManifest.parseManifest(
                "{\"version\":\"2026.8.14\",\"downloadUrl\":\"https://x/y.zip\",\"sha256\":\"   \"}");
        assertNull(blank.sha256());
    }

    @Test
    public void parseSignatureField() throws Exception {
        // SEC-10：signature 为可选字段，Base64 原样透传；格式不在解析层校验（安装期验签兜底）
        String sig = "MEUCIQD" + "A".repeat(83);
        UpdateManifest m = UpdateManifest.parseManifest(
                "{\"version\":\"2026.8.14\",\"downloadUrl\":\"https://x/y.zip\",\"signature\":\"" + sig + "\"}");
        assertEquals(sig, m.signature());

        // 空白视为未声明
        UpdateManifest blank = UpdateManifest.parseManifest(
                "{\"version\":\"2026.8.14\",\"downloadUrl\":\"https://x/y.zip\",\"signature\":\"   \"}");
        assertNull(blank.signature());
    }

    @Test
    public void parseLegacyManifestWithoutSourceFallsBackToGitee() throws Exception {
        // T-更新通知通道文案：旧清单 JSON 无 source 字段（现网 update/update.json 就是这个形态），
        // 解析必须回落 GITEE——既不破坏 Gson 反序列化，也不让老清单被误标成市场包
        UpdateManifest m = UpdateManifest.parseManifest(
                "{\"version\":\"2026.12.12\",\"downloadUrl\":\"https://gitee.com/x/y.zip\"}");
        assertEquals(ManifestSource.GITEE, m.source());
        // parseManifest 只服务 Gitee/预览清单：显式传了 source 字段也不改判（市场载荷只出自 toManifest）
        UpdateManifest withField = UpdateManifest.parseManifest(
                "{\"version\":\"2026.12.12\",\"downloadUrl\":\"https://x/y.zip\",\"source\":\"MARKETPLACE\"}");
        assertEquals("parseManifest 不读清单里的 source 字段", ManifestSource.GITEE, withField.source());
    }

    @Test
    public void missingRequiredFieldsIsNull() throws Exception {
        assertNull(UpdateManifest.parseManifest("{\"downloadUrl\":\"https://x/y.zip\"}"));
        assertNull(UpdateManifest.parseManifest("{\"version\":\"2026.8.14\"}"));
        assertNull(UpdateManifest.parseManifest("{\"version\":\"\",\"downloadUrl\":\"https://x/y.zip\"}"));
        assertNull(UpdateManifest.parseManifest("{\"version\":\"2026.8.14\",\"downloadUrl\":\"  \"}"));
    }

    @Test
    public void malformedJsonIsNull() throws Exception {
        assertNull(UpdateManifest.parseManifest(""));
        assertNull(UpdateManifest.parseManifest("not json"));
        assertNull(UpdateManifest.parseManifest("{\"version\": 123}"));
    }

    @Test
    public void blankOptionalFieldsBecomeNull() throws Exception {
        UpdateManifest m = UpdateManifest.parseManifest(
                "{\"version\":\"2026.8.14\",\"downloadUrl\":\"https://x/y.zip\",\"changeNotes\":\"  \",\"sinceBuild\":\"\"}");
        assertNull(m.changeNotes());
        assertNull(m.sinceBuild());
    }

    @Test
    public void sinceBuildWarn() throws Exception {
        UpdateManifest m = UpdateManifest.parseManifest("{\"version\":\"2026.8.14\",\"downloadUrl\":\"https://x/y.zip\",\"sinceBuild\":\"243\"}");
        assertEquals(false, m.warnsIncompatible(243));
        assertEquals(false, m.warnsIncompatible(244));
        assertEquals(true, m.warnsIncompatible(242));
        assertEquals(false, m.warnsIncompatible(null));
        assertEquals(false, UpdateManifest.parseManifest("{\"version\":\"1\",\"downloadUrl\":\"u\"}").warnsIncompatible(100));
    }
}
