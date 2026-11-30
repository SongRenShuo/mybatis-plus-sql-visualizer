# -*- coding: utf-8 -*-
"""D273 验收 §3.1 第3步（重试）：先移开再移入，等足 tooltip 延迟。"""
import os
import sys
import time

sys.path.insert(0, r"F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer\record")
sys.path.insert(0, r"F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer\record\lib")
import robot as robot_mod  # noqa: E402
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


xp = "//div[@class='JButton']"
comps = robot_mod.find_components(xp)
row = [c for c in comps if c.get("height") == 34 and int(c.get("width", 0)) >= 60]
row.sort(key=lambda c: int(c["x"]))
idx = next(i for i, c in enumerate(row) if int(c["width"]) == 89)
screen = robot_mod.component_screen_center("(%s)[%d]" % (xp, idx + 1))
print("目标屏幕中心:", screen)

# 1) 先移到远处（面板外编辑区），让 IntelliJ 清掉上一个 hover 状态
pyautogui.moveTo(200, 600)
time.sleep(1.2)
# 2) 分步移入（避开瞬移造成的 hover 丢失）
mid = ((screen[0] + 200) // 2, (screen[1] + 600) // 2)
pyautogui.moveTo(mid[0], mid[1], duration=0.35)
time.sleep(0.4)
pyautogui.moveTo(screen[0], screen[1], duration=0.35)
time.sleep(4.0)
print("shot:", shot("d273-05-tooltip-retry"))

# 3) 用 robot 读 tooltip 若已渲染（TipPanel 类）
try:
    tips = robot_mod.find_components("//div[contains(@class,'Tooltip') or contains(@class,'TipPanel')]")
    print("tooltip 组件数:", len(tips))
    for t in tips:
        print("  ", t.get("className"), repr(t.get("text")), repr(t.get("accessiblename")))
except Exception as e:
    print("robot tooltip 查询失败:", e)
