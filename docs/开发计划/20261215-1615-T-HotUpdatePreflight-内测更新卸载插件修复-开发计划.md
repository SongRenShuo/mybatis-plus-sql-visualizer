# T-HotUpdatePreflight：内测更新把插件卸掉（装载前预检 + 非动态 EP 迁移）

> 立项：2026-12-15 16:15（用户报障 15:18，真机 2026.3 复现）
> 状态：🟢 已实施（lane `lane/hotupdate-preflight`）
> 关联：`docs/LESSONS.md` L185；`update/plugins.xml` 与 `update/update.json` 的通道一致性

## 一、报障与真机证据

用户 2026-12-15 15:18（Asia/Shanghai）：「插件市场的版本有一个严重 bug，通过内部更新渠道更新后插件会被卸载掉而不是自动更新上，日常 idea2026.3 已复现」。

`%LOCALAPPDATA%\JetBrains\IntelliJIdea2026.3\log\idea.log` 15:12 那次（14:49 已同样失败一次）：

```
PluginUpdateRunner - downloadAndInstall: downloading https://gitee.com/…/2026.12.15-beta.1/…
PluginUpdateRunner - downloadAndInstall: zip valid, calling install
DynamicInstallSupport - dynamic-install api family=validate
DynamicInstallSupport - dynamic update: dispatch modality=ModalityState.NON_MODAL writeSafe=true
DynamicInstallSupport - dynamic update: old version unloaded=true
DynamicPluginsSupportImpl - Dynamic plugins reconfiguration is not possible:
  <depends> config 'mcp-optional.xml' … cannot be loaded/unloaded dynamically
  because it uses non-dynamic extension point 'com.intellij.applicationInitializedListener'
  from module intellij.platform.ide.core
DynamicInstallSupport - dynamic update: new version installed=false
DynamicInstallSupport - dynamic install not applicable — falling back to restart script:
  old version unloaded but dynamic load failed
PlatformPluginInstaller - installRestartScript: scheduling DeleteCommand …
PlatformPluginInstaller - installRestartScript: scheduling UnzipCommand …
```

**故障链**：旧版已卸载 → 新版被平台拒绝装载 → 回退「重启脚本」只写进 `action.script`（下次启动才执行）⇒ **当前会话插件消失**，用户必须重启才恢复。

## 二、根因

1. `739ba4da4`（2026-12-11 23:45，T-McpLightEditRegistration）把 `mcp-optional.xml` 的应用级入口从 `applicationActivity` 换成 `applicationInitializedListener`；
2. 该 EP 在 2026.3 的平台描述里是 `dynamic="false"`（`lib/intellij.platform.ide.core.jar!/intellij.platform.ide.core.xml`），同文件里另有 `dynamicApplicationInitializedListener dynamic="true"`（262 有、243 没有）；
3. **「能不能卸旧版」与「能不能装新版」是两套判据**：`DynamicInstallSupport` 只做了卸载预检（`allowLoadUnloadWithoutRestart` / `validateCanUnloadWithoutRestart`），新版描述里的非动态 EP 它看不见；
4. 市场版 `2026.12.12` 的 tag 里**没有**这条声明（`git show 2026.12.12:src/main/resources/META-INF/mcp-optional.xml` 只有 `postStartupActivity`）⇒ 卸载旧版永远通过、装载新版永远被拒，这个版本组合必踩。

## 三、平台事实（本机实测，非推断）

| 事实 | 取证 |
|---|---|
| `com.intellij.applicationInitializedListener` 在 263 = `dynamic="false"` | `IU-263.8311.190` `lib/intellij.platform.ide.core.jar!/intellij.platform.ide.core.xml` |
| `com.intellij.dynamicApplicationInitializedListener` 在 262/263 = `dynamic="true"`，243 无 | 同上 + `IU-262.13037.15` / `IU-262.11879.100` 同文件 |
| `com.intellij.applicationService` 在 **243 与 263 均 `dynamic="true"`** | `IU-2024.3.7.1` `lib/product.jar`、`lib/util-8.jar`；`IU-263.8311.190` `lib/intellij.platform.core.jar` |
| `ServiceDescriptor.preload` 是枚举 `TRUE/FALSE/AWAIT/NOT_HEADLESS/NOT_LIGHT_EDIT`，243 与 263 同形 | `javap` 两版 `com.intellij.openapi.components.ServiceDescriptor` |
| 可选描述文件里声明 `<applicationService>` 是平台常见做法 | 平台自带 `intellij.java.debugger.impl.jar!/META-INF/java-debugger.xml`、kotlin analysis-api 多份、第三方 `idea-claude-code-gui` 等 |
| 装载前预检 API：`DynamicPlugins.validateCanLoadWithoutRestart(PluginMainDescriptor): String?` / `checkCanLoadWithoutRestart(...): Boolean` | 262.13037.15 / 262.11879.100 / 263.8311.190 的 `intellij.platform.ide.impl.jar`；263 的 `PluginDescriptorLoader.loadDescriptorFromArtifact` 直接返回 `PluginMainDescriptor` |
| 243 无上述两个方法（只有 `checkCanUnloadWithoutRestart` 返回 String） | `IU-2024.3.7.1` `lib/app-client.jar` |

## 四、修法

### P0 装机安全垫（`DynamicInstallSupport`）

- `PlatformApi` 新增 `validateCanLoad(newDescriptor: Any): String?`：
  - 反射解析 `validateCanLoadWithoutRestart`（String 族优先）→ 退 `checkCanLoadWithoutRestart`（Boolean 族）；
  - 243 没有该 API ⇒ 方法与返回形态都为 null/跳过（**不进 `missing`**，否则 243 会整体回退脚本路径）；
  - 首参类型对不上（描述符跨版本漂移）⇒ 跳过而不是抛异常。
- `doInstall` 第 6 步（**卸载之前**）：
  - `loadDescriptorFromArtifact` 返回 null ⇒ 直接回退重启脚本；
  - `validateCanLoad` 返回非 null ⇒ 直接回退重启脚本，把平台原因写进日志。
- 结果：最坏降级从「插件消失」变成「重启后生效」。

### P1 根因消除（`mcp-optional.xml` + `McpApplicationStartupRegistrar`）

- `<applicationInitializedListener …/>` → `<applicationService serviceImplementation="…McpApplicationStartupRegistrar" preload="true"/>`；
- 类改为普通服务（不再实现 `ApplicationInitializedListener`），构造期只 `invokeLater { McpGateRegistrationController.sync() }`；
- 顺带消掉 `ApplicationInitializedListener` 的 `@ApiStatus.Internal` 引用（2026-12-13 nightly `INTERNAL_API_USAGES` 红的 5 处）。

### 守卫与测试

- `PluginXmlExtensionPointResolutionTest`：`restartOnlyEps` 豁免清空（原来那一条就是本事故 EP），再引入非动态 EP 必红；
- `McpApplicationStartupRegistrationTest`：断言描述文件用 `applicationService … preload="true"`、且**不得**出现 `applicationInitializedListener` / `applicationActivity`；断言实现类不再实现该接口、注册走 `invokeLater` + 同一个幂等同步器；
- `DynamicInstallSupportTest`：新增 5 条（平台给原因必拦 / Boolean 族必拦 / 无 API 放行 / 描述符类型不匹配不崩 / **源码顺序守卫：`api.validateCanLoad(` 必须先于 `unloadAndInstallOnEdt(`**）；
- 通道一致性：`update/plugins.xml` 回退到 2026.12.12-beta.1（与用户 revert 后的 `update/update.json` 对齐，`UpdateChannelSyncGuardTest` 绿）。

## 五、验收读数

| 项 | 读数 |
|---|---|
| 定向测试（update/mcp/config/convention 四包） | 见验收文档 |
| 反向验证 | 把 `validateCanLoad` 调用挪到 `unloadAndInstallOnEdt` 之后 ⇒「装载前预检必须排在卸载之前」恰红 |
| 沙盒真机 | 待做：① 从 2026.12.12 热更新到带本修复的包，不得再出现插件消失（应直接热生效）② 人为造一个含非动态 EP 的包，更新应提示重启且插件仍在 ③ LightEdit 下 `tools/list` 仍有 11 个 `sqlv_` |
| CI | push-test 全绿 |

## 六、风险与回滚

- 风险：`preload="true"` 应用服务在极早期实例化；已把同步动作推迟到 EDT 之后，且 `runCatching` 兜底，最坏是本次注册不生效（项目级入口仍在）。
- 回滚：把 `mcp-optional.xml` 一行改回 `applicationInitializedListener`（`McpApplicationStartupRegistrar` 恢复实现接口）即可；**但会重新引入本事故**，只在平台侧出问题时临时用。
- 已知副作用：2026.12.15-beta.1 这个已发包不可修（内测清单已回退到 2026.12.12-beta.1），修复随下个 beta/正式版发出。
