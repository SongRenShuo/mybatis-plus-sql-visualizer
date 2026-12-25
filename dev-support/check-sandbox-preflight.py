#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""沙盒真机验收前置守门（只读、零依赖、可自证）——L187 执行者。

## 为什么需要这个脚本

skill `ide-ui-acceptance` 的「环境就位」章写了两条机器前置，但纯靠人记会漏：
2026-12-15 补测 FR-0061/T3 时，我起完沙盒没查 modules.xml 就直接进 GUI，
Ctrl+Shift+N 搜 R2954AoImp 得到 "Nothing to show"（skill L165 的陷阱），
才回头停 IDE、移走 .idea、重起 Trust 重导——白起了一轮沙盒、多耗十几分钟。
同一轮还在「在调用处也显示预览图标」这个默认关的开关上跟 GUI 设置搜索框磨了半天，
而 skill 明写「非默认设置直接写 config/options/<plugin>.xml + 重启，一次到位」。

本脚本把这些前置从「口号」变成**进 GUI 前可跑的判据**：任一不满足 → 退出码 1，
别进 GUI，先修环境。

## 判据

1. `--demo` 的 `.idea/*.xml`（modules.xml / compiler.xml / workspace.xml）里任一含 `<module name=`
   —— 工程模型已落盘。**注意**：2026-12-15 实测新版 IDEA 对 Maven 多模块工程并不写
   `modules.xml`，模块清单在 `compiler.xml`/`workspace.xml`；只看 modules.xml 会假红。
2. `--log` 指到的沙盒 `idea.log` 中 `updateAllMavenProjects` 命中 ≥1（Maven 真导入）；
3. 每个 `--require-option name=value`：在 `--options-dir`（沙盒 `config/options`）下
   匹配 `*<plugin>*.xml` 的文件里，含 `<option name="name" value="value"`（非默认设置已落盘）。
4. **目标身份围栏**（P0-8，可选启用；对应上游 `eval/runner.mjs:375-377`「端口实例必须是
   预期隔离实例，否则 process.exit(2)」）：给出 `--sandbox-root` / `--identity-file` /
   `--expect-instance` / `--expect-port` / `--expect-hello-pid` 任一即启用，只读核对：
   - `<sandbox-root>/sandbox-identity.json`（或 `--identity-file`）里 `isolated=true`、
     `instance_id` 与 `--expect-instance` 一致、`foreign_instances` ≤ 5（上游「非评测线程 ≤5」）；
   - `--sandbox-root` 给出时 `--log` / `--options-dir` 必须落在该沙盒根内，防真机路径冒充沙盒；
   - `--expect-port` 给出时只读查该端口 LISTENING PID，必须等于 `--expect-hello-pid`
     （或标记里的 `pid`），防端口被真机 IDE 接管；读不到监听信息直接拒绝，不静默跳过。
   `--identity-only` 只跑围栏，供 `run-e2e.sh` 在 HELLO 到达后复核目标身份。
   围栏拒绝 → **退出码 2**，且全程只读、不杀任何进程，真机不启用围栏时行为完全不变。

## 退出码

0 = 全部满足，可进 GUI；1 = 有前置不满足（打印逐条红线）；2 = 身份围栏拒绝 / 参数或环境错误。

用法：
    python -I dev-support/check-sandbox-preflight.py \
        --demo ../mybatis-plus-sql-visualizer-demo \
        --log build/SQLV-X/log/idea.log \
        --require-option callSiteSqlPreviewEnabled=true \
        --options-dir build/SQLV-X/.../config/options
    python -I dev-support/check-sandbox-preflight.py \
        --sandbox-root build/SQLV-X --expect-instance SQLV-X --expect-port 53999 \
        --expect-hello-pid 12345 --identity-only
    python -I dev-support/check-sandbox-preflight.py --self-test
"""
import json
import os
import re
import subprocess
import sys
import tempfile

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

MODULE_RE = re.compile(r"<module\s+name=", re.I)
MODEL_FILES = ("modules.xml", "compiler.xml", "workspace.xml")
OPTION_RE = re.compile(r'<option\s+name="([^"]+)"\s+value="([^"]+)"', re.I)
IDENTITY_FILE = "sandbox-identity.json"
MAX_FOREIGN_INSTANCES = 5


def read(path):
    """读全文，失败返回 None（判据层据此判环境错误）。"""
    try:
        with open(path, "r", encoding="utf-8", errors="replace") as fh:
            return fh.read()
    except OSError:
        return None


def check(demo, log, options_dir, required):
    """返回 (ok, violations[])。required 为 [(name, value), ...]。"""
    violations = []

    idea_dir = os.path.join(demo, ".idea")
    model_hits = []
    for fn in MODEL_FILES:
        body = read(os.path.join(idea_dir, fn))
        if body and MODULE_RE.search(body):
            model_hits.append(fn)
    if not model_hits:
        violations.append(
            f"工程模型未落盘：{idea_dir} 的 {MODEL_FILES} 均无 <module name="
            f"（停 IDE、备份并移走 .idea，重起 Trust 让它按 pom 重导）"
        )

    log_text = read(log)
    if log_text is None:
        violations.append(f"沙盒日志不可读：{log}")
    elif "updateAllMavenProjects" not in log_text:
        violations.append(f"Maven 未导入：{log} 无 updateAllMavenProjects（等导入/重导，别进 GUI）")

    for name, value in required:
        if not options_dir or not os.path.isdir(options_dir):
            violations.append(f"options 目录不可读：{options_dir}（无法核验 {name}）")
            continue
        found = False
        for fn in os.listdir(options_dir):
            if not fn.endswith(".xml"):
                continue
            body = read(os.path.join(options_dir, fn))
            if body and any(n == name and v == value for n, v in OPTION_RE.findall(body)):
                found = True
                break
        if not found:
            violations.append(
                f"非默认设置未落盘：{name}={value} 不在 {options_dir} 的 xml 里"
                f"（正常退出 IDE 后写 config/options/<plugin>.xml，别赌 GUI 勾选）"
            )

    return not violations, violations


def _is_within(path, root):
    try:
        rp = os.path.realpath(root)
        return os.path.commonpath([os.path.realpath(path), rp]) == rp
    except (OSError, ValueError):
        return False


def read_listening_pids(port, timeout=10):
    """只读查端口 LISTENING 的 PID 列表；无可用查询通道返回 None（不静默跳过）。"""
    if os.name == "nt":
        try:
            out = subprocess.run(["netstat", "-ano"], capture_output=True, text=True,
                                 encoding="utf-8", errors="replace", timeout=timeout).stdout
        except (OSError, subprocess.SubprocessError):
            return None
        pids = []
        for line in out.splitlines():
            if "LISTENING" not in line:
                continue
            parts = line.split()
            if len(parts) < 5:
                continue
            if parts[1].rsplit(":", 1)[-1] != str(port):
                continue
            pid = parts[-1]
            if pid.isdigit() and pid not in pids:
                pids.append(pid)
        return pids

    for cmd, pat in (
        (["ss", "-ltnp"], None),
        (["lsof", "-nP", "-iTCP:%d" % port, "-sTCP:LISTEN", "-t"], None),
    ):
        try:
            out = subprocess.run(cmd, capture_output=True, text=True,
                                 encoding="utf-8", errors="replace", timeout=timeout).stdout
        except (OSError, subprocess.SubprocessError):
            continue
        pids = []
        for line in out.splitlines():
            if cmd[0] == "ss":
                if (":%d " % port) not in line and not line.rstrip().endswith(":%d" % port):
                    continue
                m = re.search(r"pid=(\d+)", line)
                if m and m.group(1) not in pids:
                    pids.append(m.group(1))
            elif line.strip().isdigit() and line.strip() not in pids:
                pids.append(line.strip())
        return pids
    return None


def check_identity(sandbox_root=None, identity_file=None, expect_instance=None,
                   expect_port=None, expect_hello_pid=None, log=None, options_dir=None,
                   port_lookup=None, max_foreign=MAX_FOREIGN_INSTANCES):
    """返回身份围栏拒绝列表；空列表 = 通过（对应退出码 2）。未启用围栏时恒为空。"""
    enabled = any(x is not None for x in (
        sandbox_root, identity_file, expect_instance, expect_port, expect_hello_pid))
    if not enabled:
        return []

    refusals = []
    marker_path = identity_file or (os.path.join(sandbox_root, IDENTITY_FILE) if sandbox_root else None)
    marker = None
    if marker_path:
        body = read(marker_path)
        if body is None:
            refusals.append(
                f"身份围栏拒绝：隔离标记不可读 {marker_path}（非隔离实例不得进入验收，退出码 2）")
        else:
            try:
                marker = json.loads(body)
            except ValueError as exc:
                refusals.append(f"身份围栏拒绝：隔离标记非法 JSON {marker_path}: {exc}")
            if isinstance(marker, dict):
                if marker.get("isolated") is not True:
                    refusals.append(
                        f"身份围栏拒绝：{marker_path} 的 isolated 非 true（非隔离实例，只拒绝不杀进程）")
                foreign = marker.get("foreign_instances", 0)
                if isinstance(foreign, int) and not isinstance(foreign, bool) and foreign > max_foreign:
                    refusals.append(
                        f"身份围栏拒绝：非评测/真机实例数 {foreign} > {max_foreign}（上游 eval 口径）")
    if sandbox_root:
        if not os.path.isdir(sandbox_root):
            refusals.append(f"身份围栏拒绝：沙盒根不存在 {sandbox_root}")
        for label, path in (("--log", log), ("--options-dir", options_dir)):
            if path and not _is_within(path, sandbox_root):
                refusals.append(
                    f"身份围栏拒绝：{label}={path} 不在沙盒根 {sandbox_root} 内（疑似真机路径冒充沙盒）")
    if expect_instance is not None:
        actual = marker.get("instance_id") if isinstance(marker, dict) else None
        if actual != expect_instance:
            refusals.append(f"身份围栏拒绝：instance_id={actual!r} != 预期 {expect_instance!r}")
    expected_pid = expect_hello_pid or (marker.get("pid") if isinstance(marker, dict) else None)
    if expect_port is not None:
        lookup = port_lookup or read_listening_pids
        pids = lookup(expect_port)
        if pids is None:
            refusals.append(
                f"身份围栏拒绝：无法只读核验端口 {expect_port} 的监听进程（不静默跳过）")
        elif expected_pid is None:
            refusals.append(
                f"身份围栏拒绝：核验端口 {expect_port} 需要 --expect-hello-pid 或标记 pid（无法确定本轮 HELLO 身份）")
        elif pids != [str(expected_pid)]:
            refusals.append(
                f"身份围栏拒绝：端口 {expect_port} 监听 PID={pids} != 本轮 HELLO PID={expected_pid}"
                f"（端口被非本轮实例占用，禁止把验收打进真机）")
    return refusals


def self_test():
    """合成合规/违规样例：改坏任一判据必须红，全部合规必须绿。否则脚本自身失效。"""
    with tempfile.TemporaryDirectory(prefix="sbpreflight-") as td:
        demo = os.path.join(td, "demo")
        idea = os.path.join(demo, ".idea")
        os.makedirs(idea)
        log = os.path.join(td, "idea.log")
        opts = os.path.join(td, "options")
        os.makedirs(opts)

        def w(path, text):
            with open(path, "w", encoding="utf-8") as fh:
                fh.write(text)

        # 合规：模块清单只写在 compiler.xml（模拟新版 IDEA 不写 modules.xml 的形态）
        w(os.path.join(idea, "compiler.xml"), '<project><component><module name="demo"/></component></project>')
        w(log, "INFO updateAllMavenProjects started\nINFO done")
        w(os.path.join(opts, "mp-sql-visualizer.xml"),
          '<application><component name="MpSqlVisualizerSettings">'
          '<option name="callSiteSqlPreviewEnabled" value="true"/>'
          '</component></application>')

        ok, bad = check(demo, log, opts, [("callSiteSqlPreviewEnabled", "true")])
        assert ok and not bad, f"合规样例应绿，实际 {bad}"

        # 改坏判据 1：三个文件都无 <module name= → 必红
        w(os.path.join(idea, "compiler.xml"), "<project></project>")
        ok, bad = check(demo, log, opts, [("callSiteSqlPreviewEnabled", "true")])
        assert not ok and any("工程模型未落盘" in x for x in bad), f"无 module 应红，实际 {bad}"

        # 改坏判据 2：日志去掉 maven → 必红
        w(os.path.join(idea, "compiler.xml"), '<project><module name="demo"/></project>')
        w(log, "INFO nothing")
        ok, bad = check(demo, log, opts, [])
        assert not ok and any("Maven 未导入" in x for x in bad), f"无 maven 日志应红，实际 {bad}"

        # 改坏判据 3：option 值与要求不符 → 必红
        w(log, "INFO updateAllMavenProjects")
        w(os.path.join(opts, "mp-sql-visualizer.xml"),
          '<application><component name="MpSqlVisualizerSettings">'
          '<option name="callSiteSqlPreviewEnabled" value="false"/>'
          '</component></application>')
        ok, bad = check(demo, log, opts, [("callSiteSqlPreviewEnabled", "true")])
        assert not ok and any("非默认设置未落盘" in x for x in bad), f"option 值不符应红，实际 {bad}"

        # 判据 4：目标身份围栏（只读标记 + 注入端口查询，不碰真机进程）
        sbx = os.path.join(td, "SQLV-X")
        sbx_log = os.path.join(sbx, "log", "idea.log")
        sbx_opts = os.path.join(sbx, "config", "options")
        os.makedirs(os.path.dirname(sbx_log))
        os.makedirs(sbx_opts)
        w(sbx_log, "INFO updateAllMavenProjects")
        marker = os.path.join(sbx, IDENTITY_FILE)
        w(marker, json.dumps({"isolated": True, "instance_id": "SQLV-X", "pid": "4242",
                              "foreign_instances": 0}))
        fence = dict(sandbox_root=sbx, expect_instance="SQLV-X", expect_port=53999,
                     expect_hello_pid="4242", log=sbx_log, options_dir=sbx_opts,
                     port_lookup=lambda port: ["4242"])
        assert not check_identity(**fence), "隔离样例围栏应通过"

        # 原 3 条判据仍绿（log/options 在沙盒内）
        ok, bad = check(demo, sbx_log, sbx_opts, [])
        assert ok and not bad, f"沙盒内合规样例应绿，实际 {bad}"

        # 非隔离实例：isolated=false → 退出码 2
        w(marker, json.dumps({"isolated": False, "instance_id": "SQLV-X", "pid": "4242"}))
        assert any("isolated" in x for x in check_identity(**fence)), "isolated=false 应拒"
        assert main(["--identity-only", "--sandbox-root", sbx,
                     "--expect-instance", "SQLV-X"]) == 2, "非隔离实例 main 应返回 2"

        # 标记缺失 → 退出码 2（不是 1）
        os.remove(marker)
        assert main(["--identity-only", "--sandbox-root", sbx,
                     "--expect-instance", "SQLV-X"]) == 2, "缺标记应返回 2"

        # 合规标记恢复后，instance_id 不符 / 真机路径冒充 / 端口被非本轮进程占用 / 其它实例 >5
        w(marker, json.dumps({"isolated": True, "instance_id": "SQLV-X", "pid": "4242",
                              "foreign_instances": 6}))
        assert any("foreign_instances" in x or "非评测" in x for x in check_identity(**fence)), "foreign>5 应拒"
        w(marker, json.dumps({"isolated": True, "instance_id": "SQLV-Y", "pid": "4242"}))
        assert any("instance_id" in x for x in check_identity(**fence)), "instance 不符应拒"
        assert any("不在沙盒根" in x for x in check_identity(**{**fence, "log": log})), "真机日志冒充应拒"
        w(marker, json.dumps({"isolated": True, "instance_id": "SQLV-X", "pid": "4242"}))
        assert any("监听 PID" in x for x in check_identity(**{**fence, "port_lookup": lambda p: ["99999"]})), \
            "端口被非本轮 PID 占用应拒"
        assert any("无法只读核验" in x for x in check_identity(**{**fence, "port_lookup": lambda p: None})), \
            "端口不可读不得静默跳过"

    print("SELF-TEST PASS: 3 条前置判据改坏各红一次、身份围栏 7 类拒绝各红一次、合规绿一次")
    return 0


def main(argv, port_lookup=None):
    if "--self-test" in argv:
        return self_test()
    import argparse

    ap = argparse.ArgumentParser(description="沙盒真机验收前置守门（L187 执行者）")
    ap.add_argument("--demo", help="demo 仓根目录")
    ap.add_argument("--log", help="沙盒 idea.log 路径")
    ap.add_argument("--options-dir", help="沙盒 config/options 路径")
    ap.add_argument("--require-option", action="append", default=[], metavar="NAME=VALUE",
                    help="要求落盘的非默认设置，可重复")
    ap.add_argument("--sandbox-root", help="隔离沙盒根（启用目标身份围栏）")
    ap.add_argument("--identity-file", help="隔离标记 JSON 路径（默认 <sandbox-root>/sandbox-identity.json）")
    ap.add_argument("--expect-instance", help="预期沙盒 instance_id")
    ap.add_argument("--expect-port", type=int, help="预期监听端口（只读核对 LISTENING PID）")
    ap.add_argument("--expect-hello-pid", help="本轮 HELLO 的 PID（只认此进程）")
    ap.add_argument("--max-foreign", type=int, default=MAX_FOREIGN_INSTANCES,
                    help="允许的其它实例数上限（默认 5）")
    ap.add_argument("--identity-only", action="store_true", help="只跑目标身份围栏")
    args = ap.parse_args(argv)

    refusals = check_identity(
        sandbox_root=args.sandbox_root, identity_file=args.identity_file,
        expect_instance=args.expect_instance, expect_port=args.expect_port,
        expect_hello_pid=args.expect_hello_pid, log=args.log, options_dir=args.options_dir,
        port_lookup=port_lookup, max_foreign=args.max_foreign)
    if refusals:
        print("IDENTITY FENCE REFUSAL (exit 2):")
        for r in refusals:
            print("  - " + r)
        return 2
    if args.identity_only:
        print("IDENTITY FENCE PASS: 目标为隔离沙盒实例，可继续")
        return 0

    if not args.demo or not args.log:
        ap.error("需要 --demo 与 --log（或用 --self-test / --identity-only）")

    required = []
    for pair in args.require_option:
        if "=" not in pair:
            ap.error(f"--require-option 格式应为 name=value：{pair}")
        name, value = pair.split("=", 1)
        required.append((name, value))

    ok, violations = check(args.demo, args.log, args.options_dir, required)
    if ok:
        print("PREFLIGHT PASS: 工程模型/Maven 导入/非默认设置全部就位，可进 GUI")
        return 0
    print("PREFLIGHT FAIL:")
    for v in violations:
        print("  - " + v)
    return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
