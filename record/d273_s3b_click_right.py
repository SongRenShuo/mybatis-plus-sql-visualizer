# -*- coding: utf-8 -*-
"""D273 验收：正确点击「查看计划树」（按钮行第 6 个 JButton）。

上一次探针误把「执行计划」当成目标（robot 的 x 是相对父组件坐标，
按 x 排序时混进了第二个按钮组），此处改为按 JButton 出现顺序取第 6 个。
"""
import glob
import hashlib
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
SB = r"F:\code\Java\Gitee\SongRenShuo\mpvs-d273\build\MPSV-D273-UI\mybatis-plus-sql-visualizer\IU-2024.3.7.1"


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
    print("[snapshot %s] mp-sql 设置文件 %d 个" % (tag, len(hits)))
    for b, n, h in hits:
        print("    %s size=%d sha=%s" % (b, n, h))
    if not hits:
        print("    （无——全默认，未落盘）")
    return hits


print("=== 点击前 ===")
snapshot("before2")
print("shot:", shot("d273-20-before-click2"))

xp = "//div[@class='JButton']"
comps = robot_mod.find_components(xp)
print("JButton 总数:", len(comps))
for i, c in enumerate(comps[:10]):
    print("  [%d] x=%s y=%s w=%s h=%s" % (i, c["x"], c["y"], c["width"], c["height"]))

TARGET = 6  # 第 6 个 = 「查看计划树」（1 基）
screen = robot_mod.component_screen_center("(%s)[%d]" % (xp, TARGET))
print("「查看计划树」屏幕中心:", screen)

pyautogui.click(screen[0], screen[1])
time.sleep(3.5)
print("shot:", shot("d273-21-after-click2"))

# 枚举新窗口
import ctypes
from ctypes import wintypes

ctypes.windll.shcore.SetProcessDpiAwareness(2)
u32 = ctypes.windll.user32
pid_sandbox = int(open(os.path.join(SB, "config", ".lock")).read().strip())
EnumProc = ctypes.WINFUNCTYPE(ctypes.c_bool, wintypes.HWND, wintypes.LPARAM)


def windows_for(pid):
    res = []

    def cb(hwnd, lparam):
        p = wintypes.DWORD()
        u32.GetWindowThreadProcessId(hwnd, ctypes.byref(p))
        if p.value == pid and u32.IsWindowVisible(hwnd):
            buf = ctypes.create_unicode_buffer(256)
            u32.GetWindowTextW(hwnd, buf, 256)
            r = wintypes.RECT()
            u32.GetWindowRect(hwnd, ctypes.byref(r))
            res.append((hwnd, buf.value, (r.left, r.top, r.right, r.bottom)))
        return True

    u32.EnumWindows(EnumProc(cb), 0)
    return res


print("沙盒可见窗口:")
for hwnd, title, rect in windows_for(pid_sandbox):
    print("   hwnd=%s title=%r rect=%s" % (hwnd, title[:70], rect))

print("=== 点击后 ===")
snapshot("after2")
