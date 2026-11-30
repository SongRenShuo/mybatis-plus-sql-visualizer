#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""L101 判据（只读，零依赖）：多级重试包装的每次尝试必须写**独立日志文件**，禁共用累积日志。

规则出处：`docs/LESSONS.md` L101「重试包装的失败判据必须只看『本次尝试』的输出——跨尝试累积
日志会把真红判成竞态」。事故在档：`dev-support/ci/run-gradle-retry.ps1` 旧版用
`Tee-Object -Append` 共用 `gradle-run.log`。CI run 45562438538 的 test(4)：第 1/2 次真竞态
（1m02 / 49s），第 3 次全量跑完 1117 例 / 1 红，却被判「第三级未恢复」→ `git clean -xdf` 全量重跑
5m44 才绿，job 16m21s（正常片 9m05s）。根因是对 append 累积的同一文件做签名匹配：第一级命中的
竞态签名会一直留在文件里，后续任何失败都命中旧签名。

判据（三条一起判，事实源是脚本文本本身，不是手写清单）：
  C1 文件内不得出现「`Tee-Object` + `-Append`」或任何写重定向的 `-Append` 落到日志路径；
  C2 必须存在按尝试号构造的日志文件名（`gradle-run-{N}.log` 形态 + `-f $…attemptNo` /
     `$attempt` / `$i` 之类的作用域变量），否则「独立日志」只是口号；
  C3 每次尝试复用同一路径时必须显式截断（`Remove-Item` / `> $log` 清空）——追加与复用不清空
     都会被当成跨尝试累积。

口径边界：只判 `dev-support/ci/*retry*.ps1` 这一族重试包装脚本（规则约束的对象是「多级重试
包装」）；单次执行的脚本没有跨尝试累积面，不在判据内。0 个重试脚本时打 `[SKIP]`，不算通过。

用法：`python -I dev-support/check-lesson-retry-log.py [--self-test]`
退出码：0 = 合规或判据不适用 / 1 = 存在共用累积日志 / 2 = 不在仓库根。
"""
import os
import re
import sys

sys.stdout.reconfigure(encoding="utf-8", errors="replace")  # L71：本脚本自己先照做
sys.stderr.reconfigure(encoding="utf-8", errors="replace")

ANCHOR = os.path.join("dev-support", "ci")
RETRY_NAME = re.compile(r"retry", re.I)
# 写日志的收尾管道：Tee-Object / Out-File / Add-Content / Set-Content / 追加重定向
APPEND = re.compile(r"-Append\b", re.I)
TEE = re.compile(r"Tee-Object", re.I)
# 按尝试号分文件的证据：文件名里带占位符且后面用 -f/-Format 填，或直接拼 $attempt 变量
SCOPED = re.compile(
    r"(gradle-run-?\{\d\}|gradle-run-\$|-\s*f\s+\$[A-Za-z:.]*attempt|[\"']gradle-run-\$\w+[\"'])", re.I)
CLEAR = re.compile(r"(Remove-Item|Clear-Content|Set-Content)[^\n]*\$log|->\s*\$log|>\s*\$log\b", re.I)


def judge(text):
    """扫一个重试脚本 → (违规 [(行号, 原因)], 读数 dict)；纯文本输入，便于自证。"""
    lines = text.split("\n")
    bad = []
    for no, line in enumerate(lines, 1):
        if APPEND.search(line):
            what = "Tee-Object -Append" if TEE.search(line) else "-Append 写入日志"
            bad.append((no, f"C1 {what}：跨尝试累积，后续失败会命中第一级的竞态签名"))
    if not SCOPED.search(text):
        bad.append((0, "C2 没见过按尝试号构造的日志文件名（缺 `gradle-run-{N}.log` + `-f $…attemptNo`）"))
    if not CLEAR.search(text):
        bad.append((0, "C3 复用同一日志路径时没有截断动作（Remove-Item / 覆盖写）"))
    return bad, {"lines": len(lines)}


def report(root):
    """扫 dev-support/ci 下所有重试脚本；返回退出码。"""
    d = os.path.join(root, ANCHOR)
    print("== L101 判据：重试包装每次尝试必须写独立日志，禁 -Append 共用一份 ==")
    if not os.path.isdir(d):
        print(f"结论：[SKIP] 没有 {ANCHOR} 目录，本判据本轮无覆盖面")
        return 0
    scripts = sorted(f for f in os.listdir(d) if f.endswith(".ps1") and RETRY_NAME.search(f))
    if not scripts:
        print(f"结论：[SKIP] {ANCHOR} 下没有 *retry*.ps1，本判据本轮无覆盖面")
        return 0
    total = 0
    for name in scripts:
        rel = os.path.join(ANCHOR, name).replace("\\", "/")
        with open(os.path.join(d, name), encoding="utf-8", errors="replace") as fh:
            bad, _ = judge(fh.read().replace("\r\n", "\n"))
        if bad:
            total += len(bad)
            for no, why in bad:
                where = f"{rel}:{no}" if no else rel
                print(f"  [FAIL] {where} —— {why}")
        else:
            print(f"  [OK  ] {rel} —— 每次尝试独立日志文件 + 无 -Append 累积")
    print(f"重试脚本 {len(scripts)} 个 / 违规 {total} 条")
    if total:
        print("结论：FAIL —— 共用累积日志会把真红判成竞态，重试只会白烧时间")
        return 1
    print("结论：PASS —— 每次尝试的判据只读本次尝试的日志")
    return 0


def self_test():
    """内联样例自证：①Append 共用日志恰 1 红 ②独立日志 PASS ③无尝试号恰 1 红。"""
    good = "\n".join([
        "function Invoke-Attempt {",
        "    $script:attemptNo++",
        '    $log = Join-Path $logDir ("gradle-run-{0}.log" -f $script:attemptNo)',
        "    if (Test-Path -LiteralPath $log) { Remove-Item -LiteralPath $log -Force }",
        "    & ./gradlew.bat @argList 2>&1 | Tee-Object -FilePath $log | Out-Host",
        "    return [pscustomobject]@{ Code = $LASTEXITCODE; Log = $log }",
        "}",
    ])
    bad_append = good.replace("Tee-Object -FilePath $log", "Tee-Object -Append -FilePath $log")
    bad_shared = "\n".join([
        '    $log = Join-Path $logDir "gradle-run.log"',
        "    & ./gradlew.bat @argList 2>&1 | Tee-Object -FilePath $log | Out-Host",
    ])

    ok_bad, _ = judge(good)
    assert ok_bad == [], ok_bad                                    # ② 正例 PASS
    hits = judge(bad_append)[0]
    assert len(hits) == 1 and "C1" in hits[0][1], hits              # ① 恰红一条
    shared = judge(bad_shared)[0]
    assert [h[1][:2] for h in shared] == ["C2", "C3"], shared        # ③ 无尝试号 + 无截断
    print("  样例：-Append 共用日志恰 1 红 / 独立日志全绿 / 无尝试号记 C2+C3 -> PASS")

    import tempfile
    with tempfile.TemporaryDirectory() as tmp:
        def write(name, text):
            """把样例脚本写进临时仓的 dev-support/ci（仅 tempdir，用完即删）。"""
            full = os.path.join(tmp, ANCHOR, name)
            os.makedirs(os.path.dirname(full), exist_ok=True)
            with open(full, "w", encoding="utf-8", newline="\n") as fh:
                fh.write(text)

        assert report(tmp) == 0, "没有重试脚本时必须 SKIP 而不是假红"
        print("  无 retry 脚本：SKIP 退出 0 -> PASS")
        write("run-gradle-retry.ps1", bad_append)
        assert report(tmp) == 1, "存在 -Append 时必须退出 1"
        print("  退出码：违规 1 -> PASS")
        write("run-gradle-retry.ps1", good)
        assert report(tmp) == 0, "改成独立日志后必须退出 0"
        print("  退出码：修好 0 -> PASS")
    print("自证全部通过")


def main(argv):
    """入口：--self-test 走自证；否则扫当前仓库。"""
    if "--self-test" in argv:
        self_test()
        return 0
    root = os.getcwd()
    if "--report" in argv:
        root = argv[argv.index("--report") + 1]
    if not os.path.isdir(os.path.join(root, "dev-support")):
        print("找不到 dev-support/（请在仓库根目录运行）", file=sys.stderr)
        return 2
    return report(root)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
