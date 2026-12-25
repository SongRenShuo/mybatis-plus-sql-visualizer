#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""SKILL.md frontmatter 只读守卫（零依赖、只使用 Python 标准库）。

判据取自上游 Alma `electron/skills/frontmatter-repair.ts:22-47,65-87`（5c5247e）：
顶层 frontmatter 的非引号纯量若含 ASCII ": " 或以 ":" 结尾，YAML 会拒读该 skill，
导致技能静默丢档。本脚本只读检查，不改写任何文件；--fix 仅把加引号后的文本打到 stdout。

用法:
  python -I dev-support/check-skill-frontmatter.py                    # 检查 10 个 skill
  python -I dev-support/check-skill-frontmatter.py <SKILL.md> [...]   # 检查指定文件
  python -I dev-support/check-skill-frontmatter.py --fix [文件 ...]   # 输出加引号修复文本
  python -I dev-support/check-skill-frontmatter.py --self-test        # 内置正反样本自检

退出码:
  默认检查: 0 = 0 告警 / 1 = 有告警 / 2 = 参数或读文件错误
  --fix:    0 = 已输出修复文本 / 1 = 无需修复 / 2 = 参数或读文件错误
  --self-test: 0 = 全过 / 1 = 失败
"""
import argparse
import json
import re
import sys
import tempfile
from pathlib import Path

TOP_KEY = re.compile(r"^([A-Za-z_][\w.-]*):[ \t]+(\S.*)$")
CONTINUATION = re.compile(r"^[ \t]+\S")
LIST_ITEM = re.compile(r"^[ \t]*-([ \t]|$)")
NOT_PLAIN = re.compile(r'^["\'|>[{&*!%@`#]')
FRONTMATTER = re.compile(r"^---\r?\n([\s\S]*?)\r?\n---(\r?\n|$)")

DEFAULT_ROOT = Path(__file__).resolve().parent.parent


def needs_quotes(value):
    """与上游 needsQuotes 同口径：非引号纯量含 ': ' 或以 ':' 结尾才需加引号。"""
    return not NOT_PLAIN.match(value) and (": " in value or value.endswith(":"))


def analyze(src, line_offset=0):
    """扫顶层键值，返回 (告警列表, 加引号后的 frontmatter 文本或 None)。"""
    lines = src.split("\n")
    out = []
    issues = []
    i = 0
    while i < len(lines):
        m = TOP_KEY.match(lines[i])
        if not m:
            out.append(lines[i])
            i += 1
            continue
        key = m.group(1)
        value = m.group(2).strip()
        j = i + 1
        # YAML 把缩进续行折进同一纯量，列表项除外。
        while j < len(lines) and CONTINUATION.match(lines[j]) and not LIST_ITEM.match(lines[j]):
            value += " " + lines[j].strip()
            j += 1
        if not needs_quotes(value):
            out.extend(lines[i:j])
            i = j
            continue
        issues.append({"line": i + 1 + line_offset, "key": key, "value": value})
        out.append("%s: %s" % (key, json.dumps(value, ensure_ascii=False)))
        i = j
    return issues, ("\n".join(out) if issues else None)


def analyze_skill_md(content):
    """返回 (告警列表, 修复后的完整文本或 None)。frontmatter 缺失视为无告警。"""
    m = FRONTMATTER.match(content)
    if not m:
        return [], None
    src = m.group(1).replace("\r\n", "\n")
    issues, repaired = analyze(src, line_offset=1)
    if repaired is None:
        return [], None
    fixed = "---\n" + repaired + "\n---" + m.group(2) + content[m.end():]
    return issues, fixed


def default_paths(root):
    base = root / ".agents" / "skills"
    return sorted(base.glob("*/SKILL.md")) if base.is_dir() else []


def display(path, root):
    try:
        return path.resolve().relative_to(root.resolve()).as_posix()
    except ValueError:
        return str(path)


def check(paths, root):
    total = 0
    for path in paths:
        issues, _ = analyze_skill_md(path.read_text(encoding="utf-8"))
        for item in issues:
            total += 1
            print("%s:%d: %s: plain scalar contains ': ' or ends with ':'" % (
                display(path, root), item["line"], item["key"]))
    print("checked %d files, %d warnings" % (len(paths), total))
    return 1 if total else 0


def fix(paths, root):
    emitted = 0
    for path in paths:
        _, fixed = analyze_skill_md(path.read_text(encoding="utf-8"))
        if fixed is None:
            continue
        emitted += 1
        sys.stdout.write("--- %s ---\n" % display(path, root))
        sys.stdout.write(fixed)
        if not fixed.endswith("\n"):
            sys.stdout.write("\n")
    return 0 if emitted else 1


def self_test(root):
    checks = []
    paths = default_paths(root)
    checks.append(("仓内 10 个 skill 0 告警", len(paths) == 10 and check(paths, root) == 0))

    bad = "---\nname: x\ndescription: Use when a: b happens\n---\n\n# X\n"
    issues, fixed = analyze_skill_md(bad)
    checks.append(("': ' 报出", len(issues) == 1 and issues[0]["line"] == 3
                   and issues[0]["key"] == "description"))
    checks.append(("--fix 输出加引号文本", fixed is not None
                   and 'description: "Use when a: b happens"' in fixed
                   and "# X" in fixed))
    checks.append(("--fix 不改写输入", bad == "---\nname: x\ndescription: Use when a: b happens\n---\n\n# X\n"))

    tail = "---\ndescription: Trigger:\n---\n"
    issues, fixed = analyze_skill_md(tail)
    checks.append(("结尾 ':' 报出并加引号", len(issues) == 1
                   and fixed is not None and 'description: "Trigger:"' in fixed))

    cont = "---\ndescription: first\n  second: third\n---\n"
    issues, fixed = analyze_skill_md(cont)
    checks.append(("缩进续行折叠", len(issues) == 1
                   and fixed is not None and 'description: "first second: third"' in fixed))

    clean = ("---\nname: x\ndescription: \"quoted: value\"\nwhen_to_use: 'single: quote'\n"
             "allowed-tools:\n  - Bash\n  - Read\n---\n")
    issues, fixed = analyze_skill_md(clean)
    checks.append(("引号纯量与列表项不报", issues == [] and fixed is None))

    plain = "---\ndescription: plain scalar without colon-space\n---\n"
    issues, fixed = analyze_skill_md(plain)
    checks.append(("普通纯量 0 告警", issues == [] and fixed is None))

    crlf = "---\r\nname: x\r\ndescription: a: b\r\n---\r\nbody\r\n"
    issues, fixed = analyze_skill_md(crlf)
    checks.append(("CRLF 保尾", len(issues) == 1 and fixed is not None
                   and fixed.endswith("---\r\nbody\r\n")))

    no_fm = "# X\ndescription: a: b\n"
    issues, fixed = analyze_skill_md(no_fm)
    checks.append(("无 frontmatter 不报", issues == [] and fixed is None))

    with tempfile.TemporaryDirectory() as tmp:
        sample = Path(tmp) / "SKILL.md"
        sample.write_text(bad, encoding="utf-8")
        checks.append(("喂入含 ': ' 样本能报出", check([sample], Path(tmp)) == 1))
        checks.append(("喂入样本 --fix 产出", fix([sample], Path(tmp)) == 0))

    failed = [name for name, ok in checks if not ok]
    print("self-test: %d passed, %d failed" % (len(checks) - len(failed), len(failed)))
    for name in failed:
        print("FAIL: %s" % name)
    return 1 if failed else 0


def main():
    parser = argparse.ArgumentParser(description="SKILL.md frontmatter 只读守卫")
    parser.add_argument("--root", type=Path, default=DEFAULT_ROOT, help="仓库根目录")
    parser.add_argument("--fix", action="store_true", help="输出加引号修复文本，不改写文件")
    parser.add_argument("--self-test", action="store_true", help="运行内置正反样本自检")
    parser.add_argument("files", nargs="*", type=Path, help="待检 SKILL.md（默认仓内 10 个）")
    args = parser.parse_args()

    if args.self_test:
        return self_test(args.root)
    files = args.files if args.files else default_paths(args.root)
    if not files:
        print("no SKILL.md found under %s" % (args.root / ".agents" / "skills"), file=sys.stderr)
        return 2
    try:
        if args.fix:
            if not args.files:
                files = [p for p in files if analyze_skill_md(p.read_text(encoding="utf-8"))[1]]
                if not files:
                    print("nothing to fix")
                    return 1
            return fix(files, args.root)
        return check(files, args.root)
    except OSError as exc:
        print("read error: %s" % exc, file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
