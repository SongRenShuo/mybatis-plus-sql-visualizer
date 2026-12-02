#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""L19 判据（只读，除临时目录外不落盘）：夹具钉定值必须对**远端 head** 可达。

规则出处：`docs/LESSONS.md` L19。事故在档：`c2358cb6` 把 `dev-support/test-demo/demo-revision.txt`
改成 `fcb1faf`，而那只是本地 demo 克隆里的合并提交（两侧远端都没有它）——push-test run 42351712089
的 7 条测试腿全红在「准备测试 demo」步（`error: pathspec 'fcb1faf' did not match any file(s)
known to git`），一条断言都没跑到；此后 gate run 42352333430 复现同一红。

判据（照 L19 正例的两条只读命令）：① `git ls-remote <远端> refs/heads/master` 取远端 head；
② `git merge-base --is-ancestor <钉值> <远端 head>` 判可达。出口三态：PASS / FAIL（钉值远端不可见，
或不是 head 的祖先）/ `SKIP（远端不可达）`——远端不可达时**必须**打这一行并以 0 退出，不许假装
PASS（网络失败、超时、无输出、裸仓克隆失败都归这一态并点明是哪一步）。

**第三条判据（2026-12-01 补，事故在档）**：可达**不等于**够新。`verifyDemoFixture`
（`buildSrc/src/main/kotlin/mpv-testing.gradle.kts` 的 `val required = listOf(…)`）硬依赖若干 demo
源码/目录；钉值若停在引入这些文件之前的提交，CI 会在「准备测试 demo」步之后的 `:verifyDemoFixture`
上红，而本判据此前照样 PASS。故再加一条：用 `git ls-tree -r --name-only <钉值>` 拉出钉值下的全部
路径，逐条核对 `required` 列表（目录按前缀匹配）——缺一个即 FAIL 并列出缺项。`required` 列表读不到
（文件缺失/结构变了）时打 `SKIP（required 列表读不到）`，不假装 PASS。

事实源与临时面：钉值读 `dev-support/test-demo/demo-revision.txt`，远端 URL 读 `setup-test-env.sh`
的 `DEMO_REPO_URL=`（CI 走的正是这条）；祖先判定用 `--demo-repo` 指的本地克隆，否则把远端裸克隆进
`tempfile.mkdtemp()`（只写临时目录、用完即删）。用法：`python -I
dev-support/check-lesson-demo-pin.py [--self-test] [--remote URL] [--pin SHA] [--demo-repo PATH]`；
退出码：0 = PASS 或 SKIP（远端不可达）/ 1 = 钉值远端不可达 / 2 = 缺钉值文件或 git 不可用。
"""
import os, re, shutil, subprocess, sys, tempfile  # noqa: E401 —— 与 check-lessons-*.py 同一写法

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
sys.stderr.reconfigure(encoding="utf-8", errors="replace")

PIN_FILE = os.path.join("dev-support", "test-demo", "demo-revision.txt")
SETUP_SH = os.path.join("dev-support", "test-demo", "setup-test-env.sh")
GRADLE_PLUGIN = os.path.join("buildSrc", "src", "main", "kotlin", "mpv-testing.gradle.kts")
SHORT = re.compile(r"^[0-9a-fA-F]{7,40}$")
MISSING_OBJ = ("Not a valid object", "Not a valid commit", "unknown revision", "bad object", "not our ref")
VERDICT = {"PASS": (0, "PASS —— CI 能 checkout 到这个钉定值"),
           "SKIP": (0, "SKIP（远端不可达）—— 本判据本轮无读数，不算通过也不算违规"),
           "FAIL": (1, "FAIL —— 钉定值不可达 / 或钉值缺必需夹具：前者 CI 一条断言都跑不到，"
                        "后者五片全红在 :verifyDemoFixture（2026-12-01 事故）")}


def run(args, timeout=60, cwd=None):
    """跑一条只读 git 命令 → (退出码, stdout, stderr)；超时按失败处理（不抛栈）。"""
    try:
        p = subprocess.run(args, cwd=cwd, timeout=timeout, capture_output=True, text=True,
                           encoding="utf-8", errors="replace")
        return p.returncode, (p.stdout or "").strip(), (p.stderr or "").strip()
    except (subprocess.TimeoutExpired, OSError) as exc:
        return 124, "", str(exc)


def remote_url(root, override):
    """远端 URL：--remote 覆盖 > setup-test-env.sh 的 DEMO_REPO_URL > None。"""
    if override:
        return override
    path = os.path.join(root, SETUP_SH)
    if not os.path.isfile(path):
        return None
    with open(path, encoding="utf-8", errors="replace") as fh:
        m = re.search(r'DEMO_REPO_URL\s*=\s*["\']([^"\']+)["\']', fh.read())
    return m.group(1) if m else None


def required_paths(root):
    """从 mpv-testing 插件里读 `val required = listOf(…)` 的路径清单；读不到 → None。"""
    path = os.path.join(root, GRADLE_PLUGIN)
    if not os.path.isfile(path):
        return None
    with open(path, encoding="utf-8", errors="replace") as fh:
        text = fh.read()
    m = re.search(r"val\s+required\s*=\s*listOf\s*\(", text)
    if not m:
        return None
    depth, buf, i = 1, [], m.end()
    while i < len(text) and depth:  # 配平括号取整段 listOf(...)
        ch = text[i]
        depth += 1 if ch == "(" else (-1 if ch == ")" else 0)
        buf.append(ch)
        i += 1
    body = re.sub(r"//[^\n]*", "", "".join(buf))  # 去行注释，避免把注释里的路径当真
    paths = re.findall(r'"([^"]+)"', body)
    return paths or None


def missing_at(store, pin, paths, timeout=60):
    """钉值下缺哪些 required 路径（目录按前缀匹配）；返回缺失清单，全在则空列表。"""
    rc, out, _ = run(["git", "-C", store, "ls-tree", "-r", "--name-only", pin], timeout=timeout)
    if rc != 0:
        return list(paths)  # 取不到树 → 全部按缺失处理（保守，不假装通过）
    files = set(out.splitlines())
    missing = []
    for rel in paths:
        if rel in files:
            continue
        prefix = rel.rstrip("/") + "/"
        if any(f.startswith(prefix) for f in files):
            continue
        missing.append(rel)
    return missing


def judge(url, pin, demo_repo=None, timeout=90, required=None):
    """判钉值对远端 head 可达 + 钉值含必需夹具 → (状态, 读数)；状态 ∈ PASS / FAIL / SKIP。"""
    rc, out, err = run(["git", "ls-remote", "--heads", url, "master"], timeout=timeout)
    if rc != 0 or not out:
        return "SKIP", f"远端不可达（ls-remote 退出 {rc}：{(err or '无输出')[:120]}）"
    head, created, store = out.split()[0], None, demo_repo
    if not store:  # 无本地克隆时把远端裸克隆进临时目录（partial 失败退回普通克隆）
        created = tempfile.mkdtemp(prefix="l19-demo-")
        store = os.path.join(created, "repo.git")
        for extra in (["--filter=blob:none"], []):
            rc, _, err = run(["git", "clone", "--bare", "--quiet"] + extra + [url, store],
                             timeout=timeout)
            if rc == 0:
                break
        if rc != 0:
            shutil.rmtree(created, ignore_errors=True)
            return "SKIP", f"远端不可达（裸克隆退出 {rc}：{err[:120]}）"
    try:
        rc, _, err = run(["git", "-C", store, "merge-base", "--is-ancestor", pin, head], timeout=30)
        if rc == 0:
            if required:
                miss = missing_at(store, pin, required)
                if miss:
                    return "FAIL", (f"钉值 {pin[:9]} 对远端 head {head[:9]} 可达，但缺 "
                                    f"verifyDemoFixture 必需夹具 {len(miss)} 项："
                                    + "；".join(miss[:3]) + ("…" if len(miss) > 3 else ""))
            return "PASS", f"钉值 {pin[:9]} 对远端 head {head[:9]} 可达"
        if any(k in err for k in MISSING_OBJ):
            return "FAIL", f"钉值 {pin[:9]} 在远端不可见（只存在于本地克隆/未推送的合并提交）"
        return "FAIL", f"钉值 {pin[:9]} 不是远端 head {head[:9]} 的祖先（exit {rc}）"
    finally:
        if created:
            shutil.rmtree(created, ignore_errors=True)


def report(root, remote=None, pin=None, demo_repo=None):
    """读钉值与远端 → 打印读数并返回退出码。"""
    print("== L19 判据：夹具钉定值必须对远端 head 可达 ==")
    path = os.path.join(root, PIN_FILE)
    pin = pin or (open(path, encoding="utf-8", errors="replace").read().strip()
                  if os.path.isfile(path) else "")
    if not SHORT.match(pin):
        print(f"找不到合法钉值（{PIN_FILE}）—— 请在仓库根目录运行", file=sys.stderr)
        return 2
    url = remote_url(root, remote)
    if not url:
        print("结论：[SKIP] 没读到 demo 远端 URL（setup-test-env.sh 无 DEMO_REPO_URL，可 --remote）")
        return 0
    req = required_paths(root)
    print(f"钉值 {pin} / demo 远端 {url}")
    if req is None:
        print("  [SKIP] required 列表读不到（mpv-testing 插件里找不到 val required = listOf(…)）"
              "—— 只验了可达性，没验夹具齐不齐")
        state, msg = judge(url, pin, demo_repo)
    else:
        print(f"  必需夹具 {len(req)} 项（读自 {GRADLE_PLUGIN}）")
        state, msg = judge(url, pin, demo_repo, required=req)
    print(f"  [{state}] {msg}\n结论：{VERDICT[state][1]}")
    return VERDICT[state][0]


def self_test():
    """内联样例自证（全走 file:// 本地仓，不依赖网络）：PASS / FAIL / SKIP 三态各一次。"""
    with tempfile.TemporaryDirectory() as tmp:
        work, bare = os.path.join(tmp, "work"), os.path.join(tmp, "remote.git")

        def sh(*args):
            """跑一条 git 命令并断言成功（自证期间失败即抛栈）。"""
            rc, out, err = run(["git", "-c", "user.name=t", "-c", "user.email=t@t", *args],
                               cwd=work)
            assert rc == 0, (args, rc, out, err)
            return out

        def commit(name, msg):
            """造一笔提交（写文件 + add + commit），返回提交哈希。"""
            with open(os.path.join(work, name), "w", encoding="utf-8") as fh:
                fh.write(name + "\n")
            sh("add", ".")
            sh("commit", "--quiet", "-m", msg)
            return sh("rev-parse", "HEAD")

        os.makedirs(work)
        sh("init", "--quiet", "-b", "master")
        first = commit("a.txt", "A")
        run(["git", "clone", "--bare", "--quiet", work, bare], cwd=work)  # 充当「远端」
        url = "file:///" + bare.replace("\\", "/")

        assert judge(url, first)[0] == "PASS", "钉值就是远端 head 必须 PASS"     # 正例
        # 第三条判据：可达但缺必需夹具 → 恰红（2026-12-01 事故的形态）
        assert judge(url, first, required=["a.txt"])[0] == "PASS", "钉值里有该文件应 PASS"
        state, msg = judge(url, first, required=["a.txt", "later/b.txt"])
        assert state == "FAIL", (state, msg)
        print(f"  缺必需夹具 FAIL：{msg}")
        second = commit("b.txt", "B（未推送，模拟本地合入）")
        state, msg = judge(url, second)
        assert state == "FAIL", (state, msg)                                   # 恰红一条
        print(f"  正例 PASS / 反例（未推送提交）FAIL：{msg}")
        state, msg = judge("file:///" + os.path.join(tmp, "no-such.git").replace("\\", "/"), first)
        assert state == "SKIP", (state, msg)                                   # 远端不可达 SKIP
        print(f"  远端不可达 {msg[:30]}… -> SKIP（按 0 退出）")

        root = os.path.join(tmp, "root")
        os.makedirs(os.path.join(root, os.path.dirname(PIN_FILE)))
        with open(os.path.join(root, SETUP_SH), "w", encoding="utf-8") as fh:
            fh.write(f'DEMO_REPO_URL="{url}"\n')
        for value, want in ((second, 1), (first, 0)):
            with open(os.path.join(root, PIN_FILE), "w", encoding="utf-8") as fh:
                fh.write(value + "\n")
            assert report(root) == want, f"钉值 {value[:9]} 应退出 {want}"
        assert report(os.path.join(tmp, "nope")) == 2, "缺钉值文件必须退出 2"
        print("  退出码：违规 1 / 合规 0 / 缺文件 2，三向成立 -> PASS")
    print("自证全部通过")


def main(argv):
    """入口：--self-test 走自证；否则按覆盖参数扫当前仓库。"""
    if "--self-test" in argv:
        self_test()
        return 0

    def opt(name):
        """取 `--name VALUE` 的值，未给则 None。"""
        return argv[argv.index(name) + 1] if name in argv else None

    if run(["git", "--version"])[0] != 0:
        print("git 不可用（PATH 里找不到）", file=sys.stderr)
        return 2
    return report(opt("--root") or os.getcwd(), opt("--remote"), opt("--pin"), opt("--demo-repo"))


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
