package cn.song.mybatisplus.visualizer.util

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.util.DimensionService

/**
 * T-SqlvNaming Tier 2a：已发布系统属性与 IDE 持久化键的「新写旧读」兼容壳。
 *
 * 老用户的启动参数（`-Dmpsv.*`）与 IDE `DimensionService` 中已落盘的尺寸/位置键是用户资产，
 * 改名后不能失效。读写统一经此壳：系统属性先读 `sqlv.*`、缺失再读旧 `mpsv.*`，写入只用新键；
 * DialogWrapper 持久化键在返回新键前把旧键已有的尺寸/位置一次性拷到新键（新键已有值时不覆盖，
 * 旧键保留不删，便于回退旧版本仍能读取）。
 */
internal object LegacyKeyCompat {

    private val LOG = Logger.getInstance(LegacyKeyCompat::class.java)

    /** 系统属性新→旧回退：新键优先，老 `-Dmpsv.*` 启动参数继续生效。 */
    fun systemProperty(newKey: String, legacyKey: String): String? =
        System.getProperty(newKey) ?: System.getProperty(legacyKey)

    /**
     * 返回新持久化键供 `getDimensionServiceKey()` 使用，并确保老用户的尺寸/位置被继承。
     * 平台后续只读/只写返回的新键；旧键原样保留（兼容回退版本）。
     */
    fun migrateDimensionKey(newKey: String, legacyKey: String): String {
        runCatching {
            val service = DimensionService.getInstance()
            service.getSize(newKey) ?: service.getSize(legacyKey)?.let { service.setSize(newKey, it) }
            service.getLocation(newKey) ?: service.getLocation(legacyKey)?.let {
                service.setLocation(newKey, it)
            }
        }.onFailure { e ->
            LOG.warn("T-SqlvNaming: 迁移旧 DimensionService 键失败 ($legacyKey -> $newKey)", e)
        }
        return newKey
    }
}
