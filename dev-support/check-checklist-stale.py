#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""沙盒验证清单过期自检（只读，零依赖）：覆盖文件在 sync-commit 之后有没有新改动。

判据源自 `docs/规范/测试沙盒验证清单.md` §覆盖声明与过期判据：块的 `覆盖文件` 在 `sync-commit`
之后又被提交过 ⇒ 该块可能过期。过时的通过最危险——三个月前的一次绿与今天没验过是同一件事。

逐块四类：`PASS` 未过期 / `STALE` 有新提交（给次数与示例）/ `UNKNOWN` sync-commit 是 `未确认…` 或
占位文本（占位不当哈希跑 git）/ `NO-FIELD` 缺字段。切块口径见 `_blocks`。
用法：`python -I dev-support/check-checklist-stale.py [--file PATH] [--strict] [--json] [--self-test]`
默认 warn 级、退出码恒 0；`--strict` 有 STALE 才退 1；硬错误（非 git 仓 / 清单不存在）退 2。
全只读不写任何文件（`--self-test` 只在系统临时目录建 fixture，结束即删）。
"""
import argparse, json, os, re, shutil, subprocess, sys, tempfile  # noqa: E401 —— 行数预算优先

sys.stdout.reconfigure(encoding="utf-8", errors="replace")  # Windows 控制台默认 GBK，中文会乱码

DEFAULT_FILE = "docs/规范/测试沙盒验证清单.md"
HEADING_RE = re.compile(r"^(#{2,6})\s+(\S.*)$")
COVER_RE = re.compile(r"^(?:[-*]\s*)?(?:\*\*覆盖文件\*\*|覆盖文件)\s*[：:]\s*(.+)$")
SYNC_RE = re.compile(r"^(?:[-*]\s*)?(?:\*\*sync-commit\*\*|sync-commit)\s*[：:]\s*(.+)$")
TICK_RE = re.compile(r"`([^`\n]+)`")
HASH_RE = re.compile(r"(?<![0-9a-fA-F])([0-9a-fA-F]{7,40})(?![0-9a-fA-F])")
CHECKBOX_RE = re.compile(r"^\s*[-*]\s*\[[ xX]\]")
PLACEHOLDER_HINTS = ("未确认", "待回填", "待补", "本次复核", "占位", "待定", "tbd", "todo")


def _decode(raw):
    """字节→文本：先 utf-8 硬解，失败退 GBK + replace（中文 Windows 默认 GBK，硬解会乱码）。"""
    try:
        return raw.decode("utf-8")
    except UnicodeDecodeError:
        return raw.decode("gbk", errors="replace")

def _git(root, *args):
    """跑一条只读 git 命令，返回 (是否成功, stdout, stderr)：capture_output + 容错解码。"""
    proc = subprocess.run(["git"] + list(args), cwd=root, capture_output=True)
    return proc.returncode == 0, _decode(proc.stdout), _decode(proc.stderr)

def _paths(cover_raw):
    """从覆盖文件取值里取路径：优先反引号片段，无则按顿号切；只留像路径的，统一正斜杠。"""
    spans = TICK_RE.findall(cover_raw) or re.split(r"[、,，]", cover_raw)
    paths = [span.strip().replace("\\", "/") for span in spans]
    return [p for i, p in enumerate(paths) if p and ("/" in p or "." in p) and p not in paths[:i]]

def _sync_hash(sync_raw):
    """取 7~40 位 hex 哈希；占位文本与「未确认」一律不给哈希。返回 (哈希或 None, 原因)。"""
    if not sync_raw:
        return None, "缺 sync-commit 字段"
    value, low = (TICK_RE.findall(sync_raw) or [sync_raw])[0].strip(), sync_raw.lower()
    if "未确认" in low:
        return None, "未确认，待重登哈希"
    if any(hint in low for hint in PLACEHOLDER_HINTS):
        return None, "占位文本，待回填，未跑 git"
    found = HASH_RE.search(value)
    return (found.group(1), None) if found else (None, "没有可用哈希，待回填")

def _blocks(text):
    """按标题（2~6 级）切块，返回 [{name, cover, sync, paths}]，只留带字段或验收条目的段。

    说明段（覆盖声明）与纯容器段（`## headless 单测不可验判据`，字段在它的子块里）自动
    跳过，这不是静默漏报。字段只认 `**覆盖文件**：` 与 `覆盖文件：`；说明区里的
    `- **`覆盖文件`**：` 是**定义**不是取值，故意不认。
    """
    lines = text.split("\n")
    heads = [(i, m.group(2).strip()) for i, row in enumerate(lines)
             for m in [HEADING_RE.match(row)] if m]
    out = []
    for k, (start, name) in enumerate(heads):
        body = lines[start + 1:heads[k + 1][0] if k + 1 < len(heads) else len(lines)]
        cover = next((m.group(1).strip() for row in body for m in [COVER_RE.match(row)] if m), None)
        sync = next((m.group(1).strip() for row in body for m in [SYNC_RE.match(row)] if m), None)
        if cover or sync or any(CHECKBOX_RE.match(row) for row in body):
            out.append({"name": name, "cover": cover, "sync": sync,
                        "paths": _paths(cover) if cover else []})
    return out

def _stale(root, sync, paths):
    """核心判定：覆盖文件在 sync..HEAD 内被改几次。返回 (次数, 示例提交, 错误原因)。"""
    span = [sync + "..HEAD", "--"] + paths
    ok, _, _ = _git(root, "rev-parse", "--verify", "--quiet", sync + "^{commit}")
    if not ok:
        return None, None, "提交在仓库里不存在或不可解析"
    ok, out, err = _git(root, "rev-list", "--count", *span)
    if not ok or not out.strip().isdigit():
        return None, None, (err.strip() or "无法解析 rev-list 输出").splitlines()[0]
    count = int(out.strip())
    if count <= 0:
        return 0, None, None
    ok, newest, _ = _git(root, "rev-list", "-1", *span)
    if not (ok and newest.strip()):
        return count, None, None
    got, subject, _ = _git(root, "log", "-1", "--format=%h %s", newest.strip())
    return count, ((subject.strip() if got else "") or newest.strip()[:9]), None

def analyse(checklist_path, root):
    """读清单并逐块判定，返回结果字典列表（全程只读，不改仓库）。"""
    with open(checklist_path, "rb") as handle:
        text = _decode(handle.read())
    results = []
    for block in _blocks(text):
        sync, reason = _sync_hash(block["sync"])
        missing = [] if block["paths"] else [
            "覆盖文件" if block["cover"] is None else "覆盖文件（取不出路径）"]
        missing += [] if block["sync"] else ["sync-commit"]
        item = {"block": block["name"], "status": "PASS", "sync_commit": block["sync"], "sync": sync,
                "count": 0, "example": None, "reason": reason, "paths": block["paths"]}
        if missing:
            item["status"], item["reason"] = "NO-FIELD", "缺 " + " / ".join(missing)
        elif sync is None:
            item["status"] = "UNKNOWN"
        else:
            count, example, err = _stale(root, sync, block["paths"])
            item.update(status="UNKNOWN" if count is None else ("STALE" if count else "PASS"),
                        reason=None if count is not None else err,
                        count=count or 0, example=example)
        results.append(item)
    return results

def _line(item):
    """把一条结果渲染成中文单行输出（四类口径见模块 docstring）。"""
    name, status, sync = item["block"], item["status"], item["sync"]
    if status == "STALE":
        return "STALE %s 自 %s 起被改 %d 次（例：%s）" % (
            name, sync, item["count"], item["example"] or "（未取到标题）")
    if status == "PASS":
        return "PASS %s 未过期（%s 之后覆盖文件无新提交）" % (name, sync)
    if status == "UNKNOWN":
        return "UNKNOWN %s %s（%s）" % (name, item["sync_commit"], item["reason"])
    return "NO-FIELD %s %s" % (name, item["reason"])

def _exit_code(results, strict):
    """退出码契约：默认恒 0；--strict 下有 STALE 才退 1。"""
    return 1 if (strict and any(r["status"] == "STALE" for r in results)) else 0

def _self_test():
    """在系统临时目录造最小 git 仓 + 3 块样例清单，断言三类恰好各 1 且 strict 语义正确。"""
    sample = "".join("## %s\n%s\n**sync-commit**：%s\n" % row for row in (
        ("无改动块（PASS）", "**覆盖文件**：`stable.txt`", "`BASE`"),
        ("有改动块（STALE）", "**覆盖文件**：`changed.txt`", "`BASE`"),
        ("占位块（UNKNOWN）", "覆盖文件：`stable.txt`", "本次复核批（提交后回填）")))
    tmp = tempfile.mkdtemp(prefix="checklist-stale-selftest-")
    write = lambda name, body: open(os.path.join(tmp, name), "w", encoding="utf-8").write(body)
    git = lambda *a: subprocess.run(["git", "-C", tmp, "-c", "user.name=t", "-c", "user.email=t@t"]
                                    + list(a), capture_output=True)  # noqa: E731 —— fixture 临时 git
    try:
        git("init", "-q")
        write("stable.txt", "不动\n")
        write("changed.txt", "第一版\n")
        git("add", "-A")
        git("commit", "-qm", "初始提交")
        base = _decode(git("rev-parse", "HEAD").stdout).strip()[:9]
        write("changed.txt", "第二版\n")
        git("commit", "-qam", "改动覆盖文件")
        write("checklist.md", sample.replace("BASE", base))
        results = analyse(os.path.join(tmp, "checklist.md"), tmp)
        ok = (sorted(r["status"] for r in results) == ["PASS", "STALE", "UNKNOWN"]
              and [_exit_code(results, False), _exit_code(results, True)] == [0, 1])
        print("SELF-TEST OK：PASS 1 / STALE 1 / UNKNOWN 1，warn=0 strict=1" if ok else
              "SELF-TEST FAILED：" + json.dumps([_line(r) for r in results], ensure_ascii=False))
        return 0 if ok else 1
    except Exception as exc:  # noqa: BLE001 —— 自证失败要给出原因而不是栈
        print("SELF-TEST FAILED：%s: %s" % (type(exc).__name__, exc))
        return 1
    finally:
        shutil.rmtree(tmp, ignore_errors=True)

def main(argv=None):
    """CLI 入口：解析参数、定位仓库根、逐块判定并按契约给退出码。"""
    parser = argparse.ArgumentParser(description="沙盒验证清单过期自检（warn 级、只读）。")
    parser.add_argument("--file", default=DEFAULT_FILE, help="清单路径，默认 %s" % DEFAULT_FILE)
    parser.add_argument("--strict", action="store_true", help="有 STALE 时退出码 1（默认恒 0）")
    parser.add_argument("--json", action="store_true", help="输出机器可读 JSON 数组")
    parser.add_argument("--self-test", action="store_true", help="跑内联自证，不读真实清单")
    args = parser.parse_args(argv)
    if args.self_test:
        return _self_test()
    ok, out, err = _git(os.getcwd(), "rev-parse", "--show-toplevel")  # 仓库根：不硬编码盘符
    root = out.strip().replace("\\", "/") if ok and out.strip() else None
    if not (root and os.path.isfile(args.file)):
        print("不可用：清单 %s；仓库根 %s" % (args.file, root or err.strip()), file=sys.stderr)
        return 2
    results = analyse(args.file, root)
    if args.json:
        print(json.dumps(results, ensure_ascii=False, indent=2))
        return _exit_code(results, args.strict)
    print("清单：%s\n仓库：%s" % (args.file.replace("\\", "/"), root))
    for item in results:
        print(_line(item))
    tally = {s: sum(1 for r in results if r["status"] == s) for s in ("STALE", "PASS", "UNKNOWN", "NO-FIELD")}
    print("汇总：共 %d 块 —— %s" % (len(results), " / ".join("%s %d" % kv for kv in tally.items())))
    if tally["STALE"]:
        print("提示：STALE 需重看原文、确认仍描述当前代码后重登 sync-commit（warn 级，不门禁）")
    return _exit_code(results, args.strict)


if __name__ == "__main__":
    sys.exit(main())
