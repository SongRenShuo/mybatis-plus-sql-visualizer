#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""判据（只读，零依赖）：`.github/workflows/*.yml` 里的 Gradle 调用必须走 `run-gradle-retry.ps1`。

规则出处：`dev-support/ci/run-gradle-retry.ps1` 头注释「九处 Gradle 调用统一走它（含 build）」，
以及 `docs/发行说明/T-ReleaseChecklist-发行检查清单.md` 的同口径要求。事故在档：CI run
47688148932（夜间全量 · master @ 11d86e090）的 `database` 腿——该腿是迁移时**漏掉的两处之一**
（另一处是 `e2e` 腿），直连 `./gradlew.bat`：

    :testDatabase 配置期解析 :testCompileClasspath 读 243 发行版的
    DatabaseTools/lib/database-plugin.jar → java.nio.file.ClosedFileSystemException
    → 被报成 "Could not find bundled plugin with ID: 'com.intellij.database'" → 整腿红。

这条竞态约 4/25 命中，分流重跑（①竞态重跑 ②失败类重跑 ③其它立即失败）本就是为它写的；
**直连 gradlew 的调用点等于自愿放弃这层保护**，且失败时没有任何提示说「你漏了包装器」。
所以把「调用点是否走包装器」变成机器判据——事实源是 workflow 文本本身，不是手写清单。

判据：逐行扫 `.github/workflows/*.yml`，**跳过注释行**（strip 后以 `#` 开头），出现
`./gradlew` / `./gradlew.bat` 即判失败。走包装器的形态是
`pwsh -NoProfile -File dev-support/ci/run-gradle-retry.ps1 -GradleArgs '...'`，其文本里不含
`./gradlew`，天然不命中。`gradlew` 出现在**注释**里（例如解释「原先直连 ./gradlew.bat」）不算违规。

口径边界：只判 workflow 文本，不判 `dev-support/ci/run-gradle-retry.ps1` 自身——包装器的职责
就是调 `./gradlew.bat`，把它也判进来会变成恒红。也不判本机分析脚本。

用法：`python -I dev-support/check-lesson-gradle-via-retry.py [--self-test]`
退出码：0 = 全部调用点走包装器或判据不适用 / 1 = 存在直连 gradlew 的调用点 / 2 = 不在仓库根。
"""
import glob
import os
import re
import sys

sys.stdout.reconfigure(encoding="utf-8", errors="replace")  # L71：本脚本自己先照做

WORKFLOW_GLOB = os.path.join(".github", "workflows", "*.yml")
# 直连形态：./gradlew 或 ./gradlew.bat（后面可以是空白、引号、行尾）
DIRECT_CALL = re.compile(r"\./gradlew(?:\.bat)?(?=[\s\"']|$)")


def find_violations(workflow_glob=WORKFLOW_GLOB):
    """返回 [(path, lineno, text)]；只认非注释行。"""
    violations = []
    files = sorted(glob.glob(workflow_glob))
    for path in files:
        with open(path, "r", encoding="utf-8", errors="replace") as fh:
            lines = fh.readlines()
        for lineno, raw in enumerate(lines, 1):
            stripped = raw.strip()
            if stripped.startswith("#"):
                continue  # 注释里提 ./gradlew.bat 是解释性文字，不是调用点
            if not DIRECT_CALL.search(raw):
                continue
            # 豁免：紧邻上 3 行内有 ALLOW-DIRECT-GRADLEW 标记（必须带理由）。
            # 现有唯一豁免：e2e 腿——E2E_JAVA_HOME 含空格，包装器按空白拆 -GradleArgs 承载不了。
            window = lines[max(0, lineno - 4):lineno - 1]
            if any("ALLOW-DIRECT-GRADLEW" in w for w in window):
                continue
            violations.append((path, lineno, stripped))
    return files, violations


def run_self_test():
    import tempfile

    failed = 0

    def check(cond, msg):
        nonlocal failed
        if cond:
            print(f"SELFTEST OK   {msg}")
        else:
            print(f"SELFTEST FAIL {msg}")
            failed += 1

    tmp = tempfile.mkdtemp(prefix="gradle-via-retry-selftest-")
    wf = os.path.join(tmp, "workflows")
    os.makedirs(wf, exist_ok=True)

    # ① 直连 gradlew → 必须判违规
    bad = os.path.join(wf, "bad.yml")
    with open(bad, "w", encoding="utf-8") as fh:
        fh.write("jobs:\n  a:\n    steps:\n      - run: |\n          ./gradlew.bat @argList\n")
    # ② 走包装器 → 必须不判违规
    good = os.path.join(wf, "good.yml")
    with open(good, "w", encoding="utf-8") as fh:
        fh.write(
            "jobs:\n  a:\n    steps:\n      - run: |\n"
            "          pwsh -NoProfile -File dev-support/ci/run-gradle-retry.ps1 -GradleArgs ':testShard1'\n"
        )
    # ③ 注释里提 ./gradlew.bat → 必须不判违规（否则解释性注释会把判据逼成沉默）
    commented = os.path.join(wf, "commented.yml")
    with open(commented, "w", encoding="utf-8") as fh:
        fh.write("jobs:\n  a:\n    steps:\n      - run: |\n          # 原先直连 ./gradlew.bat，现改走包装器\n          ./gradlew.bat --stop\n")
    # ④ 无扩展名 ./gradlew（Linux runner 形态）→ 必须判违规
    unixish = os.path.join(wf, "unix.yml")
    with open(unixish, "w", encoding="utf-8") as fh:
        fh.write("jobs:\n  a:\n    steps:\n      - run: ./gradlew :test\n")

    files, violations = find_violations(os.path.join(wf, "*.yml"))
    paths = {os.path.basename(p) for p, _, _ in violations}

    check(len(files) == 4, f"扫到 4 个夹具 workflow（实得 {len(files)}）")
    check("bad.yml" in paths, "直连 ./gradlew.bat 判为违规")
    check("good.yml" not in paths, "走 run-gradle-retry.ps1 不判违规")
    check("commented.yml" in paths, "注释行跳过，但其后的 ./gradlew.bat --stop 仍判违规")
    check("unix.yml" in paths, "无扩展名 ./gradlew 判为违规")

    # 注释行**单独**存在时不得判违规
    only_comment = os.path.join(wf, "onlycomment.yml")
    with open(only_comment, "w", encoding="utf-8") as fh:
        fh.write("jobs:\n  a:\n    steps:\n      - run: |\n          # 历史：这里曾直连 ./gradlew.bat\n          echo done\n")
    _, v2 = find_violations(os.path.join(wf, "onlycomment.yml"))
    check(len(v2) == 0, "仅注释提及 ./gradlew.bat 不判违规")

    # 清理
    for name in os.listdir(wf):
        os.remove(os.path.join(wf, name))
    os.rmdir(wf)
    os.rmdir(tmp)

    print("SELFTEST PASSED" if failed == 0 else f"SELFTEST FAILED（{failed} 项）")
    return 0 if failed == 0 else 1


def main():
    if "--self-test" in sys.argv:
        return run_self_test()

    if not os.path.isdir(os.path.join(".github", "workflows")):
        print("[FAIL] 不在仓库根（找不到 .github/workflows）")
        return 2

    files, violations = find_violations()
    if not files:
        print("[SKIP] 没有 workflow 文件：判据没有覆盖面，空绿不是证据")
        return 0

    if not violations:
        print(f"[OK] {len(files)} 个 workflow 里没有直连 gradlew 的调用点（全部走 run-gradle-retry.ps1）")
        return 0

    print(f"[FAIL] 发现 {len(violations)} 处直连 gradlew 的调用点——竞态重跑保护在这几处失效：")
    for path, lineno, text in violations:
        print(f"  {path}:{lineno}: {text}")
    print("修法：改走 pwsh -NoProfile -File dev-support/ci/run-gradle-retry.ps1 -GradleArgs '...'")
    return 1


if __name__ == "__main__":
    sys.exit(main())
