package cn.song.mybatisplus.visualizer.log.agent

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * SEC-11：premain agent jar 复用前 CRC32 校验的**纯逻辑**单测（零平台依赖，不启动 IDE）。
 *
 * 钉住三件事：
 *  1. 正常落盘后重复准备直接复用，**不重写**文件；
 *  2. 同目录同用户把 jar 换成**同长度**内容后，复用判定拒绝，重建后恢复；
 *  3. 内存缓存命中同样按 CRC32 复校内容，不因「路径在 + 长度对」就放行。
 *
 * 真机 `-javaagent` 注入链仍由 [AgentManagerPremainTest]（平台测试）覆盖。
 */
class PremainJarIntegrityTest {

    @Rule
    @JvmField
    val temporaryFolder = TemporaryFolder()

    private val payload = "mps-sql-agent-payload-v1;jar-bytes".toByteArray(Charsets.UTF_8)
    private val expectedCrc = PremainJarIntegrity.crc32(payload)

    @Test
    fun 正常落盘后重复准备复用同一路径且不重写() {
        val dir = temporaryFolder.newFolder()
        val first = PremainJarIntegrity.ensureJar(dir, payload)
        assertTrue("首次准备应落盘", first.file.isFile)
        assertEquals("mps-sql-agent-$expectedCrc.jar", first.file.name)
        assertEquals(expectedCrc, first.crc)
        assertEquals(payload.size.toLong(), first.size)
        assertArrayEquals(payload, first.file.readBytes())

        // 钉住「缓存命中不重写」：把 mtime 拨旧，复用时不得触碰文件
        val oldMtime = System.currentTimeMillis() - 60_000L
        assertTrue(first.file.setLastModified(oldMtime))
        val again = PremainJarIntegrity.ensureJar(dir, payload)
        assertEquals(first.file.absolutePath, again.file.absolutePath)
        assertEquals("命中不得重写文件", oldMtime, again.file.lastModified())
        assertTrue(PremainJarIntegrity.premainJarUsable(first.file, first.crc, first.size))
    }

    @Test
    fun 同长度被篡改的jar拒绝复用并由原子覆盖重建() {
        val dir = temporaryFolder.newFolder()
        val prepared = PremainJarIntegrity.ensureJar(dir, payload)
        val tampered = payload.clone().also { it[it.lastIndex] = (it.last() + 1).toByte() }
        assertEquals("攻击形态：长度必须完全相同", payload.size, tampered.size)
        assertNotEquals(expectedCrc, PremainJarIntegrity.crc32(tampered))

        prepared.file.writeBytes(tampered)
        assertFalse("同长度但 CRC 不符，必须拒绝复用", PremainJarIntegrity.premainJarUsable(prepared.file, prepared.crc, prepared.size))
        assertFalse("目标文件复用判定同样必须拒绝", PremainJarIntegrity.reusable(prepared.file, payload))

        val rebuilt = PremainJarIntegrity.ensureJar(dir, payload)
        assertEquals("重建走固定路径覆盖", prepared.file.absolutePath, rebuilt.file.absolutePath)
        assertArrayEquals("重建后内容应恢复为内嵌资源字节", payload, rebuilt.file.readBytes())
        assertTrue(PremainJarIntegrity.premainJarUsable(rebuilt.file, rebuilt.crc, rebuilt.size))
    }

    @Test
    fun 内存缓存命中同样复校内容_篡改后重建再命中() {
        val dir = temporaryFolder.newFolder()
        val prepared = PremainJarIntegrity.ensureJar(dir, payload)
        var cached = PremainJarIntegrity.PremainJar(prepared.file, prepared.crc, prepared.size)
        assertTrue("刚落盘的缓存可命中", PremainJarIntegrity.premainJarUsable(cached.file, cached.crc, cached.size))

        val tampered = payload.clone().also { it[0] = (it[0] + 1).toByte() }
        assertEquals(payload.size, tampered.size)
        prepared.file.writeBytes(tampered)
        assertFalse("缓存路径下的文件被替换，命中必须失效", PremainJarIntegrity.premainJarUsable(cached.file, cached.crc, cached.size))

        val rebuilt = PremainJarIntegrity.ensureJar(dir, payload)
        cached = PremainJarIntegrity.PremainJar(rebuilt.file, rebuilt.crc, rebuilt.size)
        assertTrue("重建后新缓存可命中", PremainJarIntegrity.premainJarUsable(cached.file, cached.crc, cached.size))
    }

    @Test
    fun 名字不符_文件缺失_长度不符均判不可复用() {
        val dir = temporaryFolder.newFolder()
        val target = File(dir, "mps-sql-agent-${expectedCrc + 1}.jar")
        target.writeBytes(payload)
        assertFalse("文件名里的 CRC 与资源字节不符时不得复用", PremainJarIntegrity.reusable(target, payload))
        assertEquals(expectedCrc + 1, PremainJarIntegrity.crcFromName(target.name))
        assertNull("非内容定名形态直接判不可解析", PremainJarIntegrity.crcFromName("mps-sql-agent-latest.jar"))

        val missing = File(dir, "mps-sql-agent-$expectedCrc.jar")
        assertFalse("文件不在位不得复用", PremainJarIntegrity.premainJarUsable(missing, expectedCrc, payload.size.toLong()))
        missing.writeBytes(payload.copyOf(payload.size - 1))
        assertFalse("长度不符不得复用", PremainJarIntegrity.premainJarUsable(missing, expectedCrc, payload.size.toLong()))
    }
}
