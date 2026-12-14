#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""CHANGELOG 条目长度检查（只读，零依赖，仅标准库）：给 W8「一条不超过 120 字」配执行者。

背景：`docs/规范/技术写作-规范.md` §4 的 W8 此前没有检查器。2026-11-30 实测 `CHANGELOG.md`
494 条 bullet 里 128 条超 400 字、最长 1,395 字（整行口径）。W8 只约束新增条目，故默认只在
「分界」之后找超限（默认分界写死 `2026-12-01`），存量 128 条不误报。

长度口径（两种都算、都输出；**判定用 visible**）：
  raw     整行字符数，含行首 `- ` 与全部 Markdown 标记。与规范 §5 存量基线的度量同形
          （`grep "^- " CHANGELOG.md | awk 'length($0)>122'`），能复现 494 / 128 / 1,395。
  visible 剥掉 Markdown 标记后的可见字符数。剥：行首列表符号、`**`/`__` 成对强调符、反引号
          对（**保留代码里的文字**）、`[文字](url)` 只留文字、裸 URL、`<标签>`、空白。规范说的
          是「字」不是「字节」，标记与链接目标不承载内容，故判定按 visible。
  不剥（剥了会少算）：单颗 `*`/`_`——`COUNT(*)`、`user_id` 里它们是内容不是标记；行内代码里
          的标识符本体、中文标点、emoji、表格竖线同理，都是读者看得见的内容。

条目日期：条目自身不带日期，取上方最近 `## ` 标题末的 ` - YYYY-MM-DD`。`[Unreleased]` 段一律算
新增；无日期标题继承相邻标题日期（先下方后上方）；日期仍判不出的按新增处理，宁可多查一条。

用法见 `--help`：默认按分界 `2026-12-01` 之后检查并 warn（退出 0）；`--all` 全量只报统计；
`--strict` 有 OVER 退出 1；`--since` 接提交号或 YYYY-MM-DD；`--self-test` 内联自证。
"""
import argparse
import os
import re
import subprocess
import sys

sys.stdout.reconfigure(encoding="utf-8", errors="replace")  # Windows 控制台默认 GBK，中文会崩

DEFAULT_LIMIT, DEFAULT_SINCE, BASELINE_THR = 120, "2026-12-01", 400
HEADING_RE, BULLET_RE = re.compile(r"^##\s+(.*)$"), re.compile(r"^\s*[-*]\s")
DATE_RE = re.compile(r"-\s*(\d{4}-\d{2}-\d{2})\s*$")
MARKUP_RULES = (  # 剥的顺序即规则：列表符号 / 链接语法 / 裸 URL / 反引号 / 成对强调符 / 标签 / 空白
    (r"^\s*[-*]\s+", ""), (r"!?\[([^\]]*)\]\([^)]*\)", r"\1"), (r"https?://\S+", ""),
    (r"`+", ""), (r"\*\*|__", ""), (r"</?[A-Za-z][^>]*>", ""), (r"\s+", ""))
SAMPLE = ["# 样例", "", "## [Unreleased]", "", "- **新条目**：短到过线", "",
          "## [2026.11.29] - 2026-11-29", "", "- **老条目**：" + "长" * 130, ""]


def strip_markup(text):
    """剥掉 Markdown 标记，返回 visible 口径的可见文本（已剔除全部空白）。"""
    for pat, rep in MARKUP_RULES:
        text = re.sub(pat, rep, text)
    return text


def parse_sections(lines):
    """返回 [(标题行号, 日期|None, 是否 Unreleased), ...]；无日期标题按相邻标题日期回填。"""
    secs = []
    for lineno, line in enumerate(lines, 1):
        m = HEADING_RE.match(line)
        if m:
            dm = DATE_RE.search(m.group(1))
            secs.append([lineno, dm.group(1) if dm else None, "unreleased" in m.group(1).lower()])
    for i, sec in enumerate(secs):
        if sec[1] or sec[2]:
            continue
        near = [s[1] for s in secs[i + 1:] + secs[:i][::-1] if s[1]]  # 先下方、后上方
        sec[1] = near[0] if near else None
    return [tuple(s) for s in secs]


def parse_bullets(lines, sections):
    """返回条目列表：行号、raw/visible 长度、首 40 字预览、所属日期与新增标记。"""
    out, idx = [], -1
    for lineno, line in enumerate(lines, 1):
        while idx + 1 < len(sections) and sections[idx + 1][0] <= lineno:
            idx += 1
        if BULLET_RE.match(line):
            vis, sec = strip_markup(line), sections[idx] if idx >= 0 else (0, None, False)
            out.append({"lineno": lineno, "raw": len(line.rstrip()), "visible": len(vis),
                        "preview": vis[:40], "date": sec[1], "unreleased": sec[2]})
    return out


def in_scope(entry, since):
    """分界判定：Unreleased 段与日期不可判的算新增，其余按 日期 >= 分界。"""
    return entry["unreleased"] or not entry["date"] or entry["date"] >= since


def baseline(entries, thr=BASELINE_THR):
    """全量统计（不追溯的存量基线）：条数、两种口径的超档次条数与最长值。"""
    raw, vis = [e["raw"] for e in entries], [e["visible"] for e in entries]
    return {"count": len(raw), "raw_over": sum(x > thr for x in raw), "raw_max": max(raw or [0]),
            "vis_over": sum(x > thr for x in vis), "vis_max": max(vis or [0])}


def resolve_since(arg):
    """把 --since 参数解析成 YYYY-MM-DD：日期直取，否则当 git rev 取该提交的提交时间。"""
    arg = (arg or "").strip() or DEFAULT_SINCE
    if re.match(r"^\d{4}-\d{2}-\d{2}$", arg):
        return arg
    try:
        proc = subprocess.run(["git", "log", "-1", "--format=%cI", arg], capture_output=True,
                              text=True, encoding="utf-8", errors="replace")
        stamp = (proc.stdout or "").strip()[:10]
    except OSError:
        stamp = ""
    if not re.match(r"^\d{4}-\d{2}-\d{2}$", stamp):
        print("错误：--since %r 既不是 YYYY-MM-DD，也不是可解析的提交" % arg)
        sys.exit(2)
    return stamp


def load_lines(path):
    """读文件并按 \\n 切行；相对路径找不到时回退到脚本同级的上一级（仓库根）。"""
    root = os.path.dirname(os.path.abspath(__file__))
    cand = [path] if os.path.isabs(path) else [path, os.path.join(root, "..", path)]
    hits = [p for p in cand if os.path.isfile(p)]
    if not hits:
        print("错误：找不到文件 %s" % path)
        sys.exit(2)
    with open(hits[0], encoding="utf-8") as fp:
        return fp.read().split("\n")


def run_check(lines, limit, since, scan_all):
    """跑一次检查并打印报告，返回 (范围内条数, 超限条数)。"""
    entries = parse_bullets(lines, parse_sections(lines))
    base, scope = baseline(entries), (entries if scan_all else
                                      [e for e in entries if in_scope(e, since)])
    over = sorted([e for e in scope if e["visible"] > limit], key=lambda e: -e["visible"])
    print("CHANGELOG 条目长度检查：判定口径 visible，上限 %d 字；%s"
          % (limit, "全量统计，不分界" if scan_all else "分界 %s 之后" % since))
    for e in ([] if scan_all else over):  # --all 只报统计，不逐条刷屏
        print("OVER %d %d 字 %s" % (e["lineno"], e["visible"], e["preview"]))
    print("检查 %d 条 / 超限 %d 条 / 最长 %d 字"
          % (len(scope), len(over), max([e["visible"] for e in scope] or [0])))
    print("存量基线：全量 %d 条中 %d 条超 %d 字（不追溯，仅参考）"
          % (base["count"], base["raw_over"], BASELINE_THR))
    print("  基线＝整行字符数（含 `- ` 与标记，同规范 §5），最长 %d 字；visible 口径 %d 条超 %d 字、最长 %d 字"
          % (base["raw_max"], base["vis_over"], BASELINE_THR, base["vis_max"]))
    if not scan_all:
        print("结论：%s" % ("分界之后没有超限条目（存量不追溯）。" if not over else
                           "%d 条新增条目超 W8，按规范 §4 移读数进 docs/经验总结/ 并留链接。" % len(over)))
    return len(scope), len(over)


def self_test():
    """内联样例断言：恰好红一条、恰好绿一条、剥标记长度正确、分界生效。"""
    entries = parse_bullets(list(SAMPLE), parse_sections(list(SAMPLE)))
    red = [e for e in entries if e["visible"] > DEFAULT_LIMIT]
    green = [e for e in entries if e["visible"] <= DEFAULT_LIMIT]
    assert len(entries) == 2 and len(red) == 1 and len(green) == 1, \
        "样例应恰好一红一绿，实得 %d/%d" % (len(red), len(green))
    assert red[0]["date"] == "2026-11-29" and not red[0]["unreleased"], "红条应归属 2026-11-29 段"
    assert strip_markup("`a_b` **c** [d](https://e/f) g") == "a_bcdg", "剥标记结果不对"
    assert len(strip_markup("- **标题**：正文")) == 5, "列表符号与成对强调符应被剥掉"
    after = [e for e in entries if in_scope(e, DEFAULT_SINCE)]
    assert len(after) == 1 and after[0]["unreleased"], "默认分界应只留下 Unreleased 那条"
    assert not [e for e in after if e["visible"] > DEFAULT_LIMIT], "分界之后不应有红条"
    assert len([e for e in entries if in_scope(e, "2026-11-01")]) == 2, "2026-11-01 应回放两条"
    print("自证通过：2 条样例恰好 1 红（2026-11-29 长条）/ 1 绿（Unreleased 短条）；剥标记 "
          "`a_b`+`**c**`+`[d](url)`+`g` = 6 字、`- **标题**：正文` = 5 字；分界 %s 生效（只留 "
          "Unreleased），2026-11-01 回放两条。" % DEFAULT_SINCE)


def main(argv):
    """解析 CLI 并分发；返回退出码：0 干净或仅警告，1 严格模式下有 OVER。"""
    ap = argparse.ArgumentParser(description="CHANGELOG 条目长度检查（只读，默认 warn）")
    ap.add_argument("--file", default="CHANGELOG.md", help="待检文件，默认 CHANGELOG.md")
    ap.add_argument("--limit", type=int, default=DEFAULT_LIMIT, help="visible 字数上限，默认 120")
    ap.add_argument("--since", default=DEFAULT_SINCE, help="分界：提交号或 YYYY-MM-DD，默认写死 2026-12-01")
    ap.add_argument("--all", action="store_true", help="不分界，只报全量统计")
    ap.add_argument("--strict", action="store_true", help="有 OVER 则退出 1")
    ap.add_argument("--self-test", action="store_true", help="内联样例自证")
    args = ap.parse_args(argv[1:])
    if args.self_test:
        return self_test()
    _, over_count = run_check(load_lines(args.file), args.limit, resolve_since(args.since), args.all)
    if args.strict and over_count:
        print("严格模式：%d 条超限，退出 1。" % over_count)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
