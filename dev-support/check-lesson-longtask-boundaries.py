#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""L181 判据（只读，零依赖）：长任务后台跑口径与后台脚本三重硬边界在场。

规则出处：`docs/LESSONS.md` L181「长任务编排口径：后台跑 + 完成通知唤醒，主控不 `sleep` 轮询；
后台脚本必须自带三重硬边界（curl `--max-time`、循环上限、工具层 `timeout`）」。
AGENTS.md:2 与 `docs/开发流程-派活与验收清单.md` §四之一 已写明纪律，本脚本把其中**机器可判**的
两面变成判据（主控会话里的 `sleep` 行为本身无法由仓内静态扫描观测，仍靠人遵守）：

1. 纪律文档在场：两份文档必须同时含「后台跑 + 完成通知」「主控不 sleep 轮询」
   与「curl --max-time / 循环上限 / 工具 timeout」口径关键词；
2. 后台轮询脚本有界：`dev-support/**/*.sh` 中含 `sleep` 的脚本，必须至少有一个有界循环
   （`for ... in $(seq ...)` / `for ... in <有限列表>`）或 `timeout` 调用；脚本内非注释
   `curl` 调用必须带 `--max-time`（curl 默认无超时，半开连接会挂成僵尸）。

用法：`python -I dev-support/check-lesson-longtask-boundaries.py [--root DIR] [--self-test]`
退出码：0 = 全部满足 / 1 = 有缺项或越界 / 2 = 不在仓库根或参数错误。
"""
import argparse
import os
import re
import sys
import tempfile

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

DOC_MARKERS = {
    "AGENTS.md": ("run_in_background: true", "禁止 `sleep` 轮询", "--max-time", "循环上限", "timeout"),
    "docs/开发流程-派活与验收清单.md": ("后台跑 + 完成通知唤醒", "主控不 `sleep` 轮询",
                                "--max-time", "seq 1 N", "timeout"),
}
BOUND_RE = re.compile(r"\bfor\b.+\bin\b|\bseq\s+1\b|\btimeout\s+", re.I)
SLEEP_RE = re.compile(r"(?<!#)\bsleep\s+[0-9]")
CURL_RE = re.compile(r"\bcurl\b")
COMMENT_RE = re.compile(r"^\s*#")


def code_lines(text):
    return [(i + 1, ln) for i, ln in enumerate(text.split("\n")) if not COMMENT_RE.match(ln)]


def scan(root):
    violations = []
    for rel, markers in DOC_MARKERS.items():
        path = os.path.join(root, *rel.split("/"))
        if not os.path.isfile(path):
            violations.append("%s 缺失" % rel)
            continue
        text = open(path, encoding="utf-8", errors="replace").read()
        for kw in markers:
            if kw not in text:
                violations.append("%s 缺口径关键词 %r" % (rel, kw))
    dev = os.path.join(root, "dev-support")
    scripts = 0
    for dirpath, _, names in os.walk(dev):
        for name in sorted(names):
            if not name.endswith(".sh"):
                continue
            path = os.path.join(dirpath, name)
            lines = code_lines(open(path, encoding="utf-8", errors="replace").read())
            rel = os.path.relpath(path, root).replace("\\", "/")
            if not any(SLEEP_RE.search(ln) for _, ln in lines):
                continue
            scripts += 1
            text = "\n".join(ln for _, ln in lines)
            if not BOUND_RE.search(text):
                violations.append("%s 含 sleep 但无循环上限或 timeout 边界" % rel)
            for lineno, ln in lines:
                if CURL_RE.search(ln) and "--max-time" not in ln:
                    violations.append("%s:%d 后台脚本裸 curl（缺 --max-time）" % (rel, lineno))
    return violations, scripts


def self_test():
    tmp = tempfile.mkdtemp(prefix="sqlv-longtask-")
    try:
        for rel, markers in DOC_MARKERS.items():
            p = os.path.join(tmp, *rel.split("/"))
            os.makedirs(os.path.dirname(p), exist_ok=True)
            open(p, "w", encoding="utf-8").write("\n".join(markers) + "\n")
        script = os.path.join(tmp, "dev-support", "watcher.sh")
        os.makedirs(os.path.dirname(script), exist_ok=True)
        open(script, "w", encoding="utf-8").write(
            "#!/bin/bash\nfor i in $(seq 1 30); do\n  sleep 5\n  curl -s --max-time 20 http://127.0.0.1\n  timeout 10 true\ndone\n")
        v, n = scan(tmp)
        assert not v and n == 1, v
        open(script, "w", encoding="utf-8").write("#!/bin/bash\nwhile :; do\n  sleep 5\n  curl -s http://127.0.0.1\ndone\n")
        v, _ = scan(tmp)
        assert len(v) == 2, v
        print("[SELF-TEST] PASS 3 判据：有界绿 / 无上限红 / 裸 curl 红")
        return 0
    finally:
        import shutil
        shutil.rmtree(tmp, ignore_errors=True)


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--root", default=".", help="仓库根")
    ap.add_argument("--self-test", action="store_true")
    a = ap.parse_args()
    if a.self_test:
        return self_test()
    root = os.path.abspath(a.root)
    if not os.path.isdir(os.path.join(root, "dev-support")):
        print("不在仓库根：缺 dev-support/", file=sys.stderr)
        return 2
    violations, scripts = scan(root)
    print("L181 后台纪律判据：文档 2 份 / 后台轮询脚本 %d 个 / 违规 %d 项" % (scripts, len(violations)))
    for v in violations:
        print("  - " + v)
    print("结论：%s" % ("PASS" if not violations else "FAIL"))
    return 0 if not violations else 1


if __name__ == "__main__":
    sys.exit(main())
