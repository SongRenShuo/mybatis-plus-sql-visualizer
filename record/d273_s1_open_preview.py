# -*- coding: utf-8 -*-
"""D273 验收探针 · 步骤 1：打开 UserMapper.java，光标落到 selectByAnnotationId，触发预览。

输出：预览浮窗矩形 + 全屏截图 + 按钮行区域截图（供人工判「查看计划树」是否出现）。
"""
import os
import sys
import time

REC = r"F:\code\Java\Gitee\SongRenShuo\mpvs-d273\record"
MAIN_REC = r"F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer\record"
for p in (MAIN_REC, os.path.join(MAIN_REC, "lib")):
    if p not in sys.path:
        sys.path.insert(0, p)
import bc_common as bc  # noqa: E402
import pyautogui  # noqa: E402
import nav as nav_mod  # noqa: E402

bc.DEV_TREE = r"F:\code\Java\Gitee\SongRenShuo\mpvs-d273"
bc.SHOTS_DIR = os.path.join(bc.DEV_TREE, "build", "MPSV-D273-shots")
os.environ["BC_SANDBOX"] = "MPSV-D273-UI"

rep = bc.Reporter("D273-S1")
print("ide:", bc.ide())
rect = bc.front()
print("rect:", rect)

rep.step("打开 UserMapper.java")
bc.open_file("UserMapper.java", rep=rep)

rep.step("光标落到 selectByAnnotationId（Ctrl+F 唯一片段）")
bc.caret(text="selectByAnnotationId", rep=rep)
time.sleep(0.5)

rep.step("Alt+Shift+Q 触发 SQL 预览")
prect = bc.trigger_preview(rep, wait=5.0)
print("preview rect:", prect)

rep.shot_check(prect is not None, "d273-01-preview-open",
               "预览浮窗已出现", "预览浮窗未出现", region=None)

if prect:
    l, t, r, b = prect
    print("preview size: %dx%d" % (r - l, b - t))
    # 结果区按钮行：预览面板上部（标题行下方）
    band = (l, t, r - l, min(320, b - t))
    bc.shot("d273-02-buttons-band", band)
    print("button band region:", band)

sys.exit(rep.finish())
