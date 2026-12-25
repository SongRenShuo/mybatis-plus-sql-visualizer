#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""L171 判据（只读，零依赖）：提交文件清单必须 ⊆ 本次声明的路径。

规则出处：`docs/LESSONS.md` L171「共享工作区里裸 `git commit` 会把别人已暂存的改动一起带走——
提交要带路径（`git commit -- <paths>`）；提交后立刻核对 `git show --name-only HEAD`」。
索引是共享资源，声明清单与提交实际文件的差集为空才算没有越界带走他人改动。

判据：取 `git show --pretty=format: --name-only --first-parent <commit>` 的非空行作为文件集，
逐条判断是否被声明路径覆盖（精确相等，或声明路径以 `/` 结尾且是文件前缀）。
不判断提交信息、不写任何文件；`--self-test` 只在系统临时目录建 fixture 并删除。

用法：`python -I dev-support/check-commit-scope.py <path> [<path>...] [--commit REF] [--root DIR] [--self-test]`
退出码：0 = 无越界文件 / 1 = 存在未声明文件 / 2 = 参数或环境错误。
"""
import argparse
import os
import shutil
import subprocess
import sys
import tempfile

sys.stdout.reconfigure(encoding="utf-8", errors="replace")


def git(root, *args):
    return subprocess.run(["git", "-C", root, *args], capture_output=True, text=True,
                          encoding="utf-8", errors="replace")


def covered(path, expected):
    return any(path == e or (e.endswith("/") and path.startswith(e)) for e in expected)


def check(root, commit, expected):
    r = git(root, "show", "--pretty=format:", "--name-only", "--first-parent", commit)
    if r.returncode != 0:
        return 2, "取提交文件清单失败：%s" % r.stderr.strip()
    files = [ln.strip() for ln in r.stdout.splitlines() if ln.strip()]
    extra = [f for f in files if not covered(f, expected)]
    if extra:
        return 1, "越界文件（未声明却进了 %s）：%s" % (commit, ", ".join(extra))
    return 0, "提交 %s 共 %d 个文件，全部在声明清单内" % (commit, len(files))


def self_test():
    tmp = tempfile.mkdtemp(prefix="sqlv-commit-scope-")
    try:
        assert git(tmp, "init", "-q").returncode == 0
        assert git(tmp, "config", "user.name", "t").returncode == 0
        assert git(tmp, "config", "user.email", "t@local").returncode == 0
        for name in ("mine.md", "others.md"):
            with open(os.path.join(tmp, name), "w", encoding="utf-8") as fh:
                fh.write("x\n")
        assert git(tmp, "add", "mine.md", "others.md").returncode == 0
        assert git(tmp, "commit", "-q", "-m", "t").returncode == 0
        assert check(tmp, "HEAD", ["mine.md"])[0] == 1
        assert check(tmp, "HEAD", ["mine.md", "others.md"])[0] == 0
        assert check(tmp, "HEAD", ["mine."])[0] == 1  # 前缀不按路径边界匹配
        assert check(tmp, "bad-ref", ["mine.md"])[0] == 2  # 非法引用报环境错
        print("[SELF-TEST] PASS 4 判据：越界红 / 全覆盖绿 / 非路径前缀红 / 非法引用错")
        return 0
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("paths", nargs="*", help="本次声明的提交路径")
    ap.add_argument("--commit", default="HEAD", help="待核对提交（默认 HEAD）")
    ap.add_argument("--root", default=".", help="仓库根（默认当前目录）")
    ap.add_argument("--self-test", action="store_true")
    a = ap.parse_args()
    if a.self_test:
        return self_test()
    if not a.paths:
        ap.error("至少声明一个路径")
    root = os.path.abspath(a.root)
    code, msg = check(root, a.commit, a.paths)
    print(msg)
    return code


if __name__ == "__main__":
    sys.exit(main())
