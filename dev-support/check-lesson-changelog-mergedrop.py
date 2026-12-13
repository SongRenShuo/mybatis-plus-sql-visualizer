#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""L178 判据（只读，零依赖）：CHANGELOG 转正时，内测段 / [Unreleased] 里出现过的条目不能被压掉。

规则出处：`docs/LESSONS.md` L178「内测段转正按能力面重写整段时，会把各作者的独立条目和段首的
补账说明一并压掉；文档站同步以 CHANGELOG 为入口，这里漏了站点也跟着漏」。事故在档
（2026-12-13 对账，`4091f6512`）：`2026.12.3` 正式版重写整段后，六轮内测段里有编号的 87 条
条目，发行当时有 38 条整份 CHANGELOG 都找不到，D284~D302 被压成一句，11-30 的补账说明整段消失。
L121 的编号对账只查提交信息里的 D 编号，T- 任务名、提交号和「曾经成条、后来被并掉」的条目都看不见。

做法：对一个正式版段，取区间 <上一个正式版 tag>..<本版 tag>（本版还没打 tag 时到 HEAD）里
改动过 CHANGELOG.md 的每个提交，收集当时 [Unreleased] 与内测段（段名带 -beta）的条目行，以及
含 L121 / 补账 / 对账 字样的段首说明行；逐条看它现在的下落，依次判：
  在场          条目自带的编号或提交号仍在本段（正文或段首说明）里；
  在场·提交号   条目里的任务名在本区间对应的提交，或写下这条的提交（提交即回填），哈希仍在本段
                （并条时换了任务名、提交信息里也没写任务号的情况）；
  在场·同题      去掉编号与提交号后，标题与本段某条现存条目相同，且现存那条自己带着编号或
                提交号（同一条修复换引了后一笔提交；标题没变、编号被抹掉的不算）；
  在别的段      以上都不中，但编号或提交号出现在 CHANGELOG 别的段里（只提示，不算丢）；
  丢            整份 CHANGELOG 里都找不到。
段首说明同理：它列过的编号现在整份都找不到才算丢。内测期被后续方案取代、不该进正式版的
条目，把任务名写进本版段首的对账说明里即算在场——「不单独成条」要有地方登记，不能靠沉默。

用法：`python -I dev-support/check-lesson-changelog-mergedrop.py [--version X] [--base REF] [--tip REF]
       [--all] [--at REF] [--root DIR] [--self-test]`
默认审 CHANGELOG 里最新的正式版段，现状读工作树（转正改写还没提交也能审）；`--version X` 审
指定段；`--all` 配 `--base` 审它之后的全部正式版段；`--at REF` 改成读该提交时的 CHANGELOG
（复算历史读数用）。区间起点默认取该版之前的上一个正式版 tag。
退出码：0 = 没有丢 / 1 = 有条目或说明被压掉 / 2 = 不是 git 仓、缺 CHANGELOG.md、引用写错或取不出区间。
"""
import os, re, subprocess, sys

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
sys.stderr.reconfigure(encoding="utf-8", errors="replace")

CHANGELOG = "CHANGELOG.md"
HEAD_RE = re.compile(r"^## \[(.+?)\]")
FORMAL_RE = re.compile(r"^\d{4}\.\d+\.\d+$")
TASK_RE = re.compile(r"T-[A-Za-z][A-Za-z0-9]*(?:-[A-Za-z0-9]+)*")
ID_RE = re.compile(r"(?<![0-9A-Za-z])(?:D\d{3}|FR-\d{4}|UI-\d{4}-\d{2}|T-[A-Za-z][A-Za-z0-9]*(?:-[A-Za-z0-9]+)*)")
HASH_RE = re.compile(r"(?<![0-9A-Za-z])(?=[0-9a-f]*[a-f])[0-9a-f]{7,10}(?![0-9A-Za-z])")
NOTE_MARK = re.compile(r"L121|补账|对账")
TITLE_RE = re.compile(r"\*\*(.+?)\*\*")
KINDS = ("in", "in_hash", "in_title", "elsewhere", "dropped")


def run(args, cwd, timeout=120):
    """跑一条只读 git 命令 → (退出码, stdout)；超时/异常统一按失败返回。"""
    try:
        p = subprocess.run(args, cwd=cwd, timeout=timeout, capture_output=True, text=True,
                           encoding="utf-8", errors="replace")
        return p.returncode, (p.stdout or "")
    except (subprocess.TimeoutExpired, OSError):
        return 124, ""


def version_key(version):
    """版本号的排序键：各段按数值比。"""
    return tuple(int(p) if p.isdigit() else 0 for p in version.split("."))


def formal_tags(root):
    """正式版 tag（`YYYY.M.D`，不带后缀），按版本升序。"""
    rc, out = run(["git", "tag", "--list"], root)
    return sorted((t for t in out.split() if FORMAL_RE.match(t)), key=version_key) if rc == 0 else []


def has(text, token):
    """编号或提交号是否作为完整的一段出现在 text 里（两侧不紧贴字母数字）。"""
    return re.search(r"(?<![0-9A-Za-z-])" + re.escape(token) + r"(?![0-9A-Za-z])", text) is not None


def tokens_of(line):
    """一行里的任务名 / 编号与提交号，去重保序。"""
    return list(dict.fromkeys(ID_RE.findall(line) + HASH_RE.findall(line)))


def norm_title(entry):
    """条目的粗体标题去掉编号与提交号、再去掉标点，用来认「同题换号」。"""
    m = TITLE_RE.search(entry)
    if not m:
        return ""
    bare = HASH_RE.sub("", ID_RE.sub("", m.group(1)))
    return re.sub(r"[\W_]+", "", bare)


def visible(text, limit=150):
    """给报告用的单行摘要。"""
    return re.sub(r"\s+", " ", text).strip()[:limit]


def parse_sections(text):
    """→ [(段名, 条目行列表, 说明行列表)]；条目以 `- ` 起、说明以 `> ` 起，一行一条。"""
    out, cur = [], None
    for raw in text.replace("\r\n", "\n").split("\n"):
        m = HEAD_RE.match(raw)
        if m:
            cur = [m.group(1).strip(), [], []]
            out.append(cur)
            continue
        if cur is None:
            continue
        if raw.startswith("- "):
            cur[1].append(raw.rstrip())
        elif raw.startswith("> "):
            cur[2].append(raw.rstrip())
    return out


def historical(root, base, tip):
    """区间内各提交当时 [Unreleased] 与内测段的条目、对账说明 → ({行: 首见位置}, {行: 首见位置})。"""
    rc, out = run(["git", "log", "--format=%H", "--reverse", f"{base}..{tip}", "--", CHANGELOG], root)
    if rc != 0:
        raise RuntimeError(f"`git log {base}..{tip} -- {CHANGELOG}` 失败（退出 {rc}）—— base/tip 是不是写错了？")
    seen, notes = {}, {}
    for commit in filter(None, out.split()):
        rc, text = run(["git", "show", f"{commit}:{CHANGELOG}"], root)
        if rc != 0:
            continue
        for name, entries, section_notes in parse_sections(text):
            if name != "Unreleased" and "-beta" not in name:
                continue
            where = commit[:9] + "@[" + name + "]"
            for e in entries:
                seen.setdefault(e, where)
            for n in section_notes:
                if NOTE_MARK.search(n):
                    notes.setdefault(n, where)
    return seen, notes


def audit(root, version, base=None, tip=None, at=None):
    """审一个正式版段；返回读数 dict，区间取不出返回 None，版本或引用有问题抛 RuntimeError。"""
    if at:
        rc, whole = run(["git", "show", f"{at}:{CHANGELOG}"], root)
        if rc != 0:
            raise RuntimeError(f"`git show {at}:{CHANGELOG}` 失败—— --at 是不是写错了？")
    else:
        with open(os.path.join(root, CHANGELOG), encoding="utf-8", errors="replace") as fh:
            whole = fh.read()
    sections = parse_sections(whole)
    target = next((s for s in sections if s[0] == version), None)
    if target is None:
        raise RuntimeError(f"CHANGELOG 里没有 [{version}] 段")
    tags = formal_tags(root)
    newest = max((s[0] for s in sections if FORMAL_RE.match(s[0])), key=version_key)
    if tip is None:
        if version in tags:
            tip = version
        elif version == newest:
            tip = "HEAD"
        else:
            raise RuntimeError(f"[{version}] 没打 tag、之后又有更新的正式版，区间终点定不了——请给 --tip")
    if base is None:
        before = [t for t in tags if version_key(t) < version_key(version)]
        base = before[-1] if before else None
    if base is None:
        return None
    seen, notes = historical(root, base, tip)

    section_text = "\n".join(target[1] + target[2])
    # 同题认人的前提：现存那条自己也带着编号或提交号——标题没变、编号被抹掉的算丢
    section_titles = {norm_title(e) for e in target[1] if tokens_of(e)} - {""}
    hash_cache = {}

    def task_hashes(name):
        """本区间内提交信息提到该任务名的提交，取 7 位短哈希。"""
        if name not in hash_cache:
            rc, out = run(["git", "log", "-F", "--grep=" + name, "--format=%h", f"{base}..{tip}"], root)
            hash_cache[name] = [h[:7] for h in out.split()] if rc == 0 else []
        return hash_cache[name]

    counts = {k: 0 for k in KINDS}
    note_counts = {"in": 0, "elsewhere": 0, "dropped": 0}
    dropped, elsewhere, dropped_notes = [], [], []
    for entry, where in seen.items():
        toks = tokens_of(entry)
        if not toks:
            counts["plain"] = counts.get("plain", 0) + 1
        elif any(has(section_text, t) for t in toks):
            counts["in"] += 1
        elif (any(h in section_text for n in TASK_RE.findall(entry) for h in task_hashes(n))
              or where[:7] in section_text):
            counts["in_hash"] += 1
        elif norm_title(entry) in section_titles:
            counts["in_title"] += 1
        elif any(has(whole, t) for t in toks):
            counts["elsewhere"] += 1
            elsewhere.append((where, toks, entry))
        else:
            counts["dropped"] += 1
            dropped.append((where, toks, entry))
    for note, where in notes.items():
        toks = tokens_of(note)
        if not toks:
            continue
        if all(has(section_text, t) for t in toks):
            note_counts["in"] += 1
        elif not any(has(whole, t) for t in toks):
            note_counts["dropped"] += 1
            dropped_notes.append((where, [t for t in toks if not has(whole, t)], note))
        else:
            note_counts["elsewhere"] += 1
    return {"version": version, "base": base, "tip": tip, "at": at, "seen": len(seen),
            "notes": len(notes), "counts": counts, "note_counts": note_counts,
            "dropped": dropped, "elsewhere": elsewhere, "dropped_notes": dropped_notes}


def print_result(r):
    """打印一个段的读数；返回该段是否干净。"""
    c, n = r["counts"], r["note_counts"]
    print(f"审 [{r['version']}]：区间 {r['base']}..{r['tip']}" + (f"（现状取自 {r['at']}）" if r["at"] else ""))
    print(f"  历史条目 {r['seen']} 条：在场 {c['in']} / 在场·提交号 {c['in_hash']} / 在场·同题 {c['in_title']}"
          f" / 在别的段 {c['elsewhere']} / 丢 {c['dropped']}"
          + (f"（无编号不对账 {c['plain']}）" if c.get("plain") else ""))
    for where, toks, entry in r["dropped"]:
        print(f"    [丢] {where} {{{' '.join(toks)}}}\n         {visible(entry)}")
    for where, toks, entry in r["elsewhere"]:
        print(f"    [在别的段] {where} {{{' '.join(toks)}}}")
    print(f"  对账说明 {r['notes']} 条：在场 {n['in']} / 部分在场 {n['elsewhere']} / 丢 {n['dropped']}")
    for where, toks, note in r["dropped_notes"]:
        print(f"    [说明丢] {where} 整份找不到：{' '.join(toks)}\n         {visible(note)}")
    return not r["dropped"] and not r["dropped_notes"]


def report(root, version=None, base=None, tip=None, audit_all=False, at=None):
    """按参数审一个或全部正式版段并打印读数；返回退出码。"""
    print("== L178 判据：CHANGELOG 转正不得压掉内测段 / [Unreleased] 的条目 ==")
    if at:
        rc, whole = run(["git", "show", f"{at}:{CHANGELOG}"], root)
        if rc != 0:
            print(f"  [ERR ] `git show {at}:{CHANGELOG}` 失败—— --at 是不是写错了？")
            return 2
    else:
        with open(os.path.join(root, CHANGELOG), encoding="utf-8", errors="replace") as fh:
            whole = fh.read()
    formal = [s[0] for s in parse_sections(whole) if FORMAL_RE.match(s[0])]
    if not formal:
        print("结论：[SKIP] CHANGELOG 里没有正式版段")
        return 0
    if audit_all:
        if not base:
            print("  [ERR ] --all 要配 --base <起始正式版 tag>（它自己不审）")
            return 2
        targets = [v for v in formal if version_key(v) > version_key(base)]
    else:
        targets = [version or formal[0]]
    clean, skipped = True, []
    for v in targets:
        try:
            r = audit(root, v, None if audit_all else base, tip, at)
        except RuntimeError as exc:
            print(f"  [ERR ] {exc}")
            return 2
        if r is None:
            skipped.append(v)
            continue
        clean = print_result(r) and clean
    for v in skipped:
        print(f"审 [{v}]：之前没有正式版 tag，取不出区间（要审请给 --base）")
    if not clean:
        print("结论：FAIL —— 有条目或对账说明在转正时被压掉；补回原条目，或在本版段首的对账说明里登记编号")
        return 1
    print("结论：PASS —— 内测段 / [Unreleased] 里有编号的条目与对账说明都还在")
    return 0


def self_test():
    """内联样例自证（临时 git 仓）：①压掉三条恰红 ②补回原条目转绿 ③并条换名按提交号在场
    （任务对应的提交 / 写下这条的提交两种）④同题换提交号在场、同题抹编号算丢 ⑤只在别的段算提示
    ⑥段首说明登记即在场 ⑦被取代却没登记判红 ⑧坏引用退 2。"""
    import tempfile

    with tempfile.TemporaryDirectory() as tmp:
        env = ["git", "-c", "user.name=t", "-c", "user.email=t@t"]

        def sh(*args):
            """在临时仓里跑一条 git 命令并断言成功。"""
            rc, out = run(env + list(args), tmp)
            assert rc == 0, (args, rc, out)
            return out.strip()

        def commit(msg, path, content):
            """写一个文件并提交，返回 7 位短哈希。"""
            full = os.path.join(tmp, path)
            os.makedirs(os.path.dirname(full), exist_ok=True)
            with open(full, "w", encoding="utf-8", newline="\n") as fh:
                fh.write(content)
            sh("add", "-A")
            sh("commit", "--quiet", "-m", msg)
            return sh("rev-parse", "--short=7", "HEAD")[:7]

        def write_log(text):
            """写 CHANGELOG.md 样本（仅 tempdir，用完即删）。"""
            with open(os.path.join(tmp, CHANGELOG), "w", encoding="utf-8", newline="\n") as fh:
                fh.write(text)

        def section(body, note=""):
            """一个正式版段：段首说明（可空）+ Fixed 下的条目。"""
            return f"## [2026.1.2]\n\n{note}### Fixed\n\n{body}"

        sh("init", "--quiet", "-b", "master")
        write_log("## [Unreleased]\n")
        commit("chore: 起点", "a.txt", "1\n")
        sh("tag", "2026.1.1")
        hb = commit("fix: T-B 乙修复", "src/main/B.kt", "b\n")
        hc = commit("fix: T-C 丙修复", "src/main/C.kt", "c\n")
        entry_a = "- **甲修复（T-A）**：甲的样子\n"
        entry_b = f"- **乙修复（T-B，`{hb}`）**：乙的样子\n"
        entry_c = "- **丙修复（T-C）**：丙的样子\n"
        entry_e = "- **戊修复（T-E）**：戊的样子\n"
        # 提交即回填：修复与它的 CHANGELOG 行在同一笔提交里，提交信息不带任务号
        write_log("## [Unreleased]\n\n### Fixed\n\n" + entry_e)
        he = commit("fix: 戊的修复，提交信息里不写任务号", "src/main/E.kt", "e\n")
        write_log("## [Unreleased]\n\n### Fixed\n\n> 补账：另有 T-D 一条，不单独成条\n\n"
                  + entry_a + entry_b + entry_c + entry_e)
        commit("docs: 内测账", "a.txt", "2\n")
        write_log(section(entry_a))
        commit("release: 2026.1.2", "a.txt", "3\n")
        sh("tag", "2026.1.2")

        r = audit(tmp, "2026.1.2")
        want = {frozenset({"T-B", hb}), frozenset({"T-C"}), frozenset({"T-E"})}
        assert {frozenset(t) for _, t, _ in r["dropped"]} == want, r["dropped"]
        assert r["counts"]["in"] == 1 and r["counts"]["dropped"] == 3, r["counts"]
        assert [t for _, t, _ in r["dropped_notes"]] == [["T-D"]], r["dropped_notes"]
        assert report(tmp) == 1, "压掉三条加一条说明必须退出 1"
        print("  样例：转正只留甲，乙丙戊三条与说明里的 T-D 被抓出 -> PASS")

        merged = f"- **丙并条（T-Refactor，`{hc}`）**：丙的新写法\n"
        merged_e = f"- **戊并条（T-Other，`{he}`）**：戊的新写法\n"
        write_log(section(entry_a + entry_b + merged + merged_e, "> 对账（L121）：T-D 并进甲条\n"))
        r = audit(tmp, "2026.1.2")
        assert r["counts"]["in"] == 2 and r["counts"]["in_hash"] == 2, r["counts"]         # ②③
        assert not r["dropped"] and not r["dropped_notes"] and report(tmp) == 0
        print("  样例：乙补回原条目在场；丙并条换名但引了任务对应的提交号；戊的提交信息没写任务号，"
              "按写下这条的提交号认出 -> PASS")

        write_log(section(entry_a + "- **乙修复（`deadbee1`）**：乙的样子\n" + merged + merged_e,
                          "> 对账（L121）：T-D 并进甲条\n"))
        r = audit(tmp, "2026.1.2")
        assert r["counts"]["in_title"] == 1 and r["counts"]["in_hash"] == 2, r["counts"]     # ④
        print("  样例：乙换引了另一笔提交、标题不变，按同题认出 -> PASS")

        write_log(section(entry_a + "- **乙修复**：乙的样子\n" + merged + merged_e,
                          "> 对账（L121）：T-D 并进甲条\n"))
        r = audit(tmp, "2026.1.2")
        assert len(r["dropped"]) == 1 and "T-B" in r["dropped"][0][1], r["dropped"]           # ④b
        print("  样例：乙标题没变、编号被抹掉，同题也不认，照样算丢 -> PASS")

        write_log("## [2026.1.3]\n\n### Fixed\n\n" + entry_b + "\n"
                  + section(entry_a + merged + merged_e, "> 对账（L121）：T-D 并进甲条\n"))
        r = audit(tmp, "2026.1.2")
        assert r["counts"]["elsewhere"] == 1 and not r["dropped"] and report(tmp, version="2026.1.2") == 0  # ⑤
        print("  样例：乙的编号只在别的段，算提示不算丢 -> PASS")

        settled = "> 对账（L121）：T-D 并进甲条；T-C 的中间方案已被取代，不单独成条\n"
        write_log(section(entry_a + entry_b + merged_e, settled))
        r = audit(tmp, "2026.1.2")
        assert r["counts"]["in"] == 3 and not r["dropped"] and report(tmp, version="2026.1.2") == 0  # ⑥
        print("  样例：丙只在段首说明里登记了编号，算在场 -> PASS")

        write_log(section(entry_a + entry_b + merged_e, "> 对账（L121）：T-D 并进甲条\n"))
        assert report(tmp, version="2026.1.2") == 1, "丙被取代却没登记，必须退出 1"             # ⑦
        assert report(tmp, base="2026.1.1", audit_all=True) == 1
        write_log(section(entry_a + entry_b + merged_e, settled))
        assert report(tmp, base="2026.1.1", audit_all=True) == 0, "--all 全干净时退出 0"
        assert report(tmp, version="2026.9.9") == 2 and report(tmp, base="no-such-ref") == 2  # ⑧
        assert report(tmp, at="no-such-ref") == 2 and audit(tmp, "2026.1.2")["tip"] == "2026.1.2"
        at_head = audit(tmp, "2026.1.2", at="HEAD")                                            # 提交态还是「只留甲」
        assert len(at_head["dropped"]) == 3 and at_head["tip"] == "2026.1.2"
        print("  --all 双向成立 / 坏版本、坏 base、坏 --at 退 2 / 默认区间取上一个正式版 tag / --at 读提交态 -> PASS")
    print("自证全部通过")
    return 0


def main(argv):
    """入口：--self-test 走自证；否则按参数审。"""
    if "--self-test" in argv:
        return self_test()

    def opt(name):
        """取 `--name VALUE` 的值，未给则 None。"""
        return argv[argv.index(name) + 1] if name in argv and argv.index(name) + 1 < len(argv) else None

    root = opt("--root") or os.getcwd()
    if run(["git", "rev-parse", "--git-dir"], root)[0] != 0:
        print("这里不是 git 仓库（请在仓库根目录运行）", file=sys.stderr)
        return 2
    if not os.path.isfile(os.path.join(root, CHANGELOG)):
        print(f"找不到 {CHANGELOG}（请在仓库根目录运行）", file=sys.stderr)
        return 2
    return report(root, opt("--version"), opt("--base"), opt("--tip"), "--all" in argv, opt("--at"))


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
