#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""LESSONS 账本结构校验（只读，零依赖）：重号 / 跳号 / 引用悬空。

背景：`docs/LESSONS.md` 的编号是手工维护的，2026-11-30 实测 `### L12` 与 `### L13`
各出现两次（127 条标题、最大编号 L125）。「注意编号别重复」这类口号不是判据，本脚本才是。

三条判据（任一命中即退出码 1）：① 重号——同一 `### L<n>` 出现多次，列出各处行号与标题；
② 跳号——最大编号 ≠ 去重后条数，列出缺失编号；③ 引用悬空——全仓 `*.md` 里的 `L<n>`
引用指向不存在的编号。

引用判据的两级口径（避免把源码行号当教训引用）：`.md` 里大量 `L<数字>` 其实是**行号**
（`SqlLogPanel.kt（L1406~1414）`、`L192 倒序`），故同一行的 `L<n>` 按语境分级——
引用附近 40 字符内含强线索词（`LESSONS`/教训/账本/复发/Seen）→ **确定悬空**（计入失败）；
无线索且编号不存在 → **疑似**（仅报数，不计失败）；紧跟 `-`/`~`+数字（`L135-138`）跳过。

用法：`python -I dev-support/check-lessons-ids.py`（0 干净 / 1 有问题）；`--self-test` 内联自证。
"""
import os, re, sys  # noqa: E401 —— 单文件 ≤180 行的预算优先

sys.stdout.reconfigure(encoding="utf-8", errors="replace")  # L71：Windows 控制台默认 GBK

LEDGER = os.path.join("docs", "LESSONS.md")
HEAD_RE = re.compile(r"^###\s+(L(\d+))\b(.*)$")
REF_RE = re.compile(r"(?<![A-Za-z0-9_])L(\d+)(?!\d)")
CUE_RE = re.compile(r"LESSONS|教训|账本|复发|Seen")
CUE_WIN = 40  # 只在引用附近取窗口找线索词，否则长表格行里的源码行号会整批误报
SKIP_DIRS = {".git", "build", ".gradle", "node_modules", ".idea", ".local", "bin", "tmp"}


def parse_entries(text):
    """返回 [(编号:int, 行号:int, 标题:str), ...]，只认 `^### L<n>` 形式的条目标题。"""
    out = []
    for lineno, line in enumerate(text.split("\n"), 1):
        m = HEAD_RE.match(line)
        if m:
            out.append((int(m.group(2)), lineno, m.group(3).strip()))
    return out


def find_dups(entries):
    """重号：编号 -> [(行号, 标题), ...]，只保留出现 >1 次的。"""
    seen = {}
    for num, lineno, title in entries:
        seen.setdefault(num, []).append((lineno, title))
    return {num: hits for num, hits in seen.items() if len(hits) > 1}


def find_gaps(entries):
    """跳号：返回 (最大编号, 去重条数, 缺失编号列表)。"""
    nums = {num for num, _, _ in entries}
    if not nums:
        return 0, 0, []
    top = max(nums)
    missing = [n for n in range(1, top + 1) if n not in nums]
    return top, len(nums), missing


def iter_markdown(root):
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = sorted(d for d in dirnames if d not in SKIP_DIRS)
        for name in sorted(filenames):
            if name.endswith(".md"):
                yield os.path.join(dirpath, name)


def scan_refs(sources, known):
    """sources: {相对路径: 文本}。返回 (解析成功数, 确定悬空, 疑似)。"""
    ok = 0
    confirmed, suspected = [], []
    for path in sorted(sources):
        for lineno, line in enumerate(sources[path].split("\n"), 1):
            for m in REF_RE.finditer(line):
                tail = line[m.end():m.end() + 1]
                if tail in ("-", "~"):
                    continue  # 行号区间，不是教训引用
                num = int(m.group(1))
                if num in known:
                    ok += 1
                    continue
                ctx = line[max(0, m.start() - CUE_WIN):m.end() + CUE_WIN].strip()
                item = (path.replace(os.sep, "/"), lineno, m.group(0), ctx)
                (confirmed if CUE_RE.search(ctx) else suspected).append(item)
    return ok, confirmed, suspected


def report(entries, sources):
    known = {num for num, _, _ in entries}
    dups = find_dups(entries)
    top, distinct, missing = find_gaps(entries)
    ok, confirmed, suspected = scan_refs(sources, known)

    print("== LESSONS 账本结构校验 ==")
    print(f"条目数 {len(entries)} / 去重编号 {distinct} / 最大编号 L{top}")

    print(f"\n[1] 重号：{len(dups)} 组")
    for num in sorted(dups):
        print(f"  - L{num} 出现 {len(dups[num])} 次：")
        for lineno, title in dups[num]:
            print(f"      {LEDGER}:{lineno}  {title[:60]}")

    print(f"\n[2] 跳号：{'无' if not missing else str(len(missing)) + ' 个缺失编号'}")
    if missing:
        print("  缺失：" + "、".join(f"L{n}" for n in missing))
    elif distinct != top:
        print(f"  编号总数 {distinct} ≠ 最大编号 {top}（差异来自重号，见判据 1）")

    print(f"\n[3] 引用：解析成功 {ok} 处 / 确定悬空 {len(confirmed)} 处 / 疑似行号 {len(suspected)} 处")
    for path, lineno, ref, ctx in confirmed:
        print(f"  悬空 {path}:{lineno}  {ref}  「…{ctx}…」")
    if suspected:
        print("  疑似非教训引用（不计失败，仅示意前 10）：")
        for path, lineno, ref, ctx in suspected[:10]:
            print(f"    {path}:{lineno}  {ref}  「…{ctx}…」")

    verdict = "FAIL" if (dups or missing or confirmed) else "PASS"
    print(f"\n结论：{verdict}" + ("" if verdict == "PASS" else " —— 见上方清单"))
    return 0 if verdict == "PASS" else 1


def self_test():
    """内联样例自证：正例 PASS、重号恰报、跳号恰报、悬空恰报。"""
    good = "### L1 a\n\n### L2 b\n\n### L3 c\n"
    dup = "### L12 a\n\n### L13 b\n\n### L12 c\n\n### L13 d\n"
    gap = "### L1 a\n\n### L2 b\n\n### L4 c\n"
    g = parse_entries(good)
    assert len(g) == 3, g
    assert find_dups(g) == {}, "正例不许报重号"
    assert find_gaps(g) == (3, 3, []), find_gaps(g)
    assert scan_refs({"m.md": "见 L2 与 L3（教训）\n"}, {1, 2, 3}) == (2, [], [])
    print("  正例：条目 3 条、无重号、无跳号、引用全解析 -> PASS")

    d = parse_entries(dup)
    dups = find_dups(d)
    assert sorted(dups) == [12, 13], dups
    assert [x[0] for x in dups[12]] == [1, 5], dups[12]  # 恰报两处、行号准确
    assert [x[0] for x in dups[13]] == [3, 7], dups[13]
    print("  重号样例：L12 行 1/5、L13 行 3/7 恰各报一组 -> PASS")

    assert find_gaps(parse_entries(gap)) == (4, 3, [3])
    print("  跳号样例：最大 L4 / 去重 3 / 缺 L3 -> PASS")

    src = {
        "a.md": "已入 LESSONS L9 教训\n",      # 语境齐全 -> 确定悬空
        "b.md": "SqlLogPanel.kt（L1406~1414）\n",  # 行号区间 -> 跳过
        "c.md": "倒序 **L192** 与 L2\n",          # 无教训语境 -> 疑似，不失败
    }
    ok, confirmed, suspected = scan_refs(src, {1, 2, 3})
    assert ok == 1, ok
    assert [c[:3] for c in confirmed] == [("a.md", 1, "L9")], confirmed
    assert [c[:3] for c in suspected] == [("c.md", 1, "L192")], suspected
    assert report(parse_entries(good), {"m.md": "见 L2（教训）\n"}) == 0
    assert report(parse_entries(dup), {}) == 1
    print("  悬空样例：确定/疑似/行号区间三分各就位，退出码 0/1 双向成立 -> PASS")
    print("自证全部通过")


def main(argv):
    if "--self-test" in argv:
        self_test()
        return 0
    root, ledger = os.getcwd(), os.path.join(os.getcwd(), LEDGER)
    if not os.path.isfile(ledger):
        print(f"找不到账本：{LEDGER}（请在仓库根目录运行）", file=sys.stderr)
        return 2
    with open(ledger, encoding="utf-8") as fh:
        entries = parse_entries(fh.read())
    sources = {}
    for path in iter_markdown(root):
        try:
            with open(path, encoding="utf-8", errors="replace") as fh:
                sources[os.path.relpath(path, root)] = fh.read()
        except OSError:
            continue
    return report(entries, sources)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
