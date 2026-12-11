"""T-DemoLayoutSync — demo 仓物理分层的 Python 读取器（不复制模块清单）。

权威表：dev-support/test-demo/demo-layout.tsv（module⇥family）。
探测规则与 Kotlin DemoLayout.kt 一致：<demoRoot>/<family>/<module> 存在 ⇒ 新布局，
否则旧布局。这样钉版 e2bbd7e8（旧）与集成分支 fb1f6814（新）都能跑。
"""

from __future__ import annotations

import os
from pathlib import Path
from typing import Iterable

_LAYOUT_FILE = Path(__file__).resolve().parents[2] / "test-demo" / "demo-layout.tsv"


def _load() -> dict[str, str]:
    result: dict[str, str] = {}
    with _LAYOUT_FILE.open(encoding="utf-8") as handle:
        for line in handle:
            line = line.rstrip("\n")
            if not line or line.startswith("#"):
                continue
            cols = line.split("\t")
            if len(cols) < 2 or not cols[1].strip():
                raise ValueError(f"demo 布局表行格式错误: {line}")
            result[cols[0]] = cols[1].strip()
    return result


_FAMILIES = _load()


def family(module: str) -> str:
    try:
        return _FAMILIES[module]
    except KeyError:
        raise KeyError(f"demo 布局表未登记模块: {module}（见 {_LAYOUT_FILE}）") from None


def relative_path(demo_root: str | os.PathLike[str], module: str, *rest: str) -> str:
    """返回相对 demo 仓根的路径串，自动适配新/旧布局。"""
    fam = family(module)
    root = Path(demo_root)
    # 只探测模块目录本身：rest 可能是文件名/pom.xml，不能拿它做 is_dir 判据。
    nested_module = Path(root, fam, module)
    prefix = f"{fam}/{module}" if nested_module.is_dir() else module
    tail = [part for part in rest if part]
    return "/".join([prefix, *tail])


def path(demo_root: str | os.PathLike[str], module: str, *rest: str) -> Path:
    return Path(demo_root, relative_path(demo_root, module, *rest))


def modules() -> Iterable[str]:
    return _FAMILIES.keys()
