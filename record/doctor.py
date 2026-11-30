#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""沙盒 Doctor：先判这个沙盒值不值得验。只读五步自检，只聚合既有脚本与命令（git log / javap /
robot-server / parallel_tasks.py），不重写启动逻辑、不启动也不杀任何进程；依赖缺失一律 FAIL 并给修复提示。
用法：python -I record/doctor.py --help ｜ python -I record/doctor.py --sandbox-dir build/MPSV-Dev --commit 2688f5797 --symbol SqlLogPanel#captureToggleAction
"""
import argparse, json, os, re, shutil, subprocess, sys, time, zipfile
import urllib.error, urllib.request
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
PARALLEL_TASKS = Path(r"C:\Users\USER\.zcode\cli\parallel_tasks.py")
LOG_MAX_AGE_SEC = 300
ROBOT_TIMEOUT_SEC = 2.0
CMD_TIMEOUT_SEC = 60
USAGE_EXAMPLE = """用法示例（本脚本只读，不改任何状态；--help 有完整参数说明）：
  python -I record/doctor.py --sandbox-dir build/MPSV-Dev --commit 2688f5797 --symbol SqlLogPanel#captureToggleAction
参数：--sandbox-dir 沙盒根目录｜--commit 修复提交（jar mtime 必须晚于它）｜--symbol 符号｜--jar 直接给 jar｜--port 端口｜--json
"""

def _init_stdout():
    """Windows 控制台默认 GBK，中文读数会被吃掉；能改就改成 utf-8。"""
    for stream in (sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"): stream.reconfigure(encoding="utf-8", errors="replace")

def _run(cmd, timeout=CMD_TIMEOUT_SEC, env=None):
    """跑一条外部命令，返回 (退出码, 合并输出, 错误串)；命令不存在/超时都给可判退出码，不抛。"""
    try:
        p = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8",
                           errors="replace", timeout=timeout, env=env)
        return p.returncode, (p.stdout or "") + (p.stderr or ""), ""
    except FileNotFoundError:
        return 127, "", "命令不存在：%s" % cmd[0]
    except subprocess.TimeoutExpired:
        return 124, "", "命令超时（%ss）：%s" % (timeout, " ".join(str(c) for c in cmd[:3]))

def _ts(epoch):
    """epoch 秒 → 本地时间字符串。"""
    return time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(epoch))

def _result(step, name, ok, reading, fix=""):
    """造一条检查结果：序号、名称、是否 PASS、读数、失败时的修复提示。"""
    return {"step": step, "name": name, "ok": bool(ok), "reading": reading, "fix": fix}

def find_javap():
    """挑一个 javap，偏好高版本 JDK（项目是 21 字节码，JDK8 的 javap 读不了）；返回 (大版本, 路径, 版本串)。"""
    cands = [Path(os.environ["JAVA_HOME"]) / "bin" / "javap.exe"] if os.environ.get("JAVA_HOME") else []
    for root in (Path.home() / ".jdks", Path("C:/Program Files/Java")):
        if root.is_dir():
            cands += sorted(root.glob("*/bin/javap.exe"), reverse=True) + sorted(root.glob("*/bin/javap"), reverse=True)
    if shutil.which("javap"):
        cands.append(Path(shutil.which("javap")))  # PATH 上的兜底（可能是 JDK8，靠版本号排序排在后面）
    best = None
    for cand in cands:
        rc, out, _ = _run([str(cand), "-version"], timeout=20) if cand.is_file() else (1, "", "")
        if rc != 0:
            continue
        text = (out or "").strip()
        hit = re.search(r"1\.(\d+)", text) or re.search(r"(\d+)", text)
        major = int(hit.group(1)) if hit else 0
        if best is None or major > best[0]:
            best = (major, str(cand), text)
    return best

def find_plugin_jar(sandbox):
    """沙盒里找在役插件主 jar：优先 lib 下与插件目录同名者，否则取 mtime 最新的 jar；找不到返回空串。"""
    best = None
    for pattern in ("plugins*/*/lib/*.jar", "*/plugins*/*/lib/*.jar",
                    "*/*/plugins*/*/lib/*.jar", "*/*/*/plugins*/*/lib/*.jar"):
        for jar in Path(sandbox).glob(pattern):
            try: mtime = jar.stat().st_mtime
            except OSError: continue
            rank = (1 if jar.stem.startswith(jar.parent.parent.name) else 0, mtime)
            if best is None or rank > best[0]:
                best = (rank, jar)
    return str(best[1]) if best else ""

def check_jar_mtime(jar, commit):
    """第 1 步：在役 jar 的 mtime 必须晚于修复提交（git log -1 --format=%ct），否则在验的是旧包。"""
    if not jar or not Path(jar).is_file():
        return _result(1, "在役 jar vs 修复提交", False, "找不到在役 jar：%s" % (jar or "（未定位到）"), "确认 --sandbox-dir 指向 runIde 的 build/<沙盒名>，或直接给 --jar")
    if not commit:
        return _result(1, "在役 jar vs 修复提交", False, "缺 --commit，无从比对 jar 的新旧", "给本轮修复提交，如 --commit 2688f5797（HEAD 也接受）")
    rc, out, err = _run(["git", "-C", str(REPO), "log", "-1", "--format=%ct", commit])
    if rc != 0:
        return _result(1, "在役 jar vs 修复提交", False, "git log 取不到提交 %r：%s" % (commit, (err or out).strip()[:200]), "确认 --commit 在仓库里真实存在")
    try:
        epoch = int(out.strip().splitlines()[0])
    except (ValueError, IndexError):
        return _result(1, "在役 jar vs 修复提交", False, "git log 输出不可解析：%r" % out.strip()[:200], "改用明确的提交哈希")
    mtime = Path(jar).stat().st_mtime
    reading = "jar=%s mtime=%s；提交 %s 时间=%s；差 %+d 分钟" % (
        Path(jar).name, _ts(mtime), commit, _ts(epoch), int(round((mtime - epoch) / 60.0)))
    if mtime >= epoch:
        return _result(1, "在役 jar vs 修复提交", True, reading + "（jar 晚于提交 ⇒ 在验新包）")
    return _result(1, "在役 jar vs 修复提交", False, reading + "（jar 早于提交 ⇒ 在验旧包）", "正常关 IDE 后外部重跑 runIde（Windows 开发沙盒不能热重载），再跑本自检")

def _resolve_class(jar, simple):
    """简单类名 → jar 条目里的全限定名（优先非内部类）；解析不到给空串，打不开 jar 给错误串。"""
    try:
        with zipfile.ZipFile(str(jar)) as zf:
            names = [n for n in zf.namelist() if n.endswith(".class")]
    except (OSError, zipfile.BadZipFile) as exc:
        return "", "打不开 jar：%s" % exc
    hits = [n for n in names if n.rsplit("/", 1)[-1] == simple + ".class"]
    hits.sort(key=lambda n: ("$" in n, len(n)))
    return (hits[0][: -len(".class")].replace("/", ".") if hits else ""), ""

def check_symbol(jar, symbol, javap):
    """第 2 步：javap -p 在在役 jar 里找目标符号（Class 或 Class#member）。"""
    if not javap:
        return _result(2, "javap 找目标符号", False, "找不到 javap", "装 JDK 21（如 ~/.jdks/ms-21.x）并确认 JAVA_HOME/PATH 里有 javap；JDK8 读不了 21 字节码")
    if not symbol:
        return _result(2, "javap 找目标符号", False, "缺 --symbol", "给要核的符号，如 --symbol SqlLogPanel#captureToggleAction")
    if not jar or not Path(jar).is_file():
        return _result(2, "javap 找目标符号", False, "没有可读的 jar：%s" % (jar or "（未定位到）"), "用 --sandbox-dir 定位沙盒，或在 --jar 直接给 jar 路径")
    cls, _, member = symbol.partition("#")
    fqcn = cls
    if "." not in cls:
        fqcn, err = _resolve_class(jar, cls)
        if err:
            return _result(2, "javap 找目标符号", False, err, "确认 jar 路径是本插件的 jar")
        if not fqcn:
            return _result(2, "javap 找目标符号", False, "在役 jar 里没有名为 %s 的类（符号不在役）" % cls, "沙盒里是旧包：正常关 IDE 后重跑 runIde，再跑本自检")
    rc, out, err = _run([javap, "-p", "-cp", str(jar), fqcn])
    lines = len(out.splitlines())
    if rc != 0:
        return _result(2, "javap 找目标符号", False, "javap 读不了 %s：%s" % (fqcn, (err or out).strip()[:200]), "优先用 JDK 21 的 javap；--symbol 支持 Class 或 Class#member")
    if (not member) or re.search(r"\b%s\b" % re.escape(member), out):
        return _result(2, "javap 找目标符号", True, "类 %s 在役%s（javap -p 输出 %d 行；javap=%s）" % (fqcn, "且声明了 " + member if member else "", lines, javap))
    return _result(2, "javap 找目标符号", False, "类 %s 在役但未见声明 %s（javap -p 输出 %d 行）" % (fqcn, member, lines), "要么符号名写错，要么沙盒里是旧包：先核拼写，再决定要不要重跑 runIde")

def check_robot(port):
    """第 3 步：robot-server 探活（HTTP GET，2 秒超时）；有 HTTP 应答即算活，404 也算。"""
    url, started = "http://127.0.0.1:%d/" % port, time.time()
    try:
        with urllib.request.urlopen(url, timeout=ROBOT_TIMEOUT_SEC) as resp:
            code = resp.status
    except urllib.error.HTTPError as exc:
        code = exc.code
    except Exception as exc:  # URLError / 拒绝连接 / 超时
        cost = int((time.time() - started) * 1000)
        return _result(3, "robot-server 探活", False, "GET %s 无应答：%s（%d ms，超时上限 %ss）" % (url, exc, cost, ROBOT_TIMEOUT_SEC), "runIde 加 -PgifRobotServer=true 起沙盒；端口不是 8580 时用 --port 指定（IDE 系统属性 robot-server.port）")
    return _result(3, "robot-server 探活", True, "GET %s → HTTP %d（%d ms）" % (url, code, int((time.time() - started) * 1000)))

def check_parallel():
    """第 4 步：并行登记查询（只读跑 parallel_tasks.py check，不 register 也不 done）。"""
    if not PARALLEL_TASKS.is_file():
        return _result(4, "并行登记查询", False, "缺 %s" % PARALLEL_TASKS, "确认 zcode CLI 在该路径；路径不同时改本脚本顶部的 PARALLEL_TASKS 常量")
    rc, out, err = _run([sys.executable, str(PARALLEL_TASKS), "check"],
                        env=dict(os.environ, PYTHONIOENCODING="utf-8"))  # 子进程默认 GBK，强制 utf-8 免乱码
    text = (out or err).strip()
    names = re.findall(r"name=(\S+)", text)
    first = text.splitlines()[0][:100] if text else "（无输出）"
    if rc == 0:
        return _result(4, "并行登记查询", True, "活跃 0 条（exit 0）：%s" % first)
    if rc == 1:
        return _result(4, "并行登记查询", False, "活跃 %d 条：%s" % (len(names), "、".join(names) or first), "跑 gradle 前先 register --name <名> --sandbox <独立沙盒>；验收期同一时刻只允许一个 GUI 操作者，先确认对方是否已收工")
    return _result(4, "并行登记查询", False, "check 退出码 %d：%s" % (rc, text[:200]), "先手工跑 python %s check 看报错" % PARALLEL_TASKS)

def check_log(sandbox):
    """第 5 步：沙盒 idea.log 的 mtime 是否还在刷新（距今 < LOG_MAX_AGE_SEC 算新鲜）。"""
    if not sandbox or not Path(sandbox).is_dir():
        return _result(5, "沙盒 idea.log 刷新", False, "沙盒目录不存在：%s" % (sandbox or "（缺 --sandbox-dir）"), "给 --sandbox-dir build/<沙盒名>（runIde 的 build 目录）")
    pats = ("log*/idea.log", "*/log*/idea.log", "*/*/log*/idea.log", "*/*/*/log*/idea.log")
    logs = [p for pat in pats for p in Path(sandbox).glob(pat) if p.is_file()]  # 沙盒 log 目录深度 0~3 层
    if not logs:
        return _result(5, "沙盒 idea.log 刷新", False, "沙盒下没有 log/idea.log（已扫 4 层）", "沙盒没起过，或 --sandbox-dir 指错了层")
    newest = max(logs, key=lambda p: p.stat().st_mtime)
    age = time.time() - newest.stat().st_mtime
    reading = "%s mtime=%s（%.0f 秒前；阈值 %d 秒）" % (newest, _ts(newest.stat().st_mtime), age, LOG_MAX_AGE_SEC)
    if age <= LOG_MAX_AGE_SEC:
        return _result(5, "沙盒 idea.log 刷新", True, reading + "（日志在刷新 ⇒ IDE 在役）")
    return _result(5, "沙盒 idea.log 刷新", False, reading + "（日志已停写 ⇒ IDE 已退出或卡死）", "先确认沙盒进程还活着、IDE 是否卡在启动/退出；环境没就位前别动探针")

def parse_args(argv):
    """解析命令行；参数全为可选，缺参由主流程给用法示例，--help 始终可用。"""
    parser = argparse.ArgumentParser(
        prog="doctor.py", description="沙盒只读自检：五步判「这个沙盒值不值得验」",
        epilog="示例：python -I record/doctor.py --sandbox-dir build/MPSV-Dev --commit HEAD --symbol SqlLogPanel")
    parser.add_argument("--sandbox-dir", default="", help="沙盒根目录（runIde 的 build/<沙盒名>）")
    parser.add_argument("--commit", default="", help="本轮修复提交（jar mtime 必须晚于它；HEAD 也接受）")
    parser.add_argument("--symbol", default="", help="要核的符号：Class 或 Class#member")
    parser.add_argument("--jar", default="", help="直接指定 jar 路径（缺省按沙盒扫 plugins/*/lib）")
    parser.add_argument("--port", type=int, default=8580, help="robot-server 端口（默认 8580）")
    parser.add_argument("--json", action="store_true", help="以 JSON 输出")
    return parser.parse_args(argv)

def main(argv=None):
    """跑五步自检并打印 PASS/FAIL 与读数；返回 0（全 PASS）/ 1（有 FAIL）/ 2（缺参）。"""
    _init_stdout()
    args = parse_args(sys.argv[1:] if argv is None else argv)
    if not args.sandbox_dir and not args.jar:
        print("缺 --sandbox-dir（或 --jar）：不知道要判哪个沙盒，五步都无从读数。\n")
        print(USAGE_EXAMPLE)
        return 2
    jar = args.jar or find_plugin_jar(args.sandbox_dir)
    jv = find_javap()
    javap = jv[1] if jv else ""
    results = [check_jar_mtime(jar, args.commit), check_symbol(jar, args.symbol, javap),
               check_robot(args.port), check_parallel(), check_log(args.sandbox_dir)]
    passed = sum(1 for r in results if r["ok"])
    if args.json:
        print(json.dumps({"sandboxDir": args.sandbox_dir, "commit": args.commit, "jar": jar,
                          "javap": javap, "javapVersion": jv[2] if jv else "",
                          "passed": passed, "total": len(results), "results": results},
                         ensure_ascii=False, indent=2))
    else:
        for r in results:
            print("[%s] %d/5 %s | 读数：%s" % ("PASS" if r["ok"] else "FAIL", r["step"], r["name"], r["reading"]))
            if not r["ok"] and r["fix"]:
                print("        修复：%s" % r["fix"])
        tail = "（可以开验）" if passed == len(results) else "（先修环境或先看上面的 FAIL，drift 型失败别动探针）"
        print("\n合计：%d/%d PASS%s" % (passed, len(results), tail))
    return 0 if passed == len(results) else 1

if __name__ == "__main__":
    sys.exit(main())
