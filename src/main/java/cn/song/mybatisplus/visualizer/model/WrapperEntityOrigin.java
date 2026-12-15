package cn.song.mybatisplus.visualizer.model;

import java.util.Objects;

/**
 * T-RawWrapperEntity（D331-D3 / T4 实体回推）：表名实体的来源描述——
 * 变量声明（{@code QueryWrapper qw}）与构造（{@code new QueryWrapper()}）都没写泛型时，实体只能从
 * <b>消费方法形参</b>读出来（{@code List<Map> search(@Param(Constants.WRAPPER) QueryWrapper<XxEntity> wrapper)}）。
 * 这种「表名不是你亲手写的泛型」必须能自证，否则用户看到 {@code SELECT ... FROM xx_entity} 会以为是插件猜的。
 * 面板 meta 行据此出「实体来源: 方法形参 {@code QueryWrapper<XxEntity>}（search 第 N 行）」，
 * 与 {@link WrapperChain#getDecidingConsumption()}（判型依据）同一可解释性口径。
 *
 * @param methodName    消费方法名（{@code search} / {@code selectList} ...）
 * @param paramTypeText 形参类型可读文本（{@code QueryWrapper<XxEntity>}；实体带包名时已由 PSI 取简名）
 * @param entityName    回推到的实体简单名（{@code XxEntity}）；类不可解析时仍是类型实参名
 * @param line          消费调用所在行（1-based；&lt;= 0 = 文档不可得）
 * @param fileName      消费调用所在文件名（wrapper 为字段时可跨文件）
 */
public final class WrapperEntityOrigin {
    private final String methodName;
    private final String paramTypeText;
    private final String entityName;
    private final int line;
    private final String fileName;

    public WrapperEntityOrigin(String methodName, String paramTypeText, String entityName, int line, String fileName) {
        this.methodName = methodName;
        this.paramTypeText = paramTypeText;
        this.entityName = entityName;
        this.line = line;
        this.fileName = fileName;
    }

    /** Kotlin 默认参数等价重载：{@code line} 缺省 0、{@code fileName} 缺省空串（既有调用点零改动）。 */
    public WrapperEntityOrigin(String methodName, String paramTypeText, String entityName) {
        this(methodName, paramTypeText, entityName, 0, "");
    }

    public String getMethodName() {
        return methodName;
    }

    public String getParamTypeText() {
        return paramTypeText;
    }

    public String getEntityName() {
        return entityName;
    }

    public int getLine() {
        return line;
    }

    public String getFileName() {
        return fileName;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof WrapperEntityOrigin)) {
            return false;
        }
        WrapperEntityOrigin that = (WrapperEntityOrigin) o;
        return line == that.line
                && Objects.equals(methodName, that.methodName)
                && Objects.equals(paramTypeText, that.paramTypeText)
                && Objects.equals(entityName, that.entityName)
                && Objects.equals(fileName, that.fileName);
    }

    @Override
    public int hashCode() {
        return Objects.hash(methodName, paramTypeText, entityName, line, fileName);
    }

    @Override
    public String toString() {
        return "WrapperEntityOrigin(methodName=" + methodName + ", paramTypeText=" + paramTypeText
                + ", entityName=" + entityName + ", line=" + line + ", fileName=" + fileName + ")";
    }
}
