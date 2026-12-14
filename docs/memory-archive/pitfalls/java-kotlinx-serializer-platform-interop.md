---
name: java-kotlinx-serializer-platform-interop
description: Java 类可实现 kotlinx KSerializer 并被平台 serializerOrNull 命中（Companion
  静态字段+同名嵌套类+零参 serializer()）；Java 方法形参名依赖 -parameters，删掉会让 MCP 工具入参按名绑定静默退化
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_02044a99-4d9a-41a3-839f-ae369a582521
---

# Java 侧落地 kotlinx 序列化载体 / 平台按名取参的两个硬前提

来源：T-SyncK2JMaster115（2026-09-21）移植 master 的 `McpStringArg`/`McpIntArg` 容错入参载体时的
字节码取证 + 运行探针实证。**结论：Java 侧可以完整落地，但有两条不可省的形态约束。**

## 一、Java 类满足 kotlinx 的 serializer 反射查找

平台 `com.intellij.mcpserver.impl.util.CallableBridge` 调
`kotlinx.serialization.SerializersKt.serializerOrNull(KType)`；kotlinx 侧
`internal.PlatformKt.constructSerializerForGivenTypeArgs` 依次试
`invokeSerializerOnDefaultCompanion` → `findObjectSerializer` → `findInNamedCompanion`。其中
`invokeSerializerOnDefaultCompanion` 的**确切反射形态**（javap -c 实读）是：

```
clazz.getDeclaredField("Companion")   // 外层类上的静态字段，名字必须恰是 "Companion"
  -> setAccessible(true) -> Field.get(null)
  -> companion.getClass().getDeclaredMethod("serializer")   // 零参
  -> Method.invoke(companion)
```

因此 Java 类只需三件套即与 Kotlin `companion object` 字节码形态等价：

```java
public final class McpStringArg implements McpArg {
    public static final Companion Companion = new Companion();   // ① 静态字段（名不可改）
    public static final class Companion {                        // ② 同名嵌套类
        public KSerializer<McpStringArg> serializer() { ... }    // ③ 零参实例方法（名不可改）
    }
}
```

Java 侧可实现的 `KSerializer<T>` 面：`getDescriptor()` / `serialize(Encoder,T)` / `deserialize(Decoder)`，
无默认方法依赖。另：`PrimitiveSerialDescriptor(String, PrimitiveKind)` 在 Java 是
`kotlinx.serialization.descriptors.SerialDescriptorsKt.PrimitiveSerialDescriptor(...)`；
`PrimitiveKind.STRING` 是 `PrimitiveKind.STRING.INSTANCE`；`JsonNull.INSTANCE`；
`JsonPrimitive.isString()` / `getContent()`；`JsonDecoder.decodeJsonElement()`。

**Kotlin 侧的坑**：Java 写的 `Companion` 是「静态字段 + 同名嵌套类」，kotlinc **不**识别为伴生对象——
Kotlin 测试里 `McpStringArg.Companion.string(...)` 报 unresolved reference，必须先读静态字段进局部
`val` 再调其方法。

## 二、`-parameters` 是 MCP 工具入参按名绑定的硬前提

`CallableBridge` 按 `KParameter.getName()` 去 JSON 对象里取参（`Map.get(name)`）。**Java 方法的
`KParameter.getName()` 依赖 `-parameters` 编译标志**——不加时返回 `arg0/arg1/arg2`，加了才返回真实形参名。
本项目 k2j 在 `build.gradle.kts` 对全部 `JavaCompile` 加了它（k2j 专属块，注释写的是「使 Kotlin 测试
调用方可用具名参数语义核对签名」）。**删掉不会编译报错**，只会让 MCP 工具静默收不到参数。

附带实证：`kotlin.reflect.full.KClasses.getFunctions(KClass)` **能看见 Java 方法**（探针实测
function count=5、命中目标方法），故 Java 写的 toolset 可被平台工具发现机制识别；但 Java 方法恒
`KParameter.isOptional()=false`，**无法表达 Kotlin 默认参数** → 平台生成的 inputSchema 会把参数标为必填。

复现探针落在 master 仓 gitignored 的 `.zcode/probe/`（JDK8 javac + kotlin-reflect 2.0.0 +
kotlinx-serialization 1.11.0）。

相关：[[project-kotlin-to-java-port-sync]]、[[project-extension-points]]。
