# -*- coding: utf-8 -*-
"""D273 验收：双击 Database 树里的 mpj_demo@localhost 建立连接（runners=0 → 有 runner）。

坐标由 crop 帧换算：crop 起点 (1400,60)，树行高约 23px。
mpj_demo@localhost 在 crop 内 y≈155 → 屏幕 y≈215；文本 x 在 crop 内 ≈80 → 屏幕 x≈1480。
先 hover 确认高亮再双击，避免误点到相邻行。
"""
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


def shot(name, region=None):
    with mss.MSS() as s:
        if region is None:
            m = s.monitors[1]
            region = {"left": m["left"], "top": m["top"], "width": m["width"], "height": m["height"]}
        img = s.grab(region)
        p = os.path.join(OUT, name + ".png")
        mss.tools.to_png(img.rgb, img.size, output=p)
        return p


CROP = {"left": 1400, "top": 60, "width": 520, "height": 200}


def crop(name):
    with mss.MSS() as s:
        img = s.grab(CROP)
        p = os.path.join(OUT, name + ".png")
        mss.tools.to_png(img.rgb, img.size, output=p)
        return p


# 页面在前：先把 Database 工具窗激活（点一下它的标题）
pyautogui.click(1440, 70)
time.sleep(0.8)
print("crop before:", crop("d273-32-tree-before"))

# 双击 mpj_demo 行
TX, TY = 1480, 215
pyautogui.moveTo(TX, TY)
time.sleep(0.8)
pyautogui.doubleClick(TX, TY)
print("双击 mpj_demo@localhost @ (%d,%d)" % (TX, TY))
time.sleep(5.0)
print("crop after:", crop("d273-33-tree-after"))

# 等建连
time.sleep(6.0)
print("crop after2:", crop("d273-34-tree-after2"))
