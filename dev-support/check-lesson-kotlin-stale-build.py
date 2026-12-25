#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""L180 判据（只读，零依赖）：从测试结果 XML 识别 Kotlin 增量编译残留特征。

规则出处：`docs/LESSONS.md` L180「多条车道各自编译过、合流后大批 `NoSuchMethodError` 是
Kotlin 增量编译残留，不是回归——`--rerun-tasks` 清不掉，必须删 `build/classes/kotlin` +
`build/kotlin` + `build/tmp/compile*` 全量重编，并清 `build/test-results` 再读 XML」。
机器可判的是**特征**：错误描述符带编译器生成名 `$default` / `$Case` 的同构失败。命中即提示
先清产物重编、清旧 XML 再读，避免把残留当语义冲突或把上一轮 XML 当本轮读数；是否真冲突
仍由人按合流上下文复核。

用法：`python -I dev-support/check-lesson-kotlin-stale-build.py [--dir build/test-results] [--self-test]`
退出码：0 = 未命中残留特征 / 1 = 命中残留特征 / 2 = 目录不存在或参数错误。
"""
import argparse
import glob
import os
import re
import sys

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

STALE_RE = re.compile(
    r"NoSuchMethodError[^\n<]{0,300}\$(?:default|default\$\d+)|"
    r"NoClassDefFoundError[^\n<]{0,300}\$Case\b|"
    r"generate\$default\s*\(",
    re.I,
)


def scan(directory):
    if not os.path.isdir(directory):
        return None, []
    hits = []
    for path in sorted(glob.glob(os.path.join(directory, "**", "*.xml"), recursive=True)):
        text = open(path, encoding="utf-8", errors="replace").read()
        for m in STALE_RE.finditer(text):
            rel = os.path.relpath(path, directory).replace("\\", "/")
            snippet = m.group(0).replace("\n", " ")[:140]
            hits.append((rel, snippet))
    return len(glob.glob(os.path.join(directory, "**", "*.xml"), recursive=True)), hits


def self_test():
    import shutil
    import tempfile
    tmp = tempfile.mkdtemp(prefix="mpsv-stale-build-")
    try:
        _, hits = scan(tmp)
        assert not hits
        with open(os.path.join(tmp, "TEST-A.xml"), "w", encoding="utf-8") as fh:
            fh.write("<failure>NoSuchMethodError: JavaCodeGenerator.generate$default(..., int, Object)</failure>")
        _, hits = scan(tmp)
        assert len(hits) == 1
        with open(os.path.join(tmp, "TEST-B.xml"), "w", encoding="utf-8") as fh:
            fh.write("<failure>java.lang.NoClassDefFoundError: FooTest$用例名$Case</failure>")
        _, hits = scan(tmp)
        assert len(hits) == 2
        print("[SELF-TEST] PASS 3 判据：空目录绿 / $default 红 / $Case 红")
        return 0
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--dir", default=os.path.join("build", "test-results"))
    ap.add_argument("--self-test", action="store_true")
    a = ap.parse_args()
    if a.self_test:
        return self_test()
    count, hits = scan(a.dir)
    if count is None:
        print("目录不存在：%s" % a.dir, file=sys.stderr)
        return 2
    print("L180 残留特征判据：XML %d 份 / 命中 %d 处" % (count, len(hits)))
    for rel, snippet in hits[:10]:
        print("  - %s: %s" % (rel, snippet))
    if hits:
        print("处置：先删 build/classes/kotlin build/kotlin build/tmp/compile* 与 build/test-results/<task> 再全量重编重读，勿当语义冲突或旧 XML 读数")
        return 1
    print("结论：PASS，未命中增量编译残留特征")
    return 0


if __name__ == "__main__":
    sys.exit(main())
