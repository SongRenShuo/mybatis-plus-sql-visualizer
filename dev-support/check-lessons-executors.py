#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""LESSONS 执行者索引（只读，零依赖）：扫 `执行者:` 缺失 / `仅记性` 并按 Seen 降序派活。

背景（P1-3「规则↔执行者表」，correct 机制「一条规则如果没有机器执行者，它就不存在」）：
`docs/LESSONS.md` 每条条目在标题下第一行有 `**执行者**：<值>`，值是**真实机器执行者**
（守卫测试类 / `dev-support/` 脚本 / `CI test(1)-(5)`），没有机器执行者的一律写 `仅记性（待补）`。
本脚本只做索引与派活排序，**不改 Seen 计数、不动 S 条目 Seen≥3 门槛**——那不是第二套制度。

判据：
  - 缺失：条目内没有任何 `执行者` 字段行（`执行者:` 或 `**执行者**：` 都认）；
  - 仅记性：字段值包含 `仅记性`（含 `仅记性（待补）`）；
  - 有执行者：其余非空值。
Seen 计数取**条目体内第一个** `Seen N×`（L90/L21 这类写法的括号内还有 `×2`/`×1`，
取最后一个会被带偏）；无 Seen 的按 0 排最后。

退出码：0＝全部条目的执行者字段齐全且都不是「仅记性」；1＝尚有缺失或仅记性（即待派活清单非空，
现在就是 1；将来接门禁时可直接 `python -I dev-support/check-lessons-executors.py` 判定）。
用法：`python -I dev-support/check-lessons-executors.py [--self-test]`
"""
import os, re, sys  # noqa: E401 —— 与 check-lessons-ids.py 保持同一写法

sys.stdout.reconfigure(encoding="utf-8", errors="replace")  # L71：Windows 控制台默认 GBK

LEDGER = os.path.join("docs", "LESSONS.md")
HEAD_RE = re.compile(r"^###\s+(L\d+)\b(.*)$")
EXEC_RE = re.compile(r"^\s*(?:\*\*)?执行者(?:\*\*)?\s*[：:]\s*(.*)$")
SEEN_RE = re.compile(r"Seen\s*(\d+)\s*[×x]")
PENDING = "仅记性"


def split_entries(text):
    """返回 [{'num','line','title','body'}]；body 为标题行之后到下一个 `### L<n>` 之前的行。"""
    lines = text.split("\n")
    marks = [(i, HEAD_RE.match(ln)) for i, ln in enumerate(lines)]
    marks = [(i, m) for i, m in marks if m]
    out = []
    for k, (i, m) in enumerate(marks):
        end = marks[k + 1][0] if k + 1 < len(marks) else len(lines)
        out.append({"num": m.group(1), "line": i + 1,
                    "title": m.group(2).strip(), "body": lines[i + 1:end]})
    return out


def executor_of(body):
    """取条目内第一个 `执行者` 字段行的值；没有则返回 None。"""
    for line in body:
        m = EXEC_RE.match(line)
        if m:
            return m.group(1).strip()
    return None


def seen_of(body):
    """取条目体内第一个 `Seen N×`；没有记 0。"""
    for line in body:
        m = SEEN_RE.search(line)
        if m:
            return int(m.group(1))
    return 0


def classify(entries):
    """返回 (有执行者, 仅记性, 缺失) 三组，每组元素＝(Seen, 编号, 行号, 标题, 值)。"""
    have, pending, missing = [], [], []
    for e in entries:
        seen, val = seen_of(e["body"]), executor_of(e["body"])
        item = (seen, e["num"], e["line"], e["title"], val or "")
        if val is None or not val:
            missing.append(item)
        elif PENDING in val:
            pending.append(item)
        else:
            have.append(item)
    key = lambda x: (-x[0], int(x[1][1:]))
    return sorted(have, key=key), sorted(pending, key=key), sorted(missing, key=key)


def report(entries):
    have, pending, missing = classify(entries)
    print("== LESSONS 执行者索引（P1-3）==")
    print(f"条目总数 {len(entries)} / 有机器执行者 {len(have)} / 仅记性（待补）{len(pending)}"
          f" / 缺失 {len(missing)}")

    print(f"\n[1] 待派活（仅记性 + 缺失，按 Seen 降序，{len(pending) + len(missing)} 条）")
    for seen, num, line, title, val in sorted(pending + missing, key=lambda x: (-x[0], int(x[1][1:]))):
        why = "缺失" if val == "" else PENDING
        print(f"  Seen {seen}×  {num:<6} {LEDGER}:{line}  [{why}]  {title[:52]}")

    print(f"\n[2] 已有机器执行者（{len(have)} 条）")
    for seen, num, line, title, val in have:
        print(f"  Seen {seen}×  {num:<6} {val}")

    ok = not pending and not missing
    print("\n结论：" + ("PASS —— 每条规则都有非「仅记性」的执行者" if ok else
                        "待派活 —— 见清单 [1]（退出码 1）"))
    return 0 if ok else 1


def self_test():
    """内联样例自证：缺失/仅记性/有执行者三类恰分，Seen 排序与统计准确。"""
    sample = "\n".join([
        "### L1 甲",
        "",
        "**执行者**：仅记性（待补）",
        "**Seen 3× (2026-11-01, 2026-11-02)**",
        "",
        "### L2 乙",
        "",
        "执行者: SomeGuardTest",
        "**Seen 5× (2026-11-07 ×2, 2026-11-09 ×2)**",  # 括号内有 ×2，只许取 5
        "",
        "### L3 丙",
        "",
        "**证据**：无执行者字段的条目",
        "**Seen 1× (2026-11-03)**",
    ])
    entries = split_entries(sample)
    assert [e["num"] for e in entries] == ["L1", "L2", "L3"], entries
    assert executor_of(entries[0]["body"]) == "仅记性（待补）"
    assert executor_of(entries[1]["body"]) == "SomeGuardTest"      # `执行者:` 无星号也认
    assert executor_of(entries[2]["body"]) is None                 # 缺失
    assert [seen_of(e["body"]) for e in entries] == [3, 5, 1]      # 括号内 ×2 不污染

    have, pending, missing = classify(entries)
    assert [x[1] for x in have] == ["L2"], have
    assert [x[1] for x in pending] == ["L1"], pending
    assert [x[1] for x in missing] == ["L3"], missing
    print("  正例：1 有执行者 / 1 仅记性 / 1 缺失，Seen 5×1×3 解析准确 -> PASS")

    assert report(entries) == 1, "有仅记性与缺失时必须退出 1"
    only_ok = split_entries("### L1 甲\n\n**执行者**：FooGuardTest\n\n**Seen 1× (2026-11-01)**\n")
    assert report(only_ok) == 0, "全部有执行者时必须退出 0"
    print("  退出码：全有执行者 0、存在待派活 1，双向成立 -> PASS")

    order = split_entries("\n".join([
        "### L1 低", "", "**执行者**：仅记性（待补）", "**Seen 1× (2026-11-01)**",
        "### L9 高", "", "**执行者**：仅记性（待补）", "**Seen 4× (2026-11-02)**",
        "### L12 无", "", "**证据**：无 Seen 行",
    ]))
    _, pend, miss = classify(order)
    assert [x[1] for x in pend] == ["L9", "L1"], pend             # Seen 降序
    assert miss[0][0] == 0, miss                                  # 无 Seen 记 0、排最后
    print("  排序：Seen 降序、无 Seen 归 0 -> PASS")
    print("自证全部通过")


def main(argv):
    if "--self-test" in argv:
        self_test()
        return 0
    ledger = os.path.join(os.getcwd(), LEDGER)
    if not os.path.isfile(ledger):
        print(f"找不到账本：{LEDGER}（请在仓库根目录运行）", file=sys.stderr)
        return 2
    with open(ledger, encoding="utf-8", errors="replace") as fh:
        text = fh.read().replace("\r\n", "\n")
    return report(split_entries(text))


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
