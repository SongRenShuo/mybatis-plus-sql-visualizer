#!/usr/bin/env bash
# 端到端验证驱动：假 IDE 探针（FakeIde） + 真实 Spring Boot/MPJ 应用（demo 工程）。
#
# 一条命令复现全部读数：
#   bash dev-support/e2e-fake-ide/run-e2e.sh
#
# 产物：
#   logs/probe.log         探针全量日志（帧级：时刻/命令/摘要 + 断言 PASS/FAIL）
#   logs/app.log           应用 stdout+stderr（agent 的 System.err 诊断打点在此）
#   logs/run-meta.txt      本次运行的环境与参数快照
#   logs/cases/<case>.json 逐例 JSON（按 E2E_SCRIPT 的 mark 分节；含每条断言）
#   logs/summary.json      汇总 JSON（可断点续跑：重跑跳过已 passed 的用例）
#
# 退出码：0 = 全部用例通过且探针全部断言通过；1 = 有断言失败；2 = 身份围栏拒绝或
#         HELLO 从未到达（配置故障，与通用 300s 超时 124 拆开）；3 = 前置缺失/环境错误。
#
# 可用环境变量覆盖：AGENT_JAR / DEMO_DIR / MVN / PROBE_PORT / APP_PORT / APP_URL_BASE
#   E2E_RESUME=1（默认；=0 清空本脚本用例 JSON 强制全跑）
#   E2E_HELLO_TIMEOUT=90（秒；HELLO 从未到达的独立有界窗口）
#   E2E_SANDBOX_ROOT=<隔离沙盒根>（可选；设了就在 HELLO 到达后调用 check-sandbox-preflight.py
#                                   --identity-only 复核目标身份，拒绝即退出码 2，不误伤真机）
#   E2E_CASES_DIR / E2E_SUMMARY / PYTHON_BIN

set -u

HERE="$(cd "$(dirname "$0")" && pwd)"
REPO_ROOT="$(cd "$HERE/../.." && pwd)"

# 可选的本机覆盖（T-LocalEnvOverride 2026-10-10）：SQLV_DEMO_ROOT / SQLV_MVN 等键见
# .local/local.env.example（旧 MPSV_* 回落兼容）。
if [ -f "$REPO_ROOT/.local/local.env" ]; then
  # shellcheck disable=SC1091
  . "$REPO_ROOT/.local/local.env"
fi

# MSYS 路径（/f/code/...）Java 进程认不出来（会被当成相对路径）——凡是要交给 java 的路径
# 一律先转成 Windows 形式；cygpath 缺失时原样返回（纯 Windows shell 下本来就是对的形式）。
winpath() {
  if command -v cygpath >/dev/null 2>&1; then cygpath -w "$1"; else printf '%s' "$1"; fi
}

# T-AgentResiduals R7：从 gradle 任务（e2eFakeIde / releaseGate）调用时，子进程环境里**没有**交互式
# shell 的 JDK（Gradle daemon 的 PATH 不含本机 JDK8 bin）——故 JAVA_HOME 非空时把它的 bin 前置进 PATH
# （cygpath -u 转 MSYS 形式，Windows 形式的 JAVA_HOME 直接拼进 PATH 在 MSYS 下不可靠）。
# 手动运行且 PATH 里已有 java/javac 时此段无副作用。
if [ -n "${JAVA_HOME:-}" ] && [ -d "$JAVA_HOME/bin" ]; then
  if command -v cygpath >/dev/null 2>&1; then
    PATH="$(cygpath -u "$JAVA_HOME")/bin:$PATH"
  else
    PATH="$JAVA_HOME/bin:$PATH"
  fi
  export PATH
fi
if ! command -v javac >/dev/null 2>&1 || ! command -v java >/dev/null 2>&1; then
  echo "缺少 javac/java（探针与 demo 都需要 JDK，探针按 Java 8 编译）。"
  echo "  指定 JDK：JAVA_HOME=<jdk 路径> bash dev-support/e2e-fake-ide/run-e2e.sh"
  echo "           或 ./gradlew e2eFakeIde -Pe2eJavaHome=<jdk 路径>"
  exit 3
fi
PYTHON_BIN="${PYTHON_BIN:-$(command -v python3 2>/dev/null || command -v python 2>/dev/null || true)}"
if [ -z "$PYTHON_BIN" ]; then
  echo "缺少 python（逐例 JSON 与断点续跑依赖 python 标准库）。" >&2
  exit 3
fi
export PYTHONIOENCODING=utf-8

AGENT_JAR="${AGENT_JAR:-$REPO_ROOT/sub-projects/sql-visualizer-agent/build/dist/sqlv-agent.jar}"

# demo 工程与 Maven 不再写死本机路径（T-LocalEnvOverride 2026-10-10）：
# SQLV_* 优先、旧 MPSV_* 回落兼容（T-SqlvNaming）。
# DEMO_DIR 优先显式传入，其次由 SQLV_DEMO_ROOT 派生（demo 根下的 join 演示子工程）；
# MVN 优先显式传入，其次 SQLV_MVN，最后 PATH 上的 mvnd / mvn。缺一则报错退出。
# T-DemoLayoutSync：join 模块可能物理分层到 orm/，走权威布局表双布局探测。
SQLV_DEMO_ROOT="${SQLV_DEMO_ROOT:-${MPSV_DEMO_ROOT:-}}"
SQLV_MVN="${SQLV_MVN:-${MPSV_MVN:-}}"
_join_rel="mybatis-plus-join-demo"
if [ -n "$SQLV_DEMO_ROOT" ]; then
  # shellcheck source=../test-demo/demo-layout.sh
  . "$REPO_ROOT/dev-support/test-demo/demo-layout.sh"
  _join_rel="$(demo_layout_rel "$SQLV_DEMO_ROOT" mybatis-plus-join-demo)"
fi
DEMO_DIR="${DEMO_DIR:-${SQLV_DEMO_ROOT:+$SQLV_DEMO_ROOT/$_join_rel}}"
if [ -z "$DEMO_DIR" ]; then
  echo "缺少 DEMO_DIR：请设 SQLV_DEMO_ROOT（见 .local/local.env.example），或直接 DEMO_DIR=<join demo 路径>。" >&2
  exit 3
fi
MVN="${MVN:-${SQLV_MVN:-$(command -v mvnd 2>/dev/null || command -v mvn 2>/dev/null || true)}}"
# T-CiNightly（2026-11-05）：离线开关。默认 1（沿用 -o，本机 ~/.m2 已有依赖时最快）；
# CI 上首次跑没有 ~/.m2，传 MVN_OFFLINE=0 走联网解析（夜间时间充足，多等几分钟）。
MVN_OFFLINE="${MVN_OFFLINE:-1}"
MVN_OFFLINE_FLAG=""; [ "$MVN_OFFLINE" = "1" ] && MVN_OFFLINE_FLAG="-o"
if [ -z "$MVN" ]; then
  echo "缺少 MVN：请设 SQLV_MVN（见 .local/local.env.example），或把 mvnd / mvn 放进 PATH。" >&2
  exit 3
fi
PROBE_PORT="${PROBE_PORT:-53999}"
APP_PORT="${APP_PORT:-8082}"
LOGLEVEL="${LOGLEVEL:-info}"
# T-IbatisPanwei：被测应用可换（默认仍是 join-demo + mysql）。换 profile / 探针脚本 / 主类三件一起给，
# 例如磐维驱动 + GaussDB：DEMO_DIR=<demo>/orm/mybatis-plus-demo DEMO_PROFILE=panwei-gaussdb
# （旧布局下该模块没有 orm/ 段，直接 <demo>/mybatis-plus-demo）
#   APP_MAIN=cn.song.mybatisplusdemo.MybatisPlusDemoApplication E2E_SCRIPT=$HERE/script-panwei-gaussdb.txt
DEMO_PROFILE="${DEMO_PROFILE:-mysql}"
APP_MAIN="${APP_MAIN:-cn.song.mpjdemo.MybatisPlusJoinDemoApplication}"
E2E_SCRIPT="${E2E_SCRIPT:-$HERE/script-e2e.txt}"
# P0-8：逐例 JSON 与断点续跑参数
E2E_RESUME="${E2E_RESUME:-1}"
E2E_HELLO_TIMEOUT="${E2E_HELLO_TIMEOUT:-90}"
E2E_SANDBOX_ROOT="${E2E_SANDBOX_ROOT:-}"

case "$APP_PORT" in
  ''|*[!0-9]*) echo "无效应用端口：$APP_PORT" >&2; exit 3 ;;
esac
case "$E2E_HELLO_TIMEOUT" in
  ''|*[!0-9]*) echo "无效 E2E_HELLO_TIMEOUT：$E2E_HELLO_TIMEOUT" >&2; exit 3 ;;
esac
if [ "$APP_PORT" -lt 1 ] || [ "$APP_PORT" -gt 65525 ]; then
  echo "应用端口超出可回退范围：$APP_PORT" >&2
  exit 3
fi
REQUESTED_APP_PORT="$APP_PORT"
for candidate in $(seq "$APP_PORT" "$((APP_PORT + 10))"); do
  if ! netstat -ano 2>/dev/null | grep -q ":$candidate .*LISTENING"; then
    APP_PORT="$candidate"
    break
  fi
done
if netstat -ano 2>/dev/null | grep -q ":$APP_PORT .*LISTENING"; then
  echo "应用端口 $REQUESTED_APP_PORT 起连续 11 个端口均被占用，本轮 E2E 不启动。" >&2
  exit 3
fi
if [ "$APP_PORT" != "$REQUESTED_APP_PORT" ]; then
  echo "应用端口 $REQUESTED_APP_PORT 已被占用，改用 $APP_PORT；原监听进程不会被清理。"
fi

LOGS="$HERE/evidence"
PROBE_LOG="$LOGS/probe.log"
APP_LOG="$LOGS/app.log"
META="$LOGS/run-meta.txt"
PROBE_CONSOLE="$LOGS/probe.console.log"
CASES_DIR="${E2E_CASES_DIR:-$LOGS/cases}"
SUMMARY_JSON="${E2E_SUMMARY:-$LOGS/summary.json}"
E2E_PLAN="$HERE/build/e2e-plan.json"
RESOLVED_SCRIPT="$HERE/build/script-e2e-$APP_PORT.txt"

mkdir -p "$LOGS" "$CASES_DIR" "$HERE/build"
# 续跑保留上一轮逐例 JSON；探针日志只记本轮，先把上一轮留档
if [ -s "$PROBE_LOG" ]; then cp "$PROBE_LOG" "$LOGS/probe.prev.log"; fi
: > "$PROBE_LOG"
: > "$APP_LOG"

echo "=== T-AgentE2EFakeIde 端到端验证 ==="

# ── 1) 探针编译 ────────────────────────────────────────────────
echo "[1/7] 编译假 IDE 探针"
mkdir -p "$HERE/build"
javac -encoding UTF-8 -d "$HERE/build" "$HERE/FakeIde.java" || { echo "探针编译失败"; exit 3; }

# ── 2) 按 mark 分节规划待跑用例（可断点续跑，不静默跳过） ────────
echo "[2/7] 规划逐例 JSON（resume=$E2E_RESUME）"
export E2E_SCRIPT RESOLVED_SCRIPT CASES_DIR SUMMARY_JSON E2E_PLAN E2E_RESUME
"$PYTHON_BIN" - <<'PY' || { echo "逐例规划失败"; exit 3; }
import json, os, re

script = os.environ['E2E_SCRIPT']
out_script = os.environ['RESOLVED_SCRIPT']
cases_dir = os.environ['CASES_DIR']
plan_path = os.environ['E2E_PLAN']
resume = os.environ.get('E2E_RESUME', '1') != '0'

def safe_id(cid):
    return re.sub(r'[^0-9A-Za-z_\-\u4e00-\u9fff]+', '_', cid).strip('_') or 'case'

def parse_mark(rest):
    # "0 握手：..." / "A 停采生效：..." 用空格分；"收口：再停采一次..." 无空格，用中文冒号分
    parts = rest.split(None, 1)
    first = parts[0] if parts else 'case'
    if '：' in first or ':' in first:
        m = re.split(r'[：:]', rest, maxsplit=1)
        return m[0].strip(), m[1].strip() if len(m) > 1 else ''
    return first, parts[1].strip() if len(parts) > 1 else ''

lines = [l.rstrip('\r\n') for l in open(script, encoding='utf-8')]
preamble, blocks, cur = [], [], None
for raw in lines:
    s = raw.strip()
    if not s or s.startswith('#'):
        continue
    if s.startswith('mark '):
        cid, title = parse_mark(s[5:].strip())
        cur = {'id': cid, 'title': title, 'lines': []}
        blocks.append(cur)
    elif cur is None:
        preamble.append(s)
    else:
        cur['lines'].append(s)

# 从首节抽出握手/就绪等待指令：本轮跑首节时保留原位，续跑跳过首节时提到最前
setup = [l for l in preamble + (blocks[0]['lines'] if blocks else [])
         if l.startswith('wait-hello ') or l.startswith('wait-http ')]
if blocks:
    blocks[0]['lines'] = [l for l in blocks[0]['lines']
                          if not (l.startswith('wait-hello ') or l.startswith('wait-http '))]

results = {}
for b in blocks:
    p = os.path.join(cases_dir, safe_id(b['id']) + '.json')
    if not resume and os.path.exists(p):
        os.remove(p)  # 只删本脚本登记的用例 JSON，绝不删其它产物
    if os.path.isfile(p):
        try:
            results[b['id']] = json.load(open(p, encoding='utf-8'))
        except (OSError, ValueError):
            results[b['id']] = {}

pending = [b for b in blocks if results.get(b['id'], {}).get('passed') is not True]
pending_ids = {b['id'] for b in pending}
done_ids = [b['id'] for b in blocks if b['id'] not in pending_ids]
first_is_pending = bool(pending and blocks and pending[0]['id'] == blocks[0]['id'])

with open(out_script, 'w', encoding='utf-8') as fh:
    fh.write('# 自动生成：E2E_SCRIPT 按 mark 拆分后的本轮待跑用例（done=%d, pending=%d）\n'
             % (len(done_ids), len(pending)))
    if setup and not first_is_pending:
        fh.write('\n'.join(setup) + '\n')
    for b in pending:
        fh.write('mark %s %s\n' % (b['id'], b['title']))
        body = b['lines'] + (setup if (b is blocks[0] and first_is_pending) else [])
        if body:
            fh.write('\n'.join(body) + '\n')
    fh.write('summary\nquit\n')

plan = {
    'script': script, 'setup': setup,
    'all': [{'id': b['id'], 'title': b['title']} for b in blocks],
    'pending': [b['id'] for b in pending], 'done': done_ids,
}
with open(plan_path, 'w', encoding='utf-8') as fh:
    json.dump(plan, fh, ensure_ascii=False, indent=2)
print('PLAN total=%d done=%d pending=%s' % (len(blocks), len(done_ids), ','.join(plan['pending']) or '-'))
PY

if [ ! -s "$RESOLVED_SCRIPT" ]; then
  echo "逐例脚本为空：E2E_SCRIPT 缺少 mark 分节？$E2E_SCRIPT" >&2
  exit 3
fi
CASE_TOTAL="$("$PYTHON_BIN" -c 'import json,os; print(len(json.load(open(os.environ["E2E_PLAN"],encoding="utf-8"))["all"]))')"
CASE_PENDING="$("$PYTHON_BIN" -c 'import json,os,sys; print(len(json.load(open(os.environ["E2E_PLAN"],encoding="utf-8"))["pending"]))')"
if [ "$CASE_PENDING" = "0" ]; then
  echo "      所有用例已有 passed JSON（$CASE_TOTAL/$CASE_TOTAL），断点续跑无需重启 JVM"
  export PROBE_LOG APP_LOG META E2E_PLAN CASES_DIR SUMMARY_JSON E2E_RESUME
  export HELLO_NEVER_STARTED=0 E2E_IDENTITY_REFUSAL=0 PROBE_RC=0
  "$PYTHON_BIN" - <<'PY'
import json, os, re
plan = json.load(open(os.environ['E2E_PLAN'], encoding='utf-8'))
cases_dir, summary_path = os.environ['CASES_DIR'], os.environ['SUMMARY_JSON']
def safe_id(cid):
    return re.sub(r'[^0-9A-Za-z_\-\u4e00-\u9fff]+', '_', cid).strip('_') or 'case'
rows = []
for c in plan['all']:
    p = os.path.join(cases_dir, safe_id(c['id']) + '.json')
    d = json.load(open(p, encoding='utf-8')) if os.path.isfile(p) else {'status': 'pending', 'passed': False}
    rows.append({'id': c['id'], 'title': c['title'], 'status': d.get('status', 'pending'),
                 'passed': d.get('passed', False)})
summary = {'script': plan['script'], 'generated_at': __import__('datetime').datetime.now().isoformat(timespec='seconds'),
           'probe_rc': 0, 'resumable': True, 'total': len(rows),
           'passed': sum(1 for r in rows if r['passed']),
           'failed': sum(1 for r in rows if r['status'] == 'failed'),
           'never_started': sum(1 for r in rows if r['status'] == 'never_started'),
           'pending': sum(1 for r in rows if r['status'] == 'pending'),
           'cases': rows}
with open(summary_path, 'w', encoding='utf-8') as fh:
    json.dump(summary, fh, ensure_ascii=False, indent=2)
print('SUMMARY total=%d passed=%d failed=%d pending=%d -> %s'
      % (summary['total'], summary['passed'], summary['failed'], summary['pending'], summary_path))
PY
  echo
  echo "=== 产物 ==="
  echo "  逐例 JSON                  : $CASES_DIR"
  echo "  汇总 JSON                  : $SUMMARY_JSON"
  echo
  echo "退出码 = 0"
  exit 0
fi

# ── 3) agent 产物检查 ─────────────────────────────────────────
if [ ! -f "$AGENT_JAR" ]; then
  echo "缺少 agent jar：$AGENT_JAR"
  echo "请先构建：cd $REPO_ROOT && ./gradlew :sql-visualizer-agent:agentFatJar \\"
  echo "            -Pkotlin.compiler.execution.strategy=in-process"
  exit 3
fi
echo "      agent jar: $(ls -la "$AGENT_JAR" | awk '{print $5" bytes  "$6" "$7" "$8}')"

# ── 4) 应用 classpath / 编译 ──────────────────────────────────
# T-AgentResiduals R7：本脚本已挂 gradle 任务 e2eFakeIde / releaseGate——前置缺失一律**硬失败 + 给指引**，
# 不静默跳过（跳过＝把「没验」伪装成「验过」）。
if [ ! -d "$DEMO_DIR" ]; then
  echo "缺少 demo 工程（真机级探针的被测应用）：$DEMO_DIR"
  echo "  指定路径：DEMO_DIR=<路径> bash dev-support/e2e-fake-ide/run-e2e.sh"
  echo "            或 ./gradlew e2eFakeIde -Pe2eDemoDir=<路径>"
  echo "  环境准备见：dev-support/e2e-fake-ide/README.md"
  exit 3
fi
CP_FILE="$DEMO_DIR/target/e2e-cp.txt"
if [ ! -f "$CP_FILE" ]; then
  echo "[3/7] 生成 demo classpath（$CP_FILE）"
  ( cd "$DEMO_DIR" && "$MVN" -q $MVN_OFFLINE_FLAG dependency:build-classpath -Dmdep.outputFile=target/e2e-cp.txt ) || {
    echo "classpath 生成失败（离线模式时确认 ~/.m2 已有依赖；CI 上可传 MVN_OFFLINE=0）"; exit 3; }
fi
if [ ! -d "$DEMO_DIR/target/classes" ]; then
  echo "编译 demo 工程"
  ( cd "$DEMO_DIR" && "$MVN" -q $MVN_OFFLINE_FLAG compile ) || { echo "demo 编译失败"; exit 3; }
fi
APP_CP="$(winpath "$DEMO_DIR/target/classes");$(cat "$CP_FILE")"

# 只清理本轮 HELLO 身份的应用进程；MSYS PID 与 Windows PID 不同域，绝不误杀端口新占用者。
stop_app() {
  kill "$APP_PID" 2>/dev/null
  sleep 1
  kill -9 "$APP_PID" 2>/dev/null
  if netstat -ano 2>/dev/null | grep -q ":$APP_PORT .*LISTENING"; then
    WIN_PID="$(netstat -ano 2>/dev/null | grep ":$APP_PORT .*LISTENING" | head -1 | awk '{print $NF}')"
    AGENT_WIN_PID="$(grep -am1 -oE 'HELLO pid=[0-9]+' "$PROBE_LOG" | cut -d= -f2)"
    if [ -n "${WIN_PID:-}" ] && [ "$WIN_PID" = "$AGENT_WIN_PID" ]; then
      echo "      本轮应用仍监听端口 $APP_PORT，taskkill Windows PID=$WIN_PID"
      taskkill //F //PID "$WIN_PID" >/dev/null 2>&1
    else
      echo "      端口 $APP_PORT 的监听进程不属于本轮应用，不执行 taskkill"
    fi
  fi
}

# 逐例 JSON 落盘 + summary.json 汇总（读探针日志的 mark 分节与断言）
collect_results() {
  export PROBE_LOG APP_LOG META E2E_PLAN CASES_DIR SUMMARY_JSON E2E_RESUME
  export HELLO_NEVER_STARTED="${HELLO_NEVER_STARTED:-0}" E2E_IDENTITY_REFUSAL="${E2E_IDENTITY_REFUSAL:-0}"
  export PROBE_RC="${PROBE_RC:-1}" FAIL_REASON="${FAIL_REASON:-}"
  "$PYTHON_BIN" - <<'PY'
import datetime, json, os, re, sys

plan = json.load(open(os.environ['E2E_PLAN'], encoding='utf-8'))
cases_dir, summary_path = os.environ['CASES_DIR'], os.environ['SUMMARY_JSON']
probe_log = os.environ['PROBE_LOG']
probe_rc = int(os.environ.get('PROBE_RC', '1'))
hello_never = os.environ.get('HELLO_NEVER_STARTED', '0') == '1'
identity_refusal = os.environ.get('E2E_IDENTITY_REFUSAL', '0') == '1'
fail_reason = os.environ.get('FAIL_REASON', '')

def safe_id(cid):
    return re.sub(r'[^0-9A-Za-z_\-\u4e00-\u9fff]+', '_', cid).strip('_') or 'case'

sections = {}
cur = None
if os.path.isfile(probe_log):
    with open(probe_log, encoding='utf-8', errors='replace') as fh:
        for line in fh:
            m = re.search(r'======== (.*?) ========', line)
            if m:
                cur = m.group(1).strip().split(None, 1)[0] if m.group(1).strip() else 'case'
                sections.setdefault(cur, []).append([])
            elif cur is not None:
                m2 = re.search(r'\b(PASS|FAIL)\s+(.*)$', line)
                if m2:
                    sections[cur][-1].append({'result': m2.group(1), 'text': m2.group(2).strip()})

reason = ('HELLO 从未到达（agent 未回连，配置故障，非通用超时）' if hello_never else
          '目标身份围栏拒绝：非隔离实例（exit 2，不误伤真机）' if identity_refusal else fail_reason)
now = datetime.datetime.now().isoformat(timespec='seconds')
for cid in plan['pending']:
    secs = sections.get(cid, [])
    assertions = [a for sec in secs for a in sec]
    passes = [a for a in assertions if a['result'] == 'PASS']
    fails = [a for a in assertions if a['result'] == 'FAIL']
    if reason:
        status = 'never_started'
    elif not secs:
        status = 'never_started'
    elif fails or not passes:
        status = 'failed'
    else:
        status = 'passed'
    rec = {'id': cid, 'title': next((c['title'] for c in plan['all'] if c['id'] == cid), ''),
           'status': status, 'passed': status == 'passed', 'assertions': assertions,
           'pass_count': len(passes), 'fail_count': len(fails), 'probe_rc': probe_rc,
           'finished_at': now, 'probe_log': probe_log}
    if status != 'passed':
        rec['error'] = reason or ('case never started (probe rc=%d)' % probe_rc)
    with open(os.path.join(cases_dir, safe_id(cid) + '.json'), 'w', encoding='utf-8') as fh:
        json.dump(rec, fh, ensure_ascii=False, indent=2)

rows = []
for c in plan['all']:
    p = os.path.join(cases_dir, safe_id(c['id']) + '.json')
    d = json.load(open(p, encoding='utf-8')) if os.path.isfile(p) else {'status': 'pending', 'passed': False}
    rows.append({'id': c['id'], 'title': c['title'], 'status': d.get('status', 'pending'),
                 'passed': bool(d.get('passed')), 'pass_count': d.get('pass_count', 0),
                 'fail_count': d.get('fail_count', 0)})
summary = {'script': plan['script'], 'generated_at': now, 'probe_rc': probe_rc, 'resumable': True,
           'total': len(rows), 'passed': sum(1 for r in rows if r['passed']),
           'failed': sum(1 for r in rows if r['status'] == 'failed'),
           'never_started': sum(1 for r in rows if r['status'] == 'never_started'),
           'pending': sum(1 for r in rows if r['status'] == 'pending'),
           'cases': rows}
with open(summary_path, 'w', encoding='utf-8') as fh:
    json.dump(summary, fh, ensure_ascii=False, indent=2)
print('CASES total=%d passed=%d failed=%d never_started=%d pending=%d -> %s'
      % (summary['total'], summary['passed'], summary['failed'],
         summary['never_started'], summary['pending'], summary_path))
if summary['passed'] != summary['total'] or probe_rc != 0:
    sys.exit(1)
PY
}

# ── 5) 起探针（必须先于应用：agent 在 premain 阶段回连） ──────
echo "[4/7] 启动假 IDE 探针 127.0.0.1:$PROBE_PORT"
MSYS2_ARG_CONV_EXCL='*' java -cp "$(winpath "$HERE/build")" FakeIde \
  --port "$PROBE_PORT" --script "$(winpath "$RESOLVED_SCRIPT")" --log "$(winpath "$PROBE_LOG")" \
  > "$PROBE_CONSOLE" 2>&1 &
PROBE_PID=$!

for i in $(seq 1 30); do
  grep -q "LISTENING" "$PROBE_LOG" 2>/dev/null && break
  sleep 0.5
done
if ! grep -q "LISTENING" "$PROBE_LOG" 2>/dev/null; then
  echo "探针未就绪，日志尾部："; tail -20 "$PROBE_LOG"
  kill "$PROBE_PID" 2>/dev/null
  exit 3
fi
echo "      探针已监听（pid=$PROBE_PID）"

# ── 6) 起真实应用（-javaagent 注入，logLevel=info 打开定位器诊断） ──
echo "[5/7] 启动 demo 应用（javaagent 注入）"
{
  echo "date=$(date -Iseconds)"
  echo "probe_port=$PROBE_PORT app_port=$APP_PORT loglevel=$LOGLEVEL"
  echo "agent_jar=$AGENT_JAR"
  echo "agent_jar_sha256=$(sha256sum "$AGENT_JAR" | awk '{print $1}')"
  echo "demo_dir=$DEMO_DIR"
  echo "demo_profile=$DEMO_PROFILE app_main=$APP_MAIN e2e_script=$E2E_SCRIPT"
  echo "e2e_resume=$E2E_RESUME case_total=$CASE_TOTAL case_pending=$CASE_PENDING"
  echo "cases_dir=$CASES_DIR summary_json=$SUMMARY_JSON"
  echo "java=$(java -version 2>&1 | head -1)"
  echo "demo_git_head=$(cd "$DEMO_DIR" && git rev-parse HEAD 2>/dev/null)"
  echo "repo_git_head=$(cd "$REPO_ROOT" && git rev-parse HEAD)"
} > "$META"

# T-ReleasePerf7 R0（20261007）：**默认**钉死 mysql profile——demo target/classes 的 application.yml
# 是 mvn 资源过滤产物（@profiles.active@），demo 工程被其他轮以 -Dprofiles.active=dm 重编后
# e2e 静默吃到 dm（达梦驱动被织入改写 VerifyError，应用起不来）。命令行 arg 优先级最高，
# 不受 demo 构建态污染；README 前置本就写明 MySQL mpj_demo。
# T-IbatisPanwei：DEMO_PROFILE 显式给出时按它走（换驱动/换库的真机验收），默认行为不变。
MSYS2_ARG_CONV_EXCL='*' java \
  "-javaagent:$(winpath "$AGENT_JAR")=port=$PROBE_PORT;logLevel=$LOGLEVEL" \
  -Dfile.encoding=UTF-8 \
  -cp "$APP_CP" \
  "$APP_MAIN" \
  --spring.profiles.active="$DEMO_PROFILE" --server.port="$APP_PORT" \
  > "$APP_LOG" 2>&1 &
APP_PID=$!
echo "      应用已启动（pid=$APP_PID），日志：$APP_LOG"

# P0-8：「turn 从未启动」从通用超时拆出——HELLO 是 agent 回连的唯一身份凭据；
# 有界窗口内没到即配置故障（agent 未注入/端口错/被真机实例接管），不等满 300s 通用超时。
HELLO_NEVER_STARTED=0
E2E_IDENTITY_REFUSAL=0
PROBE_RC=1
FAIL_REASON=""
HELLO_SEEN=0
for i in $(seq 1 "$E2E_HELLO_TIMEOUT"); do
  if grep -aq "PASS HELLO 到达" "$PROBE_LOG" 2>/dev/null; then
    HELLO_SEEN=1
    break
  fi
  if ! kill -0 "$PROBE_PID" 2>/dev/null; then
    wait "$PROBE_PID"; PROBE_RC=$?
    break
  fi
  sleep 1
done
if [ "$HELLO_SEEN" = "0" ] && kill -0 "$PROBE_PID" 2>/dev/null; then
  HELLO_NEVER_STARTED=1
  echo "      HELLO 从未到达（${E2E_HELLO_TIMEOUT}s 内 agent 未回连，配置故障，非通用超时）"
  echo "      探针日志尾部："; tail -15 "$PROBE_LOG"
  kill "$PROBE_PID" 2>/dev/null
  PROBE_RC=2
fi

AGENT_WIN_PID="$(grep -am1 -oE 'HELLO pid=[0-9]+' "$PROBE_LOG" | cut -d= -f2)"
# 可选目标身份围栏：仅当显式给 E2E_SANDBOX_ROOT 时启用；只读核对沙盒标记与端口监听 PID，
# 非隔离实例退出码 2、不误伤真机、不清理非本轮进程。
if [ "$HELLO_NEVER_STARTED" = "0" ] && [ -n "$E2E_SANDBOX_ROOT" ]; then
  echo "      目标身份围栏：sandbox_root=$E2E_SANDBOX_ROOT expect_port=$APP_PORT hello_pid=$AGENT_WIN_PID"
  "$PYTHON_BIN" -I "$REPO_ROOT/dev-support/check-sandbox-preflight.py" \
    --identity-only --sandbox-root "$E2E_SANDBOX_ROOT" \
    --expect-port "$APP_PORT" --expect-hello-pid "$AGENT_WIN_PID"
  FENCE_RC=$?
  if [ "$FENCE_RC" -ne 0 ]; then
    E2E_IDENTITY_REFUSAL=1
    PROBE_RC=$FENCE_RC
    echo "      身份围栏拒绝（退出码 $FENCE_RC），只清理本轮 HELLO 进程"
    kill "$PROBE_PID" 2>/dev/null
    stop_app
    collect_results || true
    echo; echo "退出码 = $PROBE_RC"; exit "$PROBE_RC"
  fi
fi

if [ "$HELLO_NEVER_STARTED" = "1" ]; then
  stop_app
  collect_results || true
  echo; echo "退出码 = $PROBE_RC"; exit "$PROBE_RC"
fi

# ── 7) 等探针跑完脚本（最多 300s，防挂死） ───────────────────
echo "[6/7] 等探针脚本执行完毕（握手/停采/恢复/脱敏/收口）"
for i in $(seq 1 300); do
  if ! kill -0 "$PROBE_PID" 2>/dev/null; then
    wait "$PROBE_PID"
    PROBE_RC=$?
    break
  fi
  sleep 1
done
if kill -0 "$PROBE_PID" 2>/dev/null; then
  echo "      探针超时未结束（300s），强制终止"
  kill "$PROBE_PID" 2>/dev/null
  PROBE_RC=124
  FAIL_REASON="探针通用超时（300s，非 HELLO 从未到达）"
fi
echo "      探针退出码 = $PROBE_RC"

# 给应用一点时间把最后一批诊断打点刷进日志
sleep 2
echo "[7/7] 关闭应用（pid=$APP_PID）"
stop_app

collect_results
COLLECT_RC=$?

echo
echo "=== 产物 ==="
echo "  探针日志（帧级 + 断言）: $PROBE_LOG"
echo "  应用日志（agent 打点） : $APP_LOG"
echo "  运行元数据            : $META"
echo "  逐例 JSON             : $CASES_DIR"
echo "  汇总 JSON             : $SUMMARY_JSON"
echo
echo "=== 探针 SUMMARY ==="
sed -n '/──────── SUMMARY ────────/,/─────────────────────────/p' "$PROBE_LOG"
echo
echo "=== 应用侧定位器诊断（entryKey 取证）==="
grep -a -E "T-SourceJumpFunnel|T-AgentSourceLocateStale|T-AgentConfigChannel" "$APP_LOG" | head -40
echo
if [ "$PROBE_RC" -ne 0 ]; then
  echo "退出码 = $PROBE_RC"
  exit "$PROBE_RC"
fi
echo "退出码 = $COLLECT_RC"
exit "$COLLECT_RC"
