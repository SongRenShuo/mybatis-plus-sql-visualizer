#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""L111 判据（只读，零依赖）：文档里的平台注册项计数必须由 plugin.xml 用 ElementTree 算出。

规则出处：`docs/LESSONS.md` L111。事故在档：2026-11-26 查出三处过期计数——①gutter provider 文档写
「19 个类」而 ElementTree 实数 `codeInsight.lineMarkerProvider` = 20，`grep -c` 读到 22（多出 2 条
注释行），`grep -c 'implementation="'` 读到 24（该元素属性名是 `implementationClass`）；
②`fileBasedIndex` 写 ×2 实为 3；③`registryKey` 写 ×6 实为 13。修复提交 `77b7b6307`。

判据：扫 `docs/**/*.md` 的「注册项计数声明」，与 META-INF/*.xml 的 ElementTree 实数对照，不一致即
红。声明只认两种显式形态（免得把散文里的数字误当计数）：①乘号式 `<键> ×N`；②量词式
`N 处/条/个 <键> 注册|级`；键白名单见 ALIAS。对照口径：先比主文件 `plugin.xml`，不等再比「主文件 +
可选 xml 合计」（`+ Kotlin 1` 这类跨文件声明只有合计数能解释，命中合计即合规并标「按合计命中」）。

豁免规则（改判据先改这里）：E1 行内含「约」「快照」「历史」；E2 路径落在历史/过程文档目录
（`变更记录` `内部/` `发行说明/` `开发计划/` `调研报告/` `性能分析/` `memory-archive/`）；E3 文件名以
8 位日期 `YYYYMMDD` 开头；E4 `docs/LESSONS.md`（账本正文引用的是事故当时读数，本批白名单不许改）。
未命中任何声明时打 `[SKIP]`，不算通过（空绿不是证据）。用法：`python -I
dev-support/check-lesson-ep-count.py [--self-test]`；退出码：0 = 一致或判据不适用 / 1 = 有声明与实数
不符 / 2 = 缺 plugin.xml。
"""
import glob, os, re, sys, xml.etree.ElementTree as ET  # noqa: E401 —— 与 check-lessons-*.py 同写法

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
sys.stderr.reconfigure(encoding="utf-8", errors="replace")

MAIN_XML = os.path.join("src", "main", "resources", "META-INF", "plugin.xml")
XML_GLOB = os.path.join("src", "main", "resources", "META-INF", "*.xml")
DOC_GLOB = os.path.join("docs", "**", "*.md")
ALIAS = {"codeInsight.lineMarkerProvider": "codeInsight.lineMarkerProvider",
         "lineMarkerProvider": "codeInsight.lineMarkerProvider",
         "completion.contributor": "completion.contributor",
         "completionContributor": "completion.contributor",
         "fileBasedIndex": "fileBasedIndex", "registryKey": "registryKey",
         "postStartupActivity": "postStartupActivity", "notificationGroup": "notificationGroup",
         "gotoDeclarationHandler": "gotoDeclarationHandler", "action": "action",
         "standardResource": "standardResource"}
KEY_RE = "|".join(sorted((re.escape(k) for k in ALIAS), key=len, reverse=True))
P_TIMES = re.compile(r"`?(%s)`?\s*×\s*(\d+)" % KEY_RE)
P_COUNT = re.compile(r"(\d+)\s*(?:处|条|个)\s*`?(%s)`?\s*(?:注册|级)" % KEY_RE)
HISTORICAL = ("变更记录", "内部/", "发行说明/", "开发计划/", "调研报告/", "性能分析/", "memory-archive/")
APPROX = ("约", "快照", "历史")
DATE_PREFIX = re.compile(r"^\d{8}[-_]")
WATCH = ("codeInsight.lineMarkerProvider", "fileBasedIndex", "registryKey", "completion.contributor", "action")


def xml_counts(root):
    """ElementTree 解析 META-INF/*.xml → ({文件名: {标签: 条数}}, 主文件计数, 合计计数)。"""
    per, total = {}, {}
    for path in sorted(glob.glob(os.path.join(root, XML_GLOB))):
        with open(path, encoding="utf-8", errors="replace") as fh:
            raw = re.sub(r"<!DOCTYPE.*?>", "", fh.read(), flags=re.S)
        counts = {}
        for el in ET.fromstring(raw).iter():
            tag = el.tag.split("}")[-1]  # EP 标签带命名空间前缀：codeInsight.lineMarkerProvider
            counts[tag] = counts.get(tag, 0) + 1
            total[tag] = total.get(tag, 0) + 1
        per[os.path.basename(path)] = counts
    return per, per.get(os.path.basename(MAIN_XML), {}), total


def claims(text):
    """抽一行里的计数声明 → [(键, 声明的 N, 原文片段)]。"""
    return ([(ALIAS[m.group(1)], int(m.group(2)), m.group(0)) for m in P_TIMES.finditer(text)]
            + [(ALIAS[m.group(2)], int(m.group(1)), m.group(0)) for m in P_COUNT.finditer(text)])


def exempt(rel, line):
    """按 E1~E4 判是否豁免 → 返回豁免原因或 None。"""
    norm = rel.replace("\\", "/")
    if norm.endswith("docs/LESSONS.md"):
        return "E4 账本正文"
    if any(d in norm for d in HISTORICAL):
        return "E2 历史/过程文档"
    if DATE_PREFIX.match(os.path.basename(norm)):
        return "E3 日期快照"
    for word in APPROX:
        if word in line:
            return f"E1 标了「{word}」"
    return None


def report(root):
    """扫全部 md 声明并与 ElementTree 实数对账；返回退出码。"""
    per, main_c, total = xml_counts(root)
    print("== L111 判据：文档里的注册项计数必须等于 ElementTree 实数 ==")
    print(f"解析 META-INF xml {len(per)} 份；主文件 plugin.xml 关键键实数：")
    for key in WATCH:
        print(f"  [ET  ] {key} = {main_c.get(key, 0)}（合计 {total.get(key, 0)}）")
    bad, ok, skipped, docs = [], [], [], set()
    for path in glob.glob(os.path.join(root, DOC_GLOB), recursive=True):
        rel = os.path.relpath(path, root).replace("\\", "/")
        with open(path, encoding="utf-8", errors="replace") as fh:
            lines = fh.read().replace("\r\n", "\n").split("\n")
        for no, line in enumerate(lines, 1):
            for key, want, frag in claims(line):
                docs.add(rel)
                why, real = exempt(rel, line), main_c.get(key, 0)
                if why:
                    skipped.append(f"  [SKIP] {rel}:{no} `{frag}` —— 豁免（{why}）")
                elif want in (real, total.get(key, 0)):
                    ok.append(f"  [OK  ] {rel}:{no} `{frag}` —— 实数 {real}"
                              f"{'（按合计命中）' if want != real else ''}")
                else:
                    bad.append(f"  [FAIL] {rel}:{no} 声明 `{frag}` = {want}，ElementTree 实数 "
                               f"主文件 {real} / 合计 {total.get(key, 0)} ——"
                               f"`grep -c` 数的是行数，会多算注释行、漏算跨行注册体")
    for line in skipped + ok + bad:
        print(line)
    print(f"含计数声明的文档 {len(docs)} 份 / 一致 {len(ok)} 条 / 豁免 {len(skipped)} 条"
          f" / 违规 {len(bad)} 条")
    if not ok and not bad:
        print("结论：[SKIP] 没有「×N / N 处…注册」形态的计数声明，本判据本轮无覆盖面")
        return 0
    if bad:
        print("结论：FAIL —— 文档计数与 plugin.xml 实数不符，读者会按错的注册面做性能判断")
        return 1
    print("结论：PASS —— 所有计数声明与 ElementTree 实数一致")
    return 0


def self_test():
    """内联样例自证：①过期声明恰 1 红 ②正例 PASS ③E1~E4 豁免生效 ④缺 plugin.xml 退出 2。"""
    import tempfile

    def plugin_xml(n_index, n_registry):
        """造一份带命名空间 EP 的 plugin.xml 文本。"""
        return ('<?xml version="1.0"?>\n<idea-plugin>\n'
                '  <extensions defaultExtensionNs="com.intellij">\n'
                + "".join(f'    <fileBasedIndex implementation="x{i}"/>\n' for i in range(n_index))
                + "".join(f'    <registryKey key="k{i}" defaultValue="true"/>\n'
                          for i in range(n_registry))
                + "  </extensions>\n</idea-plugin>\n")

    with tempfile.TemporaryDirectory() as tmp:
        def write(rel, text):
            """写样例文件（仅 tempdir，用完即删）。"""
            full = os.path.join(tmp, rel)
            os.makedirs(os.path.dirname(full), exist_ok=True)
            with open(full, "w", encoding="utf-8", newline="\n") as fh:
                fh.write(text)

        write(MAIN_XML, plugin_xml(3, 2))
        write(os.path.join("docs", "架构设计", "总览.md"),
              "| fileBasedIndex ×2 | 索引 |\n| fileBasedIndex ×3 | 索引 |\n"
              "| registryKey ×2 | Registry |\n| 约 fileBasedIndex ×9 | 近似 |\n")
        write(os.path.join("docs", "变更记录", "全量.md"), "fileBasedIndex ×9\n")
        write(os.path.join("docs", "性能分析", "20260101-0000-x.md"), "registryKey ×9\n")
        write(os.path.join("docs", "LESSONS.md"), "fileBasedIndex ×9\n")

        per, main_c, total = xml_counts(tmp)
        assert main_c["fileBasedIndex"] == 3 and total["registryKey"] == 2, (main_c, total)
        assert [c[1] for c in claims("| fileBasedIndex ×2 |")] == [2]
        assert [c[1] for c in claims("20 处 lineMarkerProvider 注册")] == [20]
        assert claims("14 个 lineMarkerProvider 入口矩阵") == []   # 未带「注册/级」不算声明
        assert exempt("docs/变更记录/a.md", "x") and exempt("docs/a.md", "约 3 条")
        assert exempt("docs/性能分析/20260101-0000-a.md", "x") and exempt("docs/LESSONS.md", "x")
        assert exempt("docs/架构设计/a.md", "x") is None
        assert report(tmp) == 1, "过期声明必须退出 1"                     # ① 恰红一条
        write(os.path.join("docs", "架构设计", "总览.md"), "| fileBasedIndex ×3 | 索引 |\n")
        assert report(tmp) == 0, "改对之后必须退出 0"                     # ② 正例 PASS
        print("  样例：`fileBasedIndex ×2`（实数 3）恰 1 红 / 改对转绿 / E1~E4 豁免命中 -> PASS")
        os.remove(os.path.join(tmp, MAIN_XML))
        assert main(["--report", tmp]) == 2, "缺 plugin.xml 必须退出 2"
        print("  缺 plugin.xml：退出 2 -> PASS")
    print("自证全部通过")


def main(argv):
    """入口：--self-test 走自证；否则扫当前仓库。"""
    if "--self-test" in argv:
        self_test()
        return 0
    root = argv[argv.index("--report") + 1] if "--report" in argv else os.getcwd()
    if not os.path.isfile(os.path.join(root, MAIN_XML)):
        print(f"找不到 {MAIN_XML}（请在仓库根目录运行）", file=sys.stderr)
        return 2
    return report(root)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
