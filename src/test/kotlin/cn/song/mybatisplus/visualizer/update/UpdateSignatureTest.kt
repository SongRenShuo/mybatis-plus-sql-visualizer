package cn.song.mybatisplus.visualizer.update

import com.intellij.openapi.util.io.FileUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

/**
 * SEC-10 更新包 Ed25519 签名校验单测。
 *
 * 用**运行时临时生成的密钥对**对临时文件做真签名/验签，覆盖五态：
 * 正确签 → [SigCheck.Ok]；改一字节 → [SigCheck.Mismatch]；缺签名 → [SigCheck.Missing]；
 * 坏 Base64 → [SigCheck.Unavailable]；坏内置公钥 → [SigCheck.InvalidKey]。
 *
 * 测试通过 [verify] 的注入公钥重载替换「内置公钥」这一个输入，
 * **不放松生产逻辑**——验签分支与拒绝口径跟走默认 [PUBLIC_KEY_BASE64] 的生产路径完全一致。
 */
class UpdateSignatureTest {

    private fun newKeyPair(): KeyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()

    /** 公钥的 X.509 SubjectPublicKeyInfo DER 的 Base64（与内置 [PUBLIC_KEY_BASE64] 同编码口径）。 */
    private fun pubBase64(kp: KeyPair): String = Base64.getEncoder().encodeToString(kp.public.encoded)

    /** 对 [content] 做 detached Ed25519 签名并返回 Base64。 */
    private fun sign(kp: KeyPair, content: ByteArray): String {
        val signer = Signature.getInstance("Ed25519")
        signer.initSign(kp.private)
        signer.update(content)
        return Base64.getEncoder().encodeToString(signer.sign())
    }

    private fun withContent(bytes: ByteArray): File {
        val f = FileUtil.createTempFile("mpvs-sig-", ".zip", false)
        f.writeBytes(bytes)
        return f
    }

    @Test
    fun verifyValidSignatureIsOk() {
        val kp = newKeyPair()
        val content = byteArrayOf(1, 2, 3, 4, 5)
        val sig = sign(kp, content)
        val f = withContent(content)
        try {
            assertEquals(UpdateSignatureKt.SigCheck.Ok.INSTANCE, UpdateSignatureKt.verify(f.toPath(), sig, pubBase64(kp)))
        } finally {
            FileUtil.delete(f)
        }
    }

    @Test
    fun verifyTamperedFileIsMismatch() {
        val kp = newKeyPair()
        val content = byteArrayOf(1, 2, 3, 4, 5)
        val sig = sign(kp, content)
        val f = withContent(content)
        try {
            // 改一字节后，对原内容的签名必须对不上
            val tampered = content.copyOf().apply { this[0] = (this[0].toInt() + 1).toByte() }
            f.writeBytes(tampered)
            val result = UpdateSignatureKt.verify(f.toPath(), sig, pubBase64(kp))
            assertTrue("篡改后必须 Mismatch: $result", result is UpdateSignatureKt.SigCheck.Mismatch)
        } finally {
            FileUtil.delete(f)
        }
    }

    @Test
    fun verifyMissingSignatureIsMissing() {
        val kp = newKeyPair()
        val f = withContent(byteArrayOf(1, 2, 3))
        try {
            assertEquals("null 签名 = Missing", UpdateSignatureKt.SigCheck.Missing.INSTANCE, UpdateSignatureKt.verify(f.toPath(), null, pubBase64(kp)))
            assertEquals("空白签名 = Missing", UpdateSignatureKt.SigCheck.Missing.INSTANCE, UpdateSignatureKt.verify(f.toPath(), "   ", pubBase64(kp)))
            assertEquals("空串签名 = Missing", UpdateSignatureKt.SigCheck.Missing.INSTANCE, UpdateSignatureKt.verify(f.toPath(), ""))
        } finally {
            FileUtil.delete(f)
        }
    }

    @Test
    fun verifyMalformedBase64IsUnavailable() {
        val kp = newKeyPair()
        val f = withContent(byteArrayOf(1, 2, 3))
        try {
            // `!` 不在 Base64 字母表内 → 解码抛异常 → Unavailable
            val result = UpdateSignatureKt.verify(f.toPath(), "!!!not-base64!!!", pubBase64(kp))
            assertTrue("坏 Base64 必须 Unavailable: $result", result is UpdateSignatureKt.SigCheck.Unavailable)
        } finally {
            FileUtil.delete(f)
        }
    }

    @Test
    fun verifyBadBuiltInKeyIsInvalidKey() {
        val kp = newKeyPair()
        val content = byteArrayOf(1, 2, 3)
        val sig = sign(kp, content)
        val f = withContent(content)
        try {
            // 公钥 Base64 解出来不是合法 X.509 SPKI DER → generatePublic 失败 → InvalidKey
            val result = UpdateSignatureKt.verify(f.toPath(), sig, "AAAA")
            assertTrue("坏内置公钥必须 InvalidKey: $result", result is UpdateSignatureKt.SigCheck.InvalidKey)
        } finally {
            FileUtil.delete(f)
        }
    }
}
