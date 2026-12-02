#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""LESSONS 执行者索引（只读，零依赖）：扫 `执行者:` 缺失 / `仅记性` 并按 Seen 降序派活。

背景（P1-3「规则↔执行者表」，correct 机制「一条规则如果没有机器执行者，它就不存在」）：
`docs/LESSONS.md` 每条条目在标题下第一行有 `**执行者**：<值>`，值是**真实机器执行者**
（守卫测试类 / `dev-support/` 脚本 / `CI test(1)-(5)`），没有机器执行者的一律写 `仅记性（待补）`。
本脚本只做索引与派活排序，**不改 Seen 计数、不动 S 条目 Seen≥3 门槛**——那不是第二套制度。

判据（四类判定 + 合计校验；前三类是既有语义、原样不动，「人评审（季度）」是 2026-11-30 P2 批次新增）：
  - 缺失：条目内没有任何 `执行者` 字段行（`执行者:` 或 `**执行者**：` 都认）；
  - 仅记性：字段值包含 `仅记性`（含 `仅记性（待补）`）；
  - 人评审（季度）：字段值以 `人评审（季度` 开头——判据依赖人的判断、机器判不出来，
    由 `docs/内部/LESSONS季度评审表.md` 逐季校准；**不是机器执行者，也不算待派活欠账**；
  - 有执行者：其余非空值（只认真实机器执行者，绝不含「人评审」）。
Seen 计数取**条目体内第一个** `Seen N×`（L90/L21 这类写法的括号内还有 `×2`/`×1`，
取最后一个会被带偏）；无 Seen 的按 0 排最后。

退出码：0＝全部条目的执行者字段齐全且都不是「仅记性」；1＝尚有缺失或仅记性（即待派活清单非空，
现在就是 1；将来接门禁时可直接 `python -I dev-support/check-lessons-executors.py` 判定）。
**「人评审（季度）」不计欠账**：它没有机器面，欠账由 `docs/内部/LESSONS季度评审表.md` 逐季归还，
不进 [1] 清单、不影响退出码——否则「把 64 条 P-H 改成有主」就成了本脚本最该避免的假绿。
用法：`python -I dev-support/check-lessons-executors.py [--self-test]`
"""
import os, re, sys  # noqa: E401 —— 与 check-lessons-ids.py 保持同一写法

sys.stdout.reconfigure(encoding="utf-8", errors="replace")  # L71：Windows 控制台默认 GBK

LEDGER = os.path.join("docs", "LESSONS.md")
HEAD_RE = re.compile(r"^###\s+(L\d+)\b(.*)$")
EXEC_RE = re.compile(r"^\s*(?:\*\*)?执行者(?:\*\*)?\s*[：:]\s*(.*)$")
SEEN_RE = re.compile(r"Seen\s*(\d+)\s*[×x]")
PENDING = "仅记性"
REVIEW = "人评审（季度"  # 前缀即类别：判据靠人，机器判不出来（见 docs/内部/LESSONS季度评审表.md）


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
    """返回 (有执行者, 人评审, 仅记性, 缺失) 四组，每组元素＝(Seen, 编号, 行号, 标题, 值)。"""
    have, review, pending, missing = [], [], [], []
    for e in entries:
        seen, val = seen_of(e["body"]), executor_of(e["body"])
        item = (seen, e["num"], e["line"], e["title"], val or "")
        if val is None or not val:
            missing.append(item)
        elif val.startswith(REVIEW):   # 先判前缀：人评审绝不许掉进「有机器执行者」
            review.append(item)
        elif PENDING in val:
            pending.append(item)
        else:
            have.append(item)
    key = lambda x: (-x[0], int(x[1][1:]))
    return (sorted(have, key=key), sorted(review, key=key),
            sorted(pending, key=key), sorted(missing, key=key))


def report(entries):
    have, review, pending, missing = classify(entries)
    print("== LESSONS 执行者索引（P1-3）==")
    print(f"条目总数 {len(entries)} / 有机器执行者 {len(have)} / 人评审（季度）{len(review)}"
          f" / 仅记性（待补）{len(pending)} / 缺失 {len(missing)}")
    print(f"合计 {len(entries)} = 有机器执行者 {len(have)} + 人评审（季度）{len(review)}"
          f" + 仅记性（待补）{len(pending)} + 缺失 {len(missing)}"
          f"；欠账（退出码口径）＝仅记性 {len(pending)} + 缺失 {len(missing)}")

    print(f"\n[1] 待派活（仅记性 + 缺失，按 Seen 降序，{len(pending) + len(missing)} 条）")
    for seen, num, line, title, val in sorted(pending + missing, key=lambda x: (-x[0], int(x[1][1:]))):
        why = "缺失" if val == "" else PENDING
        print(f"  Seen {seen}×  {num:<6} {LEDGER}:{line}  [{why}]  {title[:52]}")

    print(f"\n[2] 已有机器执行者（{len(have)} 条）")
    for seen, num, line, title, val in have:
        print(f"  Seen {seen}×  {num:<6} {val}")

    print(f"\n[3] 人评审（季度，{len(review)} 条，不计入待派活）"
          f"——逐条问句与结论见 docs/内部/LESSONS季度评审表.md")

    ok = not pending and not missing
    if ok:
        tail = f"；另有 {len(review)} 条「人评审（季度）」由评审表兜住，不算欠账" if review else ""
        print(f"\n结论：PASS —— 没有「仅记性（待补）」欠账{tail}")
    else:
        print("\n结论：待派活 —— 见清单 [1]（退出码 1）")
    return 0 if ok else 1


def self_test():
    """内联样例自证：缺失/仅记性/人评审（季度）/有执行者四类恰分，Seen 排序与统计准确。"""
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

    have, review, pending, missing = classify(entries)
    assert [x[1] for x in have] == ["L2"], have
    assert [x[1] for x in review] == [], review                   # 无「人评审」值时该组为空
    assert [x[1] for x in pending] == ["L1"], pending
    assert [x[1] for x in missing] == ["L3"], missing
    print("  正例：1 有执行者 / 1 仅记性 / 1 缺失，Seen 5×1×3 解析准确 -> PASS")

    assert report(entries) == 1, "有仅记性与缺失时必须退出 1"
    only_ok = split_entries("### L1 甲\n\n**执行者**：FooGuardTest\n\n**Seen 1× (2026-11-01)**\n")
    assert report(only_ok) == 0, "全部有执行者时必须退出 0"
    print("  退出码：全有执行者 0、存在待派活 1，双向成立 -> PASS")

    # 人评审（季度）：独立一类，绝不能被算成「有机器执行者」，也不算待派活欠账（退出 0）
    reviewed = split_entries("\n".join([
        "### L1 甲", "", "**执行者**：人评审（季度，见 docs/内部/LESSONS季度评审表.md #l1）",
        "**Seen 2× (2026-11-01)**",
        "### L2 乙", "", "**执行者**：FooGuardTest", "**Seen 1× (2026-11-02)**",
    ]))
    hv, rv, pd, ms = classify(reviewed)
    assert [x[1] for x in rv] == ["L1"], rv                       # 前缀识别为独立类别
    assert [x[1] for x in hv] == ["L2"], hv                       # 不混进有机器执行者
    assert pd == [] and ms == [], (pd, ms)                        # 也不落进待派活
    assert report(reviewed) == 0, "纯「人评审（季度）」不算欠账，必须退出 0"
    print("  人评审（季度）：独立类别、不算待派活、单独存在时退出 0 -> PASS")

    order = split_entries("\n".join([
        "### L1 低", "", "**执行者**：仅记性（待补）", "**Seen 1× (2026-11-01)**",
        "### L9 高", "", "**执行者**：仅记性（待补）", "**Seen 4× (2026-11-02)**",
        "### L12 无", "", "**证据**：无 Seen 行",
    ]))
    _, _, pend, miss = classify(order)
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
