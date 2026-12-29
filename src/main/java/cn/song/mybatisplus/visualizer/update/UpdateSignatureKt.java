package cn.song.mybatisplus.visualizer.update;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 更新包 Ed25519 签名校验（SEC-10，来源真实性层）。
 *
 * <p>master 侧为顶层声明集合（{@code UpdateSignature.kt}：sealed 结论 + 顶层常量 + 顶层 verify 函数），
 * Java 侧按 k2j 惯例落 {@code UpdateSignatureKt} 门面类，{@link SigCheck} 嵌套其中。</p>
 */
public final class UpdateSignatureKt {

    private UpdateSignatureKt() {
    }

    /**
     * 更新包 Ed25519 签名校验结论（SEC-10）。与 {@code PluginUpdateRunner.DigestCheck} 同形态：
     * 区分「未声明 / 一致 / 不一致 / 不可算（含 IO 失败）/ 内置公钥坏」五态，编排层据此放行或拒装。
     *
     * <p>SEC-04 的 sha256 只证明「下载内容 = 清单声明的摘要」，攻击者能同时改包与清单里的 sha256 时
     * 它一样被伪造通过；{@link Ok} 走的是<b>来源真实性</b>——签名只能用只有发布方持有的私钥产生，插件内置
     * 公钥验签，伪造包因无私钥而拿不出可验签的签名。</p>
     */
    public sealed interface SigCheck {

        /** 声明了签名且用内置公钥验签一致。 */
        record Ok() implements SigCheck {
            /** 单例（Kotlin {@code data object Ok}）。 */
            public static final Ok INSTANCE = new Ok();
        }

        /** 清单未声明签名（空白/缺失）——跳过校验并 WARN 放行，兼容旧清单与无自签的市场包。 */
        record Missing() implements SigCheck {
            /** 单例（Kotlin {@code data object Missing}）。 */
            public static final Missing INSTANCE = new Missing();
        }

        /**
         * 声明了签名但与包内容对不上——拒装（{@link #detail} 供日志对账，可为 null）。
         *
         * @param detail 验签失败的补充细节；null = 无细节
         */
        record Mismatch(@Nullable String detail) implements SigCheck {
        }

        /**
         * 声明了签名但校验过程无法完成（Base64 坏 / 读文件 IO 失败等）——拒装，宁可误拒不可漏放。
         *
         * @param reason 无法完成校验的原因
         */
        record Unavailable(@NotNull String reason) implements SigCheck {
        }

        /**
         * 内置公钥本身无法解析成 Ed25519 PublicKey（构建期配错公钥）——拒装并留痕。
         *
         * @param reason 公钥解析失败的原因
         */
        record InvalidKey(@NotNull String reason) implements SigCheck {
        }
    }

    /**
     * 内置发布公钥：Ed25519 公钥的 X.509 SubjectPublicKeyInfo DER 经 Base64 编码的单行字符串。
     * 对应私钥<b>绝不入仓</b>（存 GitHub Actions secret {@code UPDATE_SIGNING_KEY} + {@code .local/} 备份），
     * 发布时由 CI 用私钥对最终 zip 做 detached 签名，值填入 {@code update/update.json} 的
     * {@code signature} 字段。
     */
    public static final String PUBLIC_KEY_BASE64 = "MCowBQYDK2VwAyEA27lalW+VJAyp7MTKtlXiNtUmcuwdeV/BnjO24Y1N2rw=";

    /**
     * 校验 {@code file}（下载完成的更新包 zip）对 {@code signatureBase64}（清单声明的 detached Ed25519 签名，
     * Base64）是否由内置公钥对应私钥签发（SEC-10）。
     *
     * @param signatureBase64 清单声明值；null/空白 = 未声明（{@link SigCheck.Missing}，放行）。
     */
    @NotNull
    public static SigCheck verify(@NotNull Path file, @Nullable String signatureBase64) {
        return verify(file, signatureBase64, PUBLIC_KEY_BASE64);
    }

    /**
     * {@link #verify} 的可注入公钥重载（测试用临时密钥对；生产走默认 {@link #PUBLIC_KEY_BASE64}）。
     *
     * <p>生产逻辑不因测试放松：临时公钥只是替换「内置公钥」这一输入，验签分支与拒绝口径完全一致。</p>
     */
    @NotNull
    public static SigCheck verify(@NotNull Path file, @Nullable String signatureBase64, @NotNull String publicKeyBase64) {
        if (signatureBase64 == null) return SigCheck.Missing.INSTANCE;
        String sigText = signatureBase64.trim();
        if (sigText.isEmpty()) return SigCheck.Missing.INSTANCE;
        byte[] signatureBytes;
        try {
            signatureBytes = Base64.getDecoder().decode(sigText);
        } catch (Exception error) {
            return new SigCheck.Unavailable(error.getMessage() != null ? error.getMessage() : error.toString());
        }
        PublicKey publicKey;
        try {
            byte[] keyBytes = Base64.getDecoder().decode(publicKeyBase64.trim());
            publicKey = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(keyBytes));
        } catch (Exception e) {
            return new SigCheck.InvalidKey(e.getMessage() != null ? e.getMessage() : e.toString());
        }
        try {
            byte[] content = Files.readAllBytes(file);
            Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(publicKey);
            verifier.update(content);
            if (verifier.verify(signatureBytes)) return SigCheck.Ok.INSTANCE;
            return new SigCheck.Mismatch(null);
        } catch (Exception e) {
            return new SigCheck.Unavailable(e.getMessage() != null ? e.getMessage() : e.toString());
        }
    }
}
