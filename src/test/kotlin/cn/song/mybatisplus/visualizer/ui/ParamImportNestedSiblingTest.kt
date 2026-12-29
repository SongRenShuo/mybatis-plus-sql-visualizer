package cn.song.mybatisplus.visualizer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * BB-0004 独立核实用例：JSON 中首个嵌套对象 / 数组之后的同级标量是否丢失。
 *
 * 约定（见 [ParamImportParser.parseJson] 文档）：嵌套对象 / 数组只跳过该 key、不递归展平，
 * 因此期望值里只有顶层标量 key；但**跳过之后必须继续解析后续同级 key**。
 */
class ParamImportNestedSiblingTest {

    @Test
    fun keepScalarsAfterObject() {
        // 报告原文用例：对象在中间，其后的 status / active 应保留
        val input = """{"id":7,"meta":{"source":"web"},"status":"PAID","active":true}"""
        val parsed = ParamImportParser.INSTANCE.parse(input)
        assertEquals(
            mapOf("id" to "7", "status" to "PAID", "active" to "true"),
            parsed
        )
        // 既有产品约定：嵌套对象不展开、也不以自身 key 出现
        assertFalse("嵌套对象 key 不应出现", parsed.containsKey("meta"))
        assertFalse("嵌套对象内层 key 不应被展平", parsed.containsKey("source"))
    }

    @Test
    fun keepScalarsAfterArray() {
        // 数组在中间，其后的同级标量应保留
        val input = """{"page":1,"ids":[1,2,3],"size":20,"enabled":false}"""
        val parsed = ParamImportParser.INSTANCE.parse(input)
        assertEquals(
            mapOf("page" to "1", "size" to "20", "enabled" to "false"),
            parsed
        )
        // 既有产品约定：数组不展开、也不以自身 key 出现
        assertFalse("数组 key 不应出现", parsed.containsKey("ids"))
    }

    @Test
    fun keepScalarsAfterDeeplyNestedObject() {
        // 多层嵌套（对象套对象套数组）之后，同级标量应保留
        val input = """{"a":1,"outer":{"inner":{"deep":[1,2]},"x":2},"b":2,"c":"end"}"""
        assertEquals(
            mapOf("a" to "1", "b" to "2", "c" to "end"),
            ParamImportParser.INSTANCE.parse(input)
        )
    }

    @Test
    fun keepAllPureScalars() {
        // 回归保护：无嵌套的纯标量 JSON 必须全量保留
        val input = """{"name":"test","active":true,"count":100,"ratio":0.5}"""
        assertEquals(
            mapOf("name" to "test", "active" to "true", "count" to "100", "ratio" to "0.5"),
            ParamImportParser.INSTANCE.parse(input)
        )
    }
}
