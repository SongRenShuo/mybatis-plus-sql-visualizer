#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""从 `gradle/plugin-change-notes.html` 最新版本块自动生成 `update/preview.update.json`
的 changeNotes 字段——消掉发版时"手抄更新日志"这最后一处人工重复。

## 为什么能自动、且不会与校验打架

C7（check-change-notes.py）的判据就是：preview.changeNotes 按 `\\n` split 后 ==
html 本版块的 `<li>` 列表（剥标签、折叠空白、排除评分句行）。本脚本 **直接复用**
check-change-notes.py 的 `block_lis()` / `RATING_LINE`（importlib 载入），因此生成结果
必然过 C7——不再有两套正则漂移的可能。

## 边界（只改一个字段）

- 只写 changeNotes；version / downloadUrl / publishDate / sinceBuild 原样保留。
- 版本取 gradle.properties 的 version=，与 check-change-notes 的默认口径一致；
  可用 --version 覆盖。
- 保持 preview 的 2 空格缩进 + UTF-8 + 末换行（写回用 json.dumps ensure_ascii=False,
  indent=2），字段顺序沿用原文件（Python dict 保序）。
- **不动 update/update.json**（owner-only，AGENTS.md 第 7 条）——本脚本只碰 preview。

用法：
    python -I dev-support/repo/gen-preview-change-notes.py            # 生成并写入 preview
    python -I dev-support/repo/gen-preview-change-notes.py --dry-run   # 只打印，不写
    python -I dev-support/repo/gen-preview-change-notes.py --self-test # 反向自证
退出码：0 = 成功 / 1 = 失败（CSV：版本块缺失、字段不全、自证未过）。
"""
import argparse
import importlib.util
import io
import json
import os
import sys
import tempfile

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

HERE = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.abspath(os.path.join(HERE, os.pardir, os.pardir))
CHECK_SCRIPT = os.path.join(REPO_ROOT, "dev-support", "check-change-notes.py")
HTML_REL = os.path.join("gradle", "plugin-change-notes.html")
PREVIEW_REL = os.path.join("update", "preview.update.json")
PROPS_REL = "gradle.properties"


def _load_checker():
    """复用 check-change-notes.py 的口径函数，避免两份解析规则漂移。"""
    if not os.path.isfile(CHECK_SCRIPT):
        raise RuntimeError("缺校验器 %s" % CHECK_SCRIPT)
    dont = sys.dont_write_bytecode
    sys.dont_write_bytecode = True
    spec = importlib.util.spec_from_file_location("mpvs_check_change_notes", CHECK_SCRIPT)
    mod = importlib.util.module_from_spec(spec)
    try:
        spec.loader.exec_module(mod)
    finally:
        sys.dont_write_bytecode = dont
    return mod


def read_version(checker):
    with io.open(os.path.join(REPO_ROOT, PROPS_REL), encoding="utf-8") as f:
        props = f.read()
    return checker.read_version_from_props(props) if hasattr(checker, "read_version_from_props") else _version_from_props(props)


def _version_from_props(props):
    import re
    m = re.search(r"(?m)^version=(.+)$", props)
    if not m:
        raise RuntimeError("gradle.properties 里没有 version=")
    return m.group(1).strip()


def build_change_notes(checker, html, version):
    """返回 (notes, lis)：notes 为待写入 changeNotes 的字符串，lis 为完整 li 列表。"""
    lis = checker.block_lis(html, version)
    if not lis:
        raise RuntimeError("找不到 <h2>v%s</h2> 块或块内没有 <li>" % version)
    rating = checker.RATING_LINE
    notes_lis = [x for x in lis if x != rating]
    if not notes_lis:
        raise RuntimeError("本版块除评分句外没有可写入的 <li>")
    return "\n".join(notes_lis), lis


def generate(root, version=None, dry_run=False):
    checker = _load_checker()
    ver = version or read_version(checker)
    with io.open(os.path.join(root, HTML_REL), encoding="utf-8") as f:
        html = f.read()
    preview_path = os.path.join(root, PREVIEW_REL)
    with io.open(preview_path, encoding="utf-8") as f:
        preview = json.load(f)
    notes, lis = build_change_notes(checker, html, ver)
    old = preview.get("changeNotes", "")
    preview["changeNotes"] = notes
    out = json.dumps(preview, ensure_ascii=False, indent=2) + "\n"
    print("[gen] 版本：%s" % ver)
    print("[gen] 本版块 <li> %d 条（含评分句），写入 changeNotes %d 行" % (len(lis), len(notes.split("\n"))))
    if dry_run:
        print("[gen] --dry-run，不写文件。将写入 changeNotes：")
        for i, line in enumerate(notes.split("\n"), 1):
            print("  %d. %s" % (i, line))
        return 0
    if notes == old:
        print("[gen] changeNotes 已是最新，无需改动（幂等）")
        return 0
    with io.open(preview_path, "w", encoding="utf-8", newline="") as f:
        f.write(out)
    print("[gen] 已写入 %s（%d 字节）；其余字段原样保留" % (preview_path, len(out.encode("utf-8"))))
    return 0


def self_test():
    """反向自证：合成 html/preview，验证生成结果过 C7；改坏 li 断言变红。"""
    checker = _load_checker()
    ver = "2026.12.16-beta.1"
    good_html = (
        "<h2>v%s</h2>\n<ul>\n" % ver
        + "<li>第一条 <code>@Bean</code> 修复</li>\n"
        + "<li>第二条 性能优化</li>\n"
        + "<li>%s</li>\n" % checker.RATING_LINE
        + "</ul>\n"
    )
    notes, lis = build_change_notes(checker, good_html, ver)
    # normalize_li 会剥掉 <code> 等标签（与 check-change-notes C7 同口径），故期望值无标签。
    assert notes.split("\n") == ["第一条 @Bean 修复", "第二条 性能优化"], notes
    assert len(lis) == 3, lis
    # 把生成的 notes 塞进 preview，跑校验器 reasons() 应为空（C7 那一段）
    # downloadUrl 用真实 tag 路径形状，否则 reasons() 的 C8 会红（夹具须过全部判据，不只 C7）。
    preview_raw = json.dumps({
        "version": ver,
        "downloadUrl": "https://gitee.com/x/y/releases/download/%s/mybatis-plus-sql-visualizer-%s.zip" % (ver, ver),
        "changeNotes": notes, "publishDate": "2026-12-16", "sinceBuild": "243",
    }, ensure_ascii=False)
    reasons = checker.reasons(good_html, preview_raw, ver)
    assert not reasons, "正对照应过，实际 %s" % reasons
    # 反向：把 notes 改坏（删一行）→ C7 必红
    bad_preview = json.loads(preview_raw)
    bad_preview["changeNotes"] = "第一条 @Bean 修复"  # 删掉第二行，精确制造 C7 漂移
    bad_reasons = checker.reasons(good_html, json.dumps(bad_preview, ensure_ascii=False), ver)
    assert any("C7" in r for r in bad_reasons), "改坏 changeNotes 应触发 C7，实际 %s" % bad_reasons
    # 反向：本版块无 li → build 必抛
    try:
        build_change_notes(checker, "<h2>v%s</h2>\n<ul></ul>" % ver, ver)
        raise AssertionError("空 li 块应报错")
    except RuntimeError:
        pass
    print("SELF-TEST PASS: 生成结果过 C7；删行触发 C7；空 li 块报错")
    return 0


def main(argv=None):
    ap = argparse.ArgumentParser(description="从 plugin-change-notes.html 生成 preview.update.json 的 changeNotes")
    ap.add_argument("--root", default=REPO_ROOT, help="仓库根（默认自动定位）")
    ap.add_argument("--version", default=None, help="版本号（默认读 gradle.properties）")
    ap.add_argument("--dry-run", action="store_true", help="只打印不写")
    ap.add_argument("--self-test", action="store_true", help="反向自证")
    args = ap.parse_args(argv)
    if args.self_test:
        return self_test()
    return generate(os.path.abspath(args.root), args.version, args.dry_run)


if __name__ == "__main__":
    sys.exit(main())
