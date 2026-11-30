#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""L114 判据（只读，零依赖）：插件描述区禁出现 `align=` / `valign=` 属性。

规则出处：`docs/LESSONS.md` L114「描述区表格的 `align`/`valign` 会被平台白名单剥掉——垂直对齐
只能靠内容等高」。事故在档：2026-11-27 用户报「两张二维码没对齐」，截图像素实测两码宽度相等、
右码整体下移 7px；根因是 `<td valign="top">` 被 jsoup `Safelist.relaxed` 剥掉（td 只留
`abbr/axis/colspan/rowspan/width`），默认 `vertical-align: middle` 下两列说明文字行数不同（3 行
vs 2 行）让图片各自垂直居中。上一版补的 `td width` 修的是**水平轴**，所以「修了没生效」。

判据：描述面这几个文件里不得出现 `align=` / `valign=` **属性写法**：
  * `build.gradle.kts`            —— 任务 `description` 串所在面
  * `buildSrc/src/main/kotlin/mpv-release.gradle.kts` —— changeNotes 生成链（读 html 喂 patchPluginXml）
  * `src/main/resources/META-INF/plugin.xml` —— `<description>` / `<change-notes>` 与注册面
  * `gradle/plugin-change-notes.html` —— changeNotes 事实源（发版只编辑该文件）
  * `src/main/resources/html/marketplace-custom-page.html` —— 插件详情页自定义描述页

口径边界（写成豁免，免得把判据加严到规则之外）：
  * 只判**属性形态** `align=` / `valign=`（含空格 `align =`），不判 CSS 声明 `text-align: left` /
    `vertical-align: top`（带冒号，不是被白名单剥离的那种属性），也不判单词 `alignment`。
  * `src/main/resources/icons/mpv-icon-preview.html` 不是描述面，不扫。

用法：`python -I dev-support/check-lesson-desc-align.py [--self-test]`
退出码：0 = 描述面干净 / 1 = 出现被白名单剥掉的 align 属性 / 2 = 不在仓库根（缺 build.gradle.kts）。
"""
import os
import re
import sys

sys.stdout.reconfigure(encoding="utf-8", errors="replace")  # L71：本脚本自己先照做
sys.stderr.reconfigure(encoding="utf-8", errors="replace")

ANCHOR = "build.gradle.kts"
SURFACE = [
    "build.gradle.kts",
    os.path.join("buildSrc", "src", "main", "kotlin", "mpv-release.gradle.kts"),
    os.path.join("src", "main", "resources", "META-INF", "plugin.xml"),
    os.path.join("gradle", "plugin-change-notes.html"),
    os.path.join("src", "main", "resources", "html", "marketplace-custom-page.html"),
]
ATTR = re.compile(r"(?<![-\w.])(?:valign|align)\s*=", re.I)


def scan_text(text):
    """返回 [(行号, 命中片段)]；只认属性形态，CSS 声明与单词 alignment 不命中。"""
    hits = []
    for no, line in enumerate(text.split("\n"), 1):
        for m in ATTR.finditer(line):
            hits.append((no, line[max(0, m.start() - 12):m.end() + 18].strip()))
    return hits


def report(root):
    """扫描述面并打印读数；返回 0 干净 / 1 违规。"""
    print("== L114 判据：插件描述区禁出现 align= / valign=（平台白名单会剥掉） ==")
    violations, missing, scanned = [], [], 0
    for rel in SURFACE:
        full = os.path.join(root, rel)
        if not os.path.isfile(full):
            missing.append(rel)
            continue
        scanned += 1
        with open(full, encoding="utf-8", errors="replace") as fh:
            hits = scan_text(fh.read().replace("\r\n", "\n"))
        if hits:
            for no, ctx in hits:
                violations.append((rel.replace("\\", "/"), no, ctx))
        else:
            print(f"  [OK  ] {rel.replace(chr(92), '/')}")
    for rel in missing:
        print(f"  [MISS] {rel.replace(chr(92), '/')} —— 描述面文件不存在（未计入判红）")
    print(f"描述面 {scanned} 个 / 命中 {len(violations)} 处 / 缺失 {len(missing)} 个")
    for rel, no, ctx in violations:
        print(f"  [FAIL] {rel}:{no} —— `{ctx}`：该属性会被 Safelist.relaxed 剥掉，"
              f"垂直对齐请靠「单元格只放图片 + 说明文字移到表格外」")
    if violations:
        print(f"结论：FAIL —— {len(violations)} 处 align/valign 属性，平台渲染时会被静默丢弃")
        return 1
    print("结论：PASS —— 描述面无 align/valign 属性（对齐不依赖会被剥离的属性）")
    return 0


def self_test():
    """内联样例自证：①恰红一条 ②正例 PASS ③CSS/单词不误伤 ④缺锚点退出 2。"""
    import tempfile

    bad = ('plugins {\n    description = "两张二维码"\n}\n'
           'val s = "<td valign=\\"top\\"><img src=\\"q1.png\\"></td>"\n')
    good = ('plugins {\n    description = "两张二维码"\n}\n'
            'val css = ".demo-caption { text-align: center; vertical-align: top; }"\n'
            'val note = "改用 alignment 分列排布"\n'
            'val s = "<td width=\\"178\\"><img src=\\"q1.png\\"></td>"\n')
    with tempfile.TemporaryDirectory() as tmp:
        def write(rel, text):
            """把样例写进临时仓（仅 tempdir，用完即删）。"""
            full = os.path.join(tmp, rel)
            os.makedirs(os.path.dirname(full) or tmp, exist_ok=True)
            with open(full, "w", encoding="utf-8", newline="\n") as fh:
                fh.write(text)

        write(ANCHOR, bad)
        write(os.path.join("gradle", "plugin-change-notes.html"), "<ul>\n<li>干净条目</li>\n</ul>\n")
        assert len(scan_text(bad)) == 1, scan_text(bad)          # ① 恰红一条
        assert scan_text(good) == [], scan_text(good)            # ③ CSS/单词不误伤
        assert report(tmp) == 1, "存在 align= 属性时必须退出 1"
        print("  样例：`<td valign=\"top\">` 恰 1 红 -> PASS")

        write(ANCHOR, good)
        assert report(tmp) == 0, "干净描述面必须退出 0"
        print("  样例：CSS `text-align:` / 单词 alignment / `td width` 全绿 -> PASS")

        write(os.path.join("gradle", "plugin-change-notes.html"),
              '<h2>v1</h2>\n<ul>\n<li align=left>条目</li>\n</ul>\n')
        assert report(tmp) == 1, "changeNotes 生成链出现 align= 必须退出 1"
        print("  样例：changeNotes html 的 `<li align=left>` 恰 1 红 -> PASS")

        os.remove(os.path.join(tmp, ANCHOR))
        assert main(["--report", tmp]) == 2, "缺 build.gradle.kts 必须退出 2"
        print("  缺 build.gradle.kts：退出 2 -> PASS")
    print("自证全部通过")


def main(argv):
    """入口：--self-test 走自证；否则扫当前仓库。"""
    if "--self-test" in argv:
        self_test()
        return 0
    root = os.getcwd()
    if "--report" in argv:
        root = argv[argv.index("--report") + 1]
    if not os.path.isfile(os.path.join(root, ANCHOR)):
        print(f"找不到 {ANCHOR}（请在仓库根目录运行）", file=sys.stderr)
        return 2
    return report(root)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
