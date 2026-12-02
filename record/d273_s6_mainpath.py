# -*- coding: utf-8 -*-
"""D273 验收主路径（§3.1）：先「执行计划」建立控制台绑定，再「查看计划树」。

按钮坐标（robot 实测，见 d273_measure_buttons.py）：
  DOM[5] = (1193,322) = 执行计划
  DOM[6] = (1276,322) = 查看计划树
  DOM[7] = (1360,322) = 刷新

每步前后记录 config 快照（§3.2 核心断言：按钮不落配置）。
"""
import glob
import hashlib
import os
import sys
import time

sys.path.insert(0, r"F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer\record")
sys.path.insert(0, r"F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer\record\lib")
import pyautogui  # noqa: E402
import mss  # noqa: E402

pyautogui.FAILSAFE = False
pyautogui.PAUSE = 0
OUT = r"F:\code\Java\Gitee\SongRenShuo\mpvs-d273\build\MPSV-D273-shots"
SB = r"F:\code\Java\Gitee\SongRenShuo\mpvs-d273\build\MPSV-D273-UI\mybatis-plus-sql-visualizer\IU-2024.3.7.1"

os.makedirs(OUT, exist_ok=True)


def shot(name, region=None):
    with mss.MSS() as s:
        if region is None:
            m = s.monitors[1]
            region = {"left": m["left"], "top": m["top"], "width": m["width"], "height": m["height"]}
        img = s.grab(region)
        p = os.path.join(OUT, name + ".png")
        mss.tools.to_png(img.rgb, img.size, output=p)
        return p


def snapshot(tag):
    hits = []
    for p in glob.glob(os.path.join(SB, "config", "options", "**", "*.xml"), recursive=True):
        base = os.path.basename(p)
        if "mp-sql" in base or "MpSqlVisualizer" in base or "visualizer" in base:
            data = open(p, "rb").read()
            hits.append((base, len(data), hashlib.sha256(data).hexdigest()[:16]))
    print("  [config %s] mp-sql 文件 %d 个 %s" % (tag, len(hits), hits if hits else "（全默认）"))
    return hits


EXEC_PLAN = (1193, 322)
PLAN_TREE = (1276, 322)

print("=== 基线 ===")
snapshot("base")
print("shot:", shot("d273-40-base"))

print("\n=== 第1步：点「执行计划」（建控制台绑定）===")
pyautogui.click(*EXEC_PLAN)
time.sleep(8.0)
print("shot:", shot("d273-41-after-execplan"))
snapshot("after-execplan")

print("\n=== 第2步：点「查看计划树」===")
pyautogui.click(*PLAN_TREE)
time.sleep(10.0)
print("shot:", shot("d273-42-after-plandree"))
snapshot("after-plandree")
