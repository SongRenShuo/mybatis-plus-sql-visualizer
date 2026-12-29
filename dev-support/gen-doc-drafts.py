#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""C5 文档草稿生成器（主仓侧，只读 + 幂等 + 零依赖）。

契约：`...-docs/docs/开发计划/20261229-1334-T-CommunityAutomationBacklog-...-开发计划.md` §三 C5。

输入（全部只读）：
  1. `CHANGELOG.md` 的 `## [Unreleased]` 段（到下一个 `## [` 为止）；
  2. `docs/开发计划/` 目录最近未收口计划文件名（`YYYYMMDD-HHMM-T-...`），
     收口与否查 `docs/索引/开发计划.md` / `开发计划-已归档.md` 的状态列（未登记按未收口保守处理）。

输出（只生成草稿，不污染任何受跟踪文件）：
  `.local/doc-drafts/change-record-draft.md`：`docs/变更记录.md` 发行条目表格草稿，
      按「新增 → 修复 → 优化」分组，单条 ≤120 字（visible 口径），保留编号与提交哈希；
  `.local/doc-drafts/plan-index-draft.md`：`docs/索引/开发计划.md` 登记行草稿
      （文档链接 + 待人工补全用途 + 状态），来自最近未收口计划。
  仅当目标路径被 `.gitignore` 排除（`git check-ignore` 判定）时才落盘；否则只打印到 stdout。
  严禁自动改 `CHANGELOG.md` / `update/update.json` / `docs/变更记录.md` / `docs/索引/`，
  严禁自动提交 / 推送 / 发版。

敏感串红线与 `gen-dev-board-intent.py` 同口径（只标类别、不回显命中内容；提交哈希允许）。

用法：
  python -I dev-support/gen-doc-drafts.py             # 产出 .local/doc-drafts/ 两份草稿
  python -I dev-support/gen-doc-drafts.py --self-test # 临时夹具自证，不写仓内文件
退出码：0 = PASS / 1 = FAIL（校验或自证不通过）/ 2 = 环境错误（缺文件、不可读、参数错）。
"""
import argparse
import io
import os
import re
import subprocess
import sys
import tempfile

# Windows runner / Git Bash 控制台默认编码非 UTF-8，判据与产物含中文，入口先重配（L71）。
if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(encoding="utf-8", errors="replace")

REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CHANGELOG_REL = "CHANGELOG.md"
PLANS_DIR_REL = os.path.join("docs", "开发计划")
INDEX_RELS = (
    os.path.join("docs", "索引", "开发计划.md"),
    os.path.join("docs", "索引", "开发计划-已归档.md"),
)
DRAFT_DIR_REL = os.path.join(".local", "doc-drafts")
CHANGE_RECORD_NAME = "change-record-draft.md"
PLAN_INDEX_NAME = "plan-index-draft.md"
FORBIDDEN_RELS = (
    CHANGELOG_REL,
    os.path.join("update", "update.json"),
    os.path.join("docs", "变更记录.md"),
    os.path.join("docs", "索引", "开发计划.md"),
)

GROUPS = ("新增", "修复", "优化")
DEFAULT_GROUP = "优化"
ENTRY_LIMIT = 120
DATE_CELL = "待发行"
STATUS_LABEL_LIMIT = 40

UNRELEASED_RE = re.compile(r"^##\s+\[Unreleased\]", re.I)
NEXT_SECTION_RE = re.compile(r"^##\s+\[")
BULLET_RE = re.compile(r"^\s*[-*]\s+")
HEADING_RE = re.compile(r"^#{3,4}\s+(.+?)\s*$")
PLAN_NAME_RE = re.compile(r"^(\d{8}-\d{4})-(T-.*)\.md$")
INDEX_LINK_RE = re.compile(r"/([^/)]+\.md)")

# 与 check-changelog-entry-length.py 同口径的 visible 字符剥离规则。
MARKUP_RULES = (
    (r"^\s*[-*]\s+", ""), (r"!?\[([^\]]*)\]\([^)]*\)", r"\1"), (r"https?://\S+", ""),
    (r"`+", ""), (r"\*\*|__", ""), (r"</?[A-Za-z][^>]*>", ""), (r"\s+", ""),
)

# 编号与提交哈希：截断时保护，不切断、不丢失。
ID_PATTERNS = (
    r"FR-\d{1,6}", r"BB-\d{1,4}", r"SEC-\d{2}", r"T-[A-Za-z0-9_-]+", r"IJPL-\d{3,7}",
)
HASH_PATTERN = r"\b[0-9a-f]{7,40}\b"
PROTECTED_RE = re.compile("|".join("(?:%s)" % p for p in ID_PATTERNS + (HASH_PATTERN,)))

GROUP_HEADINGS = (
    ("新增", ("added", "新增", "新功能", "新特性", "features")),
    ("修复", ("fixed", "修复", "修正", "bug fixes")),
    ("优化", ("changed", "优化", "改进", "性能", "performance", "improved", "调整")),
)
GROUP_BULLET_HINTS = (
    ("新增", ("新增", "支持", "加入", "引入", "新开关", "新设置")),
    ("修复", ("修复", "解决", "不再", "避免", "误报", "崩溃", "失败")),
    ("优化", ("优化", "改进", "提升", "调整", "重排", "收敛")),
)

CLOSED_MARKERS = ("已实施", "已交付", "已完成", "已合入", "已归档", "已收口", "已关闭", "已转正", "已公开")
OPEN_FALLBACK_STATUS = "未收口（索引未登记，待人工确认）"
SENSITIVE_FALLBACK_STATUS = "待人工核对（原状态含敏感信息，已拦截）"

# 输出敏感串红线：与 gen-dev-board-intent.py 逐类一致，只标类别、不回显命中内容。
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
    """产物不合法（退出码 1）：长度红线、敏感串红线。"""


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


def sensitive_hits(text):
    """返回命中的敏感串类别列表（不回显原文）。"""
    return [name for name, pat in SENSITIVE_RES if pat.search(text)]


def visible_len(text):
    """visible 口径字符数（剥 Markdown 标记与空白，与 W8 判据一致）。"""
    for pat, rep in MARKUP_RULES:
        text = re.sub(pat, rep, text)
    return len(text)


def unreleased_lines(changelog_text):
    """截取 `## [Unreleased]` 到下一个 `## [` 之间的行（不含两个标题行）。"""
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
    return lines[start:end]


def heading_group(heading):
    low = heading.lower()
    for group, keys in GROUP_HEADINGS:
        if any(k in low for k in keys):
            return group
    return DEFAULT_GROUP


def classify_bullet(line):
    for group, keys in GROUP_BULLET_HINTS:
        if any(k in line for k in keys):
            return group
    return DEFAULT_GROUP


def group_bullets(section_lines):
    """按「新增 → 修复 → 优化」分组；小节标题优先，无标题时按正文关键词回落。"""
    grouped = {g: [] for g in GROUPS}
    saw_heading = False
    current = DEFAULT_GROUP
    for line in section_lines:
        m = HEADING_RE.match(line)
        if m:
            saw_heading = True
            current = heading_group(m.group(1))
            continue
        if BULLET_RE.match(line):
            group = current if saw_heading else classify_bullet(line)
            hits = sensitive_hits(line)
            if hits:
                raise ValidationError("Unreleased 条目命中敏感串红线：%s" % ", ".join(hits))
            grouped[group].append(BULLET_RE.sub("", line).strip())
    return grouped


def cut_before_protected(text, budget):
    """在 budget 可见字内截断，绝不切在编号/提交哈希内部；返回 (前缀, 是否被截断)。"""
    if visible_len(text) <= budget:
        return text, False
    spans = [(m.start(), m.end()) for m in PROTECTED_RE.finditer(text)]
    best = 0
    for j in range(1, len(text) + 1):
        if any(s < j < e for s, e in spans):
            continue
        cand = text[:j].rstrip()
        if visible_len(cand) <= budget:
            best = j
        else:
            break
    return text[:best].rstrip(), True


def build_entry(raw, limit=ENTRY_LIMIT):
    """单条 ≤limit 可见字；超长时截断正文，并把被截掉的编号/哈希补齐在尾部。"""
    text = re.sub(r"\s+", " ", raw).strip()
    tokens = []
    for m in PROTECTED_RE.finditer(text):
        tok = m.group(0)
        if tok not in tokens:
            tokens.append(tok)
    budget = limit
    while True:
        prefix, truncated = cut_before_protected(text, budget)
        if not truncated:
            if visible_len(text) <= limit:
                return text
            raise ValidationError("条目长度计算不一致")
        kept = set(PROTECTED_RE.findall(prefix))
        missing = [t for t in tokens if t not in kept]
        tail = ("（" + "，".join(missing) + "）") if missing else ""
        cand = prefix.rstrip("：: ，,、") + "…" + tail
        if visible_len(cand) <= limit:
            return cand
        budget -= (visible_len(cand) - limit)
        if budget < 8:
            raise ValidationError("条目编号/哈希过多，无法在 %d 字内全部保留" % limit)


def render_change_record(grouped):
    """生成 docs/变更记录.md 的发行条目表格草稿，返回 (文本, 条目数)。"""
    out = [
        "# docs/变更记录.md 发行条目表格草稿（自动生成 · 仅供人工审阅）",
        "",
        "> 来源：`CHANGELOG.md` `## [Unreleased]`（只读扫描）；分组：新增 → 修复 → 优化；",
        "> 单条 ≤%d 字（visible 口径），保留编号与提交哈希；日期列待人工确定发行日后回填。" % ENTRY_LIMIT,
        "> 未识别的小节标题归入「优化」，待人工复核；本文件不修改任何受跟踪文档，不自动提交 / 推送 / 发版。",
        "",
    ]
    total = 0
    for group in GROUPS:
        out.extend(("### %s" % group, ""))
        rows = grouped[group]
        if not rows:
            out.extend(("（无条目）", ""))
            continue
        out.extend(("| 日期 | 条目 |", "|---|---|"))
        for raw in rows:
            entry = build_entry(raw)
            hits = sensitive_hits(entry)
            if hits:
                raise ValidationError("条目命中敏感串红线：%s" % ", ".join(hits))
            out.append("| %s | %s |" % (DATE_CELL, entry.replace("|", "\\|")))
            total += 1
        out.append("")
    return "\n".join(out).rstrip() + "\n", total


def index_status_map(root):
    """从索引文件抽 {计划文件名: 状态列}；状态列取最后一个 `|` 分隔段，避开用途列内嵌竖线。"""
    statuses = {}
    for rel in INDEX_RELS:
        path = os.path.join(root, rel)
        if not os.path.isfile(path):
            continue
        for line in read_text(path).splitlines():
            if not line.startswith("| ["):
                continue
            cells = line.strip().strip("|").rsplit("|", 1)
            if len(cells) != 2:
                continue
            m = INDEX_LINK_RE.search(cells[0])
            if m:
                statuses[m.group(1)] = cells[1].strip()
    return statuses


def status_label(raw_status):
    """只取状态首段（去括号细目并限长），敏感串命中则回落占位文本。"""
    if not raw_status:
        return OPEN_FALLBACK_STATUS
    text = re.split(r"[（(]", raw_status, 1)[0].strip()
    if len(text) > STATUS_LABEL_LIMIT:
        text = text[:STATUS_LABEL_LIMIT - 1].rstrip() + "…"
    if sensitive_hits(text):
        return SENSITIVE_FALLBACK_STATUS
    return text


def is_closed(status):
    return any(m in status for m in CLOSED_MARKERS)


def find_latest_open_plan(root, statuses=None):
    """只读扫描 docs/开发计划/，按文件名倒序取最近一份未收口 `YYYYMMDD-HHMM-T-...` 计划。"""
    plans_dir = os.path.join(root, PLANS_DIR_REL)
    if not os.path.isdir(plans_dir):
        raise EnvError("缺少开发计划目录：%s" % plans_dir)
    try:
        names = sorted(os.listdir(plans_dir), reverse=True)
    except OSError as e:
        raise EnvError("无法扫描 %s：%s" % (plans_dir, e))
    st = statuses if statuses is not None else index_status_map(root)
    for name in names:
        if not PLAN_NAME_RE.match(name):
            continue
        hits = sensitive_hits(name)
        if hits:
            raise ValidationError("计划文件名命中敏感串红线：%s" % ", ".join(hits))
        raw = st.get(name)
        if raw is not None and is_closed(raw):
            continue
        return name, status_label(raw)
    return None


def render_plan_index(plan):
    """生成 docs/索引/开发计划.md 的登记行草稿，返回 (文本, 行数)。"""
    out = [
        "# docs/索引/开发计划.md 登记行草稿（自动生成 · 仅供人工审阅）",
        "",
        "> 来源：只读扫描 `docs/开发计划/`（未收口 `YYYYMMDD-HHMM-T-` 计划，时间倒序取最近一份）",
        "> 与 `docs/索引/开发计划.md` 状态列；用途列留待人工补全，不臆造。",
        "> 本文件不修改任何受跟踪文档，不自动提交 / 推送 / 发版。",
        "",
        "| 文档 | 用途 | 状态 |",
        "|---|---|---|",
    ]
    if plan is None:
        out.extend(("（无未收口计划）", ""))
        return "\n".join(out).rstrip() + "\n", 0
    name, status = plan
    out.append("| [%s](../开发计划/%s) | 待人工补全用途（草稿自动生成） | %s |" % (name, name, status))
    return "\n".join(out).rstrip() + "\n", 1


def is_gitignored(path, root):
    """用 git check-ignore 判定目标路径是否被排除；无法判定一律视为未忽略（只打印不落盘）。"""
    rel = os.path.relpath(path, root).replace("\\", "/")
    try:
        proc = subprocess.run(
            ["git", "check-ignore", "-q", "--no-index", "--", rel],
            cwd=root, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
        )
    except OSError:
        return False
    return proc.returncode == 0


def generate(root, ignored_check=None):
    """读 CHANGELOG 与计划索引 → 校验 → 落盘两份草稿或仅 stdout；返回 (drafts, mode, counts)。"""
    changelog = os.path.join(root, CHANGELOG_REL)
    if not os.path.isfile(changelog):
        raise EnvError("缺少输入文件：%s" % changelog)
    grouped = group_bullets(unreleased_lines(read_text(changelog)))
    plan = find_latest_open_plan(root)
    change_text, change_count = render_change_record(grouped)
    plan_text, plan_count = render_plan_index(plan)
    drafts = {CHANGE_RECORD_NAME: change_text, PLAN_INDEX_NAME: plan_text}
    for name, text in drafts.items():
        hits = sensitive_hits(text)
        if hits:
            raise ValidationError("%s 命中敏感串红线：%s" % (name, ", ".join(hits)))

    check_ignored = ignored_check or (lambda p: is_gitignored(p, root))
    draft_dir = os.path.join(root, DRAFT_DIR_REL)
    targets = {name: os.path.join(draft_dir, name) for name in drafts}
    for name, path in targets.items():
        rel = os.path.relpath(path, root).replace("\\", "/")
        if rel in FORBIDDEN_RELS:
            raise ValidationError("禁止写入受跟踪文档：%s" % rel)
    if all(check_ignored(path) for path in targets.values()):
        for name, path in targets.items():
            write_text(path, drafts[name])
        mode = "written"
    else:
        mode = "stdout"
    return drafts, mode, {
        "change": change_count,
        "groups": {g: len(grouped[g]) for g in GROUPS},
        "plan": plan_count,
        "latest_open_plan": plan[0] if plan else "无",
    }


def check(cond, msg):
    if not cond:
        raise AssertionError(msg)


def table_rows(text):
    """取草稿中的 Markdown 表格数据行（跳过表头与分隔行）。"""
    return [line for line in text.splitlines()
            if line.startswith("| ") and not line.startswith("| 日期 |")
            and not line.startswith("| 文档 |") and not line.startswith("|---")]


def self_test():
    """临时夹具自证：分组、120 字上限、空段、敏感串、幂等、未忽略回落、环境错误退出码 2。"""
    with tempfile.TemporaryDirectory(prefix="gen-doc-drafts-") as tmp:
        root = os.path.join(tmp, "repo")
        changelog = os.path.join(root, CHANGELOG_REL)
        plans_dir = os.path.join(root, PLANS_DIR_REL)
        index_dir = os.path.join(root, "docs", "索引")
        os.makedirs(plans_dir)
        os.makedirs(index_dir)
        index_file = os.path.join(index_dir, "开发计划.md")
        write_text(index_file, "# 开发计划索引\n\n| 文档 | 用途 | 状态 |\n|---|---|---|\n")

        def fixture_plans(closed_names, open_names):
            for old in os.listdir(plans_dir):
                os.remove(os.path.join(plans_dir, old))
            for name in closed_names + [pair[0] for pair in open_names]:
                write_text(os.path.join(plans_dir, name), "# 计划\n")
            lines = ["# 开发计划索引\n\n| 文档 | 用途 | 状态 |\n|---|---|---|\n"]
            for name in closed_names:
                lines.append("| [%s](../开发计划/%s) | 已收口 | ✅ 已实施 |\n" % (name, name))
            for name, status in open_names:
                lines.append("| [%s](../开发计划/%s) | 待实施 | %s |\n" % (name, name, status))
            write_text(index_file, "".join(lines))

        # 1) 分组正确 / 120 字上限 / 编号与哈希保留 / 幂等 / 最近未收口计划。
        long_body = "： " + "超长正文说明" * 24 + "（FR-0065，`d2257c41f`）"
        sample = (
            "# Changelog\n\n## [Unreleased]\n\n### Added\n\n"
            "- **新增设置项（T-NewSwitch，`1111111a`）**：补上默认关闭开关\n\n"
            "### Fixed\n\n"
            "- **回滚 SQL 带引号主键匹配修复（FR-0065，`d2257c41f`）**：归一化标识符引号\n"
            "- **MCP 省略可选参数调用失败（BB-0010，`5ca62fff6`）**：" + long_body + "\n\n"
            "### Changed\n\n"
            "- **重排诊断卡片（T-Layout，`abcdef12`）**：只调视觉不动逻辑\n\n"
            "## [2026.12.28] - 2026-12-28\n\n"
            "- **段外条目（FR-9999，`9999999a`）**：联系 test@example.com，100元\n"
        )
        write_text(changelog, sample)
        closed = [
            "20261229-1200-T-Closed-已实施-开发计划.md",
            "20261229-1210-T-Closed2-已交付-开发计划.md",
        ]
        opened = [
            ("20261228-1220-T-ConsoleLogCaptureAbsorb-平台日志捕获-开发计划.md", "🔵 已立项 · 待实施"),
            ("20261229-1300-T-OlderOpen-候补-开发计划.md", "🟢 已实施"),  # 状态已收口，但文件名更新
        ]
        fixture_plans(closed, opened)
        grouped = group_bullets(unreleased_lines(sample))
        check(list(grouped.keys()) == list(GROUPS), "分组顺序不符")
        check([len(grouped[g]) for g in GROUPS] == [1, 2, 1], "分组条数不符：%s" % grouped)
        drafts, mode, counts = generate(root, ignored_check=lambda p: True)
        check(mode == "written", "忽略目录应落盘")
        p1 = os.path.join(root, DRAFT_DIR_REL, CHANGE_RECORD_NAME)
        p2 = os.path.join(root, DRAFT_DIR_REL, PLAN_INDEX_NAME)
        check(os.path.isfile(p1) and os.path.isfile(p2), "两份草稿应落盘")
        c_text, p_text = read_text(p1), read_text(p2)
        check(c_text == drafts[CHANGE_RECORD_NAME] and p_text == drafts[PLAN_INDEX_NAME],
              "落盘内容与返回内容不一致")
        check(c_text.index("### 新增") < c_text.index("### 修复") < c_text.index("### 优化"),
              "分组顺序不是新增→修复→优化")
        rows = table_rows(c_text)
        check(len(rows) == 4, "变更记录草稿应有 4 条数据行，实得 %d" % len(rows))
        for row in rows:
            cell = row.strip("|").split("|", 1)[1].strip().replace("\\|", "|")
            check(visible_len(cell) <= ENTRY_LIMIT,
                  "条目超过 %d 字（%d）：%s" % (ENTRY_LIMIT, visible_len(cell), cell))
        check("FR-0065" in c_text and "d2257c41f" in c_text and "BB-0010" in c_text
              and "5ca62fff6" in c_text and "T-NewSwitch" in c_text and "1111111a" in c_text
              and "T-Layout" in c_text and "abcdef12" in c_text,
              "超长条目截断后编号/提交哈希丢失")
        check("FR-9999" not in c_text and "test@example.com" not in c_text,
              "Unreleased 段边界越界或敏感串泄漏")
        check(counts["groups"] == {"新增": 1, "修复": 2, "优化": 1}, "分组计数不符")
        check("20261228-1220-T-ConsoleLogCaptureAbsorb-平台日志捕获-开发计划.md" in p_text,
              "未收口计划应取文件名倒序最近一份已立项计划")
        check("🔵 已立项 · 待实施" in p_text, "状态列未取到")
        check("20261229-1300-T-OlderOpen" not in p_text and "20261229-1200-T-Closed" not in p_text,
              "已收口计划不应入选")
        check(not sensitive_hits(c_text + p_text), "草稿命中敏感串红线")
        _, mode2, _ = generate(root, ignored_check=lambda p: True)
        check(mode2 == "written" and read_text(p1) == c_text and read_text(p2) == p_text,
              "同输入重复执行输出应逐字节一致（幂等）")
        print("  [OK] 分组正确 / 120 字上限 / 编号与哈希保留 / 幂等 / 最近未收口计划")

        # 2) 空 [Unreleased] 段 → 两份空草稿（无数据行）。
        write_text(changelog, "# Changelog\n\n## [Unreleased]\n\n## [2026.12.28] - 2026-12-28\n"
                   "- **旧条目（FR-0065，`d2257c41f`）**：不应读进草稿\n")
        fixture_plans(["20261229-1300-T-AllClosed-已实施-开发计划.md"], [])
        drafts, mode, counts = generate(root, ignored_check=lambda p: True)
        check(mode == "written" and counts["change"] == 0 and counts["plan"] == 0,
              "空 Unreleased + 无未收口计划应输出空草稿（mode=%s, counts=%s, plan=%s）"
              % (mode, counts, find_latest_open_plan(root)))
        check(not table_rows(drafts[CHANGE_RECORD_NAME]) and not table_rows(drafts[PLAN_INDEX_NAME]),
              "空草稿不应含数据行")
        check(read_text(p1) == drafts[CHANGE_RECORD_NAME]
              and read_text(p2) == drafts[PLAN_INDEX_NAME], "空草稿覆盖写应幂等")
        print("  [OK] 空 [Unreleased] 输出空草稿（覆盖写幂等）")

        # 3) 7 类敏感串逐类拦截，校验失败不落盘；状态列敏感串回落占位。
        samples = {
            "邮箱": "contact@example.com",
            "金额": "100元",
            "收款信息": "收款账户",
            "交易单号": "订单号 12345",
            "内部备注": "内部备注",
            "账号 ID": "account_id=123",
            "IP": "192.168.1.10",
        }
        for name, bad in samples.items():
            write_text(changelog, "## [Unreleased]\n\n### Fixed\n\n- **修复**：%s\n\n## [2026.12.28]\n" % bad)
            if os.path.exists(p1):
                os.remove(p1)
            if os.path.exists(p2):
                os.remove(p2)
            try:
                generate(root, ignored_check=lambda p: True)
            except ValidationError:
                pass
            else:
                raise AssertionError("敏感串未拦截：%s" % name)
            check(not os.path.exists(p1) and not os.path.exists(p2),
                  "校验失败时不应写出草稿：%s" % name)
        write_text(changelog, "## [Unreleased]\n\n### Fixed\n\n- **修复（FR-0065，`d2257c41f`）**：正常条目\n")
        fixture_plans([], [("20261229-1400-T-DirtyStatus-计划.md", "🔵 已立项 · 联系 test@example.com")])
        drafts, _, _ = generate(root, ignored_check=lambda p: True)
        check(SENSITIVE_FALLBACK_STATUS in drafts[PLAN_INDEX_NAME] and "test@example.com" not in drafts[PLAN_INDEX_NAME],
              "状态列敏感串未回落为安全占位")
        print("  [OK] 7 类敏感串逐类拦截 / 失败不落盘 / 状态敏感串回落")

        # 4) 未 gitignore → 只返回草稿文本，不落盘。
        os.remove(p1)
        os.remove(p2)
        drafts, mode, _ = generate(root, ignored_check=lambda p: False)
        check(mode == "stdout" and not os.path.exists(p1) and not os.path.exists(p2),
              "未 gitignore 时应只打印到 stdout 不落盘")
        print("  [OK] 未 gitignore 回落 stdout 且不落盘")

        # 5) 环境错误：缺 CHANGELOG.md / 缺开发计划目录 → 退出码 2。
        check(main(["--root", os.path.join(tmp, "nonexistent")]) == 2, "缺目录应返回退出码 2")
        write_text(changelog, "## [Unreleased]\n")
        os.rename(plans_dir, plans_dir + "-moved")
        check(main(["--root", root]) == 2, "缺开发计划目录应返回退出码 2")
        print("  [OK] 环境错误退出码 2（缺输入文件 / 缺计划目录）")

        # 6) 跟随真实仓只读校验（不写盘）。
        real_drafts, real_mode, real_counts = generate(REPO_ROOT, ignored_check=lambda p: False)
        check(real_mode == "stdout", "真实仓只读自证不得写盘")
        for cell in table_rows(real_drafts[CHANGE_RECORD_NAME]):
            text = cell.strip("|").split("|", 1)[1].strip().replace("\\|", "|")
            check(visible_len(text) <= ENTRY_LIMIT, "真实仓条目超 %d 字" % ENTRY_LIMIT)
        check(not sensitive_hits(real_drafts[CHANGE_RECORD_NAME] + real_drafts[PLAN_INDEX_NAME]),
              "真实仓草稿命中敏感串红线")
        for name in (CHANGE_RECORD_NAME, PLAN_INDEX_NAME):
            check(is_gitignored(os.path.join(REPO_ROOT, DRAFT_DIR_REL, name), REPO_ROOT),
                  "真实仓 .local/doc-drafts/%s 应被 gitignore" % name)
        print("  [OK] 真实仓只读校验（%d 条 / 分组 %s / 草稿目录已 gitignore）"
              % (real_counts["change"], real_counts["groups"]))
    print("结果: PASS（6 组夹具全绿）")
    return 0


def main(argv=None):
    ap = argparse.ArgumentParser(description="C5 文档草稿生成器（只读 + 幂等）")
    ap.add_argument("--root", default=REPO_ROOT, help="仓库根，默认脚本所在仓库")
    ap.add_argument("--self-test", action="store_true", help="临时夹具自证，不写仓内文件")
    args = ap.parse_args(argv)
    try:
        if args.self_test:
            return self_test()
        drafts, mode, counts = generate(os.path.abspath(args.root))
        summary = ("PASS: 草稿%s（条目=%d，分组 新增=%d/修复=%d/优化=%d，登记行=%d，"
                   "最近未收口计划=%s）" % (
                       "已生成 .local/doc-drafts/" if mode == "written" else "仅打印到 stdout（未落盘）",
                       counts["change"], counts["groups"]["新增"], counts["groups"]["修复"],
                       counts["groups"]["优化"], counts["plan"], counts["latest_open_plan"]))
        if mode == "stdout":
            print(summary)
            for name in (CHANGE_RECORD_NAME, PLAN_INDEX_NAME):
                print("\n===== %s =====\n%s" % (name, drafts[name]))
        else:
            print(summary)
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
