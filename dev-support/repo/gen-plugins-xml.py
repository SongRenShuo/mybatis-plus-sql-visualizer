#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成 JetBrains 自定义插件仓库清单 `update/plugins.xml`（计划 T5 / 方案 B）。

目的：让 IDE 认得「这个插件从哪儿更新」。平台侧判据是 `options/pluginUpdateSources.xml`
里有没有本 pluginId 的条目（`PluginUpdateSourceService.isMissingPluginUpdateSource`），
而自定义仓库是唯一能把这个来源指向我们内测通道（Gitee Release）的入口。

事实源（不编造任何版本号）：
  · id / version / name / vendor / idea-version / description / change-notes
    ← 包内 `mybatis-plus-sql-visualizer/lib/mybatis-plus-sql-visualizer-<ver>.jar`
      的 `META-INF/plugin.xml`；
  · 下载 URL 模板 ← `update/update.json`（**只读**，不写）的 `downloadUrl`：把版本号换成
    `{version}` 反推模板，再断言形状仍是
    `…/releases/download/{version}/mybatis-plus-sql-visualizer-{version}.zip`；
    形状变了就报错退出，绝不自己拼一个地址；
  · `size` 属性 ← 本地包的真实字节数（校验器会拿它和真包比对）。

清单格式：元素/属性名在 IDEA `IU-263.7307.200` 的 jar 内核对过（不是凭记忆）：
  · `intellij.platform.ide.impl.jar` → `com/intellij/ide/plugins/marketplace/RepositoryContentHandler`
    （SAX 解析器：`<plugin id url version size>` 取属性，`<idea-version since-build until-build>`
    取属性，`<name>/<description>/<change-notes>/<vendor>` 取文本，`</plugin>` 收尾建模型）；
  · `intellij.platform.ide.impl.jar` → `com/intellij/ide/plugins/RepositoryHelper#loadPluginModels`
    （把登记的仓库 URL **原样**请求，只追加 `build`/`os`/`arch` 三个查询参数——不会自动补
    `/plugins.xml`，所以 IDE 里要登记到文件本身的完整 URL）；
  · 同类的 `#process` 会丢掉 id 为 `unknown`、下载地址为空、或 build 不兼容的记录。
  取证细节见 `dev-support/repo/README.md`。

幂等：输出不含时间戳，条目按语义序升序（旧 → 新）固定排布，重跑字节一致。

用法：
  python dev-support/repo/gen-plugins-xml.py [--dist-dir DIR] [--out FILE]
                                             [--all-versions] [--repo-root DIR]
默认只写最新版本一条（`--all-versions` 才把目录里每个包都列成一条）。
退出码：0 = 生成成功 / 1 = 输入缺失或事实源自相矛盾（不写文件）。
"""
import argparse
import json
import re
import subprocess
import sys
import zipfile
from pathlib import Path
from xml.etree import ElementTree as ET
from xml.sax.saxutils import escape, quoteattr

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

ARTIFACT = "mybatis-plus-sql-visualizer"
RAW_URL = "https://gitee.com/songrenshuo/mybatis-plus-sql-visualizer/raw/master/update/plugins.xml"
# 下载 URL 的形状约定：与 update/update.json 的 downloadUrl 同构，只把版本号参数化
URL_TEMPLATE_RE = re.compile(
    r"^https://gitee\.com/[^/\s]+/[^/\s]+/releases/download/\{version\}/"
    + re.escape(ARTIFACT)
    + r"-\{version\}\.zip$"
)
ZIP_NAME_RE = re.compile(r"^" + re.escape(ARTIFACT) + r"-(?P<version>.+)\.zip$")
PLUGIN_XML_PATH = "META-INF/plugin.xml"


def die(msg):
    print(f"[FAIL] {msg}")
    raise SystemExit(1)


# --------------------------------------------------------------------------- 路径


def find_repo_root(start):
    """从 start 向上找仓库根（settings.gradle.kts + update/update.json 同时存在）。"""
    p = Path(start).resolve()
    for cand in [p, *p.parents]:
        if (cand / "settings.gradle.kts").is_file() and (cand / "update" / "update.json").is_file():
            return cand
    die(f"从 {start} 向上没找到仓库根（需 settings.gradle.kts + update/update.json）")


def git_common_dir(repo_root):
    """返回主工作树的 .git 目录（工作树里 `build/` 属于主工作树）。"""
    try:
        out = subprocess.run(
            ["git", "rev-parse", "--path-format=absolute", "--git-common-dir"],
            cwd=str(repo_root), capture_output=True, text=True, timeout=30,
        )
    except (OSError, subprocess.SubprocessError):
        return None
    if out.returncode != 0 or not out.stdout.strip():
        return None
    return Path(out.stdout.strip())


def resolve_dist_dir(repo_root, explicit=None):
    """定位 build/distributions。工作树里没有 build/ 时退回主工作树的同名目录。"""
    if explicit:
        d = Path(explicit).resolve()
        return d, "--dist-dir 指定"
    local = repo_root / "build" / "distributions"
    if local.is_dir():
        return local, "仓库内 build/distributions"
    common = git_common_dir(repo_root)
    if common is not None:
        main_tree = common.parent
        candidate = main_tree / "build" / "distributions"
        if candidate.is_dir():
            return candidate, f"主工作树 {candidate}（本工作树无 build/，gradle 产物在主工作树）"
    return local, "仓库内 build/distributions（不存在）"


# --------------------------------------------------------------------------- 语义序


def semver_key(version):
    """语义序键：主版本数字段升序；同一主版本下 pre-release 小于正式版。"""
    main, _, pre = version.partition("-")
    main_parts = []
    for token in main.split("."):
        main_parts.append(int(token) if token.isdigit() else 0)
    while len(main_parts) < 4:
        main_parts.append(0)
    pre_parts = []
    for token in (pre.split(".") if pre else []):
        pre_parts.append((1, int(token)) if token.isdigit() else (0, token))
    return (tuple(main_parts), 0 if pre else 1, tuple(pre_parts))


# --------------------------------------------------------------------------- 包内 plugin.xml


def _plugin_xml_candidates(zip_path, zf):
    """产出 (来源描述, plugin.xml 字节)。包结构：<dir>/lib/<plugin>.jar!META-INF/plugin.xml。"""
    direct = [n for n in zf.namelist() if n.endswith(PLUGIN_XML_PATH)]
    for name in direct:
        yield f"{zip_path.name}!{name}", zf.read(name)
    jars = [n for n in zf.namelist() if n.lower().endswith(".jar")]
    # 插件自己的 jar 在 lib/ 下且文件名带插件名，优先看它
    jars.sort(key=lambda n: (ARTIFACT not in n, "/lib/" not in n.replace("\\", "/"), n))
    for jar_name in jars:
        try:
            with zipfile.ZipFile(zf.open(jar_name)) as inner:
                if PLUGIN_XML_PATH in inner.namelist():
                    yield f"{zip_path.name}!{jar_name}!{PLUGIN_XML_PATH}", inner.read(PLUGIN_XML_PATH)
        except (zipfile.BadZipFile, OSError):
            continue


def read_plugin_xml(zip_path):
    """从插件包内 `mybatis-plus-sql-visualizer/lib/*.jar` 的 META-INF/plugin.xml 读事实源。"""
    parsed = []
    with zipfile.ZipFile(zip_path) as zf:
        for source, raw in _plugin_xml_candidates(zip_path, zf):
            try:
                root = ET.fromstring(raw)
            except ET.ParseError:
                continue
            if root.tag != "idea-plugin":
                continue
            if not (root.findtext("id") or "").strip():
                continue
            parsed.append((source, root))
    if not parsed:
        die(f"{zip_path.name} 里没找到带 <id> 的 <idea-plugin>（{PLUGIN_XML_PATH}）")
    ids = {r.findtext("id").strip() for _, r in parsed}
    if len(parsed) > 1 and len(ids) > 1:
        die(f"{zip_path.name} 里有多份 id 不同的 plugin.xml：{[s for s, _ in parsed]}，拒绝猜")
    source_name, root = parsed[0]

    vendor_el = root.find("vendor")
    idea_el = root.find("idea-version")
    info = {
        "source": source_name,
        "id": (root.findtext("id") or "").strip(),
        "version": (root.findtext("version") or "").strip(),
        "name": (root.findtext("name") or "").strip(),
        "description": (root.findtext("description") or "").strip(),
        "change_notes": (root.findtext("change-notes") or "").strip(),
        "vendor_name": ((vendor_el.text or "").strip() if vendor_el is not None else ""),
        "vendor_url": (vendor_el.get("url", "").strip() if vendor_el is not None else ""),
        "vendor_email": (vendor_el.get("email", "").strip() if vendor_el is not None else ""),
        "since_build": (idea_el.get("since-build", "").strip() if idea_el is not None else ""),
        "until_build": (idea_el.get("until-build", "").strip() if idea_el is not None else ""),
    }
    for field in ("id", "version", "name", "vendor_name", "since_build"):
        if not info[field]:
            die(f"{zip_path.name} 的 {source_name} 缺 <{field}>，拒绝编造")
    # 平台解析器把超长 until-build 归一成 "*"；包内没写 until-build 时同样按「无上界」处理
    if not info["until_build"]:
        info["until_build"] = "*"
    return info


def collect_entries(dist_dir):
    """扫描包目录，返回按语义序升序的条目（每条已带上包路径与真实字节数）。"""
    if not dist_dir.is_dir():
        die(f"包目录不存在：{dist_dir}（先构建插件包，或用 --dist-dir 指过去）")
    zips = []
    for path in sorted(dist_dir.glob(f"{ARTIFACT}-*.zip")):
        m = ZIP_NAME_RE.match(path.name)
        if not m:
            continue
        zips.append((m.group("version"), path))
    if not zips:
        die(f"{dist_dir} 下没有 {ARTIFACT}-<ver>.zip")
    entries = []
    for version_from_name, path in sorted(zips, key=lambda it: semver_key(it[0])):
        info = read_plugin_xml(path)
        if info["version"] != version_from_name:
            die(
                f"{path.name} 的包名版本 {version_from_name} 与包内 plugin.xml 的 "
                f"<version>{info['version']}</version> 不一致，拒绝猜"
            )
        info["zip"] = path
        info["size"] = path.stat().st_size
        entries.append(info)
    return entries


# --------------------------------------------------------------------------- 下载地址模板


def url_template_from_update_json(update_json_path):
    """只读 update/update.json，把 downloadUrl 的版本号参数化成模板并断言形状。"""
    if not update_json_path.is_file():
        die(f"缺 {update_json_path}（下载地址规则的唯一事实源）")
    try:
        data = json.loads(update_json_path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as exc:
        die(f"{update_json_path} 不是合法 JSON：{exc}")
    version = (data.get("version") or "").strip()
    download_url = (data.get("downloadUrl") or "").strip()
    if not version or not download_url:
        die(f"{update_json_path} 缺 version/downloadUrl")
    if download_url.count(version) != 2:
        die(
            f"{update_json_path} 的 downloadUrl 里版本号 {version} 出现 "
            f"{download_url.count(version)} 次（期望 2 次：目录段 + 文件名），形状已变"
        )
    template = download_url.replace(version, "{version}")
    if not URL_TEMPLATE_RE.match(template):
        die(f"{update_json_path} 的 downloadUrl 反推模板 {template} 不匹配命名规则")
    return template, version, download_url


# --------------------------------------------------------------------------- 渲染


def cdata(text):
    return "<![CDATA[" + text.replace("]]>", "]]]]><![CDATA[>") + "]]>"


def render(entries, template):
    lines = [
        '<?xml version="1.0" encoding="UTF-8"?>',
        "<!--",
        f"  {ARTIFACT} —— JetBrains 自定义插件仓库清单（内测通道）。",
        "  由 dev-support/repo/gen-plugins-xml.py 生成，请勿手工编辑；改清单请改生成器后重跑。",
        f"  IDE 里登记的地址就是这个文件本身：{RAW_URL}",
        "  格式已核对（IDEA IU-263.7307.200）：RepositoryContentHandler 解析 <plugin id url version size>",
        "  属性与 <idea-version since-build until-build> / <name> / <description> / <change-notes> / <vendor>",
        "  子元素；条目按语义序升序（旧 → 新）。取证见 dev-support/repo/README.md。",
        "-->",
        "<plugins>",
    ]
    for info in entries:
        attrs = [
            ("id", info["id"]),
            ("url", template.format(version=info["version"])),
            ("version", info["version"]),
            ("size", str(info["size"])),
        ]
        attr_text = " ".join(f"{name}={quoteattr(value)}" for name, value in attrs)
        lines.append(f"  <plugin {attr_text}>")
        lines.append(
            f'    <idea-version since-build={quoteattr(info["since_build"])} '
            f'until-build={quoteattr(info["until_build"])} />'
        )
        lines.append(f"    <name>{escape(info['name'])}</name>")
        lines.append(f"    <description>{cdata(info['description'])}</description>")
        lines.append(f"    <change-notes>{cdata(info['change_notes'])}</change-notes>")
        vendor_attrs = []
        if info["vendor_url"]:
            vendor_attrs.append(f" url={quoteattr(info['vendor_url'])}")
        if info["vendor_email"]:
            vendor_attrs.append(f" email={quoteattr(info['vendor_email'])}")
        lines.append(f"    <vendor{''.join(vendor_attrs)}>{escape(info['vendor_name'])}</vendor>")
        lines.append("  </plugin>")
    lines.append("</plugins>")
    return "\n".join(lines) + "\n"


# --------------------------------------------------------------------------- main


def main(argv=None):
    here = Path(__file__).resolve().parent
    ap = argparse.ArgumentParser(
        description="生成 update/plugins.xml（JetBrains 自定义插件仓库清单）",
    )
    ap.add_argument("--repo-root", default=None, help="仓库根（默认从脚本位置向上找）")
    ap.add_argument("--dist-dir", default=None, help="插件包目录（默认 build/distributions）")
    ap.add_argument("--out", default=None, help="输出文件（默认 update/plugins.xml）")
    ap.add_argument("--all-versions", action="store_true", help="把目录里每个包都列一条（默认只列最新）")
    args = ap.parse_args(argv)

    repo_root = Path(args.repo_root).resolve() if args.repo_root else find_repo_root(here)
    print(f"[gen] 仓库根：{repo_root}")

    dist_dir, dist_note = resolve_dist_dir(repo_root, args.dist_dir)
    print(f"[gen] 包目录：{dist_dir}（来源：{dist_note}）")

    entries = collect_entries(dist_dir)
    print(f"[gen] 发现 {len(entries)} 个包，语义序：{' → '.join(e['version'] for e in entries)}")

    template, update_version, update_url = url_template_from_update_json(repo_root / "update" / "update.json")
    print(f"[gen] 下载 URL 模板（反推自 update/update.json）：{template}")

    newest = entries[-1]["version"]
    if newest != update_version:
        print(
            f"[WARN] 最新包 {newest} 与 update/update.json 的 {update_version} 不同："
            f"清单会先指向 {newest}，而自研更新器仍指向 {update_version}"
        )
    if template.format(version=newest) != update_url and newest == update_version:
        die(f"最新包 {newest} 的下载地址与 update/update.json 的 downloadUrl 不一致")

    selected = entries if args.all_versions else entries[-1:]
    xml_text = render(selected, template)

    out_path = Path(args.out).resolve() if args.out else repo_root / "update" / "plugins.xml"
    old = out_path.read_text(encoding="utf-8") if out_path.is_file() else None
    changed = old != xml_text
    if changed:
        out_path.parent.mkdir(parents=True, exist_ok=True)
        with open(out_path, "w", encoding="utf-8", newline="\n") as fp:
            fp.write(xml_text)
    print(
        f"[gen] 写入 {out_path}：{len(selected)} 条 plugin，"
        f"{len(xml_text.encode('utf-8'))} 字节，{'已更新' if changed else '内容一致（幂等）'}"
    )
    for info in selected:
        print(
            f"[gen]   {info['version']}  since-build={info['since_build']} "
            f"until-build={info['until_build']}  size={info['size']}"
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
