#!/usr/bin/env bash
# test-svbackup.sh —— svbackup 的本地自测：用假 docker / 假 restic 把采集器与主流程的各分支跑一遍。
#
# 不连任何数据库、不碰服务器、不发告警。验的是脚本的流程与退出码，验不了各家 dump 工具的旗标——
# 那部分仍要按作业手册在真机实跑一轮并做恢复演练。改 svbackup-collect.sh / svbackup-run.sh 后先跑这个。
#
# 只用 bash 内建与 coreutils 做匹配（不依赖 grep / sed 的具体实现），Windows 的 Git Bash 与 Linux 都能跑。
# 用法：bash dev-support/svbackup/test-svbackup.sh

set -uo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"

# 某个文件里 CR 的个数（纯 bash，不依赖 grep 对 CR 的处理）
crs() {
  local c d
  c="$(cat "$1" 2>/dev/null)" || { echo 0; return; }
  d="${c//$'\r'/}"
  echo $(( ${#c} - ${#d} ))
}

# 编辑器在 Windows 上可能把脚本存成 CRLF，那样的文件拷到服务器上跑不起来：先拦下
for f in svbackup-collect.sh svbackup-run.sh; do
  if [ "$(crs "$HERE/$f")" -gt 0 ]; then
    echo "  FAIL: $f 含 CRLF 换行，先转成 LF（git add 后删掉工作区文件再 git checkout，按 .gitattributes 重新检出）"
    exit 1
  fi
done

T="$(mktemp -d)"
trap 'rm -rf "$T"' EXIT
PASS=0; FAILED=0

ok()  { PASS=$((PASS+1)); }
bad() { FAILED=$((FAILED+1)); echo "  FAIL: $*"; }
# eq <描述> <实际> <期望>
eq() { if [ "$2" = "$3" ]; then ok; else bad "$1：期望 [$3]，实际 [$2]"; fi; }
# has <描述> <文件> <子串>；lacks 反之
has()   { if [[ "$(cat "$2" 2>/dev/null)" == *"$3"* ]]; then ok; else bad "$1：[$2] 里没有 [$3]"; fi; }
lacks() { if [[ "$(cat "$2" 2>/dev/null)" == *"$3"* ]]; then bad "$1：[$2] 里不该有 [$3]"; else ok; fi; }

# ── 假命令 ───────────────────────────────────────────────────────────────────
mkdir -p "$T/bin" "$T/fake"
BIN="$T/bin" FAKE="$T/fake"

cat > "$BIN/docker" <<'EOF'
#!/usr/bin/env bash
# fake docker。$FAKE 下的清单：containers（容器名，每行一个）、images（容器=镜像）、ports（容器=宿主端口）、
# tools-<容器>（容器内可用的客户端 / 导出工具）、dbs-<容器>（枚举出的库）、enumrc-<容器>（枚举的退出码）、
# dumprc-<容器>（库=退出码）、nopg-<容器>（标记：没有 postgres 库，连它会失败）。
FAKE="$FAKE"
unq() { local s="$1"; s="${s#\'}"; s="${s%\'}"; printf '%s' "$s"; }
# 清单里 key=值 的「值」
val() {
  local l
  [ -f "$FAKE/$1" ] || return 0
  while IFS= read -r l; do
    case "$l" in "$2="*) printf '%s\n' "${l#*=}"; return 0 ;; esac
  done < "$FAKE/$1"
  return 0
}
names() { cat "$FAKE/containers" 2>/dev/null; }
# 清单里有没有这一行（整行相等）
line_in() { local l; [ -f "$1" ] || return 1; while IFS= read -r l; do [ "$l" = "$2" ] && return 0; done < "$1"; return 1; }
enum() {
  local c="$1"
  if [ -f "$FAKE/enumrc-$c" ]; then exit "$(cat "$FAKE/enumrc-$c")"; fi
  cat "$FAKE/dbs-$c" 2>/dev/null
  exit 0
}
dump_rc() {
  local r
  r="$(val "dumprc-$1" "$2")"
  if [ -n "$r" ]; then exit "$r"; fi
  return 0
}
run_sh() {
  local c="$1" s="$2" db
  case "$s" in
    *"command -v"*)
      db="${s#*command -v \'}"; db="${db%%\'*}"
      line_in "$FAKE/tools-$c" "$db" && { echo "$db"; exit 0; }
      exit 1 ;;
    '[ -x '*'] && echo '*)
      db="${s#[ -x \'}"; db="${db%%\'*}"
      line_in "$FAKE/tools-$c" "$db" && { echo "$db"; exit 0; }
      exit 1 ;;
    "[ -f "*) exit 1 ;;
    *"SHOW DATABASES"*) enum "$c" ;;
    *"pg_database"*)
      if [ -f "$FAKE/nopg-$c" ] && [[ "$s" == *"-d postgres"* ]]; then exit 1; fi
      enum "$c" ;;
    *"sys.databases"*) enum "$c" ;;
    *"--databases"*)
      db="${s##*--databases }"; db="$(unq "$db")"
      dump_rc "$c" "$db" || exit $?
      echo "-- fake mysqldump $c $db" ;;
    *"-f /tmp/svbackup.dump"*)
      db="${s##* -f /tmp/svbackup.dump }"; db="${db%% <*}"; db="$(unq "$db")"
      dump_rc "$c" "$db" || exit $? ;;
    *"BACKUP DATABASE"*)
      db="${s##*BACKUP DATABASE [}"; db="${db%%]*}"
      dump_rc "$c" "$db" || exit $? ;;
    *) exit 0 ;;
  esac
  exit 0
}
run_direct() {
  # 不经 sh -c 的直调：mkdir / rm 应付了事；mysql / mysqldump 是借 xc3-mysql8 走宿主网关，目标容器由 -P 反查
  local port="" c="" db a line
  case "$1" in mkdir|rm) exit 0 ;; esac
  for a in "$@"; do case "$a" in -P*) port="${a#-P}" ;; esac; done
  [ -n "$port" ] || exit 1
  if [ -f "$FAKE/ports" ]; then
    while IFS= read -r line; do
      [ "${line#*=}" = "$port" ] && c="${line%%=*}"
    done < "$FAKE/ports"
  fi
  [ -n "$c" ] || exit 1
  case "$*" in
    *"SHOW DATABASES"*) enum "$c" ;;
    *mysqldump*)
      db="${@: -1}"
      dump_rc "$c" "$db" || exit $?
      echo "-- fake gateway mysqldump $c $db" ;;
    *) exit 0 ;;
  esac
  exit 0
}

cmd="$1"; shift
case "$cmd" in
  ps)
    aq=0
    for a in "$@"; do [ "$a" = "-aq" ] && aq=1; done
    if [ "$aq" = 1 ]; then n=0; while read -r _; do n=$((n+1)); echo "id$n"; done < <(names)
    else names; fi ;;
  images) echo "repo:tag sha256:deadbeef abcdef 1.2GB" ;;
  port) p="$(val ports "$1")"; [ -n "$p" ] && echo "4000/tcp -> 0.0.0.0:$p" ;;
  cp) printf -- '-- fake %s --\n' "$1" > "$2" ;;
  inspect)
    if [ "$1" = "-f" ]; then
      case "$2" in
        *Config.Image*) val images "$3" ;;
        *Mounts*) cat "$FAKE/mounts-$3" 2>/dev/null ;;
      esac
    else
      for a in "$@"; do echo "{}"; done
    fi ;;
  exec)
    # 采集器把 -e MYSQL_PWD=… / -u omm 写成「选项 值」两个词，跳选项时要把值一起跳过
    while [ $# -gt 0 ]; do
      case "$1" in -e|-u|-w) shift 2 ;; -*) shift ;; *) break ;; esac
    done
    c="$1"; shift
    if [ "${1:-}" = "sh" ] && [ "${2:-}" = "-c" ]; then run_sh "$c" "$3"; else run_direct "$@"; fi ;;
  *) exit 0 ;;
esac
EOF

cat > "$BIN/restic" <<'EOF'
#!/usr/bin/env bash
# fake restic：只认子命令。backup 的退出码取 $FAKE_RESTIC_BACKUP_RC，stats 的读数取 $FAKE_RESTIC_SIZE。
for a in "$@"; do
  case "$a" in
    backup) r="${FAKE_RESTIC_BACKUP_RC:-0}"; echo "fake: snapshot saved"; exit "$r" ;;
    forget) echo "fake: forget ok"; exit 0 ;;
    stats)  echo "     Total Size: ${FAKE_RESTIC_SIZE:-12.343 KiB}"; exit 0 ;;
  esac
done
echo "fake restic: unsupported: $*" >&2
exit 2
EOF

cat > "$BIN/svbackup-notify.sh" <<'EOF'
#!/usr/bin/env bash
# fake 告警器：把参数记进 $FAKE/notify.log
printf '%s\n' "$*" >> "$FAKE/notify.log"
echo "notify: http=200 $*"
EOF
chmod +x "$BIN"/*

# ── 采集器 ───────────────────────────────────────────────────────────────────
CONF="$T/conf"; BASE="$T/base"
mkdir -p "$CONF"; : > "$CONF/credentials"; : > "$CONF/db.env"

# mk <容器> <镜像> [库列表] [工具列表]：\n 转义生效
mk() {
  echo "$1" >> "$FAKE/containers"; echo "$1=$2" >> "$FAKE/images"
  [ -n "${3:-}" ] && printf '%b' "$3" > "$FAKE/dbs-$1"
  [ -n "${4:-}" ] && printf '%b' "$4" > "$FAKE/tools-$1"
}

# 一套「样样正常」的环境：MySQL 族三条路径 + PG 族两种口令传递 + SQL Server + 两个未知族
std_env() {
  rm -rf "$FAKE" "$BASE"; mkdir -p "$FAKE" "$BASE"
  mk xc3-mariadb   mariadb:10.11 'mysql\ninformation_schema\nxc3_test\n' 'mysql\nmysqldump\n'
  mk xc3-mysql8    mysql:8.0 'mysql\nsys\nuser_db\n' 'mysql\nmysqldump\n'; echo xc3-mysql8=25900 >> "$FAKE/ports"
  mk xc3-tidb      pingcap/tidb:v6.5.0 'test\nt_probe\n';                 echo xc3-tidb=24000 >> "$FAKE/ports"
  mk xc3-oceanbase oceanbase/obce-server:4.2 'oceanbase\nsys\nob_test\n'; echo xc3-oceanbase=25881 >> "$FAKE/ports"
  mk xc3-vastbase  enmotech/vastbase:g8 'postgres\ntemplate0\ntemplate1\nvdb1\n' \
     '/home/omm/vbdata/install/vastbase/bin/gs_dump\n/home/omm/vbdata/install/vastbase/bin/vsql\n'
  mk xc3-highgo    highgo/hgdb:6.0.1 'highgo\ntemplate0\ntemplate1\nhgdb\n' \
     '/opt/HighGo6.0.1-cluster/bin/pg_dump\n/opt/HighGo6.0.1-cluster/bin/psql\n'; : > "$FAKE/nopg-xc3-highgo"
  mk xc3-mssql     mcr.microsoft.com/mssql/server:2022 'biz\n' '/opt/mssql-tools18/bin/sqlcmd\n'
  mk xc3-oracle-free gvenzl/oracle-free:23-slim
  mk panweidb-test shine_fei/panweidb:3.4.0
}

# run_collect [VAR=值 ...]：跑采集器，输出进 $T/collect.out，退出码进 RC
run_collect() {
  RC=0
  env SVBACKUP_BASE="$BASE" SVBACKUP_CONF="$CONF" FAKE="$FAKE" PATH="$BIN:$PATH" "$@" \
    bash "$HERE/svbackup-collect.sh" >"$T/collect.out" 2>&1 || RC=$?
  LOG="$BASE/logs/collect-$(date -u +%F).log"
}

# 暂存目录里的产物：dumps 给「名字 空格」串，ndumps 给个数，cdumps <子串> 给含该子串的个数
DUMPDIR="$BASE/dumps/$(date -u +%F)/dbs"
dumps()  { local f out=""; for f in "$DUMPDIR"/*; do [ -e "$f" ] && out+="$(basename "$f") "; done; printf '%s' "$out"; }
ndumps() { local f n=0; for f in "$DUMPDIR"/*; do [ -e "$f" ] && n=$((n+1)); done; echo "$n"; }
cdumps() { local f n=0; for f in "$DUMPDIR"/*; do [ -e "$f" ] && [[ "$(basename "$f")" == *"$1"* ]] && n=$((n+1)); done; echo "$n"; }

echo "== 采集器 =="
std_env; run_collect
eq "样样正常时退出码为 0" "$RC" 0
eq "七条导出路径各出一份产物" "$(dumps)" \
   "xc3-highgo__hgdb.dump xc3-mariadb__xc3_test.sql xc3-mssql__biz.bak xc3-mysql8__user_db.sql xc3-oceanbase__ob_test.sql xc3-tidb__t_probe.sql xc3-vastbase__vdb1.dump "
has "瀚高走 template1 兜底后导出" "$LOG" "OK hgdb"
has "TiDB 借 xc3-mysql8 走网关" "$LOG" "借 xc3-mysql8 走宿主网关 :24000"
has "未知族只记跳过" "$LOG" "未知族跳过 2 个"
lacks "正常那轮的日志里没有失败项" "$LOG" "FAIL"
# 当初的毛病：主流程用 grep 'FAIL ' 判失败，而汇总行固定带「FAIL 条目 N」，失败数为 0 也天天报
if [[ "$(cat "$LOG")" == *"FAIL "* ]]; then bad "旧判据（找 'FAIL ' 字样）在正常那轮的日志上仍会命中"; else ok "旧判据在正常那轮的日志上不再命中"; fi

std_env; echo "xc3_test=1" > "$FAKE/dumprc-xc3-mariadb"; run_collect
eq "单库导出失败计 1 项" "$RC" 1
has "失败的那一库留了 FAIL 行" "$LOG" "FAIL xc3_test"
eq "失败的库不出产物，其余六份照常" "$(ndumps)" 6

std_env; : > "$FAKE/tools-xc3-mariadb"; : > "$FAKE/tools-xc3-mysql8"
printf '%s\n' xc3-tidb=24000 xc3-oceanbase=25881 > "$FAKE/ports"; run_collect
eq "容器里没有客户端、又没有自己的端口可借网关时计失败（MariaDB 与 MySQL8 各 1）" "$RC" 2
has "留下没有客户端可借的那行" "$LOG" "容器内无客户端且无 xc3-mysql8 可借，跳过（FAIL）"
has "TiDB 与 OceanBase 仍经网关导出" "$LOG" "OK t_probe"

std_env; mk xc3-kingbase kingbase/kes:v9 'postgres\nkb1\n'; run_collect
eq "金仓按镜像名归 PG 族但没有工具候选，计失败" "$RC" 1
has "留下找不到 gs_dump/pg_dump 的那行" "$LOG" "找不到 gs_dump/pg_dump，跳过（FAIL）"

std_env; echo 2 > "$FAKE/enumrc-xc3-vastbase"; echo 255 > "$FAKE/enumrc-xc3-tidb"; echo 1 > "$FAKE/enumrc-xc3-mssql"; run_collect
eq "三种枚举失败（PG 族 / 网关 / SQL Server）各计 1 项" "$RC" 3
has "PG 族枚举失败留痕" "$LOG" "xc3-vastbase 枚举库失败（rc=2"
has "网关枚举失败留痕" "$LOG" "xc3-tidb 枚举库失败（rc=255"
has "SQL Server 枚举失败留痕" "$LOG" "xc3-mssql 枚举库失败（rc=1"
eq "枚举失败的容器不出产物" "$(cdumps vastbase)$(cdumps tidb)$(cdumps mssql)" "000"

std_env; echo 1 > "$FAKE/enumrc-xc3-highgo"; run_collect
eq "瀚高两条枚举路径都失败才计 1 项" "$RC" 1
eq "瀚高失败后不出产物" "$(cdumps highgo)" 0

std_env; run_collect SVBACKUP_ALERT_UNKNOWN=1
eq "打开 SVBACKUP_ALERT_UNKNOWN 后两个未知族计入异常" "$RC" 2

std_env; run_collect SVBACKUP_SIZE_WARN_MB=-1
eq "体积超阈值计入异常" "$RC" 1
has "留下超阈值的那行" "$LOG" "超过阈值 -1MB"

std_env; printf '%s\n' "user_db_a=1" "user_db_b=1" "user_db_c=1" > "$FAKE/dumprc-xc3-mysql8"; printf '%s\n' user_db_a user_db_b user_db_c > "$FAKE/dbs-xc3-mysql8"; run_collect
eq "多项失败累加" "$RC" 3
eq "失败的那几库不留半截文件" "$(find "$DUMPDIR" -name '*.part' | wc -l | tr -d ' ')" 0

# 同日重跑：这一轮失败的库，要保住上一轮留下的好 dump
std_env; run_collect
prev="$DUMPDIR/xc3-mariadb__xc3_test.sql"; echo "-- previous good dump --" > "$prev"
echo "xc3_test=1" > "$FAKE/dumprc-xc3-mariadb"; run_collect
eq "同日重跑失败时计 1 项" "$RC" 1
eq "同日重跑失败不清掉上一轮的好 dump" "$(cat "$prev" 2>/dev/null)" "-- previous good dump --"

# ── 主流程 ───────────────────────────────────────────────────────────────────
MB="$T/m"; MCONF="$MB/conf"; MBIN="$MB/bin"; MBASE="$MB/base"
mkdir -p "$MCONF" "$MBIN" "$MBASE" "$MB/home"
: > "$MCONF/credentials"; echo "not-a-real-password" > "$MCONF/pass"
cp "$BIN/restic" "$BIN/svbackup-notify.sh" "$BIN/docker" "$MBIN/"; chmod +x "$MBIN"/*

# fake_collect <退出码>
fake_collect() {
  printf '#!/usr/bin/env bash\nmkdir -p "$SVBACKUP_BASE/dumps/$(date -u +%%F)"\nexit %s\n' "$1" > "$MBIN/svbackup-collect.sh"
  chmod +x "$MBIN/svbackup-collect.sh"
}

# run_main [VAR=值 ...]：跑主流程，输出进 $T/run.out，退出码进 RC
run_main() {
  RC=0
  env SVBACKUP_CONF="$MCONF" SVBACKUP_BIN="$MBIN" SVBACKUP_BASE="$MBASE" SVBACKUP_RESTIC="$MBIN/restic" \
    SVBACKUP_HOME="$MB/home" FAKE="$FAKE" PATH="$BIN:$PATH" "$@" \
    bash "$HERE/svbackup-run.sh" >"$T/run.out" 2>&1 || RC=$?
}
nalerts() { if [ -f "$FAKE/notify.log" ]; then echo "$(($(cat "$FAKE/notify.log" | wc -l)))"; else echo 0; fi; }
last_runlog() { local f last=""; for f in "$MBASE"/logs/run-*.log; do [ -e "$f" ] && last="$f"; done; printf '%s' "$last"; }

echo "== 主流程 =="
rm -rf "$FAKE"; mkdir -p "$FAKE"
fake_collect 0; run_main
eq "采集正常时主流程 rc=0" "$RC" 0
eq "采集正常时不发任何告警" "$(nalerts)" 0
has "容量闸门读数解析正确" "$T/run.out" "仓库体积"

rm -rf "$FAKE"; mkdir -p "$FAKE"
fake_collect 3; run_main
eq "采集有异常时主流程照常跑完" "$RC" 0
eq "采集有异常时发一条 warn" "$(cat "$FAKE/notify.log" 2>/dev/null)" "warn 备份采集有异常 采集器报 3 项异常，见 collect-$(date -u +%F).log"

rm -rf "$FAKE"; mkdir -p "$FAKE"
fake_collect 0; run_main FAKE_RESTIC_BACKUP_RC=1
eq "上传失败时主流程 rc=1" "$RC" 1
has "上传失败发 high 告警" "$FAKE/notify.log" "high 备份失败"

rm -rf "$FAKE"; mkdir -p "$FAKE"
fake_collect 0; rm -f "$MCONF/pass"; run_main
eq "缺口令文件时主流程 rc=1" "$RC" 1
has "缺口令发 high 告警" "$FAKE/notify.log" "high 备份失败 缺"
echo "not-a-real-password" > "$MCONF/pass"

rm -rf "$FAKE"; mkdir -p "$FAKE"
fake_collect 0; run_main FAKE_RESTIC_SIZE="11.500 GiB"
eq "降档后仍超 9GB 时主流程 rc=1" "$RC" 1
has "超额度发 high 告警" "$FAKE/notify.log" "high 备份失败 降档后仍超 9GB"

# ── 两个真脚本串起来跑（假 docker → 真采集器 → 真主流程） ────────────────────
cp "$HERE/svbackup-collect.sh" "$MBIN/"
rm -rf "$FAKE"; mkdir -p "$FAKE"
std_env >/dev/null 2>&1 || true
run_main FAKE_RESTIC_SIZE="1.700 MiB"
eq "端到端：正常环境主流程 rc=0" "$RC" 0
eq "端到端：正常环境没有告警" "$(nalerts)" 0
has "端到端：容量闸门那一步走到" "$(last_runlog)" "4/4 容量闸门"
has "端到端：收尾 rc=0" "$(last_runlog)" "完成 rc=0"
eq "端到端：七份产物进了暂存目录" "$(find "$MBASE/dumps" -type f -path '*dbs*' | wc -l | tr -d ' ')" 7

rm -rf "$FAKE"; mkdir -p "$FAKE"
std_env >/dev/null 2>&1 || true; echo "xc3_test=1" > "$FAKE/dumprc-xc3-mariadb"; run_main FAKE_RESTIC_SIZE="1.700 MiB"
eq "端到端：单库失败时主流程仍跑完" "$RC" 0
has "端到端：单库失败触发 warn 告警" "$FAKE/notify.log" "warn 备份采集有异常 采集器报 1 项异常"

echo
echo "通过 $PASS 项，失败 $FAILED 项（临时目录已清理）"
[ "$FAILED" -eq 0 ]
