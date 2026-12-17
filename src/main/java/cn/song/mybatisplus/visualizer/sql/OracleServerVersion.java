// T-SyncK2JMaster182 自 master src/main/kotlin/cn/song/mybatisplus/visualizer/sql/OracleLimitShape.kt 整文件移植
package cn.song.mybatisplus.visualizer.sql;

/** Oracle 服务端版本档（{@code FETCH FIRST} 语法 12c 起才有）。 */
public enum OracleServerVersion {

    /** Oracle 11g 及以前：<b>不存在</b> {@code FETCH FIRST} 语法。 */
    AT_MOST_11G("≤11g"),

    /** Oracle 12c 及以上：{@code OFFSET…FETCH} 合法。 */
    AT_LEAST_12C("≥12c"),
    ;

    private final String display;

    OracleServerVersion(String display) {
        this.display = display;
    }

    public String getDisplay() {
        return display;
    }
}
