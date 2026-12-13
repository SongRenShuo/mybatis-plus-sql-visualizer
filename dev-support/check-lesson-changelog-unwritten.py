#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""L178 配套（只读，零依赖）：区间内触及 `src/main`、却从没进过 CHANGELOG 的提交——人工过目用。

规则出处：`docs/LESSONS.md` L178。合并丢损审计（check-lesson-changelog-mergedrop.py）看的是
「曾经进过内测段、后来被压掉」的条目；这里看另一半：改了生产代码、连内测段都没进过的提交。
2026-12-13 对账时靠这一步找回两条用户可见的改动（设置页「执行控制台」三档下拉、复制按钮文案
随内容切换），它们从没被任何作者写进更新日志。

判据：`git log --full-history --no-merges <base>..<tip> -- src/main` 的每笔提交，短哈希与提交
信息里的任务名 / 编号，在「区间内各提交当时的 CHANGELOG + 工作树现状」里都找不到，列为未引用。
口径边界：
  - 未引用 ≠ 漏账。内部重构、埋点、被同任务条目覆盖的都算未引用，所以本脚本只出清单，
    退出码恒 0，由人逐条过目：用户可感的补进 CHANGELOG，其余划掉。
  - 提交信息与文件清单分两次取（`--name-only` 的文件行会混进提交正文）。
  - `--full-history`：侧分支上后来被合并的提交也要算，默认的历史简化会漏掉一大半。

用法：`python -I dev-support/check-lesson-changelog-unwritten.py [--base REF] [--tip REF] [--root DIR] [--self-test]`
默认区间＝最近一个正式版 tag..HEAD（发版前看这一版有没有改了代码却没写更新说明）。
退出码：0 = 清单已出（不论有没有未引用），没有正式版 tag 又没给 --base 时打 [SKIP] 同样退 0
       / 2 = 不是 git 仓、缺 CHANGELOG.md 或引用写错。
"""
import os, re, subprocess, sys

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
sys.stderr.reconfigure(encoding="utf-8", errors="replace")

CHANGELOG = "CHANGELOG.md"
SRC_MAIN = "src/main"
FORMAL_RE = re.compile(r"^\d{4}\.\d+\.\d+$")
ID_RE = re.compile(r"(?<![0-9A-Za-z])(?:D\d{3}|T-[A-Za-z][A-Za-z0-9]*(?:-[A-Za-z0-9]+)*|FR-\d{4}|UI-\d{4}-\d{2})")
HASH_RE = re.compile(r"(?<![0-9A-Za-z])(?=[0-9a-f]*[a-f])[0-9a-f]{7,10}(?![0-9A-Za-z])")
TYPE_RE = re.compile(r"^(feat|fix|perf|refactor|docs?|test|chore|style|build|ci|revert|release|spec|hotfix|wip)(\([^)]*\))?!?:")
US, RS = "\x01", "\x02"  # 提交信息里的字段分隔符与记录分隔符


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


def last_formal_tag(root):
    """最近一个正式版 tag（`YYYY.M.D`，不带后缀）；没有则 None。"""
    rc, out = run(["git", "tag", "--list"], root)
    tags = sorted((t for t in out.split() if FORMAL_RE.match(t)), key=version_key) if rc == 0 else []
    return tags[-1] if tags else None


def cited_tokens(root, base, tip):
    """区间内各提交当时的 CHANGELOG 与工作树现状里出现过的提交号前缀、任务名 → (集合, 集合, 版本数)。"""
    rc, out = run(["git", "log", "--format=%H", f"{base}..{tip}", "--", CHANGELOG], root)
    if rc != 0:
        raise RuntimeError(f"`git log {base}..{tip} -- {CHANGELOG}` 失败（退出 {rc}）—— base/tip 是不是写错了？")
    hashes, names = set(), set()
    texts = []
    for commit in filter(None, out.split()):
        rc, text = run(["git", "show", f"{commit}:{CHANGELOG}"], root)
        if rc == 0:
            texts.append(text)
    with open(os.path.join(root, CHANGELOG), encoding="utf-8", errors="replace") as fh:
        texts.append(fh.read())
    for text in texts:
        hashes.update(h[:7] for h in HASH_RE.findall(text))
        names.update(ID_RE.findall(text))
    return hashes, names, max(len(texts) - 1, 0)


def src_commits(root, base, tip):
    """区间内触及 src/main 的非 merge 提交 → [{full, short, date, subject, body, files}]；git 失败抛 RuntimeError。"""
    scope = ["--full-history", "--no-merges", f"{base}..{tip}", "--", SRC_MAIN]
    rc, out = run(["git", "log", "--format=%H" + US + "%h" + US + "%ad" + US + "%s" + US + "%b" + RS,
                   "--date=short"] + scope, root)
    if rc != 0:
        raise RuntimeError(f"`git log {base}..{tip} -- {SRC_MAIN}` 失败（退出 {rc}）—— base/tip 是不是写错了？")
    commits = []
    for chunk in out.split(RS):
        if not chunk.strip():
            continue
        fields = chunk.strip().split(US)
        if len(fields) < 4 or not fields[0]:
            continue
        commits.append({"full": fields[0].strip(), "short": fields[1].strip(), "date": fields[2].strip(),
                        "subject": fields[3].strip(), "body": fields[4].strip() if len(fields) > 4 else "",
                        "files": 0})
    rc, out = run(["git", "log", "--format=%H" + RS, "--name-only"] + scope, root)
    by_full = {c["full"]: c for c in commits}
    cur = None
    for line in filter(None, (l.strip() for l in out.splitlines())):
        if line.endswith(RS):
            cur = by_full.get(line[:-1])
            continue
        if cur is not None and line:
            cur["files"] += 1
    return commits


def collect(root, base, tip):
    """对账 → dict(base, tip, versions, cited_hash, cited_name, commits, cited, uncited, by_type)。"""
    hashes, names, versions = cited_tokens(root, base, tip)
    commits = src_commits(root, base, tip)
    uncited, cited, by_type = [], 0, {}
    for c in commits:
        m = TYPE_RE.match(c["subject"])
        c["kind"] = m.group(1) if m else "(无前缀)"
        own = sorted(set(ID_RE.findall(c["subject"] + "\n" + c["body"])))
        hit = c["short"][:7] in hashes or any(n in names for n in own)
        c["own"] = own
        key = f"{c['kind']} {'已引用' if hit else '未引用'}"
        by_type[key] = by_type.get(key, 0) + 1
        if hit:
            cited += 1
        else:
            uncited.append((c, own))
    return {"base": base, "tip": tip, "versions": versions, "cited_hash": len(hashes), "cited_name": len(names),
            "commits": commits, "cited": cited, "uncited": uncited, "by_type": by_type}


def report(root, base=None, tip="HEAD"):
    """出清单并打印；返回退出码。"""
    print("== L178 配套：触及 src/main 却从没进过 CHANGELOG 的提交（人工过目用）==")
    base = base or last_formal_tag(root)
    if not base:
        print("结论：[SKIP] 仓库里没有正式版 tag，取不出「最近正式版 tag..HEAD」区间；要看请给 --base")
        return 0
    try:
        r = collect(root, base, tip)
    except RuntimeError as exc:
        print(f"  [ERR ] {exc}")
        return 2
    print(f"区间 {base}..{tip}；CHANGELOG 历史版本 {r['versions']} 个 + 工作树现状，引用过提交号 "
          f"{r['cited_hash']} 个、任务名/编号 {r['cited_name']} 个")
    print(f"触及 src/main 的非 merge 提交 {len(r['commits'])} 笔；哈希或任务名被引用过 {r['cited']} 笔；"
          f"两边都没命中 {len(r['uncited'])} 笔")
    print("按类型：" + "，".join(f"{k}={v}" for k, v in sorted(r["by_type"].items())))
    for c, own in r["uncited"]:
        own_text = " | 自带编号 " + " ".join(own) if own else ""
        print(f"  {c['short']} {c['date']} {c['kind']} | src/main {c['files']} 个文件{own_text}\n      {c['subject'][:170]}")
    print("结论：清单已出（未引用不等于漏账，逐条过目：用户可感的补进 CHANGELOG）；退出码恒 0")
    return 0


def self_test():
    """内联样例自证（临时 git 仓）：未引用的被列出、已引用的不列、只改文档的不在面内、坏 base 退 2。"""
    import tempfile

    with tempfile.TemporaryDirectory() as tmp:
        env = ["git", "-c", "user.name=t", "-c", "user.email=t@t"]

        def sh(*args):
            """在临时仓里跑一条 git 命令并断言成功。"""
            rc, out = run(env + list(args), tmp)
            assert rc == 0, (args, rc, out)
            return out.strip()

        def commit(msg, path, content):
            """写一个文件并提交，返回短哈希。"""
            full = os.path.join(tmp, path)
            os.makedirs(os.path.dirname(full), exist_ok=True)
            with open(full, "w", encoding="utf-8", newline="\n") as fh:
                fh.write(content)
            sh("add", "-A")
            sh("commit", "--quiet", "-m", msg)
            return sh("rev-parse", "--short", "HEAD")

        sh("init", "--quiet", "-b", "master")
        with open(os.path.join(tmp, CHANGELOG), "w", encoding="utf-8", newline="\n") as fh:
            fh.write("## [Unreleased]\n")
        commit("chore: 起点", "a.txt", "1\n")
        sh("tag", "2026.1.1")
        commit("feat: T-New 没人写进日志的功能", "src/main/A.kt", "a\n")
        commit("fix: D001 写进了日志的修复", "src/main/B.kt", "b\n")
        with open(os.path.join(tmp, CHANGELOG), "w", encoding="utf-8", newline="\n") as fh:
            fh.write("## [Unreleased]\n\n### Fixed\n\n- **登记过的修复（D001）**：样子\n")
        commit("docs: 记账", "a.txt", "2\n")
        commit("docs: 只改文档", "docs/x.md", "x\n")

        r = collect(tmp, "2026.1.1", "HEAD")
        assert len(r["commits"]) == 2 and r["cited"] == 1, (r["commits"], r["cited"])
        assert [c["subject"] for c, _ in r["uncited"]] == ["feat: T-New 没人写进日志的功能"], r["uncited"]
        assert r["commits"][0]["files"] == 1 and r["versions"] == 1
        assert r["uncited"][0][1] == ["T-New"] and r["by_type"] == {"feat 未引用": 1, "fix 已引用": 1}
        assert report(tmp) == 0, "默认区间取最近正式版 tag，清单已出退 0"
        print("  样例：T-New 没进日志被列出，D001 进过日志不列，只改文档的不在面内 -> PASS")

        new_hash = r["uncited"][0][0]["short"]
        with open(os.path.join(tmp, CHANGELOG), "a", encoding="utf-8", newline="\n") as fh:
            fh.write(f"- **补上（T-New，`{new_hash}`）**：样子\n")
        assert collect(tmp, "2026.1.1", "HEAD")["uncited"] == []
        print("  样例：工作树现状也算引用源——补一条带编号的，未引用清零 -> PASS")

        assert report(tmp, base="no-such-ref") == 2, "坏 base 退 2"
        print("  坏 base 退 2 -> PASS")
    print("自证全部通过")
    return 0


def main(argv):
    """入口：--self-test 走自证；否则按区间出清单。"""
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
    return report(root, opt("--base"), opt("--tip") or "HEAD")


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
