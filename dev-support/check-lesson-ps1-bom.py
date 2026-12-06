#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""L127 判据（只读，零依赖）：含非 ASCII 字节的 `.ps1` 必须存 UTF-8 BOM。

规则出处：`docs/LESSONS.md` L127「PowerShell 脚本必须存 UTF-8 BOM，否则 PS 5.1 按 ANSI
解码中文注释」；正例逐字对应「新建 `.ps1` 一律带 BOM」。
失败实例在档：`gate-readout.ps1` 中文注释被 ANSI 解码后引号错配，PS 5.1 报
「Missing closing '}'」且行号指向 `switch` 行（真实原因不是那一行）。

判据（一次遍历，三条分支，每条都能真红真绿）：
  ① 含非 ASCII 字节 且 文件头不是 `EF BB BF` 且 不在存量基线 → **失败**；
  ② 纯 ASCII 且无 BOM → **通过**——PS 5.1 用哪种编码解码都一样，把这类判红是把判据加严到
     规则之外（本条的事故面只由「非 ASCII 字节」触发，判据必须与证据同源）；
  ③ 命中存量基线 → **通过但打 `[DEBT]`**——2026-11-30 存量快照，只许收缩不许新增。
     基线哪天补上 BOM，本脚本打 `[NOTE] 可收缩`，提醒删行（基线自己也有淘汰压力）。

「只许收缩不许新增」的机械含义：往 `BASELINE` 里加一行等于给自己发免死牌，本批之外的会话
新增非 ASCII 无 BOM 的 `.ps1` 必须判红——这正是 L127 要拦的形态。

文件名前缀 `check-lesson-` 是批次 C 白名单约束（只许新建 `dev-support/check-lesson-*.py`），
与既有两个 `check-lessons-*.py` 区分；判的不是教训本身，是 L127 这一条规则的机器面。

用法：`python -I dev-support/check-lesson-ps1-bom.py [--self-test]`
退出码：0 = 无违规 / 1 = 有违规 / 2 = 不在仓库根（找不到 `docs/LESSONS.md`）。
"""
import os, sys  # noqa: E401 —— 与 check-lessons-*.py 同一写法（单文件 ≤180 行预算）

sys.stdout.reconfigure(encoding="utf-8", errors="replace")  # L71：Windows 控制台默认 GBK

BOM = b"\xef\xbb\xbf"
LEDGER = os.path.join("docs", "LESSONS.md")
SKIP_DIRS = {".git", "build", ".gradle", ".idea", ".intellijPlatform", ".local", ".kotlin",
             ".worktrees", "node_modules", "bin", "tmp", "out", "logs", "target"}
BASELINE = {
    # 2026-11-30 存量快照：含中文注释但未存 BOM。只许删不许加（见文件头「只许收缩」）。
    # 2026-12-06 收缩一行：dev-support/ci/run-gradle-retry.ps1 已补 BOM
    # （T-GradleRetryScopedRerun 同批——该脚本在 PS 5.1 下因 ANSI 解码报「字符串未闭合」，
    #  两处报错行号（L183/L190）都指不到真因，与本条 L127 的事故形态逐字同形）。
    "dev-support/verify-full.ps1",
    "dev-support/verify-smoke.ps1",
    "dev-support/weight-refresh.ps1",
}


def iter_ps1(root):
    """仓库内全部 `.ps1` 的相对路径（跳过构建产物与临时目录），排序保证读数可复现。"""
    out = []
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = sorted(d for d in dirnames if d not in SKIP_DIRS)
        for name in sorted(filenames):
            if name.lower().endswith(".ps1"):
                rel = os.path.relpath(os.path.join(dirpath, name), root)
                out.append(rel.replace(os.sep, "/"))
    return out


def judge(root, files):
    """返回 (违规, 存量债务, 可收缩基线, 通过)；files 为相对 root 的路径列表。"""
    violations, debts, shrinkable, passed = [], [], [], []
    for rel in files:
        with open(os.path.join(root, rel), "rb") as fh:
            data = fh.read()
        has_bom = data.startswith(BOM)
        non_ascii = any(b > 0x7F for b in data)
        if rel in BASELINE:
            (shrinkable if has_bom else debts).append(rel)
        elif non_ascii and not has_bom:
            violations.append(rel)
        else:
            passed.append(rel)
    return violations, debts, shrinkable, passed


def report(root):
    files = iter_ps1(root)
    violations, debts, shrinkable, passed = judge(root, files)
    stale = sorted(BASELINE - set(files))
    print("== L127 判据：含非 ASCII 的 .ps1 必须存 UTF-8 BOM ==")
    print(f"扫描 .ps1 {len(files)} 个 / 通过 {len(passed)} / 存量豁免 {len(debts)}"
          f" / 违规 {len(violations)}")
    for rel in violations:
        print(f"  [FAIL] {rel} —— 含非 ASCII 却无 BOM：PS 5.1 会按 ANSI 解码中文注释")
    for rel in debts:
        print(f"  [DEBT] {rel} —— 存量豁免（2026-11-30 基线，待补 BOM）")
    for rel in shrinkable:
        print(f"  [NOTE] {rel} —— 已有 BOM，基线可收缩（删掉 BASELINE 那一行）")
    for rel in stale:
        print(f"  [NOTE] {rel} —— 基线条目已不存在，可删行")
    ok = not violations
    print("结论：" + ("PASS —— 没有「含非 ASCII 却无 BOM」的脚本"
                      if ok else f"FAIL —— {len(violations)} 个脚本在 PS 5.1 下解析不可信"))
    return 0 if ok else 1


def self_test():
    """内联样例自证：①恰红 ②正例 PASS ③纯 ASCII 不判红 ④基线记债务而非违规。"""
    import tempfile
    cjk = "# 中文注释：默认值\nWrite-Host 'ok'\n".encode("utf-8")
    ascii_only = b"# ascii comment\nWrite-Host 'ok'\n"
    with tempfile.TemporaryDirectory() as tmp:
        samples = {
            "no-bom.ps1": cjk,                                  # ① 必须红
            "with-bom.ps1": BOM + cjk,                          # ② 必须绿
            "ascii.ps1": ascii_only,                            # ③ 必须绿
            os.path.join("dev-support", "verify-full.ps1"): cjk,  # ④ 基线：记债务
        }
        for rel, data in samples.items():
            full = os.path.join(tmp, rel)
            os.makedirs(os.path.dirname(full), exist_ok=True)
            with open(full, "wb") as fh:
                fh.write(data)
        found = iter_ps1(tmp)
        assert len(found) == 4, found
        violations, debts, shrinkable, passed = judge(tmp, found)
        assert violations == ["no-bom.ps1"], violations        # ① 恰红，不多不少
        assert "with-bom.ps1" in passed and "ascii.ps1" in passed, passed  # ②③ 绿
        assert debts == ["dev-support/verify-full.ps1"], debts  # ④ 基线算债务
        assert not shrinkable, shrinkable

        print("  样例：无 BOM 中文 1 红 / 带 BOM 与纯 ASCII 绿 / 基线记债务 -> PASS")
        assert report(tmp) == 1, "存在违规时必须退出 1"          # 红向读数

        # 修掉唯一违规后必须真绿（不能靠「删掉样例」变绿）
        os.replace(os.path.join(tmp, "no-bom.ps1"), os.path.join(tmp, "fixed.ps1"))
        with open(os.path.join(tmp, "fixed.ps1"), "wb") as fh:
            fh.write(BOM + cjk)
        assert report(tmp) == 0, "只剩基线与合规文件时必须退出 0"
        print("  退出码：1 个违规 1、补齐 BOM 后 0，双向成立 -> PASS")
        # 基线补齐 BOM 后必须提示可收缩（基线有淘汰压力，不是永久免死牌）
        with open(os.path.join(tmp, "dev-support", "verify-full.ps1"), "wb") as fh:
            fh.write(BOM + cjk)
        _, _, shrinkable2, _ = judge(tmp, iter_ps1(tmp))
        assert shrinkable2 == ["dev-support/verify-full.ps1"], shrinkable2
        print("  基线收缩提示：补上 BOM 即提示删行 -> PASS")
    print("自证全部通过")


def main(argv):
    if "--self-test" in argv:
        self_test()
        return 0
    root = os.getcwd()
    if not os.path.isfile(os.path.join(root, LEDGER)):
        print(f"找不到账本：{LEDGER}（请在仓库根目录运行）", file=sys.stderr)
        return 2
    return report(root)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
