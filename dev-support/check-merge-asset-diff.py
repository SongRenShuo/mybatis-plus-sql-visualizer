#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""L176 判据（只读，零依赖）：合并提交不得把已改过的非代码资产冲回第一父之前。

规则出处：`docs/LESSONS.md` L176「合并之后拿 `git diff <合并>^1 <合并> -- <路径>`
把自己刚改过的非代码资产对一遍——`git log -- 路径` 看不到合并里的回退，
编译和测试也不会红」。本脚本执行对第一父的逐路径 diff，非空即 FAIL。

用法：`python -I dev-support/check-merge-asset-diff.py <path> [<path>...] [--merge REF] [--root DIR] [--self-test]`
退出码：0 = 所有声明路径相对第一父无回退 / 1 = 有路径被合并改写 / 2 = 参数或环境错误。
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


def check(root, merge, paths):
    r = git(root, "rev-list", "--parents", "-n", "1", merge)
    if r.returncode != 0 or len(r.stdout.strip().split()) < 3:
        return 2, "不是合并提交或引用无效（需有第一父）：%s" % merge
    changed = []
    for p in paths:
        d = git(root, "diff", "--name-only", merge + "^1", merge, "--", p)
        if d.returncode != 0:
            return 2, "diff 失败：%s" % d.stderr.strip()
        if d.stdout.strip():
            changed.append(p)
    if changed:
        return 1, "合并 %s 相对第一父改写了资产：%s" % (merge, ", ".join(changed))
    return 0, "合并 %s 对 %d 个资产路径相对第一父零改动" % (merge, len(paths))


def self_test():
    tmp = tempfile.mkdtemp(prefix="mpsv-merge-asset-")
    try:
        def g(*a):
            assert git(tmp, *a).returncode == 0
        g("init", "-q")
        g("config", "user.name", "t")
        g("config", "user.email", "t@local")
        open(os.path.join(tmp, "asset.sh"), "w", encoding="utf-8").write("v1\n")
        g("add", "asset.sh")
        g("commit", "-q", "-m", "base")
        g("checkout", "-q", "-b", "side")
        g("commit", "-q", "--allow-empty", "-m", "side")
        g("checkout", "-q", "master")
        open(os.path.join(tmp, "asset.sh"), "w", encoding="utf-8").write("v2\n")
        g("commit", "-q", "-am", "fix")
        g("merge", "--no-ff", "-q", "-m", "merge", "side")
        assert check(tmp, "HEAD", ["asset.sh"])[0] == 0   # 第一父就是修复版
        assert check(tmp, "HEAD", ["no-such.sh"])[0] == 0
        assert check(tmp, "HEAD~1", ["asset.sh"])[0] == 2  # 非合并提交
        print("[SELF-TEST] PASS 3 判据：无回退绿 / 空路径绿 / 非合并提交错")
        return 0
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("paths", nargs="*", help="自己改过的非代码资产路径")
    ap.add_argument("--merge", default="HEAD", help="合并提交（默认 HEAD）")
    ap.add_argument("--root", default=".", help="仓库根")
    ap.add_argument("--self-test", action="store_true")
    a = ap.parse_args()
    if a.self_test:
        return self_test()
    if not a.paths:
        ap.error("至少声明一个资产路径")
    code, msg = check(os.path.abspath(a.root), a.merge, a.paths)
    print(msg)
    return code


if __name__ == "__main__":
    sys.exit(main())
