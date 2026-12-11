#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""L169 判据（只读；除 `--self-test` 的临时目录外不落盘）：**在某个目录里跑 git 之前，先证明它真是你以为的那棵树**。

规则出处：`docs/LESSONS.md` L169。事故在档（2026-12-11，本轮执行）：上一次试合并留下空壳
`.worktrees/_mergecheck`（只有空 `buildSrc/`、无 `.git`）。`git worktree add .worktrees/_mergecheck -b
_mergecheck master` 报 `fatal: '.worktrees/_mergecheck' already exists`，但**分支已先建出来**；命令链把它的
输出接了 `| tail -1`，退出码被吞，紧跟的 `cd .worktrees/_mergecheck` 因目录存在而成功 ⇒ `git merge
--no-commit --no-ff lane/jpa-…` 从空目录向上发现主仓 `.git`，**在主仓里**开了一次合并
（`MERGE_HEAD=d72f5151`、27 个文件进索引、`CHANGELOG.md` 冲突 `UU`），事后靠 `git merge --abort` 回滚。

判据（三条，任一命中即 FAIL）：① 该目录必须是 git 工作树——`git -C <dir> rev-parse --show-toplevel` 必须
成功（失败＝git 会向上找外层仓库，正是本坑）；② 解析出的 toplevel 必须**逐字等于**该目录本身（不等＝命令
会作用在 toplevel 上，而不是你以为的目录）；③ `.git` 必须存在，且若它是 `gitdir:` 指针文件，其目标必须
真实存在（捕捉「工作树已被删除、只剩空壳」的残留，`git worktree prune` 之后也不该再往里跑命令）。
`--expect PATH` 可再加一条「必须等于某路径」的断言（试合并脚本里建议钉死临时工作树路径）。

用法：`python -I dev-support/check-lesson-worktree-isolation.py [<dir>] [--expect PATH] [--self-test]`
（`<dir>` 省略时取当前目录）。退出码：0 = PASS / 1 = FAIL（隔离不成立，禁止在该目录跑任何写操作）/ 2 = 环境错误
（git 不可用、目录不存在、参数冲突）。
"""
import os
import shutil
import subprocess
import sys
import tempfile  # noqa: E401 —— 与 check-lesson-*.py 同一写法

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
sys.stderr.reconfigure(encoding="utf-8", errors="replace")


def run(args, cwd=None, timeout=60):
    """跑一条只读 git 命令 → (退出码, stdout 去尾换行, stderr 首行)；超时/不可用按失败处理，不抛栈。"""
    try:
        p = subprocess.run(["git", *args], cwd=cwd, timeout=timeout,
                           stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    except (OSError, subprocess.SubprocessError) as exc:
        return 127, "", str(exc)
    out = p.stdout.decode("utf-8", "replace").strip()
    err = p.stderr.decode("utf-8", "replace").strip().splitlines()
    return p.returncode, out, (err[0] if err else "")


def norm(path):
    """比较用的规范路径：realpath + 去尾部分隔符（Windows 下盘符大小写不敏感）。"""
    return os.path.normcase(os.path.realpath(path)).rstrip("\\/")


def inspect(target):
    """返回 (verdict, detail)；verdict ∈ {'PASS','FAIL'}，detail 为逐条读数行列表。"""
    lines, bad = [], False
    if not os.path.isdir(target):
        return "FAIL", ["[1] 目录不存在：%s —— 先 `git worktree add` 成功再进来" % target]

    code, toplevel, err = run(["rev-parse", "--show-toplevel"], cwd=target)
    if code != 0:
        bad = True
        lines.append("[1] 不是 git 工作树（`rev-parse --show-toplevel` 退出码 %d%s）⇒ git 会向上找外层仓库，"
                     "任何写操作都可能落到别人的树上（L169）" % (code, "：" + err if err else ""))
    else:
        same = norm(toplevel) == norm(target)
        lines.append("[1] toplevel = %s" % toplevel)
        lines.append("[2] 与目标目录%s" % ("一致 ✔" if same else "**不一致** ⇒ 命令会作用在 toplevel 上"))
        bad = bad or not same

    git_path = os.path.join(target, ".git")
    if not os.path.exists(git_path):
        bad = True
        lines.append("[3] 缺 `.git` ⇒ 既不是仓库根也不是工作树根（空壳残留 / 普通子目录）；"
                     "`git worktree add` 遇到它会先报 exists，cd 成功也不代表可跑命令")
    elif os.path.isfile(git_path):
        with open(git_path, "r", encoding="utf-8", errors="replace") as fh:
            pointer = fh.read().strip()
        dest = pointer[len("gitdir:"):].strip() if pointer.startswith("gitdir:") else ""
        dest_abs = dest if os.path.isabs(dest) else os.path.join(target, dest)
        alive = bool(dest) and os.path.isdir(dest_abs)
        lines.append("[3] `.git` 为 gitdir 指针 → %s%s" % (dest or pointer, "" if alive else "（目标不存在＝残留壳）"))
        bad = bad or not alive
    else:
        lines.append("[3] `.git` 为实体目录（主仓工作树）✔")

    return ("FAIL" if bad else "PASS"), lines


def self_test():
    """四例：系统临时目录 / 仓内嵌套空目录 / 仓根 / 伪造 gitdir 指针。任一不符即自证失败。"""
    repo = os.getcwd()
    cases, tmp_dirs = [], []
    try:
        outside = tempfile.mkdtemp(prefix="l169-outside-")
        tmp_dirs.append(outside)
        cases.append(("系统临时目录（非仓）", outside, "FAIL"))

        nested = tempfile.mkdtemp(prefix="l169-nested-", dir=repo)
        tmp_dirs.append(nested)
        cases.append(("仓内嵌套空目录（L169 原形）", nested, "FAIL"))

        cases.append(("仓根自身", repo, "PASS"))

        stale = tempfile.mkdtemp(prefix="l169-stale-", dir=repo)
        tmp_dirs.append(stale)
        with open(os.path.join(stale, ".git"), "w", encoding="utf-8") as fh:
            fh.write("gitdir: %s\n" % os.path.join(repo, ".git", "worktrees", "__gone__"))
        cases.append(("gitdir 指向已删除工作树", stale, "FAIL"))
    finally:
        pass

    failures = 0
    try:
        for name, path, want in cases:
            got, lines = inspect(path)
            ok = got == want
            failures += 0 if ok else 1
            print("[%s] %s → %s（期望 %s）" % ("OK" if ok else "NG", name, got, want))
            for ln in lines:
                print("     " + ln)
            if not ok:
                print("     ↑ 判据与期望不符，本脚本自证失败")
    finally:
        for d in tmp_dirs:
            shutil.rmtree(d, ignore_errors=True)
    print("\n自证结论：%s（%d 例，%d 例不符）" % ("PASS" if failures == 0 else "FAIL", len(cases), failures))
    return 0 if failures == 0 else 1


def parse(argv):
    """位置参数与 `--expect PATH` 分开取（先按 index 吃掉值，避免值被当成位置参数）。"""
    positional, expect, rest, i = [], None, [], 0
    while i < len(argv):
        a = argv[i]
        if a == "--expect":
            if i + 1 >= len(argv):
                return None, None, None
            expect = argv[i + 1]
            i += 2
            continue
        if a.startswith("--"):
            rest.append(a)
            i += 1
            continue
        positional.append(a)
        i += 1
    return positional, expect, rest


def main(argv):
    positional, expect, flags = parse(argv)
    if positional is None:
        print("用法错误：--expect 需要路径", file=sys.stderr)
        return 2
    if "--self-test" in flags:
        return self_test()
    if run(["--version"])[0] != 0:
        print("环境错误：git 不可用", file=sys.stderr)
        return 2

    target = os.path.abspath(positional[0] if positional else ".")
    verdict, lines = inspect(target)
    print("== L169 工作树隔离校验：%s ==" % target)
    for ln in lines:
        print("  " + ln)
    if expect is not None and verdict == "PASS" and norm(target) != norm(expect):
        verdict = "FAIL"
        print("  [4] 与 --expect 不符：期望 %s" % expect)
    if verdict == "PASS":
        print("结论：PASS —— 可以在这个目录里跑 git 写操作")
        return 0
    print("结论：FAIL —— 不要在这个目录里跑 merge/checkout/reset；"
          "先 `git worktree add <dir> -b <branch> <base>` 成功，或改用 `git -C <真工作树> …`")
    return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
