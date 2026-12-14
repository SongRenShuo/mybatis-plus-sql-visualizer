---
name: project-ibatis2-demo-real-exec
description: ibatis2-demo 的真实调用与捕获装置——UserDao/UserDaoImpl/Ibatis2ExecMain + log4j2 路由（iBatis LogFactory 探测序 commons-logging→log4j1→JDK14→nop）、20 条语句、三条预期失败的形态语料、Git Bash 跑 java -cp 的口径
metadata:
  node_type: memory
  type: reference
  originSessionId: sess_c0d561d8-362b-43ca-913b-a6bfb07cc567
---

# ibatis2-demo：真实调用 + SQL 捕获的最小装置

用户要「测真实调用和 xml 跳转」，2026-11-10 补齐（demo 仓提交 `feat(ibatis2-demo): 补 DAO 接口/实现与真实执行入口`）。

## 装置构成

| 文件 | 作用 |
|---|---|
| `UserDao` / `UserDaoImpl` | 20 条语句的接口与实现；**每条 `client.queryForList("User.xxx")` 的语句 id 字符串就是跳转箭头的锚**（`sqlmap-config.xml` 开了 `useStatementNamespaces=true`，id 必带 `User.` 前缀，两侧要一起改） |
| `Ibatis2ExecMain` | 真实执行入口：自举建表（`T_USER`）+ 灌 3 行种子 → `buildSqlMapClient` → 逐条走 DAO，**每步 try/catch**（形态语料的失败单独打印、不中断整轮）；默认 3 轮、每步 1.5s，`-Dibatis2demo.rounds=N` 可调 |
| `log4j2.xml` + `log4j-jcl`/`log4j-core` 2.23.1 | 让 `java.sql` 的 DEBUG 打到控制台——**插件 SQL 捕获只认控制台里的 `{conn-N}` / `{pstm-N}` 三行组** |
| `sqlmap-config.xml` | 补 `transactionManager type="JDBC"` + `dataSource type="SIMPLE"` 指向本地 MySQL `localhost:3306/mp_demo`（root/root，与其他 demo 模块同约定） |

## 关键机制：iBatis 日志工厂的探测顺序

`com/ibatis/common/logging/LogFactory.java` 静态块按序试，**先成功者胜**：

```
org.apache.commons.logging.LogFactory        → JakartaCommonsLoggingImpl
org.apache.log4j.Logger                      → Log4jImpl
java.util.logging.Logger                     → Jdk14LoggingImpl
java.lang.Object                              → NoLoggingImpl
```

所以只加 log4j2 不够——必须给 **commons-logging 的实现**（`log4j-jcl` 桥，会传递带入 `commons-logging`），日志才会经 log4j2 输出。缺这一步的读数形态：`buildSqlMapClient` 成功但控制台没有 `{pstm-N}` 行、插件捕获为零。

## 语料：20 条语句，其中 3 条**故意**失败

`User.xml` 从 17 扩到 20：新增 `selectPrependWithSpace`（可执行对照）、`updateUser`、`deleteUser`（CRUD 完整面）。

预期 `[EXPECT-FAIL]` 的三条形态语料（失败内容本身就是判据）：
1. `insertUser` 的 `<selectKey type="pre">`：`SELECT SEQ_USER_ID.NEXTVAL FROM DUAL` 是 Oracle 序列，MySQL 上失败；
2. `viaParameterMapRawHash`：体内保留的 `#username#` 在 MySQL 里是**行注释**，SQL 被截断报错；
3. `callUserProcedure`：`{call PKG_USER.SYNC_USER(?,?,?)}` 需先建包。

**`selectPrependNoSpace` 也必然报错**（`ANDUSER_NAME` 粘连 → 语法错）——它是保真样本，用户要跑可执行版本时用 `selectPrependWithSpace`。

## 离线自检读数

`Ibatis2Main`（不连库，`buildSqlMapClient` 即等于「语料语法合法」的机器证明）：`已注册语句（20）`、`渲染成功 20 条，失败 0 条`。

## 手工跑的命令口径（Git Bash 两个坑）

```bash
mvnd -o -q -f pom.xml dependency:build-classpath -Dmdep.outputFile=target/cp.txt
CP="target\\probe;$(cat target/cp.txt)"     # 直接拼；别过 cygpath
java -cp "$CP" cn.song.ibatis2demo.Ibatis2Main
```

- **`cygpath -w` 会把整个分号列表当成一个路径** → `ClassNotFoundException`（本机实测踩过）；
- classpath 里必须有 `mysql-connector-j`（加了 dataSource 后，连**离线自检**也会在 `SimpleDataSource.initialize` 里 `Class.forName` 驱动）。

## 凭据目录（2026-11-10 用户指令）

用户要求「Gitee 令牌从插件仓库复制一份」→ demo 仓现在有 `.local/gitee-token.json` 与 `.local/github-token.json`（与插件仓同构，字段 `gitee_personal_access_token` / `github_personal_access_token`）。

**踩到的坑**：demo 仓原本**没有 `.local/` 也没有 ignore 规则**（`git check-ignore` 为空）——直接建目录就有误提交 token 的风险。已补 `.gitignore` 的 `.local/` 并 `git check-ignore -v` 验证命中（`.gitignore:11:.local/`），`git status` 里不出现凭据；该 `.gitignore` 改动单独提交推双端。

推 demo 仓用令牌直推（`git -c credential.helper= push https://oauth2:<gitee_token>@gitee.com/...`），**别用裸 `git push origin`**——置空 helper 后它会去问 tty 用户名，非交互环境直接 `could not read Username`。

相关：[[project-ibatis2-gap-fix-round]]、[[share-credential-files-layout]]。
