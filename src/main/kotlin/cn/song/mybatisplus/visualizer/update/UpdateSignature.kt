package cn.song.mybatisplus.visualizer.update

import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * 更新包 Ed25519 签名校验结论（SEC-10）。与 [PluginUpdateRunner.DigestCheck] 同形态：
 * 区分「未声明 / 一致 / 不一致 / 不可算（含 IO 失败）/ 内置公钥坏」五态，编排层据此放行或拒装。
 *
 * SEC-04 的 sha256 只证明「下载内容 = 清单声明的摘要」，攻击者能同时改包与清单里的 sha256 时
 * 它一样被伪造通过；[Ok] 走的是**来源真实性**——签名只能用只有发布方持有的私钥产生，插件内置
 * 公钥验签，伪造包因无私钥而拿不出可验签的签名。
 */
internal sealed interface SigCheck {
    /** 声明了签名且用内置公钥验签一致。 */
    data object Ok : SigCheck

    /** 清单未声明签名（空白/缺失）——跳过校验并 WARN 放行，兼容旧清单与无自签的市场包。 */
    data object Missing : SigCheck

    /** 声明了签名但与包内容对不上——拒装（[detail] 供日志对账，可为 null）。 */
    data class Mismatch(val detail: String?) : SigCheck

    /** 声明了签名但校验过程无法完成（Base64 坏 / 读文件 IO 失败等）——拒装，宁可误拒不可漏放。 */
    data class Unavailable(val reason: String) : SigCheck

    /** 内置公钥本身无法解析成 Ed25519 PublicKey（构建期配错公钥）——拒装并留痕。 */
    data class InvalidKey(val reason: String) : SigCheck
}

/**
 * 内置发布公钥：Ed25519 公钥的 X.509 SubjectPublicKeyInfo DER 经 Base64 编码的单行字符串。
 * 对应私钥**绝不入仓**（存 GitHub Actions secret `UPDATE_SIGNING_KEY` + `.local/` 备份），发布时
 * 由 CI 用私钥对最终 zip 做 detached 签名，值填入 `update/update.json` 的 `signature` 字段。
 */
internal const val PUBLIC_KEY_BASE64 =
    "MCowBQYDK2VwAyEA27lalW+VJAyp7MTKtlXiNtUmcuwdeV/BnjO24Y1N2rw="

/**
 * 校验 [file]（下载完成的更新包 zip）对 [signatureBase64]（清单声明的 detached Ed25519 签名，
 * Base64）是否由内置公钥对应私钥签发（SEC-10）。
 *
 * @param signatureBase64 清单声明值；null/空白 = 未声明（[SigCheck.Missing]，放行）。
 */
internal fun verify(file: Path, signatureBase64: String?): SigCheck =
    verify(file, signatureBase64, PUBLIC_KEY_BASE64)

/**
 * [verify] 的可注入公钥重载（测试用临时密钥对；生产走默认 [PUBLIC_KEY_BASE64]）。
 *
 * 生产逻辑不因测试放松：临时公钥只是替换「内置公钥」这一输入，验签分支与拒绝口径完全一致。
 */
internal fun verify(file: Path, signatureBase64: String?, publicKeyBase64: String): SigCheck {
    val sigText = signatureBase64?.trim()?.takeIf { it.isNotEmpty() } ?: return SigCheck.Missing
    val signatureBytes = runCatching { Base64.getDecoder().decode(sigText) }
        .getOrElse { return SigCheck.Unavailable(it.message ?: it.toString()) }
    val publicKey: PublicKey = try {
        val keyBytes = Base64.getDecoder().decode(publicKeyBase64.trim())
        KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(keyBytes))
    } catch (e: Exception) {
        return SigCheck.InvalidKey(e.message ?: e.toString())
    }
    return try {
        val content = Files.readAllBytes(file)
        val verifier = Signature.getInstance("Ed25519")
        verifier.initVerify(publicKey)
        verifier.update(content)
        if (verifier.verify(signatureBytes)) SigCheck.Ok else SigCheck.Mismatch(null)
    } catch (e: Exception) {
        SigCheck.Unavailable(e.message ?: e.toString())
    }
}
