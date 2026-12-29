#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""开发看板「公开意图清单」生成器（方案 C 主仓侧，只读 + 幂等 + 零依赖）。

契约：`...-docs/docs/开发计划/20261229-1316-T-DevBoardAutoUpdate-当前在研全自动方案与补丁说明-开发计划.md` §二。

输入仅 `CHANGELOG.md` 的 `## [Unreleased]` 段（到下一个 `## [` 为止）里的 `- ...` 条目；
输出仅 `dev-board/intent.json`（顶层与条目均为严格字段白名单，字段顺序稳定、覆盖写）。
不调用网络、不改 `update/update.json`、不改 `CHANGELOG.md`。

编号归属采用**受控白名单**：解析 4 类编号（`FR-\\d{1,6}`、`BB-\\d{1,4}`、`SEC-\\d{2}`、
`T-[A-Za-z0-9_-]+`）与跟进类 `IJPL-\\d{3,7}`，但只有命中受控组的编号才生成公开条目，
未知编号（例如尚未纳入受控组的 FR-0068 / D-nnn）一律不误生成公开条目。
`unreleased-fixes` 的 topic 由命中编号动态汇总、summary 由命中条目加粗短标题拼接（≤72 字，
剥编号与提交哈希）；跟进类 summary 取命中条目首句 ≤72 字，不臆造。

用法：
  python -I dev-support/gen-dev-board-intent.py            # 产出 dev-board/intent.json
  python -I dev-support/gen-dev-board-intent.py --self-test # 临时夹具自证
退出码：0 = PASS / 1 = FAIL（校验或自证不通过）/ 2 = 环境错误（缺文件、不可读写、参数错）。
"""
import argparse
import datetime
import io
import json
import os
import re
import sys
import tempfile

# Windows runner / Git Bash 控制台默认编码非 UTF-8，判据与产物含中文，入口先重配（L71）。
if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(encoding="utf-8", errors="replace")

REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CHANGELOG_REL = "CHANGELOG.md"
OUTPUT_REL = os.path.join("dev-board", "intent.json")

VERSION = 1
TOP_LEVEL_KEYS = ("version", "generatedAt", "items")
ITEM_KEYS = ("id", "topic", "stage", "summary", "window", "issueRef")
ALLOWED_STAGES = ("规划中", "开发中", "内测 Beta", "待发版")
STAMP_RE = re.compile(r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$")

UNRELEASED_RE = re.compile(r"^##\s+\[Unreleased\]", re.I)
NEXT_SECTION_RE = re.compile(r"^##\s+\[")
BULLET_RE = re.compile(r"^\s*[-*]\s+")
ID_PATTERNS = (
    r"FR-\d{1,6}", r"BB-\d{1,4}", r"SEC-\d{2}", r"T-[A-Za-z0-9_-]+", r"IJPL-\d{3,7}",
)
ID_RE = re.compile("|".join("(?:%s)" % p for p in ID_PATTERNS))
HASH_RE = re.compile(r"\b[0-9a-f]{7,40}\b")
MARKUP_RE = re.compile(r"\*\*|__|`+|^\s*[-*]\s+")

# 受控编号组：只有命中这里的编号才允许生成公开条目；顺序即生成顺序。
CONTROLLED_GROUPS = (
    {
        "ids": ("FR-0065", "BB-0010", "FR-0066", "FR-0067"),
        "item": {
            "id": "unreleased-fixes",
            "stage": "待发版",
            "window": "待下一版发行",
        },
    },
    {
        "ids": ("FR-0064", "IJPL-266173"),
        "summary_from": "first_sentence",
        "item": {
            "id": "fr-0064-injection-followup",
            "topic": "FR-0064 注入跟进",
            "stage": "待发版",
            "window": "待上游发版",
        },
    },
)

# 输出敏感串红线：只标类别、不回显命中内容；提交哈希本身允许（不列入红线）。
SENSITIVE_PATTERNS = (
    ("邮箱", r"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}"),
    ("金额", r"(?:[¥$€£]\s*\d|\d+(?:\.\d+)?\s*(?:元|万元|USD|CNY|RMB))"),
    ("收款信息", r"(?:收款|银行[卡号]|支付宝|微信支付|付款码|iban|SWIFT)"),
    ("交易单号", r"(?:订单号|交易号|流水号|支付单号|transaction\s*id)"),
    ("内部备注", r"(?:内部备注|机密|仅供内部|内部说明)"),
    ("账号 ID", r"(?:账号\s*ID|account[_-]?id|user[_-]?id\s*[:=])"),
    ("IP", r"\b\d{1,3}(?:\.\d{1,3}){3}\b"),
)
SENSITIVE_RES = tuple((name, re.compile(pat, re.I)) for name, pat in SENSITIVE_PATTERNS)


class EnvError(Exception):
    """环境错误（退出码 2）：文件缺失、编码/读写失败。"""


class ValidationError(Exception):
    """产物不合法（退出码 1）：白名单、阶段、敏感串红线。"""


def read_text(path):
    try:
        with io.open(path, encoding="utf-8", newline="") as fp:
            return fp.read()
    except (OSError, UnicodeError) as e:
        raise EnvError("无法读取 %s：%s" % (path, e))


def write_text(path, text):
    try:
        parent = os.path.dirname(os.path.abspath(path))
        if parent and not os.path.isdir(parent):
            os.makedirs(parent, exist_ok=True)
        with io.open(path, "w", encoding="utf-8", newline="\n") as fp:
            fp.write(text)
    except OSError as e:
        raise EnvError("无法写入 %s：%s" % (path, e))


def utc_stamp():
    return datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def unreleased_bullets(changelog_text):
    """截取 `## [Unreleased]` 到下一个 `## [` 之间的 `- ...` 行（原样返回）。"""
    lines = changelog_text.splitlines()
    start = None
    for i, line in enumerate(lines):
        if UNRELEASED_RE.match(line):
            start = i + 1
            break
    if start is None:
        return []
    end = len(lines)
    for i in range(start, len(lines)):
        if NEXT_SECTION_RE.match(lines[i]):
            end = i
            break
    return [line for line in lines[start:end] if BULLET_RE.match(line)]


def extract_ids(line):
    """按出现顺序抽出去重的受控编号集合中的全部编号。"""
    seen, out = set(), []
    for m in ID_RE.finditer(line):
        tok = m.group(0)
        if tok not in seen:
            seen.add(tok)
            out.append(tok)
    return out


def first_sentence(line, limit=72):
    """取条目首句（剥 Markdown 标记、括号内编号与提交哈希），≤72 字；无正文返回空串。"""
    text = MARKUP_RE.sub("", BULLET_RE.sub("", line))
    text = HASH_RE.sub("", text)
    id_only = r"(?:FR-\d{1,6}|BB-\d{1,4}|SEC-\d{2}|T-[A-Za-z0-9_-]+|IJPL-\d{3,7})"
    text = re.sub(r"[（(]\s*(?:%s[\s,，、/]*)+[）)]" % id_only, "", text)
    text = re.split(r"[。；;]", text, 1)[0].strip()
    text = re.sub(r"\s+", " ", text).strip("：: ")
    if len(text) > limit:
        text = text[:limit - 1].rstrip() + "…"
    return text


def bullet_title(line, limit=72):
    """取条目加粗短标题（剥编号与提交哈希），≤72 字；无加粗标题回落首句。"""
    hits = sensitive_hits(line)
    if hits:
        raise ValidationError("命中条目正文/标题含敏感串：%s" % ", ".join(hits))
    m = re.search(r"\*\*(.+?)\*\*", line)
    text = HASH_RE.sub("", m.group(1) if m else first_sentence(line, limit))
    id_only = r"(?:FR-\d{1,6}|BB-\d{1,4}|SEC-\d{2}|T-[A-Za-z0-9_-]+|IJPL-\d{3,7})"
    text = re.sub(r"[（(][^）)]*(?:%s|[0-9a-f]{7,40})[^）)]*[）)]" % id_only, "", text)
    text = MARKUP_RE.sub("", text)
    text = re.sub(r"\s+", " ", text).strip("：: ")
    if len(text) > limit:
        text = text[:limit - 1].rstrip() + "…"
    return text


def build_items(bullets):
    """返回 (items, 全部解析到的编号)；只有受控组命中的编号生成条目。"""
    parsed = [(line, extract_ids(line)) for line in bullets]
    all_ids = []
    for _, ids in parsed:
        for tok in ids:
            if tok not in all_ids:
                all_ids.append(tok)

    items = []
    for group in CONTROLLED_GROUPS:
        hits = [tok for tok in all_ids if tok in group["ids"]]
        if not hits:
            continue
        item = dict(group["item"])
        if "topic" not in item:
            item["topic"] = "待发版修复批次（%s）" % " / ".join(hits)
        if "summary" not in item:
            if group.get("summary_from") == "first_sentence":
                first = next((line for line, ids in parsed
                              if any(tok in group["ids"] for tok in ids)), "")
                item["summary"] = first_sentence(first)
            else:
                titles = [bullet_title(line) for line, ids in parsed
                          if any(tok in group["ids"] for tok in ids)]
                joined = "、".join(dict.fromkeys(t for t in titles if t))
                if len(joined) > 72:
                    joined = joined[:71].rstrip() + "…"
                item["summary"] = joined or "已合入 master，待下一版发行"
        item["issueRef"] = ", ".join(hits)
        items.append({key: item[key] for key in ITEM_KEYS})
    return items, all_ids


def sensitive_hits(text):
    """返回命中的敏感串类别列表（不回显原文）。"""
    return [name for name, pat in SENSITIVE_RES if pat.search(text)]


def validate_payload(payload):
    """严格白名单 / 类型 / 阶段 / 敏感串校验，返回失败原因列表。"""
    bad = []
    if tuple(payload.keys()) != TOP_LEVEL_KEYS:
        bad.append("顶层字段白名单不符：%s" % list(payload.keys()))
    if payload.get("version") != VERSION or isinstance(payload.get("version"), bool):
        bad.append("version 应为整数 %d" % VERSION)
    if not isinstance(payload.get("generatedAt"), str) or not STAMP_RE.match(payload["generatedAt"]):
        bad.append("generatedAt 应为 UTC ISO（YYYY-MM-DDTHH:MM:SSZ）")
    items = payload.get("items")
    if not isinstance(items, list):
        bad.append("items 应为数组")
        return bad
    seen_ids = set()
    for idx, item in enumerate(items):
        if not isinstance(item, dict) or tuple(item.keys()) != ITEM_KEYS:
            bad.append("items[%d] 字段白名单不符" % idx)
            continue
        if item["stage"] not in ALLOWED_STAGES:
            bad.append("items[%d].stage 不在允许集合内" % idx)
        for key in ITEM_KEYS:
            if not isinstance(item[key], str) or not item[key].strip():
                bad.append("items[%d].%s 应为非空字符串" % (idx, key))
        if item["id"] in seen_ids:
            bad.append("items[%d].id 重复" % idx)
        seen_ids.add(item["id"])
    hits = sensitive_hits(json.dumps(payload, ensure_ascii=False))
    if hits:
        bad.append("命中敏感串红线：%s" % ", ".join(hits))
    return bad


def build_payload(changelog_text, generated_at):
    bullets = unreleased_bullets(changelog_text)
    items, _ = build_items(bullets)
    return {key: value for key, value in zip(
        TOP_LEVEL_KEYS, (VERSION, generated_at, items))}


def generate(changelog_path, output_path, generated_at=None):
    """读 CHANGELOG → 校验 → 覆盖写 intent.json；返回 (payload, 原始文本)。"""
    stamp = generated_at or utc_stamp()
    if not STAMP_RE.match(stamp):
        raise EnvError("generatedAt 格式不合法：%r" % stamp)
    payload = build_payload(read_text(changelog_path), stamp)
    bad = validate_payload(payload)
    if bad:
        raise ValidationError("；".join(bad))
    text = json.dumps(payload, ensure_ascii=False, indent=2) + "\n"
    write_text(output_path, text)
    return payload, text


def check(cond, msg):
    if not cond:
        raise AssertionError(msg)


def self_test():
    """临时夹具自证：解析、白名单、无敏感串、幂等、空段、未知编号、跟进组。"""
    root = os.path.join(REPO_ROOT, CHANGELOG_REL)
    out = os.path.join(REPO_ROOT, OUTPUT_REL)
    stamp = "2026-12-29T05:20:00Z"
    with tempfile.TemporaryDirectory(prefix="gen-dev-board-intent-") as tmp:
        cl_fixture = os.path.join(tmp, "CHANGELOG.md")
        out_fixture = os.path.join(tmp, "intent.json")

        # 1) 解析正确 + 字段白名单 + 幂等；后段含 FR-0064/IJPL-266173 以验段落边界。
        sample = (
            "# SQL Visualizer Changelog\n\n## [Unreleased]\n\n### Fixed\n\n"
            "- **回滚 SQL 带引号主键匹配修复（FR-0065，`d2257c41f`）**：主键列归一化\n"
            "- **MCP 工具省略可选参数调用失败（BB-0010，`5ca62fff6`）**：补 `$default` 静态桥\n"
            "- **「日志 → SQL」粘贴后自动还原（FR-0066，`26febb437`）**：400ms 后转出 SQL\n\n"
            "## [2026.12.28] - 2026-12-28\n\n### Fixed\n\n"
            "- **上游注入跟进（FR-0064 / IJPL-266173）**：边界外，不应读进 Unreleased\n"
        )
        write_text(cl_fixture, sample)
        bullets = unreleased_bullets(sample)
        check(len(bullets) == 3, "Unreleased 段应恰好解析出 3 条 bullet，实得 %d" % len(bullets))
        ids = [tok for line in bullets for tok in extract_ids(line)]
        check(ids == ["FR-0065", "BB-0010", "FR-0066"],
              "编号解析顺序不符：%s" % ids)
        payload, text1 = generate(cl_fixture, out_fixture, stamp)
        expected = {
            "version": 1,
            "generatedAt": stamp,
            "items": [{
                "id": "unreleased-fixes",
                "topic": "待发版修复批次（FR-0065 / BB-0010 / FR-0066）",
                "stage": "待发版",
                "summary": "回滚 SQL 带引号主键匹配修复、MCP 工具省略可选参数调用失败、「日志 → SQL」粘贴后自动还原",
                "window": "待下一版发行",
                "issueRef": "FR-0065, BB-0010, FR-0066",
            }],
        }
        check(payload == expected, "生成内容与受控编号组动态样例不一致")
        check(list(payload.keys()) == list(TOP_LEVEL_KEYS), "顶层字段顺序不符")
        check(list(payload["items"][0].keys()) == list(ITEM_KEYS), "条目字段顺序不符")
        check(not validate_payload(payload), "产物未通过白名单校验")
        check(not sensitive_hits(text1), "产物命中敏感串红线")
        _, text2 = generate(cl_fixture, out_fixture, stamp)
        check(text1 == text2, "同钟重复执行输出应逐字节一致（幂等）")
        payload3, _ = generate(cl_fixture, out_fixture, "2099-01-01T00:00:00Z")
        check(payload3["items"] == expected["items"], "不同生成时刻 items 应保持一致")
        print("  [OK] 解析正确 / 字段白名单 / 无敏感串 / 覆盖写幂等")

        # 2) 严格白名单与敏感串红线：逐类注入验证会被拦下。
        bad_payload = json.loads(text1)
        # 逐类用对应样例，避免一类样本同时触发多类导致覆盖不全。
        samples = {
            "邮箱": "contact@example.com",
            "金额": "100元",
            "收款信息": "收款账户",
            "交易单号": "订单号 12345",
            "内部备注": "内部备注",
            "账号 ID": "account_id=123",
            "IP": "192.168.1.10",
        }
        for name, sample_text in samples.items():
            bad_payload["items"][0]["summary"] = sample_text
            check(name in sensitive_hits(json.dumps(bad_payload, ensure_ascii=False)),
                  "敏感串红线未捕获：%s" % name)
            check(validate_payload(bad_payload), "含 %s 的产物应被拒绝" % name)
        extra = dict(bad_payload, items=[dict(bad_payload["items"][0], extra="x")])
        check(validate_payload(extra), "多余字段应被白名单拒绝")
        check(validate_payload(dict(bad_payload, items=[dict(
            bad_payload["items"][0], stage="已发布")])), "非法 stage 应被拒绝")
        # 跟进组首句若夹带敏感串，整次生成必须 FAIL 且不落盘。
        dirty = ("## [Unreleased]\n- **跟进（FR-0064，IJPL-266173）**：联系 test@example.com 处理\n"
                 "## [2026.12.28]\n")
        write_text(cl_fixture, dirty)
        if os.path.exists(out_fixture):
            os.remove(out_fixture)
        try:
            generate(cl_fixture, out_fixture, stamp)
        except ValidationError:
            pass
        else:
            raise AssertionError("跟进条目 summary 含敏感串时应拒绝生成")
        check(not os.path.exists(out_fixture), "校验失败时不应写出产物")
        print("  [OK] 7 类敏感串红线 / 多余字段 / 非法 stage 全拦截")

        # 3) 空 [Unreleased] 段 → items: []
        write_text(cl_fixture, "# Changelog\n\n## [Unreleased]\n\n## [2026.12.28] - 2026-12-28\n"
                   "- **旧条目（FR-0065 / BB-0010）**：不应读进 Unreleased\n")
        payload, text = generate(cl_fixture, out_fixture, stamp)
        check(payload == {"version": 1, "generatedAt": stamp, "items": []},
              "空 Unreleased 段应输出空 items")
        check(json.loads(text)["items"] == [], "空段落盘内容不符")
        print("  [OK] 空 [Unreleased] 段输出 items: []")

        # 4) 未知编号不误生成（含 4 类正则与 IJPL _UNKNOWN）
        write_text(cl_fixture, "# Changelog\n\n## [Unreleased]\n\n"
                   "- **未纳管（FR-0099 / SEC-99 / T-UnknownTask / IJPL-999999 / D339）**：不生成\n\n"
                   "## [2026.12.28]\n")
        bullets = unreleased_bullets(read_text(cl_fixture))
        check(extract_ids(bullets[0]) == ["FR-0099", "SEC-99", "T-UnknownTask", "IJPL-999999"],
              "编号正则解析不符")
        payload, _ = generate(cl_fixture, out_fixture, stamp)
        check(payload["items"] == [], "未知编号不应生成公开条目")
        print("  [OK] 未知编号（FR / SEC / T / IJPL）不误生成")

        # 5) FR-0064 / IJPL-266173 命中 → 跟进条目
        write_text(cl_fixture, "# Changelog\n\n## [Unreleased]\n\n"
                   "- **FR-0064 上游注入跟进（IJPL-266173，`abcdef12`）**：上游修复待发版；暂不关闭\n\n"
                   "## [2026.12.28]\n")
        payload, _ = generate(cl_fixture, out_fixture, stamp)
        check(len(payload["items"]) == 1, "跟进组应恰好生成 1 条")
        follow = payload["items"][0]
        check(follow["id"] == "fr-0064-injection-followup", "跟进条目 id 不符")
        check(follow["stage"] == "待发版" and follow["window"] == "待上游发版",
              "跟进条目 stage / window 不符")
        check(follow["issueRef"] == "FR-0064, IJPL-266173", "跟进条目 issueRef 不符")
        check(follow["summary"] == "FR-0064 上游注入跟进：上游修复待发版"
              and len(follow["summary"]) <= 72,
              "跟进条目 summary 应取首句且 ≤72 字：%r" % follow["summary"])
        check(not validate_payload(payload), "跟进产物应通过白名单校验")
        print("  [OK] FR-0064 / IJPL-266173 跟进条目受控生成")

        # 6) 跟随真实仓执行一次产物校验（只读，不写盘）
        real = build_payload(read_text(root), stamp)
        check(not validate_payload(real), "真实 CHANGELOG 产物未通过白名单校验")
        print("  [OK] 真实 CHANGELOG.md 产物白名单校验")
    print("结果: PASS（6 组夹具全绿）")
    return 0


def main(argv=None):
    ap = argparse.ArgumentParser(description="开发看板公开意图清单生成器（只读 + 幂等）")
    ap.add_argument("--changelog", default=os.path.join(REPO_ROOT, CHANGELOG_REL),
                    help="输入 CHANGELOG.md，默认仓库根")
    ap.add_argument("--output", default=os.path.join(REPO_ROOT, OUTPUT_REL),
                    help="输出 intent.json，默认 dev-board/intent.json")
    ap.add_argument("--self-test", action="store_true", help="临时夹具自证，不写仓内文件")
    args = ap.parse_args(argv)
    try:
        if args.self_test:
            return self_test()
        payload, _ = generate(args.changelog, args.output)
        bullets = unreleased_bullets(read_text(args.changelog))
        _, all_ids = build_items(bullets)
        print("PASS: %s（items=%d，Unreleased 编号=%s，generatedAt=%s）"
              % (os.path.relpath(args.output, REPO_ROOT).replace("\\", "/"),
                 len(payload["items"]), ", ".join(all_ids) or "无", payload["generatedAt"]))
        return 0
    except AssertionError as e:
        print("FAIL: %s" % e, file=sys.stderr)
        return 1
    except ValidationError as e:
        print("FAIL: %s" % e, file=sys.stderr)
        return 1
    except EnvError as e:
        print("ERROR: %s" % e, file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
