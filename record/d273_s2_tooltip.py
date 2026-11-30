# -*- coding: utf-8 -*-
"""D273 验收 §3.1 第3步：悬停「查看计划树」读 tooltip。

用 robot 组件树按顺序锁定按钮行第 6 个 JButton（宽度 89 = 5 个中文），
中心坐标由祖先链累加得出，不写死屏幕坐标。
"""
import json
import os
import sys
import time
import urllib.request

BASE = "http://127.0.0.1:8580"
OUT = r"F:\code\Java\Gitee\SongRenShuo\mpvs-d273\build\MPSV-D273-shots"
os.makedirs(OUT, exist_ok=True)

sys.path.insert(0, r"F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer\record")
sys.path.insert(0, r"F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer\record\lib")
import robot as robot_mod  # noqa: E402
import pyautogui  # noqa: E402
import mss  # noqa: E402

pyautogui.FAILSAFE = False
pyautogui.PAUSE = 0


def shot(name, region=None):
    with mss.MSS() as s:
        if region is None:
            m = s.monitors[1]
            region = {"left": m["left"], "top": m["top"], "width": m["width"], "height": m["height"]}
        img = s.grab(region)
        p = os.path.join(OUT, name + ".png")
        mss.tools.to_png(img.rgb, img.size, output=p)
        return p


xp = "//div[@class='JButton']"
comps = robot_mod.find_components(xp)
row = [c for c in comps if c.get("height") == 34 and int(c.get("width", 0)) >= 60]
row.sort(key=lambda c: int(c["x"]))
print("按钮行 JButton（相对父组件）:")
for i, c in enumerate(row):
    print("  [%d] x=%s w=%s h=%s" % (i, c["x"], c["width"], c["height"]))

# 「查看计划树」＝宽度 89 的那个（5 个中文）
idx = next(i for i, c in enumerate(row) if int(c["width"]) == 89)
print("目标索引:", idx, "->", row[idx])
screen = robot_mod.component_screen_center("(%s)[%d]" % (xp, idx + 1))
print("屏幕中心:", screen)

pyautogui.moveTo(screen[0], screen[1])
time.sleep(2.6)
p = shot("d273-04-tooltip")
print("shot:", p)
