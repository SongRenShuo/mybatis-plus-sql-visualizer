#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""校验 `update/plugins.xml`（JetBrains 自定义插件仓库清单，计划 T5 / 方案 B）。

判据（缺一条即失败，缺夹具也算失败——空绿不是证据）：
  1. 文件存在、XML well-formed、根元素是 `<plugins>`；
  2. 每条 `<plugin>` 必填齐全：`id` / `url` / `version` 属性，
     `<idea-version since-build until-build>` / `<name>` / `<description>` /
     `<change-notes>` / `<vendor>` 子元素（后三者为文本，vendor 文本非空）；
  3. 条目按语义序升序、无重复 (id, version)；
  4. 与包内事实源对齐：本地 `build/distributions/<artifact>-<ver>.zip` 必须存在，
     包内 `META-INF/plugin.xml` 的 id / version / since-build 与清单一致，
     until-build 一致（包内未写时清单须写 `*`），`size` 等于真包字节数；
  5. 下载 URL 命名规则与 `update/update.json`（只读）一致，且最新条目的版本与地址就是
     update.json 的 version / downloadUrl（清单落后于 update.json 同样判失败）；
  6. 起 `python -m http.server`（127.0.0.1 + 随机端口，后台，跑完必杀）真取一次：
     GET `/plugins.xml`、GET `/plugins.xml?build=…&os=…&arch=…`（平台会追加这三个查询参数，
     见 `RepositoryHelper#loadPluginModels`）、GET 一条 zip 下载地址，三条都必须是 200。
     zip 用本地真包按 URL 路径摆在临时目录里（字节与大小都是真的，只是换了 host）。

复用生成器的解析/排序助手（`gen-plugins-xml.py`，用 importlib 载入），判据本身独立实现。

用法：
  python dev-support/repo/validate-plugins-xml.py [--repo-root DIR] [--dist-dir DIR]
                                                  [--file FILE] [--no-http]
退出码：0 = 全部通过 / 1 = 有失败项。
"""
import argparse
import hashlib
import importlib.util
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
from pathlib import Path
from xml.etree import ElementTree as ET

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

HERE = Path(__file__).resolve().parent
GEN_SCRIPT = HERE / "gen-plugins-xml.py"
REQUIRED_CHILD_TEXT = ("name", "description", "change-notes")
ZIP_MAGIC = b"PK\x03\x04"


def die(msg):
    print(f"[FAIL] {msg}")
    raise SystemExit(1)


def load_generator():
    """复用生成器的仓库根/包目录/语义序/plugin.xml 解析助手，避免两份规则漂移。"""
    if not GEN_SCRIPT.is_file():
        die(f"缺生成器 {GEN_SCRIPT}（校验器复用它的事实源解析助手）")
    dont_write = sys.dont_write_bytecode
    sys.dont_write_bytecode = True  # 别在 dev-support/repo/ 下留 __pycache__
    spec = importlib.util.spec_from_file_location("mpvs_gen_plugins_xml", GEN_SCRIPT)
    module = importlib.util.module_from_spec(spec)
    try:
        spec.loader.exec_module(module)
    finally:
        sys.dont_write_bytecode = dont_write
    return module


class Report:
    def __init__(self):
        self.rows = []
        self.failures = 0

    def ok(self, label, detail=""):
        self.rows.append(("OK", label, detail))
        print(f"[ OK ] {label}{('：' + detail) if detail else ''}")

    def fail(self, label, detail=""):
        self.rows.append(("FAIL", label, detail))
        self.failures += 1
        print(f"[FAIL] {label}{('：' + detail) if detail else ''}")

    def note(self, label, detail=""):
        print(f"[INFO] {label}{('：' + detail) if detail else ''}")

    def check(self, condition, label, detail=""):
        if condition:
            self.ok(label, detail)
        else:
            self.fail(label, detail)
        return condition


# --------------------------------------------------------------------------- HTTP 夹具


def free_port():
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


def wait_until_listening(port, timeout=20.0):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
            sock.settimeout(0.5)
            try:
                sock.connect(("127.0.0.1", port))
                return True
            except OSError:
                time.sleep(0.1)
    return False


def http_get(url, read_bytes=None, timeout=30):
    """返回 (状态码, 头部 dict（键统一小写）, 读到的字节)。HTTP 错误码也照常返回，不抛。"""
    request = urllib.request.Request(url, headers={"User-Agent": "mpvs-repo-validator"})
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            body = response.read(read_bytes) if read_bytes is not None else response.read()
            headers = {key.lower(): value for key, value in response.headers.items()}
            return response.status, headers, body
    except urllib.error.HTTPError as exc:
        headers = {key.lower(): value for key, value in (exc.headers or {}).items()}
        return exc.code, headers, b""
    except (urllib.error.URLError, OSError) as exc:
        return 0, {}, f"{exc}".encode()


class StaticServer:
    """`python -m http.server`（127.0.0.1 + 指定端口 + --directory），保证退出时被杀掉。"""

    def __init__(self, root):
        self.root = Path(root)
        self.port = free_port()
        self.proc = None
        self.log_path = self.root / "http.server.log"

    def __enter__(self):
        log = open(self.log_path, "wb")
        self.proc = subprocess.Popen(
            [
                sys.executable, "-m", "http.server", str(self.port),
                "--bind", "127.0.0.1", "--directory", str(self.root),
            ],
            cwd=str(self.root), stdout=log, stderr=subprocess.STDOUT,
        )
        self._log = log
        if not wait_until_listening(self.port):
            self.__exit__(None, None, None)
            die(f"python -m http.server 未能在 127.0.0.1:{self.port} 起来")
        return self

    def __exit__(self, exc_type, exc, tb):
        if self.proc is not None:
            self.proc.terminate()
            try:
                self.proc.wait(timeout=10)
            except subprocess.TimeoutExpired:
                self.proc.kill()
                self.proc.wait(timeout=10)
            self.proc = None
        try:
            self._log.close()
        except Exception:  # noqa: BLE001
            pass
        return False

    def url(self, path):
        return f"http://127.0.0.1:{self.port}/{path.lstrip('/')}"


# --------------------------------------------------------------------------- 校验主体


def validate(repo_root, plugins_path, dist_dir, do_http, gen, report):
    print(f"== 校验 {plugins_path} ==")

    # 1. 存在 / well-formed / 根元素
    if not report.check(plugins_path.is_file(), "清单文件存在", str(plugins_path)):
        return
    raw = plugins_path.read_bytes()
    try:
        root = ET.fromstring(raw)
    except ET.ParseError as exc:
        report.fail("XML well-formed", f"{exc}")
        return
    report.ok("XML well-formed", f"{len(raw)} 字节，sha256={hashlib.sha256(raw).hexdigest()[:16]}…")
    report.check(root.tag == "plugins", "根元素是 <plugins>", f"实际 <{root.tag}>")

    plugin_els = list(root.findall("plugin"))
    report.check(bool(plugin_els), "至少一条 <plugin>", f"实际 {len(plugin_els)} 条")
    if not plugin_els:
        return

    # 2. 必填字段
    entries = []
    for index, el in enumerate(plugin_els, start=1):
        tag = f"plugin#{index}"
        pid = (el.get("id") or "").strip()
        url = (el.get("url") or "").strip()
        version = (el.get("version") or "").strip()
        missing = [name for name, value in (("id", pid), ("url", url), ("version", version)) if not value]
        idea_el = el.find("idea-version")
        if idea_el is None:
            missing.append("idea-version")
        else:
            if not (idea_el.get("since-build") or "").strip():
                missing.append("idea-version/@since-build")
            if not (idea_el.get("until-build") or "").strip():
                missing.append("idea-version/@until-build")
        for child in REQUIRED_CHILD_TEXT:
            child_el = el.find(child)
            if child_el is None or not (child_el.text or "").strip():
                missing.append(child)
        vendor_el = el.find("vendor")
        if vendor_el is None or not (vendor_el.text or "").strip():
            missing.append("vendor")
        report.check(not missing, f"{tag} 必填字段齐全（id/url/version/idea-version/name/description/change-notes/vendor）",
                     f"version={version}" if not missing else f"缺 {', '.join(missing)}")
        entries.append({
            "index": index,
            "id": pid,
            "url": url,
            "version": version,
            "size": (el.get("size") or "").strip(),
            "since_build": (idea_el.get("since-build") or "").strip() if idea_el is not None else "",
            "until_build": (idea_el.get("until-build") or "").strip() if idea_el is not None else "",
        })

    # 3. 语义序 / 去重
    versions = [e["version"] for e in entries if e["version"]]
    ordered = [v for v in versions if v] == sorted(versions, key=gen.semver_key)
    report.check(ordered, "条目按语义序升序（旧 → 新）", " → ".join(versions))
    pairs = [(e["id"], e["version"]) for e in entries]
    report.check(len(set(pairs)) == len(pairs), "无重复 (id, version)", f"{len(set(pairs))}/{len(pairs)} 唯一")

    # 4. 与包内事实源对齐
    for entry in entries:
        tag = f"plugin#{entry['index']}（{entry['version']}）"
        zip_path = dist_dir / f"{gen.ARTIFACT}-{entry['version']}.zip"
        if not report.check(zip_path.is_file(), f"{tag} 本地包存在", str(zip_path)):
            continue
        info = gen.read_plugin_xml(zip_path)
        report.check(entry["id"] == info["id"], f"{tag} id 与包内 plugin.xml 一致",
                     f"{entry['id']} vs {info['id']}")
        report.check(entry["version"] == info["version"], f"{tag} version 与包内 plugin.xml 一致",
                     f"{entry['version']} vs {info['version']}")
        report.check(entry["since_build"] == info["since_build"], f"{tag} since-build 与包内一致",
                     f"{entry['since_build']} vs {info['since_build']}")
        report.check(entry["until_build"] == info["until_build"], f"{tag} until-build 与包内一致",
                     f"{entry['until_build']} vs {info['until_build']}")
        real_size = zip_path.stat().st_size
        if entry["size"]:
            report.check(entry["size"] == str(real_size), f"{tag} size 等于真包字节数",
                         f"{entry['size']} vs {real_size}")
        else:
            report.fail(f"{tag} size 属性缺失", f"真包 {real_size} 字节")
        entry["zip"] = zip_path

    # 5. URL 命名规则（模板来自 update/update.json，只读）
    template, update_version, update_url = gen.url_template_from_update_json(repo_root / "update" / "update.json")
    report.note("下载 URL 模板（反推自 update/update.json）", template)
    for entry in entries:
        tag = f"plugin#{entry['index']}（{entry['version']}）"
        expected = template.format(version=entry["version"])
        report.check(entry["url"] == expected, f"{tag} 下载 URL 符合命名规则",
                     entry["url"] if entry["url"] == expected else f"期望 {expected}，实际 {entry['url']}")
    newest = max(versions, key=gen.semver_key) if versions else None
    newest_entry = next((e for e in entries if e["version"] == newest), None)
    # 两个通道必须指向同一个内测版。2026-12-13 实测：清单停在 2026.12.10-beta.1 而
    # update.json 已是 2026.12.12-beta.1，这一档当时只报 [INFO]，没人察觉。
    # 现在版本不同直接判失败：发内测版时 update.json 与清单要一起推进，发完跑一遍本脚本。
    same_version = report.check(
        newest == update_version,
        "最新条目版本与 update/update.json 一致",
        f"清单 {newest} / update.json {update_version}"
        + ("" if newest == update_version else "（先推进 update/update.json，或对最新内测包重跑生成器）"),
    )
    if same_version:
        report.check(newest_entry is not None and newest_entry["url"] == update_url,
                     "最新条目地址与 update/update.json 的 downloadUrl 一致", update_url)

    # 6. 真起一次 HTTP 服务
    if not do_http:
        report.note("HTTP 可达性检查", "--no-http 已跳过（不算通过）")
        return
    check_http(report, plugins_path, entries, raw)


def check_http(report, plugins_path, entries, raw):
    with tempfile.TemporaryDirectory(prefix="mpvs-repo-http-") as tmp:
        root = Path(tmp)
        shutil.copy2(plugins_path, root / "plugins.xml")
        served_zips = []
        for entry in entries:
            zip_path = entry.get("zip")
            if zip_path is None:
                continue
            # 按清单 URL 的相对路径摆真包：/releases/download/<ver>/<artifact>-<ver>.zip
            relative = Path("releases") / "download" / entry["version"] / zip_path.name
            target = root / relative
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(zip_path, target)
            served_zips.append((entry, relative.as_posix(), zip_path.stat().st_size))

        with StaticServer(root) as server:
            report.note("本地服务", f"python -m http.server 127.0.0.1:{server.port} --directory {root}")

            status, headers, body = http_get(server.url("plugins.xml"))
            body_ok = False
            if status == 200:
                try:
                    ET.fromstring(body)
                    body_ok = hashlib.sha256(body).hexdigest() == hashlib.sha256(raw).hexdigest()
                except ET.ParseError:
                    body_ok = False
            report.check(status == 200, "GET /plugins.xml 返回 200", f"HTTP {status}，{len(body)} 字节")
            report.check(body_ok, "GET /plugins.xml 响应体与磁盘一致且可解析",
                         "Content-Type={}".format(headers.get("content-type", "?")))

            query = "build=263.7307.200&os=Windows&arch=x86_64"
            status_q, _, body_q = http_get(server.url(f"plugins.xml?{query}"))
            report.check(status_q == 200, "GET /plugins.xml?build=…&os=…&arch=… 返回 200（平台会追加这三个参数）",
                         f"HTTP {status_q}，{len(body_q)} 字节")

            if not served_zips:
                report.fail("GET zip 下载地址返回 200 且是真 zip", "没有可用的本地包夹具（缺件不放过）")
            for entry, relative, expected_size in served_zips:
                status_z, headers_z, body_z = http_get(server.url(relative), read_bytes=4)
                content_length = headers_z.get("content-length", "?")
                magic_ok = body_z[:4] == ZIP_MAGIC
                report.check(
                    status_z == 200 and magic_ok and content_length == str(expected_size),
                    f"GET {relative} 返回 200 且是真 zip",
                    f"HTTP {status_z}，Content-Length={content_length}（真包 {expected_size} 字节），magic={body_z[:2]!r}",
                )


def main(argv=None):
    ap = argparse.ArgumentParser(description="校验 update/plugins.xml")
    ap.add_argument("--repo-root", default=None, help="仓库根（默认从脚本位置向上找）")
    ap.add_argument("--dist-dir", default=None, help="插件包目录（默认 build/distributions）")
    ap.add_argument("--file", default=None, help="待校验清单（默认 update/plugins.xml）")
    ap.add_argument("--no-http", action="store_true", help="跳过本地 HTTP 可达性检查（不算通过）")
    args = ap.parse_args(argv)

    gen = load_generator()
    repo_root = Path(args.repo_root).resolve() if args.repo_root else gen.find_repo_root(HERE)
    dist_dir, dist_note = gen.resolve_dist_dir(repo_root, args.dist_dir)
    plugins_path = Path(args.file).resolve() if args.file else repo_root / "update" / "plugins.xml"
    print(f"[env ] 仓库根：{repo_root}")
    print(f"[env ] 包目录：{dist_dir}（来源：{dist_note}）")

    report = Report()
    validate(repo_root, plugins_path, dist_dir, not args.no_http, gen, report)
    print(f"[SUM ] 通过 {len(report.rows) - report.failures} / 失败 {report.failures}")
    if report.failures:
        print("[ISSUES] 有失败项，见上方 [FAIL] 行")
        return 1
    print("[PASS] 全部判据通过")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
