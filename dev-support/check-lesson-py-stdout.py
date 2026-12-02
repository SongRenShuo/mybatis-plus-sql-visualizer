#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""L71 判据（只读，零依赖）：CI 引入的 Python 脚本必须把 stdout 重配为 UTF-8。

规则出处：`docs/LESSONS.md` L71「CI 首次引入 Python 脚本先重配 stdout 为 UTF-8，别把编码红
误诊成缺解释器」。事故在档：2026-11-15 `mode=gate` run 43667161444 的 build job 红在新增的
「changeNotes 源码级判据」步——打印中文判据标签时 cp1252 编码失败，连 `--self-test` 与后续
产物自检一起被跳过，而同轮 runner 自带 Python 3.12.10（真因不是缺解释器）。

判据：从 `.github/workflows/*.yml` 抽出所有 `python … dev-support/<x>.py` 调用（**事实源是
workflow 文本**，不是手写清单——新脚本进 CI 就自动进判据面），被点名的每个脚本源文件必须
同时满足 ① 出现 `stdout.reconfigure(`；② 出现 `utf-8`。被点名但文件不存在也判失败。

口径边界：判的是「CI 会跑的脚本」。本机一次性分析脚本不进 workflow，不受此判据约束——它们
没有 Windows runner 的 cp1252 事实源，把这类判红是把判据加严到规则之外。
「0 个脚本被点名」不算通过，算 `[SKIP]`：workflow 里没有 `python` 调用时这条判据没有覆盖面，
空绿不是证据（S2）。

文件名前缀 `check-lesson-` 是批次 C 白名单约束（只许新建 `dev-support/check-lesson-*.py`）。

用法：`python -I dev-support/check-lesson-py-stdout.py [--self-test]`
退出码：0 = 全部合规或判据不适用 / 1 = 有脚本缺 UTF-8 输出重配 / 2 = 不在仓库根。
"""
import glob, os, re, sys  # noqa: E401 —— 与 check-lessons-*.py 同一写法

sys.stdout.reconfigure(encoding="utf-8", errors="replace")  # L71：本脚本自己先照做

LEDGER = os.path.join("docs", "LESSONS.md")
WORKFLOW_GLOB = os.path.join(".github", "workflows", "*.yml")
PY_CALL = re.compile(r"(dev-support/[A-Za-z0-9_.\-]+\.py)")
STDOUT_RECONF = re.compile(r"stdout\.reconfigure\s*\(")


def collect_invoked(workflows):
    """{workflow 文件名: 文本} → {脚本相对路径: [点名它的 workflow 列表]}。"""
    out = {}
    for wf, text in workflows.items():
        for line in text.split("\n"):
            if "python" not in line:
                continue
            for rel in PY_CALL.findall(line):
                out.setdefault(rel.replace("\\", "/"), []).append(wf)
    return out


def judge(workflows, read_file):
    """返回 (点名表, 违规 [(脚本, 原因)], 缺失脚本, 通过脚本)。"""
    invoked = collect_invoked(workflows)
    violations, missing, passed = [], [], []
    for rel in sorted(invoked):
        src = read_file(rel)
        if src is None:
            missing.append(rel)
            continue
        if not STDOUT_RECONF.search(src):
            violations.append((rel, "缺 stdout.reconfigure("))
        elif "utf-8" not in src.lower():
            violations.append((rel, "reconfigure 未指定 utf-8"))
        else:
            passed.append(rel)
    return invoked, violations, missing, passed


def report(root):
    paths = sorted(glob.glob(os.path.join(root, WORKFLOW_GLOB)))
    workflows = {}
    for p in paths:
        name = os.path.basename(p)
        with open(p, encoding="utf-8", errors="replace") as fh:
            workflows[name] = fh.read().replace("\r\n", "\n")

    def read_file(rel):
        full = os.path.join(root, rel)
        if not os.path.isfile(full):
            return None
        with open(full, encoding="utf-8", errors="replace") as fh:
            return fh.read().replace("\r\n", "\n")

    invoked, violations, missing, passed = judge(workflows, read_file)
    print("== L71 判据：CI 调用的 Python 脚本必须重配 stdout 为 UTF-8 ==")
    print(f"workflow {len(paths)} 份 / 点名的 python 脚本 {len(invoked)} 个"
          f" / 通过 {len(passed)} / 违规 {len(violations)} / 缺失 {len(missing)}")
    for rel in sorted(invoked):
        print(f"  [CALL] {rel}  <- {', '.join(sorted(set(invoked[rel])))}")
    for rel, why in violations:
        print(f"  [FAIL] {rel} —— {why}：Windows runner stdout 默认 cp1252，print 中文即抛")
    for rel in missing:
        print(f"  [FAIL] {rel} —— workflow 点名了却没有这个文件")
    ok = not violations and not missing
    if not invoked:
        print("结论：[SKIP] workflow 里没有 `python dev-support/*.py` 调用，本判据本轮无覆盖面")
        return 0
    if ok:
        print("结论：PASS —— 每个 CI Python 脚本都重配了 stdout")
    else:
        print(f"结论：FAIL —— {len(violations)} 个脚本缺 UTF-8 输出重配、"
              f"{len(missing)} 个被点名却不存在")
    return 0 if ok else 1


def self_test():
    """内联样例自证：①恰红 ②正例 PASS ③点名却缺文件判红 ④无点名判 SKIP。"""
    good = "#!/usr/bin/env python3\nimport sys\nsys.stdout.reconfigure(encoding='utf-8')\n"
    good_hasattr = ("import sys\nif hasattr(sys.stdout, 'reconfigure'):\n"
                    "    sys.stdout.reconfigure(encoding='utf-8', errors='replace')\n")
    bad = "#!/usr/bin/env python3\nprint('中文')\n"
    wf = "\n".join([
        "      - name: 判据",
        "        run: |",
        "          python -I dev-support/good.py",
        "          python -I dev-support/good-hasattr.py --self-test",
        "          python -I dev-support/bad.py",
        "          python -I dev-support/ghost.py",
        "          pwsh -File dev-support/gradle-gate.ps1   # 非 python 行，不计入",
    ])
    files = {"dev-support/good.py": good, "dev-support/good-hasattr.py": good_hasattr,
             "dev-support/bad.py": bad}
    invoked, violations, missing, passed = judge({"build.yml": wf}, files.get)
    assert sorted(invoked) == ["dev-support/bad.py", "dev-support/ghost.py",
                              "dev-support/good-hasattr.py", "dev-support/good.py"], invoked
    assert [v[0] for v in violations] == ["dev-support/bad.py"], violations   # ① 恰红
    assert missing == ["dev-support/ghost.py"], missing                       # ③ 缺失判红
    assert passed == ["dev-support/good-hasattr.py", "dev-support/good.py"], passed  # ② 绿
    print("  样例：缺 reconfigure 1 红、hasattr 包裹 2 绿、点名缺文件记缺失 -> PASS")

    import tempfile
    with tempfile.TemporaryDirectory() as tmp:
        def write(rel, text):
            full = os.path.join(tmp, rel)
            os.makedirs(os.path.dirname(full), exist_ok=True)
            with open(full, "w", encoding="utf-8", newline="\n") as fh:
                fh.write(text)
        write(os.path.join(".github", "workflows", "build.yml"),
              "run: |\n  python -I dev-support/bad.py\n")
        write(os.path.join("dev-support", "bad.py"), bad)
        assert report(tmp) == 1, "存在违规时必须退出 1"                   # 红向读数
        write(os.path.join("dev-support", "bad.py"), good)
        assert report(tmp) == 0, "修好之后必须退出 0"                     # 绿向读数
        os.remove(os.path.join(tmp, ".github", "workflows", "build.yml"))
        assert report(tmp) == 0, "无 workflow 时必须 SKIP 而不是假红"
        print("  退出码：违规 1 / 修好 0 / 无点名 SKIP 0，三向成立 -> PASS")
        write(os.path.join(".github", "workflows", "build.yml"),
              "run: |\n  python -I dev-support/ghost.py\n")
        assert report(tmp) == 1, "点名缺文件必须退出 1"
        print("  点名缺文件：退出 1 -> PASS")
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
