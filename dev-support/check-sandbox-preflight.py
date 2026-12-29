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

## 退出码

0 = 全部满足，可进 GUI；1 = 有前置不满足（打印逐条红线）；2 = 参数/环境错误。

用法：
    python -I dev-support/check-sandbox-preflight.py \
        --demo ../mybatis-plus-sql-visualizer-demo \
        --log build/MPSV-X/log/idea.log \
        --require-option callSiteSqlPreviewEnabled=true \
        --options-dir build/MPSV-X/.../config/options
    python -I dev-support/check-sandbox-preflight.py --self-test
"""
import os
import re
import sys
import tempfile

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

MODULE_RE = re.compile(r"<module\s+name=", re.I)
MODEL_FILES = ("modules.xml", "compiler.xml", "workspace.xml")
OPTION_RE = re.compile(r'<option\s+name="([^"]+)"\s+value="([^"]+)"', re.I)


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

    print("SELF-TEST PASS: 3 条判据改坏各红一次、全合规绿一次")
    return 0


def main(argv):
    if "--self-test" in argv:
        return self_test()
    import argparse

    ap = argparse.ArgumentParser(description="沙盒真机验收前置守门（L187 执行者）")
    ap.add_argument("--demo", help="demo 仓根目录")
    ap.add_argument("--log", help="沙盒 idea.log 路径")
    ap.add_argument("--options-dir", help="沙盒 config/options 路径")
    ap.add_argument("--require-option", action="append", default=[], metavar="NAME=VALUE",
                    help="要求落盘的非默认设置，可重复")
    args = ap.parse_args(argv)
    if not args.demo or not args.log:
        ap.error("需要 --demo 与 --log（或用 --self-test）")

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
