#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""L121 判据（只读）：`git log <base>..<tip>` 里的任务编号必须在 `CHANGELOG.md` 有对应行。

规则出处：`docs/LESSONS.md` L121「CHANGELOG『提交即回填』在多路并行时漏账：合流批只记了被合并者
带回的那几条」。事故在档（T-EmitLossSweep，D289~D294，2026-11-29）：六路用户可感修复合流后
`[Unreleased]/Fixed` 只有 D289、D291，**D290、D292、D293、D294 完全没落账**；测试绿、CI 绿、
发行脚本也不报——没有任何机械判据要求「提交里的修复编号 ⊆ CHANGELOG 条目」。

判据：区间内提交标题+正文里出现的 `D\\d{3}` 编号，逐个在 `CHANGELOG.md` 找对应行，缺的判红。
默认区间＝**最近一次 tag..HEAD**（发行批只核对不补账，故对账要做在推送前）；`--base` / `--tip`
可覆盖（查更早的合流批，例 `--base 2026.11.27`）。无 tag 又没给 `--base`、或区间内 0 个编号时打
`[SKIP]` 并说明怎么补——0 条编号不是「账齐」的证据。口径边界：只认 `D` + 3 位数字且左右不是
数字/字母（`D9991`、`XD2901` 不算）；编号在 CHANGELOG 任何位置出现都算落账。本判据只判
「有没有」，不判「落位对不对」（分区顺序归 L112）。

用法：`python -I dev-support/check-lesson-changelog-taskid.py [--self-test] [--base REF] [--tip REF]`
退出码：0 = 编号齐全或判据不适用 / 1 = 有编号没落账 / 2 = 不是 git 仓或缺 CHANGELOG.md（同上）。
"""
import os
import re
import subprocess
import sys

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
sys.stderr.reconfigure(encoding="utf-8", errors="replace")

CHANGELOG = "CHANGELOG.md"
TASK_ID = re.compile(r"(?<![0-9A-Za-z])D(\d{3})(?![0-9])")


def run(args, cwd, timeout=60):
    """跑一条只读 git 命令 → (退出码, stdout)；超时/异常统一按失败返回。"""
    try:
        p = subprocess.run(args, cwd=cwd, timeout=timeout, capture_output=True, text=True,
                           encoding="utf-8", errors="replace")
        return p.returncode, (p.stdout or "")
    except (subprocess.TimeoutExpired, OSError):
        return 124, ""


def last_tag(root):
    """最近一次 tag（`describe --tags --abbrev=0`）；没有则 None。"""
    rc, out = run(["git", "describe", "--tags", "--abbrev=0"], root)
    return out.strip() if rc == 0 and out.strip() else None


def ids_in_range(root, base, tip):
    """区间内全部任务编号 → (升序去重列表, 提交条数)；git 失败抛 RuntimeError。"""
    rc, out = run(["git", "log", "--format=%s%n%b%x00", f"{base}..{tip}"], root)
    if rc != 0:
        raise RuntimeError(f"`git log {base}..{tip}` 失败（退出 {rc}）—— base/tip 是不是写错了？")
    chunks = [c for c in out.split("\x00") if c.strip()]
    found = {m.group(0) for c in chunks for m in TASK_ID.finditer(c)}
    return sorted(found), len(chunks)


def judge(changelog, ids):
    """逐编号查 CHANGELOG → (缺账编号列表, 落账 [(编号, 命中次数)])。"""
    missing, ok = [], []
    for tid in ids:
        hits = len(re.findall(r"(?<![0-9A-Za-z])%s(?![0-9])" % tid, changelog))
        (ok.append((tid, hits)) if hits else missing.append(tid))
    return missing, ok


def report(root, base=None, tip="HEAD"):
    """按区间对账并打印读数；返回退出码。"""
    print("== L121 判据：git log 区间里的任务编号必须在 CHANGELOG.md 落账 ==")
    path = os.path.join(root, CHANGELOG)
    if not os.path.isfile(path):
        print(f"找不到 {CHANGELOG}（请在仓库根目录运行）", file=sys.stderr)
        return 2
    base = base or last_tag(root)
    if not base:
        print("结论：[SKIP] 仓库里没有任何 tag，取不出「最近一次 tag..HEAD」区间；"
              "补账时请显式给 --base <合流前提交>")
        return 0
    try:
        ids, n_commits = ids_in_range(root, base, tip)
    except RuntimeError as exc:
        print(f"  [ERR ] {exc}")
        return 2
    print(f"区间 {base}..{tip} / 提交 {n_commits} 条 / 任务编号 {len(ids)} 个"
          f"（{'、'.join(ids) if ids else '无'}）")
    if not ids:
        print("结论：[SKIP] 该区间没有任何 D\\d{3} 编号，本判据本轮无覆盖面"
              "（查更早的合流批请给 --base <更早的 tag>）")
        return 0
    with open(path, encoding="utf-8", errors="replace") as fh:
        missing, ok = judge(fh.read(), ids)
    print(f"CHANGELOG 落账 {len(ok)} 个 / 缺账 {len(missing)} 个")
    if missing:
        print(f"  [FAIL] 缺账编号：{'、'.join(missing)} —— 提交里做了这些事，更新说明里一条都没有")
        print("结论：FAIL —— 多路并行的 CHANGELOG 合并不会自动汇总，收口最后一步必须做编号对账")
        return 1
    print("结论：PASS —— 区间内每个任务编号都能在 CHANGELOG.md 找到对应行")
    return 0


def self_test():
    """内联样例自证：①缺一条恰 1 红 ②补齐转绿 ③无 tag 判 SKIP ④区间空判 SKIP ⑤坏 base 退 2。"""
    import tempfile

    with tempfile.TemporaryDirectory() as tmp:
        env = ["git", "-c", "user.name=t", "-c", "user.email=t@t"]

        def sh(*args):
            """在临时仓里跑一条 git 命令并断言成功。"""
            rc, out = run(list(env) + list(args), tmp)
            assert rc == 0, (args, rc, out)
            return out.strip()

        def commit(msg):
            """用给定提交信息造一笔改动，返回提交哈希。"""
            with open(os.path.join(tmp, "f.txt"), "a", encoding="utf-8") as fh:
                fh.write("x\n")
            sh("add", ".")
            sh("commit", "--quiet", "-m", msg)
            return sh("rev-parse", "HEAD")

        def write_log(text):
            """写 CHANGELOG.md 样例（仅 tempdir，用完即删）。"""
            with open(os.path.join(tmp, CHANGELOG), "w", encoding="utf-8", newline="\n") as fh:
                fh.write(text)

        sh("init", "--quiet", "-b", "master")
        write_log("## [Unreleased]\n")
        base = commit("chore: 起点")
        commit("fix: D289 反向形状")
        tip = commit("fix: D290 静默丢条件\n\n- 边界：D9991 与 xD2891 都不算编号")

        assert last_tag(tmp) is None                                  # ③ 无 tag
        assert report(tmp) == 0, "无 tag 必须 SKIP 退出 0"                 # ③
        write_log("## [Unreleased]\n- D289 反向形状\n")
        assert report(tmp, base=base, tip=tip) == 1, "缺 D290 必须退出 1"   # ① 恰红一条
        print("  样例：D290 未落账恰 1 红 -> PASS")

        write_log("## [Unreleased]\n- D289 反向形状\n- D290 静默丢条件\n")
        assert report(tmp, base=base, tip=tip) == 0, "补齐后必须退出 0"     # ② 正例
        ids, n = ids_in_range(tmp, base, tip)
        assert ids == ["D289", "D290"] and n == 2, (ids, n)               # D9991 不算
        print(f"  样例：补齐 D290 转绿；编号提取 {ids}（D9991 未误认）-> PASS")

        assert report(tmp, base=tip, tip=tip) == 0, "空区间必须 SKIP 退出 0"  # ④
        assert report(tmp, base="no-such-ref", tip=tip) == 2, "坏 base 退出 2"  # ⑤
        print("  空区间 SKIP 0 / 坏 base 2 -> PASS")
    print("自证全部通过")


def main(argv):
    """入口：--self-test 走自证；否则按 --base/--tip 对账。"""
    if "--self-test" in argv:
        self_test()
        return 0

    def opt(name):
        """取 `--name VALUE` 的值，未给则 None。"""
        return argv[argv.index(name) + 1] if name in argv else None

    root = opt("--root") or os.getcwd()
    if run(["git", "rev-parse", "--git-dir"], root)[0] != 0:
        print("这里不是 git 仓库（请在仓库根目录运行）", file=sys.stderr)
        return 2
    return report(root, opt("--base"), opt("--tip") or "HEAD")


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
