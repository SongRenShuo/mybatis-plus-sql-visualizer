#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""L47 判据（只读，零依赖）：多仓推送脚本 = 仓库名单一常量 + 纯 ASCII。

出处：`docs/LESSONS.md` L47。两条判据，都按**文件**判、都只许收缩：
  A. **仓名单一常量**：仓名字面量（`mybatis-plus-sql-visualizer`）只允许出现在**一处常量声明**
     （`NAME = '…'` / `$x = '…'`，右值必须就是那一个字符串字面量）。读凭据文件的 `cfg.get("repo", …)`
     兜底、拼好的 URL、提示语里复述一遍都算违规——L47 的证据正是 `$ghRepo = if ($cfg.repo) { $cfg.repo }
     else { '…' }`：凭据文件常是从别的仓拷来的，拼出来就把 A 仓的提交往 B 仓推。产物名
     （`<repo>-{version}.zip` / `<repo>-%s.zip`）不算：那是发布资产名、不是推送目标。
  B. **纯 ASCII**：内容不得含非 ASCII 字符（BOM 是编码前缀不是内容，归 L127，判定前先剥）。事故面：
     PS 5.1 对无 BOM 的 `.ps1` 按 ANSI 解码，中文注释把下一行吃掉——变量赋值被吞后 URL 变成
     `https://host/owner/.git/`，实测 403 且报错文案完全不指向「变量为空」。
**只许收缩**：`BASELINE` 记「文件 → (允许的非 ASCII 行数, 允许的仓名重复处数, 理由)」。实测 > 允许 → 红
（新增）；实测 < 允许 → **也红**（修掉一处就得把数字改小，改到 0 就删整条）；理由为空 / 条目对应文件已
不存在 → 红。基线不是免死牌，是一张只能往下改的账。
扫描面 = [AUDITED] ∪「代码里出现 [MARKERS] 之一」的 `dev-support/**/*.{ps1,py,sh}`（兜底：新推送脚本即使
不写 `git push` 也进面）；`.github/workflows/*.yml` 不在此列（yml 不是脚本）。

用法：`python -I dev-support/check-lesson-push-ascii.py [--self-test]`
退出码：0 = 无违规 / 1 = 有违规 / 2 = 不在仓库根（找不到 `docs/LESSONS.md`）。
"""
import os
import re
import sys

sys.stdout.reconfigure(encoding="utf-8", errors="replace")  # L71：Windows 控制台默认 GBK

BOM = b"\xef\xbb\xbf"
LEDGER = os.path.join("docs", "LESSONS.md")
REPO = "mybatis-plus-sql-visualizer"
SKIP_DIRS = {".git", "__pycache__", "node_modules", "build", ".gradle", ".local", "tmp"}
# 显式审计过的推送脚本（落地时逐个人工读过：两端推送、发行版建/改/镜像）。
AUDITED = ("dev-support/push-all.ps1", "dev-support/release-beta.ps1", "dev-support/gitee-release.py",
           "dev-support/gitee-release-update.py", "dev-support/mirror-releases-to-github.py")
# 推送标记：命中即自动进扫描面（防新脚本漏登记）。
MARKERS = ("git push", "x-access-token:", "api/v5/repos/", "api.github.com/repos/")
SELF = "dev-support/check-lesson-push-ascii.py"  # 自指：本文件的 MARKERS 与自证样例写着这些标记，跳过
# 文件 -> (允许的非 ASCII 行数, 允许的仓名重复处数, 理由)。只许改小；改到 0 即删整条。
BASELINE = {
    "dev-support/push-all.ps1": (62, 2, "存量：38 行中文注释 + 24 条中文提示语；$ghRepo 走 $cfg.repo 兜底字面量 + 帮助文本复述一次"),
    "dev-support/release-beta.ps1": (8, 2, "存量：8 行中文注释；两处 Write-Host 回显 URL 里各写一遍仓名（显示用，非推送目标）"),
    "dev-support/gitee-release.py": (124, 2, "存量：中文注释/docstring/print 提示共 124 行；cfg.get('repo', '…') 兜底写了两遍"),
    "dev-support/gitee-release-update.py": (26, 1, "存量：中文 docstring 与 print 提示共 26 行；cfg.get('repo', '…') 兜底一处"),
    "dev-support/mirror-releases-to-github.py": (79, 2, "存量：中文 docstring/print 提示共 79 行；cfg.get('repo', '…') 兜底 + 硬编码 Gitee URL 各一处"),
}
ARTIFACT = re.compile(re.escape(REPO) + r"-(?:\{[^}]*\}|%s|%\(|[-A-Za-z]*\$)")
CONST = re.compile(r"^\s*(?:const\s+|let\s+|var\s+|my\s+)?\$?[A-Za-z_][\w.]*\s*=\s*['\"][^'\"]*"
                   + re.escape(REPO) + r"[^'\"]*['\"]\s*$")

def strip_comment(line):
    """引号感知地剥掉 `#` 行内注释（`#` 落在引号里就不是注释）。"""
    quote = None
    for i, ch in enumerate(line):
        if quote:
            quote = None if ch == quote else quote
        elif ch in "\"'":
            quote = ch
        elif ch == "#":
            return line[:i]
    return line

def read_text(root, rel):
    """读文件：剥 BOM 后按 UTF-8 解（坏字节落成 U+FFFD，仍算非 ASCII）。"""
    with open(os.path.join(root, rel), "rb") as fh:
        data = fh.read()
    return (data[3:] if data.startswith(BOM) else data).decode("utf-8", errors="replace")

def measure(text):
    """返回 (非 ASCII 行数, 仓名重复处数)：允许且仅允许一处常量声明；产物名不算。"""
    lines = [line for line in text.split("\n") if any(ord(ch) > 127 for ch in line)]
    consts = others = 0
    for line in text.split("\n"):
        code = strip_comment(line)
        if REPO in code and not ARTIFACT.search(code):
            consts, others = (consts + 1, others) if CONST.match(code) else (consts, others + 1)
    return len(lines), others + max(0, consts - 1)

def iter_push_scripts(root):
    """扫描面：显式审计集（存在的）∪ 代码里命中推送标记的脚本；排序保证读数可复现。"""
    found = [rel for rel in AUDITED if os.path.isfile(os.path.join(root, rel))]
    for dirpath, dirnames, filenames in os.walk(os.path.join(root, "dev-support")):
        dirnames[:] = sorted(d for d in dirnames if d not in SKIP_DIRS)
        for name in sorted(filenames):
            rel = os.path.relpath(os.path.join(dirpath, name), root).replace(os.sep, "/")
            if name.endswith((".ps1", ".py", ".sh")) and rel not in found and rel != SELF:
                code = "\n".join(strip_comment(l) for l in read_text(root, rel).split("\n"))
                if any(marker in code for marker in MARKERS):
                    found.append(rel)
    return sorted(set(found))

def judge(root, files, baseline):
    """返回 (违规, 存量豁免)，元素均为 (相对路径, 说明)。违规 = 必须改；存量豁免打 [DEBT] 但不红。"""
    violations, debts = [], []
    for rel in files:
        (lines, dup), before, allow = measure(read_text(root, rel)), len(violations), baseline.get(rel)
        if allow is None:
            if lines: violations.append((rel, f"有 {lines} 行非 ASCII，未登记基线——推送脚本必须纯 ASCII"))
            if dup: violations.append((rel, f"仓名字面量重复 {dup} 处，不在单一常量声明里（判据 A）"))
            continue
        allow_lines, allow_dup, reason = allow
        if not reason.strip():
            violations.append((rel, "基线条目理由为空——基线必须写明存量为什么还没修"))
        for label, actual, allowed in (("非 ASCII 行", lines, allow_lines), ("仓名重复", dup, allow_dup)):
            if actual > allowed:
                violations.append((rel, f"{label} {actual} > 基线允许 {allowed}——只许收缩，新增的当场改掉"))
            elif actual < allowed:
                violations.append((rel, f"{label} {actual} < 基线允许 {allowed}——已修掉就把基线改小"
                                        "（改到 0 即删整条），否则这张账就成了永久免死牌"))
        if len(violations) == before:
            debts.append((rel, f"非 ASCII {lines} 行、仓名重复 {dup} 处（{reason}）"))
    for rel in sorted(set(baseline) - set(files)):
        violations.append((rel, "基线条目对应文件已不存在（改名/删除）——删掉这一条"))
    return violations, debts

def report(root, baseline=None):
    """打印读数并返回退出码（0 = 无违规，1 = 有违规）。"""
    baseline = BASELINE if baseline is None else baseline
    files = iter_push_scripts(root)
    violations, debts = judge(root, files, baseline)
    seen = [measure(read_text(root, rel)) for rel in files]
    passed = set(files) - {rel for rel, _ in violations} - {rel for rel, _ in debts}
    explicit = sum(1 for rel in files if rel in AUDITED)
    print("== L47 判据：推送脚本 = 仓库名单一常量 + 纯 ASCII =="
          f"\n扫描推送脚本 {len(files)} 个（显式 {explicit} / 标记发现 {len(files) - explicit}）"
          f" / 通过 {len(passed)} / 存量豁免 {len(debts)} / 违规 {len(violations)}"
          f"\n存量读数：非 ASCII {sum(a for a, _ in seen)} 行 / 判据 A 命中 {sum(b for _, b in seen)} 处")
    for tag, items in (("FAIL", violations), ("DEBT", debts)):
        for rel, why in items:
            print(f"  [{tag}] {rel} —— {why}")
    print("结论：" + ("PASS —— 推送脚本的仓名与字符集都在账上" if not violations
                    else f"FAIL —— {len(violations)} 条违规，L47 的机器面没落地"))
    return 1 if violations else 0

def self_test():
    """内联样例：恰红一条 / 正例 PASS / 基线超限红 / 基线收缩红 / 空理由与烂条目红 / 退出码双向。"""
    import tempfile

    def put(rel, text):
        full = os.path.join(tmp, rel)
        os.makedirs(os.path.dirname(full), exist_ok=True)
        with open(full, "w", encoding="utf-8", newline="\n") as fh:
            fh.write(text)

    with tempfile.TemporaryDirectory() as tmp:
        push = ("$repoName = 'mybatis-plus-sql-visualizer'\n"
                "$u = \"https://x-access-token:$t@github.com/o/$repoName.git\"\n")
        debt = "# 中文注释\n# 中文注释\n" + push
        put("dev-support/push-all.ps1", debt)
        put("dev-support/ok-push.ps1", push)
        put("dev-support/bad-push.ps1",
            push + "$url = 'https://github.com/SongRenShuo/mybatis-plus-sql-visualizer.git'\n")
        base = {"dev-support/push-all.ps1": (2, 0, "样例：2 行中文注释待译")}
        files = iter_push_scripts(tmp)
        assert files == ["dev-support/bad-push.ps1", "dev-support/ok-push.ps1", "dev-support/push-all.ps1"], files
        violations, debts = judge(tmp, files, base)
        assert len(violations) == 1 and violations[0][0] == "dev-support/bad-push.ps1", violations
        assert "判据 A" in violations[0][1], violations  # 命中要落到判据 A，不是笼统的「有非 ASCII」
        assert [rel for rel, _ in debts] == ["dev-support/push-all.ps1"], debts
        print("  恰红一条：只有「常量之外又写一遍仓名」的那个文件红，纯 ASCII 正例与基线存量都不红 -> PASS")
        assert report(tmp, base) == 1, "存在违规时必须退出 1"
        put("dev-support/bad-push.ps1", push)
        assert report(tmp, base) == 0, "只剩基线存量时必须退出 0"
        print("  正例 PASS + 退出码：1 个违规 1、修掉后 0，双向成立 -> PASS")
        put("dev-support/push-all.ps1", debt + "# 新增中文注释\n")
        over, _ = judge(tmp, iter_push_scripts(tmp), base)
        put("dev-support/push-all.ps1", "# 中文注释\n" + push)
        under, _ = judge(tmp, iter_push_scripts(tmp), base)
        assert any("> 基线允许 2" in w for _, w in over), over
        assert any("< 基线允许 2" in w for _, w in under), under
        print("  基线只许收缩：超限红、修掉却没改账也红 -> PASS")
        put("dev-support/push-all.ps1", debt)
        empty, _ = judge(tmp, iter_push_scripts(tmp), {"dev-support/push-all.ps1": (2, 0, "  ")})
        assert any("理由为空" in why for _, why in empty), empty
        stale, _ = judge(tmp, iter_push_scripts(tmp), dict(base, **{"dev-support/gone.ps1": (0, 0, "x")}))
        assert any("已不存在" in why for _, why in stale), stale
        print("  空理由红 + 基线条目腐烂红 -> PASS")
    print("自证全部通过")

def main(argv):
    if "--self-test" in argv:
        self_test()
        return 0
    if not os.path.isfile(os.path.join(os.getcwd(), LEDGER)):
        print(f"找不到账本：{LEDGER}（请在仓库根目录运行）", file=sys.stderr)
        return 2
    return report(os.getcwd())

if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
