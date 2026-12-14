#!/bin/bash
# GaussDB Kernel 503 引擎看护（宿主侧，2026-12-02 加）。
#
# 为什么需要它：这个镜像没有 entrypoint，容器 Cmd 只有 `tail -f /dev/null`。引擎进程一旦
# 自己死掉（2026-12-02 00:06 宿主日志有 `soft lockup ... [gaussdb]`，00:19 引擎消失、
# pg_log 无 shutdown 记录），容器仍然 `Up`、`docker ps` 一切正常，但 25882 不再接客。
# 夜间全量 CI 的方言腿读到 `Connection refused` 整条红。实测静默躺了 23 小时没人发现。
#
# 做法与 Vastbase 的 /opt/xc3-vastbase/watchdog.sh 同口径：60 秒一轮
#   - 引擎进程不在        → gs_ctl start
#   - 进程在但探活连续 3 次失败 → gs_ctl stop -m immediate + start（治活锁）
# 差别只在「谁来跑」：Vastbase 由 entrypoint 在容器内起，本镜像没有 entrypoint，故放在宿主
# cron（/etc/cron.d/xc3-gaussdb），容器重建/宿主重启后照样生效。
#
# 部署：
#   install -m 755 gaussdb-watchdog.sh /opt/xc3-gaussdb/watchdog.sh
#   echo '* * * * * root /opt/xc3-gaussdb/watchdog.sh' > /etc/cron.d/xc3-gaussdb
# 凭据：/etc/svbackup/db.env（600，root），只读不写。

set -u
export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin

CTR=xc3-gaussdb-kernel503
DATA=/home/omm/probe/data
GAUSSHOME=/opt/gaussdb/app
DB=xc3_test
LOG=/var/log/xc3-gaussdb-watchdog.log
STATE=/var/tmp/xc3-gaussdb-watchdog.fails
PROBE_TIMEOUT=20
FAIL_LIMIT=3

log() { echo "[$(date '+%F %T')] $*" >> "$LOG"; }

# 防止上一轮 gs_ctl start（可达 60s）还没结束又被 cron 拉一轮
exec 9>"$STATE.lock"
flock -n 9 || exit 0

[ -f /etc/svbackup/db.env ] && . /etc/svbackup/db.env
DBUSER=${GAUSS_USER:-xc3}
DBPASS=${GAUSS_PASS:-}

# 容器没起属于 docker 的事，不在这里抢修（有 --restart unless-stopped）
docker inspect -f '{{.State.Running}}' "$CTR" 2>/dev/null | grep -qx true || { log "容器 $CTR 未运行，跳过"; exit 0; }

engine_alive() { docker exec "$CTR" pgrep -x gaussdb >/dev/null 2>&1; }

start_engine() {
    # 关键：exec 拿到的 nofile 软限是 1024，直接把引擎按 1024 启起来等于重造 fd 事故；
    # 先抬到硬限再 gs_ctl start（与 entrypoint 口径一致）。
    docker exec -u omm "$CTR" bash -lc "
        ulimit -n \$(ulimit -Hn)
        export GAUSSHOME=$GAUSSHOME
        export LD_LIBRARY_PATH=$GAUSSHOME/lib:/usr/lib64
        export PATH=$GAUSSHOME/bin:\$PATH
        gs_ctl start -D $DATA -Z single_node -l $DATA/pg_log/start-\$(date +%F).log
    " >> "$LOG" 2>&1
}

probe_ok() {
    [ -n "$DBPASS" ] || return 0   # 没口令就只做进程级判断，别把看护变成误杀
    docker exec "$CTR" bash -lc "
        export LD_LIBRARY_PATH=$GAUSSHOME/lib:/usr/lib64
        timeout $PROBE_TIMEOUT $GAUSSHOME/bin/gsql -h 127.0.0.1 -p 5432 \
            -U $DBUSER -d $DB -W '$DBPASS' -Atqc 'select 1'
    " >/dev/null 2>&1
}

FAILS=$(cat "$STATE" 2>/dev/null || echo 0)

if ! engine_alive; then
    log "引擎进程不在 → gs_ctl start"
    start_engine
    echo 0 > "$STATE"
    if engine_alive && probe_ok; then log "已拉起且探活通过"; else log "拉起后仍不可用，下轮重试"; fi
    exit 0
fi

if probe_ok; then
    [ "$FAILS" -ne 0 ] && log "探活恢复（此前连续失败 $FAILS 次）"
    echo 0 > "$STATE"
    exit 0
fi

FAILS=$((FAILS + 1))
echo "$FAILS" > "$STATE"
log "探活失败（$FAILS/$FAIL_LIMIT）"
if [ "$FAILS" -ge "$FAIL_LIMIT" ]; then
    log "引擎进程在但不接客（活锁）→ immediate stop + start"
    docker exec -u omm "$CTR" bash -lc "
        ulimit -n \$(ulimit -Hn)
        export GAUSSHOME=$GAUSSHOME
        export LD_LIBRARY_PATH=$GAUSSHOME/lib:/usr/lib64
        export PATH=$GAUSSHOME/bin:\$PATH
        gs_ctl stop -D $DATA -m immediate
    " >> "$LOG" 2>&1
    sleep 5
    start_engine
    echo 0 > "$STATE"
fi

# 日志别无限长
[ -f "$LOG" ] && [ "$(stat -c %s "$LOG")" -gt 5242880 ] && tail -c 1048576 "$LOG" > "$LOG.tmp" && mv "$LOG.tmp" "$LOG"
exit 0
