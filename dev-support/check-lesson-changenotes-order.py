#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""L112 判据（只读，零依赖）：changeNotes 分区必须按「新功能 / 修复 / 优化」固定顺序。

规则出处：`docs/LESSONS.md` L112「内测『内容累计』是并入不是追加——累计条目必须按性质重排进
同一张分区表」。事故在档：v2026.11.27-beta.1（2026-11-27）用户直接报「变更日志没按新功能、修复、
优化的顺序排列」；实查 beta.2 的 6 条累计内容整块贴在 `<ul>` 尾部，读者看到的顺序变成「本发优化
→ 上一发新功能 → 上一发修复」。`check-change-notes.py` 的 C7 只校验「html 本版 `<li>` 与
preview.changeNotes 逐条相等」，两边一起错位时照样绿，**看不出跨分区错位**。

判据：分区小标题的出现顺序必须严格递增（新功能=0 → 修复=1 → 优化=2），同档重复出现
（分区被夹断）也算违规。两处事实源都扫：
  * `gradle/plugin-change-notes.html` —— changeNotes 生成链源文件，认 `<h3>` / `<h4>` 小标题；
  * `docs/发行说明/*.md` —— 内测/发行说明正文，认 `#`～`####` 里的「新功能 / 修复 / 优化」标题。
某份文件认到的分区不足 2 档时该文件无覆盖面（逐份打「单档」，不判红）；全部文件都没到 2 档时
打 `[SKIP]`——空绿不是证据。

口径边界：本判据只判**顺序**；「累计条目条数与内容三处一致」由 `check-change-notes.py` 的
C1/C5/C7 负责，不在这里重复造第二套内容比对。

用法：`python -I dev-support/check-lesson-changenotes-order.py [--self-test]`
退出码：0 = 顺序合规或判据不适用 / 1 = 分区顺序错（或被夹断） / 2 = 不在仓库根。
"""
import glob
import os
import re
import sys

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
sys.stderr.reconfigure(encoding="utf-8", errors="replace")

ANCHOR = os.path.join("gradle", "plugin-change-notes.html")
MD_GLOB = os.path.join("docs", "发行说明", "*.md")
RANK = {"新功能": 0, "修复": 1, "优化": 2}
ORDER = "新功能 → 修复 → 优化"
HTML_HEAD = re.compile(r"<h([34])[^>]*>(.*?)</h\1>", re.I | re.S)
MD_HEAD = re.compile(r"^#{1,4}\s*(新功能|修复|优化)\s*[：:]?\s*$", re.M)
TAG = re.compile(r"<[^>]+>")


def heads(text, kind):
    """抽一份分区表的小标题 → [(行号, 档名)] 按出现顺序；kind ∈ html / md。"""
    out = []
    if kind == "html":
        for m in HTML_HEAD.finditer(text):
            name = TAG.sub("", m.group(2)).strip().strip("：:")
            for key in RANK:
                if name.startswith(key):
                    out.append((text.count("\n", 0, m.start()) + 1, key))
                    break
    else:
        for m in MD_HEAD.finditer(text):
            out.append((text.count("\n", 0, m.start()) + 1, m.group(1)))
    return out


def judge(found):
    """按出现顺序判档位是否严格递增 → [(行号, 违规说明)]。"""
    bad, prev, prev_kind = [], None, None
    for no, name in found:
        rank = RANK[name]
        if prev is not None and rank == prev:
            bad.append((no, f"「{name}」分区重复出现（累计并入应合成一档，不是再开一段）"))
        elif prev is not None and rank < prev:
            bad.append((no, f"「{name}」排在「{prev_kind}」之后 —— 分区顺序应为 {ORDER}"))
        prev, prev_kind = rank, name
    return bad


def report(root):
    """扫两处分区事实源并打印读数；返回退出码。"""
    print(f"== L112 判据：changeNotes 分区必须按「{ORDER}」固定顺序 ==")
    targets = []
    if os.path.isfile(os.path.join(root, ANCHOR)):
        targets.append((ANCHOR.replace("\\", "/"), "html"))
    targets += [(p.replace(root + os.sep, "").replace("\\", "/"), "md")
                for p in sorted(glob.glob(os.path.join(root, MD_GLOB)))]
    if not targets:
        print("结论：[SKIP] 既没有 changeNotes html 也没有发行说明 md，本判据本轮无覆盖面")
        return 0
    violations, covered = [], 0
    for rel, kind in targets:
        with open(os.path.join(root, rel), encoding="utf-8", errors="replace") as fh:
            found = heads(fh.read().replace("\r\n", "\n"), kind)
        kinds = [name for _, name in found]
        if len(set(kinds)) < 2:
            print(f"  [单档] {rel} —— {'、'.join(kinds) if kinds else '无分区小标题'}"
                  "（不足 2 档，无跨档可比对象）")
            continue
        covered += 1
        bad = judge(found)
        seq = " → ".join(kinds)
        if bad:
            violations += [(rel, no, why) for no, why in bad]
            print(f"  [FAIL] {rel} —— 实测顺序 {seq}")
        else:
            print(f"  [OK  ] {rel} —— 顺序 {seq}")
    print(f"扫描 {len(targets)} 份 / 有跨档分区 {covered} 份 / 违规 {len(violations)} 条")
    for rel, no, why in violations:
        print(f"  [FAIL] {rel}:{no} —— {why}")
    if violations:
        print("结论：FAIL —— 分区被夹断时读者看到的顺序是乱的（C7 逐条相等照样绿，看不出这个）")
        return 1
    if not covered:
        print("结论：[SKIP] 没有任何文件出现 2 档以上分区，本判据本轮无覆盖面")
        return 0
    print(f"结论：PASS —— 分区小标题顺序与 {ORDER} 一致")
    return 0


def self_test():
    """内联样例自证：①错序恰 1 红 ②正例 PASS ③单档 SKIP ④分区夹断记红。"""
    import tempfile

    good_md = "# v1\n\n## 这一版有什么\n\n### 新功能\n\n- a\n\n### 修复\n\n- b\n\n### 优化\n\n- c\n"
    bad_md = "# v1\n\n### 优化\n\n- c\n\n### 新功能\n\n- a\n\n### 修复\n\n- b\n"
    split_md = "# v1\n\n### 修复\n\n- b\n\n### 新功能\n\n- a\n"
    good_html = "<h2>v1</h2>\n<h3>新功能</h3>\n<ul><li>a</li></ul>\n<h3>修复</h3>\n<ul><li>b</li></ul>\n"
    bad_html = "<h2>v1</h2>\n<h3>修复</h3>\n<ul><li>b</li></ul>\n<h3>新功能</h3>\n<ul><li>a</li></ul>\n"

    assert [n for _, n in heads(good_md, "md")] == ["新功能", "修复", "优化"]
    assert judge(heads(good_md, "md")) == []                           # ② 正例
    assert [n for _, n in heads(good_html, "html")] == ["新功能", "修复"]
    one = judge(heads(bad_md, "md"))
    assert len(one) == 1 and "分区顺序应为" in one[0][1], one          # ① 恰红一条
    assert len(judge(heads(split_md, "md"))) == 1
    assert len(judge(heads(bad_html, "html"))) == 1                    # html 侧同判
    print("  样例：优化→新功能→修复 恰 1 红 / 正序全绿 / html 侧同判 -> PASS")

    with tempfile.TemporaryDirectory() as tmp:
        def write(rel, text):
            """写样例文件（仅 tempdir，用完即删）。"""
            full = os.path.join(tmp, rel)
            os.makedirs(os.path.dirname(full) or tmp, exist_ok=True)
            with open(full, "w", encoding="utf-8", newline="\n") as fh:
                fh.write(text)

        md = os.path.join("docs", "发行说明", "20260101-0000-x-内测说明.md")
        assert report(tmp) == 0, "无分区事实源时必须 SKIP 而不是假红"
        write(md, good_md)
        assert report(tmp) == 0, "正序必须退出 0"
        write(md, bad_md)
        assert report(tmp) == 1, "错序必须退出 1"
        write(md, "### 修复\n\n- b\n")
        assert report(tmp) == 0, "单档必须判 SKIP 不是 PASS"
        write(ANCHOR, bad_html)
        write(md, good_md)
        assert report(tmp) == 1, "changeNotes html 错序必须退出 1"
        print("  退出码：无事实源 SKIP 0 / 正序 0 / 错序 1 / 单档 SKIP 0 / html 错序 1 -> PASS")
    print("自证全部通过")


def main(argv):
    """入口：--self-test 走自证；否则扫当前仓库。"""
    if "--self-test" in argv:
        self_test()
        return 0
    root = argv[argv.index("--report") + 1] if "--report" in argv else os.getcwd()
    if not os.path.isdir(os.path.join(root, "docs")):
        print("找不到 docs/（请在仓库根目录运行）", file=sys.stderr)
        return 2
    return report(root)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
