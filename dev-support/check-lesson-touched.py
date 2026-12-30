#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""L-待定 判据（只读，零依赖）：改动过的源码面，必须把守着它的守卫测试一起跑。

背景：`docs/LESSONS.md` 攒了 193 条规则、104 条有机器执行者，但**没有任何机制在新改动
进来时把这些规则挡在门前**——教训只增不减。上游 Alma `scripts/postmortem-check.ts` 用
LLM 做同样的事（拿历史事故的根因/教训喂模型判新提交是否会重犯），本脚本取其思路、弃其实现：
改用**确定性判据**，不调任何 API。

## 两档判据（分级，与现有元守卫口径一致）

**A 档（硬红）——守卫面漏跑**：以一个 GuardTest 为执行者、且该测试源码里硬编码了扫描路径
（`"src/main/kotlin"` 这类）的规则，若本次改动落进了它的扫描面、而它自己不在本次改动里
（既没改也没新增），判红。含义：**你动了守卫盯着的那片地，却没把守卫跟着更新/跑到**。

**B 档（仅提醒）**：改动文件精确命中某条 L 规则**证据段**里点名的具体文件路径
（如 `update/plugins.xml`），只打印提醒，不阻断。判据取精确路径匹配，不取目录前缀——
目录粒度实测会大面积误报（30 笔提交触发 14 条，因为 `src/main` 到处都在），已否决。

**C 档（静默）**：无交集。

## 为什么 A 档不会大面积误报

A 档只认「守卫源码里真的写着这个扫描路径」的守卫（实测 52 个 convention GuardTest 里 31 个
硬编码路径，其中 72 处指向 `src/main/kotlin`）。没写路径的守卫（靠 PSI 夹具或纯断言）不参与
A 档——它们的覆盖面无法从源码机械读出，猜它就是制造误报。

## 与现有脚本的关系

本文件同属 `dev-support/check-lesson-*` 命名约束；不改 Seen 计数、不动 S 条目 Seen≥3 门槛、
不改任何 LESSONS 内容——只是把已有规则和已有守卫接起来。

用法：
  python -I dev-support/check-lesson-touched.py [--base <ref>] [--head <ref>] [--per-commit]
                                                [--self-test] [--strict]
  --base/--head  比对区间，默认 `HEAD~1..HEAD`（提交后自查）；CI 里传 `github.event.before..HEAD`
  --per-commit   逐笔检查区间内每个提交（跳过 merge），汇总；CI 用这条——只看首尾会把
                 「A 改了守卫文件、B 补了守卫」误判成漏跑，也可能漏掉中间踩面的提交。
  --strict       把 B 档也当失败（默认 B 档只提醒、不影响退出码）
退出码：0 = 无 A 档命中（B 档默认不影响）/ 1 = 有 A 档命中（或 --strict 下有 B 档）/
        2 = 不在仓库根、账本缺失或 git 不可用。
"""
import os, re, subprocess, sys  # noqa: E401 —— 与 check-lessons-*.py 同一写法

sys.stdout.reconfigure(encoding="utf-8", errors="replace")  # L71：Windows 控制台默认 GBK

LEDGER = os.path.join("docs", "LESSONS.md")
GUARD_DIR = os.path.join("src", "test", "kotlin", "cn", "song", "mybatisplus", "visualizer", "convention")

# 守卫源码里硬编码的扫描路径字面量（只认仓库相对的源码/资源路径，不认测试夹具路径）
SCAN_PATH_RE = re.compile(r'"(src/(?:main|test)/[^"]*|sub-projects/[^"]*)"')
# 守卫文件名判据：与元守卫的闭包口径一致（文件名含 Guard，或以 SourceScanTest 结尾）
GUARD_NAME_RE = re.compile(r"(Guard|SourceScanTest)(Test)?\.kt$")

HEAD_RE = re.compile(r"^###\s+(L\d+)\s+(.*)$")
EXEC_RE = re.compile(r"^\s*(?:\*\*)?执行者(?:\*\*)?\s*[：:]\s*(.*)$")
# 证据段里点名的具体文件（必须带扩展名，避免把目录当文件）
EVIDENCE_FILE_RE = re.compile(r"[A-Za-z0-9_\-./]+\.(?:kt|java|py|ps1|xml|kts|json|yml|md|gradle)")


def run_git(args):
    """跑一条 git 命令，返回 stdout；失败返回 None（不抛，交给上层判 2）。"""
    try:
        r = subprocess.run(["git"] + args, capture_output=True, text=True,
                           encoding="utf-8", errors="replace", timeout=60)
        return r.stdout if r.returncode == 0 else None
    except (OSError, subprocess.SubprocessError):
        return None


def is_merge(rev):
    """该提交是否 merge commit（父提交 ≥ 2）。"""
    out = run_git(["rev-list", "--parents", "-n", "1", rev])
    return bool(out) and len(out.split()) >= 3


def changed_files(base, head):
    """区间内改动的文件（含新增），仓库相对路径，正斜杠。head 是 merge 时返回 []。

    merge commit 是这套判据的天然噪声源，实测踩到三次：
      ① `git diff base..merge` 把整条 lane 的改动都算成本次（假红）；
      ② 加 `--first-parent` 后，`merge(master): 同步 master 到 FR-0067 车道` 仍然带进
         23 个文件、其中含别人改的源码（假红，实测 6b94ec596）；
      ③ 退到 `head^1..head` 同样无效——它算的就是「合进来的内容」。

    结论：**head 是 merge 就整个跳过 A 档**（返回空改动）。语义上 A 档问的是
    「你改了守卫守着的东西却没动守卫」，而 merge 里的改动不是你产生的，追着它报红
    只会制造假红；真要追，该在那一笔原始提交上追（CI 逐笔跑时自然会追到）。
    B 档也一并跳过——merge 不是「你改了证据文件」。
    """
    if is_merge(head):
        return []
    out = run_git(["diff", "--name-only", f"{base}..{head}"])
    if out is None:
        return None
    return [l.strip().replace("\\", "/") for l in out.splitlines() if l.strip()]


def load_guards(root):
    """扫守卫目录，返回 {类名: {'file': 相对路径, 'scans': {路径...}}}。

    scans 为空表示该守卫没硬编码扫描路径——A 档不接它（见文件头「为什么不会误报」）。
    """
    guards = {}
    gdir = os.path.join(root, GUARD_DIR)
    if not os.path.isdir(gdir):
        return guards
    for name in sorted(os.listdir(gdir)):
        if not name.endswith(".kt") or not GUARD_NAME_RE.search(name):
            continue
        rel = f"{GUARD_DIR.replace(os.sep, '/')}/{name}"
        try:
            text = open(os.path.join(gdir, name), encoding="utf-8", errors="replace").read()
        except OSError:
            continue
        scans = {p.rstrip("/") for p in SCAN_PATH_RE.findall(text)}
        guards[name[:-3]] = {"file": rel, "scans": scans}
    return guards


def load_rules(root):
    """从 LESSONS 抽规则：{L编号: {'title','executors':[名],'evidenceFiles':[路径]}}。"""
    path = os.path.join(root, LEDGER)
    if not os.path.isfile(path):
        return None
    text = open(path, encoding="utf-8", errors="replace").read()
    lines = text.split("\n")
    rules, cur = {}, None
    for line in lines:
        m = HEAD_RE.match(line)
        if m:
            cur = m.group(1)
            rules[cur] = {"title": m.group(2).strip(), "executors": [], "evidenceFiles": set()}
            continue
        if cur is None:
            continue
        e = EXEC_RE.match(line)
        if e:
            val = e.group(1)
            # 只认「机器执行者」——人评审/仅记性是人的判断，机器面无从校验
            if "人评审" not in val and "仅记性" not in val:
                rules[cur]["executors"] = re.findall(r"\b[A-Za-z_][A-Za-z0-9_]*\b", val)
            continue
        for p in EVIDENCE_FILE_RE.findall(line):
            rules[cur]["evidenceFiles"].add(p.lstrip("./"))
    return rules


def surface_of(scans):
    """把守卫声明的扫描路径收敛成 A 档真正会比对的「面」。

    这条收敛是防误报的核心，来历见文件头「为什么不会大面积误报」，三条规则：

    ① **扫描 `src/test` 的守卫一律不参与 A 档**。会去扫测试目录的守卫，语义基本都是
       「测试文件的元约束」（元守卫查登记表、守卫自证覆盖率等）——它们关心的是**有没有
       按规矩新增**，不是「每改一个测试都得把它跑一遍」。实测反例：某笔只改了一个
       FormatSourceSqlAction 的提交，`GuardSelfTestCoverageMetaGuardTest` 因扫
       `src/test/kotlin` 被判定「守卫面被踩」，一次性连坐 4 条 L 规则——全是假红。

    ② **超宽面（`src/main`、`src/main/kotlin` 这类仓库根本身）不参与**。它们覆盖全仓，
       任何改动都会命中，判据等于恒真。真正有信息量的是更窄的面（具体子目录、具体文件）。

    ③ **合成夹具文件名要剔掉**。守卫源码里为自证写的假路径（`Synthetic.kt`、
       `SyntheticDefaultValued.kt`、`Fake.kt`、含 `$` 插值的模板名）不是真实源码位置，
       留着会让判据指向天上有、地上无的文件。
    """
    FAKE = re.compile(r"(Synthetic|Fake|Dummy|Stub)", re.IGNORECASE)
    out = set()
    for s in scans:
        s = s.rstrip("/")
        if s.startswith("src/test"):
            continue                      # 规则①：测试面元守卫不参与
        if s in ("src/main", "src", "sub-projects", "src/main/kotlin",
                 "src/main/resources", "src/main/java"):
            continue                      # 规则②：超宽面等于恒真
        if "$" in s or FAKE.search(os.path.basename(s)):
            continue                      # 规则③：合成夹具 / 插值模板不是真实路径
        out.add(s)
    return out


SRC_EXT = (".kt", ".java", ".xml", ".kts", ".json", ".py", ".ps1")


def hard_surface(scans):
    """A 档真正采信的面：**只收具体文件**，一个目录面都不收。

    来历（实测，2026-12-30）：先按「窄目录」放过 A 档，结果 60 笔真实提交里有 4 条红，
    逐条核全是假红——最典型的是 `OptionalDependencyThrowableGuardTest` 守
    `src/main/resources/META-INF`（整个目录）而 L7 讲的是「类链接期必须 catch(Throwable)」，
    于是任何往 plugin.xml 注册一个 action 的提交都被判「改了 L7 的守卫面却没动守卫」，
    语义上完全无关。

    所以 A 档只认「守卫源码里逐字点名了某个具体文件」的情形（22/28 个守卫属于这种）：
    条目里写着 `<文件>` 就等于该守卫的判定就是为了这个文件服务的，改它却不动守卫值得报红。
    目录面一律降级到 B 档提醒——那是「可能相关」，不是「必须联动」。
    """
    return {s for s in surface_of(scans) if s.endswith(SRC_EXT)}


def judge(changed, guards, rules):
    """返回 (a_hits, b_hits, a_ok)。a_hits/b_hits 为 [(规则或守卫标识, 说明)]，a_ok 为已满足的 A 档数。"""
    changed_set = set(changed)
    # 本次改动涉及了哪些守卫（改文件 或 新增）
    touched_guards = {os.path.basename(c)[:-3] for c in changed_set
                      if c.endswith(".kt") and GUARD_NAME_RE.search(os.path.basename(c))}

    a_hits, b_hits, a_ok = [], [], 0

    # ---- A 档：规则 → 执行者守卫 → 该守卫**逐字点名的具体文件**是否被改动 ----
    for lid, info in rules.items():
        guards_hit = []
        for ex in info["executors"]:
            for gname, g in guards.items():
                if gname != ex:
                    continue
                surface = hard_surface(g["scans"])
                if not surface:
                    continue          # 无「具体文件」面 -> A 档不接它（见 hard_surface 来历）
                landed = sorted(c for c in changed_set if c in surface)
                if not landed:
                    continue
                if gname in touched_guards:
                    a_ok += 1          # 守卫自己也被改/新增了 -> 已跟着更新，不算漏
                else:
                    guards_hit.append((gname, landed[0]))
        for gname, sample in guards_hit:
            a_hits.append((lid, info["title"],
                           f"{gname} 逐字点名的 {sample} 被改了，但该守卫没动"))

    # ---- B 档：改动文件精确命中某条规则证据段点名的文件 ----
    for lid, info in rules.items():
        hit = sorted(f for f in info["evidenceFiles"] if f in changed_set)
        if hit:
            b_hits.append((lid, info["title"], hit[0]))

    return a_hits, b_hits, a_ok


def commits_in_range(base, head):
    """区间内的全部提交（新到旧），跳过 merge。git 不可用返回 None。"""
    out = run_git(["rev-list", "--no-merges", f"{base}..{head}"])
    if out is None:
        return None
    return [s.strip() for s in out.splitlines() if s.strip()]


def report_range(base, head, guards, rules, strict=False):
    """逐笔检查区间内每个提交，汇总。CI 用这条（只看首尾会漏掉中间踩面的提交）。"""
    shas = commits_in_range(base, head)
    if shas is None:
        print(f"git 取提交列表失败：{base}..{head}", file=sys.stderr)
        return 2
    scanned = sum(1 for g in guards.values() if g["scans"])
    print("== LESSONS × 守卫：逐笔检查推送区间 ==")
    print(f"区间 {base}..{head}：{len(shas)} 笔（已跳过 merge）"
          f" / 守卫 {len(guards)} 个（{scanned} 个硬编码扫描路径） / 规则 {len(rules)} 条")

    total_a, total_b = [], []
    for sha in shas:
        changed = changed_files(f"{sha}^1", sha)
        if not changed:
            continue
        a_hits, b_hits, _ = judge(changed, guards, rules)
        subject = (run_git(["log", "-1", "--format=%s", sha]) or "").strip()
        for lid, title, why in a_hits:
            total_a.append((sha[:9], subject, lid, title, why))
        for lid, title, f in b_hits:
            total_b.append((sha[:9], subject, lid, title, f))

    for sha, subject, lid, title, why in total_a:
        print(f"  [FAIL] {sha} {subject}")
        print(f"         {lid} {title}")
        print(f"         {why}")
    if not total_a:
        print("  [OK]   A 档：区间内没有「改了守卫点名文件却没动守卫」的提交")
    if total_b:
        print(f"  [{len(total_b)} 条 B 档提醒，不阻断]")
        for sha, subject, lid, title, f in total_b:
            print(f"  [HINT] {sha} {lid} {title} —— 改了 {f}")
    else:
        print("  [OK]   B 档：没有命中证据段点名文件")
    failed = bool(total_a) or (strict and bool(total_b))
    print(f"结论：{'FAIL' if failed else ('PASS（含 B 档提醒）' if total_b else 'PASS')}")
    return 1 if failed else 0


def report(changed, guards, rules, strict=False):
    a_hits, b_hits, a_ok = judge(changed, guards, rules)
    scanned = sum(1 for g in guards.values() if g["scans"])
    print("== LESSONS × 守卫：改动面是否踩到已登记规则 ==")
    print(f"守卫 {len(guards)} 个（{scanned} 个硬编码扫描路径，参与 A 档）"
          f" / 规则 {len(rules)} 条 / 本次改动 {len(changed)} 个文件")
    if a_ok:
        print(f"  [OK]   {a_ok} 条规则的守卫已被本次改动一并更新")
    for lid, title, why in a_hits:
        print(f"  [FAIL] {lid} {title}")
        print(f"         {why}")
    if not a_hits:
        print("  [OK]   A 档：没有「改了守卫面却没动守卫」的情况")
    for lid, title, f in b_hits:
        print(f"  [HINT] {lid} {title} —— 本次改了证据段点名的 {f}，请对照该条正例/反例自查")
    if not b_hits:
        print("  [OK]   B 档：没有命中证据段点名文件")
    failed = bool(a_hits) or (strict and bool(b_hits))
    verdict = "FAIL" if failed else ("PASS（含 B 档提醒）" if b_hits else "PASS")
    print(f"结论：{verdict}")
    return 1 if failed else 0


def self_test():
    """内联样例自证：①踩扫描面不改守卫=红 ②改了守卫=绿 ③没踩面=绿 ④B 档命中=提醒不红。"""
    import tempfile

    FILE_X = "src/main/kotlin/cn/song/mybatisplus/visualizer/ui/format/X.kt"
    guards = {
        "AlphaGuardTest": {"file": "a/AlphaGuardTest.kt", "scans": {"src/main/kotlin"}},
        "BetaGuardTest": {"file": "a/BetaGuardTest.kt", "scans": set()},   # 无扫描面 -> 不参与 A
        # 守具体文件的守卫：A 档唯一采信的形态
        "GammaGuardTest": {"file": "a/GammaGuardTest.kt", "scans": {FILE_X}},
        # 守目录面的守卫：A 档不收，只可能出现在 B 档
        "DeltaGuardTest": {"file": "a/DeltaGuardTest.kt",
                           "scans": {"src/main/resources/META-INF"}},
    }
    rules = {
        "L1": {"title": "改 kotlin 面必须跑 Alpha",
               "executors": ["AlphaGuardTest"], "evidenceFiles": set()},
        "L2": {"title": "plugins.xml 必须同源",
               "executors": [], "evidenceFiles": {"update/plugins.xml"}},
        "L3": {"title": "改 X.kt 必须跑 Gamma",
               "executors": ["GammaGuardTest"], "evidenceFiles": set()},
        "L4": {"title": "守 META-INF 目录面的 Delta（不该硬红）",
               "executors": ["DeltaGuardTest"], "evidenceFiles": set()},
    }

    # ① 改了 Gamma 逐字点名的文件、没动 Gamma -> A 档红
    a, b, ok = judge([FILE_X], guards, rules)
    assert len(a) == 1 and a[0][0] == "L3", a
    assert not b, b
    print("  ① 改了守卫逐字点名的文件未动守卫 -> 1 条 A 档红")

    # ② 同一改动，但守卫自己也被改了 -> 绿（说明「跟着更新了」）
    a2, _, ok2 = judge([FILE_X,
                        "src/test/kotlin/cn/song/mybatisplus/visualizer/convention/GammaGuardTest.kt"],
                       guards, rules)
    assert not a2, a2
    assert ok2 == 1, ok2
    print("  ② 守卫被一并更新 -> A 档绿，计数 +1")

    # ③ 改动的文件不在任何面 -> 绿
    a3, b3, _ = judge(["docs/README.md"], guards, rules)
    assert not a3 and not b3, (a3, b3)
    print("  ③ 改动不在任何面 -> 静默")

    # ③b 关键防误报：改测试文件不该被「扫 src/test 的元守卫」连坐
    a3b, _, _ = judge(["src/test/kotlin/some/OtherTest.kt"], guards, rules)
    assert not a3b, a3b
    print("  ③b 改测试文件不被元守卫误伤（src/test 面不参与 A 档）")

    # ③c 超宽面（src/main/kotlin 整根）不参与，改任意一文件不该被 Alpha 连坐
    a3c, _, _ = judge(["src/main/kotlin/Other.kt"], guards, rules)
    assert not a3c, a3c
    print("  ③c 超宽面（src/main/kotlin 整根）不参与 A 档（否则恒真）")

    # ③d 关键防误报：守「目录面」的守卫不硬红（L7/plugin.xml 那条假红的形态）
    a3d, _, _ = judge(["src/main/resources/META-INF/plugin.xml"], guards, rules)
    assert not a3d, a3d
    print("  ③d 守目录面的守卫不硬红（改为注册 action 不等于要动 catch(Throwable) 守卫）")

    # ④ 命中证据段点名文件 -> B 档提醒，默认不影响退出码、--strict 才红
    a4, b4, _ = judge(["update/plugins.xml"], guards, rules)
    assert not a4 and len(b4) == 1 and b4[0][0] == "L2", (a4, b4)
    print("  ④ 命中证据文件 -> B 档提醒（不阻断）")

    # 退出码双向成立：红场景 1、绿场景 0
    assert report([FILE_X], guards, rules) == 1, "A 档命中必须退出 1"
    assert report(["docs/README.md"], guards, rules) == 0, "无命中必须退出 0"
    assert report(["update/plugins.xml"], guards, rules) == 0, "B 档默认不影响退出码"
    assert report(["update/plugins.xml"], guards, rules, strict=True) == 1, "--strict 下 B 档必须红"
    print("  退出码：A 红/绿、B 默认 0、--strict 下 B 红，四向成立")

    # surface_of 的直接读数：三类应被剔除，窄面应保留
    assert surface_of({"src/test/kotlin"}) == set(), "src/test 面必须剔除"
    assert surface_of({"src/main/kotlin"}) == set(), "超宽面必须剔除"
    assert surface_of({"src/main"}) == set(), "仓库根面必须剔除"
    assert surface_of({"src/main/kotlin/Synthetic.kt"}) == set(), "合成夹具必须剔除"
    assert surface_of({"src/main/kotlin/Fake.kt"}) == set(), "合成夹具必须剔除"
    assert surface_of({"src/main/kotlin/log/$name"}) == set(), "插值模板必须剔除"
    DIR_SURF = "src/main/kotlin/cn/song/mybatisplus/visualizer/ui/format"
    assert surface_of({DIR_SURF}) == {DIR_SURF}, "窄目录面必须保留（供 B 档参考）"
    assert hard_surface({DIR_SURF}) == set(), "目录面不进 A 档（只收具体文件）"
    assert hard_surface({FILE_X}) == {FILE_X}, "具体文件进 A 档"
    assert surface_of({"src/main/kotlin/cn/song/mybatisplus/visualizer/log/A.kt"}) == \
        {"src/main/kotlin/cn/song/mybatisplus/visualizer/log/A.kt"}, "具体文件窄面必须保留"
    print("  surface_of：src/test、超宽面、合成夹具($name/Fake/Synthetic)剔除；窄面与具体文件保留")

    # 账本解析：人评审/仅记性不算机器执行者（否则 A 档会拿人的判断当机器面）
    with tempfile.TemporaryDirectory() as tmp:
        os.makedirs(os.path.join(tmp, "docs"))
        open(os.path.join(tmp, LEDGER), "w", encoding="utf-8").write(
            "# L\n\n### L9 测试规则\n\n"
            "**执行者**：仅记性（待补）\n**证据**：`src/main/kotlin/Foo.kt`\n"
            "**Seen 1× (2026-12-30)**\n")
        r = load_rules(tmp)
        assert r is not None and r["L9"]["executors"] == [], r
        assert "src/main/kotlin/Foo.kt" in r["L9"]["evidenceFiles"], r
        print("  账本解析：仅记性不入机器执行者，证据文件正常提取")
    print("自证全部通过")


def main(argv):
    if "--self-test" in argv:
        self_test()
        return 0
    base, head, strict, per_commit = "HEAD~1", "HEAD", False, False
    for i, a in enumerate(argv):
        if a == "--base" and i + 1 < len(argv):
            base = argv[i + 1]
        elif a == "--head" and i + 1 < len(argv):
            head = argv[i + 1]
        elif a == "--strict":
            strict = True
        elif a == "--per-commit":
            per_commit = True
    root = os.getcwd()
    if not os.path.isfile(os.path.join(root, LEDGER)):
        print(f"找不到账本：{LEDGER}（请在仓库根目录运行）", file=sys.stderr)
        return 2
    guards = load_guards(root)
    rules = load_rules(root)
    if not rules:
        print(f"账本里没有解析出任何 L 条目：{LEDGER}", file=sys.stderr)
        return 2
    if per_commit:
        return report_range(base, head, guards, rules, strict)
    changed = changed_files(base, head)
    if changed is None:
        print(f"git 比对失败：{base}..{head}（区间不存在或不在 git 仓库里？）", file=sys.stderr)
        return 2
    return report(changed, guards, rules, strict)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
