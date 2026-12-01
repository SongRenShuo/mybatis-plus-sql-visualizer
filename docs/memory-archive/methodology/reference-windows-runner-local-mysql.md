---
name: reference-windows-runner-local-mysql
description: 在 GitHub windows runner 上起本地 MySQL 供 CI 腿使用——services: 只支持 Linux、镜像只有 mysql CLI，含 zip 版本、服务注册、口令、灌库与本地干跑口径
metadata:
  type: reference
---

GitHub Actions 的 `services:`（service container）**只在 Linux runner 支持**，windows / macOS 上用了直接失败。windows-2022 镜像只装了 mysql **客户端**（runner-images `images/windows/scripts/build/Install-MysqlCli.ps1`，装进 `C:\Program Files\MySQL\<ver>\bin` 并加进 PATH），没有 server。

可行做法（本仓 `.github/actions/local-mysql/action.yml` 已实现，e2e 与 database 两条腿共用）：

1. 官方 zip `https://cdn.mysql.com/Downloads/MySQL-8.0/mysql-8.0.45-winx64.zip`（245MB）。2026-11-12 实测：**8.0.43 是 404**，8.0.44 / 8.0.45 / 8.4.13 存在；下载后必核 `Content-Length > 200MB`，否则可能把 200 的错误页当包解。
2. `Expand-Archive` 到 `C:\mysql`，写 `my.ini`（basedir / datadir / port=3306 / bind-address=127.0.0.1 / utf8mb4）。
3. `mysqld --defaults-file=my.ini --initialize-insecure --console`（root 空口令）。
4. **注册 Windows 服务**：`mysqld --install MySQLRunner --defaults-file=my.ini` + `Start-Service`——服务跨 step 存活；`Start-Process` 起的进程在 step 结束后不保证保留。
5. `mysql --protocol=TCP -h 127.0.0.1 -u root --skip-password -e "ALTER USER 'root'@'localhost' IDENTIFIED BY 'root'"`，再显式 `CREATE USER 'root'@'127.0.0.1'`（免掉「127.0.0.1 反解成 localhost」这条隐式依赖）。
6. 把 `MPV_MYSQL_BIN=C:\mysql\bin\mysql.exe` 写进 `GITHUB_ENV`，灌库时显式传给脚本。

灌库：`setup-test-env.ps1 -RequireDb -DbHost 127.0.0.1 -DbPort 3306 -DbUser root -DbPassword root -MysqlBin $env:MPV_MYSQL_BIN`——建 `mpj_demo` / `mp_demo` 并跑 `dev-support/test-demo/db/*.sql`，幂等（种子自带 DROP/CREATE）。8.0.45 实测灌通：mpj_demo 6 表 / car_device_info 4 行、mp_demo 11 表。

两条腿怎么连本地：database 腿不注入 `mpvDb*`（测试侧回落 demo 的 `.idea/dataSources.xml` + root/root，与本地开发同源）；e2e 腿显式注入 `e2eDbUrl=jdbc:mysql://127.0.0.1:3306/mpj_demo?...sessionVariables=sql_mode=ANSI_QUOTES`（URL 含 `&`，必须走 gradle.properties 文件注入而不是 -P）。

本地干跑（不撞用户本机在跑的 MySQL）：端口换 3307、目录放 `%TEMP%`、跳过 `--install` 改用 `Start-Process` 起前台进程——本机 phpstudy 的 MySQL 8.0.12 占着 3306。

关联：[[project-nightly-local-mysql-20261112]]
