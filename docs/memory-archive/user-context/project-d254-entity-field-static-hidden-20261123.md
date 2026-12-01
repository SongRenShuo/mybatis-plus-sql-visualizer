---
name: project-d254-entity-field-static-hidden-20261123
description: D254（实体字段静态与父子同名识别）已实施并推双仓（8b2b15e13/0a6ac4137/bda2e1b99），复现语料迁至 demo 仓（724e212 与插件仓 db014b5dd 待推），待真机验收
metadata:
  node_type: memory
  type: project
  originSessionId: sess_18bda041-6bcb-45ab-a81e-d21d01f84545
---

用户报障「SQL 预览里静态字段、父子类同名字段识别有问题」→ 计划册
`docs/开发计划/20261123-1440-T-EntityFieldStaticHidden-实体字段静态与父子同名字段识别-开发计划.md`（D254）。
用户令「3 4 同批，在主分支实施开发计划的所有内容」⇒ `transient` 同批、M5（父类链缓存失效）纳入。

**已落地（master）**：

- `8b2b15e13` 实施：新增 `psi/EntityFieldCollector.kt`（列面 / 参数面两语义）与
  `psi/EntityInheritanceStamp.kt`；`EntityResolver` / `JpaEntityResolver` / `JpaMetadataReader`
  嵌入展平 / `XmlParamTypeResolver` / resultMap 与 foreach 补全 / `EasyQueryConverter` 改走收集器；
  `@类@` 静态成员补全刻意不动。
- `0a6ac4137` 文档回填：计划册 §八 + `docs/LESSONS.md` L97（Heavy 跨文件夹具四条件）。
- `bda2e1b99` 复现夹具（当时暂放插件仓 `dev-support/repro/D254-entity-fields`，已推双仓）。

**读数**：定向 152 例 0 失败（17 类，含 2 个 Heavy）；反向三证分别 3 / 9 / 2 红（static 过滤、同名去重、
`inheritanceStamp` 判据），均还原复跑绿。

**刻意保留的偏差**：字段输出顺序仍「父先子后」，MP 真机是子类在前——T-M23.3 契约与大批断言钉着，
本轮只纠正确性（重复 / 静态 / 注解取哪份），未动顺序。

**复现语料迁移（用户令「复现用例需要移动到 demo 项目」）**：

- 插件仓 `db014b5dd`：删除 `dev-support/repro/D254-entity-fields` + 计划册 §八 改指向 demo 仓
  （依据 `dev-support/test-demo/README`「插件仓库不复制 demo 源码」）。
- demo 仓 `724e212`（`mybatis-plus-sql-visualizer-demo`）：`mybatis-plus-demo` 下
  `repro/d254/` 四个类（父类/子类/Mapper/触发点）+ `resources/repro-d254/D254UserMapper.xml`
  + `mybatis-plus-demo/D254-REPRO.md`。纯 PSI：不进 `@MapperScan` 的 mapper 包、XML 不进
  `mapper-locations`，不注册 Bean、不连库。放置规范见 [[reference-demo-repro-fixture-placement]]。

**当前状态**：插件仓 master 远端停在 `bda2e1b99`（即远端仍含那份已删夹具）；
`db014b5dd` 与 demo 仓 `724e212` 都是本地提交、未 push（对外动作等用户点名）。

**剩余动作**：真机验收（计划 §六 六步）；推两仓；全量门禁交 CI。

Related: [[pitfall-psi-allfields-nodedupe-static-and-two-surfaces]]、
[[pitfall-heavy-crossfile-inheritance-fixture]]
