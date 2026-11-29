# -*- coding: utf-8 -*-
"""D273 验收：用 Win32 mouse_event 触发真实 mouseMoved，让 IntelliJ 渲染 tooltip。

为什么不能用 pyautogui.moveTo：它在 Windows 走 SetCursorPos，只改光标位置、
不投递鼠标事件；AWT 收不到 mouseMoved，tooltip 的计时器永不启动。
正解＝先用 SetCursorPos 落到位，再用 mouse_event(MOUSEEVENTF_MOVE) 做**相对**微动，
逐步进入目标控件——每一步都会产生真实的 WM_MOUSEMOVE。
"""
import ctypes
import os
import sys
import time
from ctypes import wintypes

sys.path.insert(0, r"F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer\record")
sys.path.insert(0, r"F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer\record\lib")
import robot as robot_mod  # noqa: E402
import mss  # noqa: E402

ctypes.windll.shcore.SetProcessDpiAwareness(2)
u32 = ctypes.windll.user32
OUT = r"F:\code\Java\Gitee\SongRenShuo\mpvs-d273\build\MPSV-D273-shots"

MOUSEEVENTF_MOVE = 0x0001
u32.mouse_event.argtypes = [wintypes.DWORD, wintypes.LONG, wintypes.LONG, wintypes.DWORD, ctypes.c_void_p]


def grab(name):
    with mss.MSS() as s:
        img = s.grab({"left": 0, "top": 0, "width": 1920, "height": 1080})
        p = os.path.join(OUT, name + ".png")
        mss.tools.to_png(img.rgb, img.size, output=p)
        return p


def nudge_into(target, steps=24, wait=2.8):
    """从目标左上外 40px 处，用 mouse_event 分步挪进目标中心，触发真实 hover。"""
    tx, ty = target
    start = (tx - 40, ty - 40)
    u32.SetCursorPos(int(start[0]), int(start[1]))
    time.sleep(0.4)
    dx_total, dy_total = 40, 40
    for i in range(steps):
        u32.mouse_event(MOUSEEVENTF_MOVE, int(round(dx_total / steps)),
                        int(round(dy_total / steps)), 0, None)
        time.sleep(0.05)
    time.sleep(wait)


xp = "//div[@class='JButton']"
comps = robot_mod.find_components(xp)
btns = []
for i in range(1, len(comps) + 1):
    c = comps[i - 1]
    if c.get("height") == 34 and int(c.get("width", 0)) >= 60:
        try:
            xy = robot_mod.component_screen_center("(%s)[%d]" % (xp, i))
        except Exception:
            continue
        if xy and abs(xy[1] - 322) <= 6:
            btns.append((xy[0], xy[1], int(c["width"])))
btns.sort()
print("按钮行:", btns)
wide = [b for b in btns if b[2] == 89]
print("宽 89:", wide)
if len(wide) < 2:
    raise SystemExit("「查看计划树」不在场（宽 89 的按钮只有 %d 个）——先确认方言是 MySQL/TABLE 档" % len(wide))

target = wide[1]
print(">>> 目标「查看计划树」=", target)
nudge_into((target[0], target[1]))
print("shot:", grab("d273-E0-tooltip"))

# 顺手把 tooltip 可能的组件也查一遍
for cls in ("Tooltip", "TipPanel", "JToolTip"):
    try:
        found = robot_mod.find_components("//div[contains(@class,'%s')]" % cls)
        print("  %s 组件数: %d" % (cls, len(found)))
        for f in found[:3]:
            print("     ", repr(f.get("text")), repr(f.get("accessiblename")))
    except Exception as e:
        print("  %s 查询失败: %s" % (cls, e))
