---
name: reference-mpj-jar-lookup
description: MPJ（MyBatis-Plus-Join）jar 查证入口与 1.5.8 关键签名 javap 实证——jar 在 Maven
  本地仓 C:/Users/USER/.m2（gradle 缓存无货，查 MPJ 依赖两个仓都要看）；JoinMapper.selectJoinMaps
  族不带 Class 参数（VO 不进签名只驱动 select 别名）
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_17670dd0-19a6-4d50-8202-a1f87d1b8e5a
---

MPJ（com.github.yulichang）依赖 jar 的本机查证入口与关键签名实证（20261007 T-MapResultVo 立项侦察实测）。

**jar 位置**：`C:/Users/USER/.m2/repository/com/github/yulichang/`（**Maven 本地仓**——gradle 缓存 `F:/gradle-home/caches/modules-2` 无 yulichang；20261006 曾据「gradle 缓存无货」误判「MPJ jar 本地无货实证受阻」，查 MPJ 依赖两个仓都要看）。在库版本：mybatis-plus-join-core **1.5.6/1.5.8/1.5.9** + adapter-base/adapter-jsqlparser(-v46)/adapter-v312 同版本族；demo 仓 mybatis-plus-join-demo pom 钉 1.5.8。

**JoinMapper 1.5.8 javap 实证**（`MPJBaseMapper` 是空接口 `extends BaseMapper<T>, JoinMapper<T>`，方法全在 JoinMapper；`JoinService` 侧同名同签名）：
- `selectJoinList(MPJBaseJoin<T>): List<T>`；`<DTO> selectJoinList(Class<DTO>, MPJBaseJoin<T>): List<DTO>`
- `selectJoinMaps(MPJBaseJoin<T>): List<Map<String,Object>>`；`<P extends IPage<Map<String,Object>>> selectJoinMapsPage(P, MPJBaseJoin<T>): P`
- `selectJoinPage<P>(P, MPJBaseJoin<T>): P`；`<DTO,P> selectJoinPage(P, Class<DTO>, MPJBaseJoin<T>)`
- **Maps 族不带 Class 参数**——VO 不进签名；Map 的 key = select 列的 AS 别名 → VO 在 Maps 场景的正确角色 = 驱动 select 列别名（`selectAs(实体::getX, Vo::getY)`，T-M47 已有形态），不是调用行 Class 参数。
- VO 分页签名参数顺序 =（page, Class, wrapper），与既有 T-M44 记录一致。

**MP 3.5.17 javap 关键签名**（jar 在 `F:/gradle-home/caches/modules-2/files-2.1/com.baomidou/mybatis-plus-core/3.5.17/`）：
- `AbstractWrapper.groupBy(R...)` / `groupBy(List<R>)` / `having(String, Object...)` —— 泛型实例化 QueryWrapper R=String、LambdaQueryWrapper R=SFunction。
- **MP core 无 `union` / `selectDistinct`**（只 MPJ 有 union 族）——反向 UNION 只能走 SQL 层往返/降级注释。
- `BaseMapper.selectMaps(Wrapper):List<Map<String,Object>>` + **同名分页重载** `selectMaps(IPage, Wrapper)`；`<E> selectObjs(Wrapper):List<E>`（**无分页重载**——分页需求只能 last("LIMIT") 或改实体/Map）。
- **MPJ 无 `selectJoinObjs`**——JOIN + `List<Object>` 声明无对应 API（生成器须报错指路）。
- 注：`mybatis-plus-extension`（IService/listMaps 所在）不在 gradle 缓存，只有 core + annotation——查 IService 方法须另找 jar。

**用途**：SQL→Java 反向生成 Maps/Objs 形态（T-MapResultVo，v2 已交付）的签名地基；此前 G8（UNION 升真 union()）/G9（updateJoin）两遗留以「MPJ jar 不可得」受阻——jar 既在，实施前对 1.5.6/1.5.8/1.5.9 三版本逐版 javap 对齐差异。
