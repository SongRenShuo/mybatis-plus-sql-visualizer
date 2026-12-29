# -*- coding: utf-8 -*-
"""Marketplace 下载量计数复核探针（T-MarketplaceDownloadProbe）。

背景（2026-12-19 手工实验，结论见 2026-12-24 复核）：
JetBrains Marketplace 的 `downloads` 计数**不是实时**的——它隔天/隔批入账；用 IDE 自带更新同款的
下载 URL（`/files/<plugin>/<updateId>/<zip>?updateId=..&pluginId=..&family=INTELLIJ&uuid=..&updatedFrom=..&code=IU&build=..`
——即 `/pluginManager?id=..` 的 301 落点）完整下载一次，会在后续批次里 +1；被中断的半截下载大概率不计。
2026-12-19 用 8 个版本 × 3 次（带随机间隔）验证：12-24 回读时各版本增量 ≥ 完整下载数，
其中 12.12/12.10/12.9/12.3 四个版本恰好等于完整下载数（半截那次没算）。

本脚本把那次手工实验固化为可复用工具：**版本号可传**，每版本下载 N 次（带随机间隔），
记录基线，之后轮询 API 对账增量。

用法（在仓库根目录跑；需要 curl 在 PATH 里）：
    # 对指定版本各下载 3 次（带间隔），跑完轮询 10 小时
    python dev-support/marketplace-download-probe.py --versions 2026.12.18,2026.12.16 --rounds 3

    # 对最近 8 个版本各下载 3 次
    python dev-support/marketplace-download-probe.py --recent 8 --rounds 3

    # 只看不下载（打印解析到的 updateId / URL 形态）
    python dev-support/marketplace-download-probe.py --versions 2026.12.18 --dry-run

    # 只出对账表：读上次基线 vs 当前 API
    python dev-support/marketplace-download-probe.py --report

    # 不轮询（下载完就退出，第二天再 --report）
    python dev-support/marketplace-download-probe.py --recent 8 --no-poll

产物（默认落 build/marketplace-download-probe/，可用 --out 改）：
    baseline.json    本次基线（各版本 downloads + 总量）
    downloads.jsonl  每次下载一行：版本/updateId/http 状态/字节数/是否完整
    run.log          全程日志

退出码：0 正常；1 参数/网络错误；2 轮询到上限仍未全部入账（TIMEOUT）。
"""
import argparse
import datetime
import json
import random
import subprocess
import sys
import time
import urllib.request
import uuid as uuidlib
from pathlib import Path

UA = "IntelliJ IDEA/{build}"
API_UPDATES = "https://plugins.jetbrains.com/api/plugins/{plugin}/updates?size={size}"
API_TOTAL = "https://plugins.jetbrains.com/api/searchPlugins?search=mybatis%20sql%20visualizer&max=1"
FILE_URL = (
    "https://plugins.jetbrains.com/files/{file}?updateId={id}&pluginId={plugin}"
    "&family=INTELLIJ&uuid={uuid}&updatedFrom={older}&code={code}&build={build}"
)

DEFAULT_PLUGIN = 33633
DEFAULT_BUILD = "243.28141.41"
DEFAULT_CODE = "IU"
DEFAULT_OUT = "build/marketplace-download-probe"


def now():
    return datetime.datetime.now().strftime("%m-%d %H:%M:%S")


class Ctx:
    def __init__(self, out: Path):
        self.out = out
        out.mkdir(parents=True, exist_ok=True)

    def log(self, line: str):
        msg = "%s %s" % (now(), line)
        with open(self.out / "run.log", "a", encoding="utf-8") as f:
            f.write(msg + "\n")
        print(msg, flush=True)


def http_json(url: str, timeout=20):
    req = urllib.request.Request(url, headers={"User-Agent": "IntelliJ IDEA/243.28141.41"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.load(r)


def fetch_updates(plugin: int, size: int = 24):
    return http_json(API_UPDATES.format(plugin=plugin, size=size))


def fetch_total(plugin: int, build: str):
    # searchPlugins 的 total 是「实时」口径（/api/plugins/33633 的 downloads 是冻结值，别用）
    req = urllib.request.Request(
        API_TOTAL, headers={"User-Agent": UA.format(build=build)}
    )
    with urllib.request.urlopen(req, timeout=20) as r:
        d = json.load(r)
    plugins = d.get("plugins") or []
    return plugins[0].get("downloads") if plugins else None


def rand_uuid():
    # 形如 2026-07-02_686ffddf-52db-4af7-b259-14e6b82010ae（IDE 的安装日期 + 随机 uuid）
    d = datetime.date(2026, random.randint(1, 12), random.randint(1, 28))
    return "%s_%s" % (d.strftime("%Y-%m-%d"), uuidlib.uuid4())


def parse_content_length(headers_text: str):
    """从 curl -D 的响应头里取最后一个 Content-Length（多个 301 块时取最终 200 的）。"""
    cl = None
    for line in headers_text.splitlines():
        if line.lower().startswith("content-length:"):
            try:
                cl = int(line.split(":", 1)[1].strip())
            except ValueError:
                pass
    return cl


def download_one(upd, older, plugin, build, code, out: Path, timeout: int):
    """用 curl 下载一次（python urllib 直连该 CDN 实测偶发 RemoteDisconnected，curl 稳定）。

    返回 dict：http / bytes / contentLength / complete / secs
    """
    url = FILE_URL.format(
        file=upd["file"], id=upd["id"], plugin=plugin, uuid=rand_uuid(),
        older=older, code=code, build=build,
    )
    hdr = out / "last.headers"
    body = out / "last.bin"
    t0 = time.time()
    r = subprocess.run(
        ["curl", "-sS", "-L", "--max-time", str(timeout), "--connect-timeout", "10",
         "-A", UA.format(build=build), "-o", str(body), "-D", str(hdr),
         "-w", "%{http_code} %{size_download}", url],
        capture_output=True, text=True,
    )
    parts = (r.stdout or "").strip().split()
    http = parts[0] if parts else "?"
    nbytes = int(parts[1]) if len(parts) > 1 and parts[1].isdigit() else -1
    cl = parse_content_length(hdr.read_text(encoding="utf-8", errors="replace")) if hdr.exists() else None
    return {
        "http": http,
        "bytes": nbytes,
        "contentLength": cl,
        "complete": bool(cl is not None and nbytes == cl),
        "secs": round(time.time() - t0, 1),
        "err": (r.stderr or "").strip()[:160],
    }


def pick_targets(updates, args):
    """按 --versions / --recent 选出目标版本（保持 API 的新→旧顺序）。"""
    by_ver = {u["version"]: u for u in updates}
    if args.versions:
        wanted = [v.strip() for v in ",".join(args.versions).split(",") if v.strip()]
        missing = [v for v in wanted if v not in by_ver]
        if missing:
            print("错误：这些版本在 Marketplace 找不到：%s" % ", ".join(missing))
            print("可用版本：%s" % ", ".join(u["version"] for u in updates))
            sys.exit(1)
        return [by_ver[v] for v in wanted]
    return updates[: args.recent]


def print_report(out: Path, plugin: int, build: str):
    base_file = out / "baseline.json"
    if not base_file.exists():
        print("没有基线文件 %s —— 先跑一次下载实验" % base_file)
        sys.exit(1)
    base = json.loads(base_file.read_text(encoding="utf-8"))
    updates = fetch_updates(plugin)
    by_id = {str(u["id"]): u for u in updates}
    total_now = fetch_total(plugin, build)

    # 统计每个版本「完整下载」次数（来自 downloads.jsonl）
    complete = {}
    dl_file = out / "downloads.jsonl"
    if dl_file.exists():
        for line in dl_file.read_text(encoding="utf-8").splitlines():
            try:
                rec = json.loads(line)
            except Exception:  # noqa: BLE001
                continue
            v = rec.get("version")
            complete.setdefault(v, [0, 0])
            complete[v][0 if rec.get("complete") else 1] += 1

    print("基线时间：%s  基线总量：%s  当前总量：%s（Δ %s）" % (
        base.get("ts"), base.get("total"), total_now,
        (total_now - base["total"]) if isinstance(total_now, int) and isinstance(base.get("total"), int) else "?"))
    print("%-14s %10s %10s %8s %10s" % ("版本", "基线", "当前", "Δ", "完整/半截"))
    for vid, info in base.get("versions", {}).items():
        u = by_id.get(vid)
        cur = u.get("downloads") if u else None
        b = info.get("downloads")
        delta = (cur - b) if isinstance(cur, int) and isinstance(b, int) else None
        c = complete.get(info.get("version"), [0, 0])
        print("%-14s %10s %10s %8s %6d/%-4d" % (
            info.get("version"), b, cur, ("+%d" % delta) if isinstance(delta, int) else "?", c[0], c[1]))


def run(args):
    out = Path(args.out).resolve()
    ctx = Ctx(out)
    plugin, build, code = args.plugin, args.build, args.code
    updates = fetch_updates(plugin)
    if not updates:
        ctx.log("ERROR: Marketplace updates 列表为空")
        return 1
    targets = pick_targets(updates, args)
    order = [u["version"] for u in updates]

    if args.dry_run:
        for u in targets:
            i = order.index(u["version"])
            older = order[i + 1] if i + 1 < len(order) else "2026.11.20"
            print("%s updateId=%s older=%s file=%s" % (u["version"], u["id"], older, u["file"]))
        return 0

    total_base = fetch_total(plugin, build)
    baseline = {
        "ts": datetime.datetime.now().strftime("%Y-%m-%d %H:%M:%S"),
        "plugin": plugin,
        "build": build,
        "total": total_base,
        "versions": {str(u["id"]): {"version": u["version"], "downloads": u.get("downloads")} for u in targets},
    }
    (out / "baseline.json").write_text(json.dumps(baseline, ensure_ascii=False, indent=1), encoding="utf-8")
    (out / "downloads.jsonl").write_text("", encoding="utf-8")
    ctx.log("BASELINE %s total=%s" % (json.dumps(baseline["versions"], ensure_ascii=False), total_base))

    # ---- 下载：轮 × 版本，轮内随机间隔，轮间随机间隔 ----
    for rnd in range(1, args.rounds + 1):
        for i, u in enumerate(targets):
            oi = order.index(u["version"])
            older = order[oi + 1] if oi + 1 < len(order) else "2026.11.20"
            res = download_one(u, older, plugin, build, code, out, args.timeout)
            rec = {"ts": now(), "round": rnd, "version": u["version"], "updateId": u["id"],
                   "older": older, **res}
            with open(out / "downloads.jsonl", "a", encoding="utf-8") as f:
                f.write(json.dumps(rec, ensure_ascii=False) + "\n")
            ctx.log("R%d DL %s (updateId=%s, from=%s) http=%s bytes=%s/%s complete=%s %ss %s" % (
                rnd, u["version"], u["id"], older, res["http"], res["bytes"], res["contentLength"],
                res["complete"], res["secs"], res["err"]))
            if i < len(targets) - 1:
                time.sleep(random.randint(args.gap_min, args.gap_max))
        if rnd < args.rounds:
            time.sleep(random.randint(args.round_gap_min, args.round_gap_max))

    if args.no_poll:
        ctx.log("EXPERIMENT_DONE (no-poll) —— 稍后用 --report 对账")
        return 0

    # ---- 轮询：每 poll_min 分钟看一次各版本 downloads 是否全部增长 ----
    ctx.log("EXPERIMENT_DONE; start polling (every %d min, max %d times)" % (args.poll_min, args.poll_max))
    ids = [str(u["id"]) for u in targets]
    for p in range(1, args.poll_max + 1):
        time.sleep(args.poll_min * 60)
        try:
            upd2 = fetch_updates(plugin)
            cur = {str(u["id"]): u.get("downloads") for u in upd2 if str(u["id"]) in ids}
            deltas = {}
            for vid in ids:
                b = baseline["versions"][vid]["downloads"]
                c = cur.get(vid)
                deltas[baseline["versions"][vid]["version"]] = (c - b) if isinstance(c, int) and isinstance(b, int) else None
            ctx.log("POLL %d total=%s deltas=%s" % (p, fetch_total(plugin, build), json.dumps(deltas, ensure_ascii=False)))
            if deltas and all(isinstance(d, int) and d > 0 for d in deltas.values()):
                ctx.log("ALL_VERSIONS_MOVED %s" % json.dumps(cur, ensure_ascii=False))
                print_report(out, plugin, build)
                return 0
        except Exception as e:  # noqa: BLE001
            ctx.log("POLL %d ERROR %r" % (p, e))
    ctx.log("TIMEOUT after %d polls" % args.poll_max)
    return 2


def build_parser():
    p = argparse.ArgumentParser(
        description="Marketplace 下载量计数复核探针：按版本用 IDE 同款 URL 下载 N 次（带间隔）后轮询对账。",
        formatter_class=argparse.RawDescriptionHelpFormatter,
    )
    p.add_argument("--versions", nargs="+", metavar="VER", help="目标版本号（可逗号/空格分隔），如 2026.12.18,2026.12.16")
    p.add_argument("--recent", type=int, default=8, help="未给 --versions 时取最近 N 个版本（默认 8）")
    p.add_argument("--rounds", type=int, default=3, help="每个版本下载几次（默认 3）")
    p.add_argument("--gap-min", type=int, default=25, help="相邻两次下载的最小间隔秒数（默认 25）")
    p.add_argument("--gap-max", type=int, default=45, help="相邻两次下载的最大间隔秒数（默认 45）")
    p.add_argument("--round-gap-min", type=int, default=90, help="轮间最小间隔秒数（默认 90）")
    p.add_argument("--round-gap-max", type=int, default=150, help="轮间最大间隔秒数（默认 150）")
    p.add_argument("--poll-min", type=int, default=15, help="轮询间隔分钟数（默认 15）")
    p.add_argument("--poll-max", type=int, default=40, help="最多轮询次数（默认 40，即 10 小时）")
    p.add_argument("--no-poll", action="store_true", help="下载完就退出，不轮询")
    p.add_argument("--report", action="store_true", help="只打印对账表（读 baseline.json vs 当前 API）")
    p.add_argument("--dry-run", action="store_true", help="只解析目标版本并打印，不下载")
    p.add_argument("--timeout", type=int, default=300, help="单次下载超时秒数（默认 300；短了会截成半截下载）")
    p.add_argument("--plugin", type=int, default=DEFAULT_PLUGIN, help="Marketplace 数字插件 id（默认 33633）")
    p.add_argument("--build", default=DEFAULT_BUILD, help="模拟的 IDE build（默认 243.28141.41）")
    p.add_argument("--code", default=DEFAULT_CODE, help="IDE 产品代码（默认 IU）")
    p.add_argument("--out", default=DEFAULT_OUT, help="产物目录（默认 build/marketplace-download-probe）")
    return p


def main(argv=None):
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except Exception:  # noqa: BLE001
        pass
    args = build_parser().parse_args(argv)
    if args.report:
        print_report(Path(args.out).resolve(), args.plugin, args.build)
        return 0
    return run(args)


if __name__ == "__main__":
    sys.exit(main())
