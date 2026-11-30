# -*- coding: utf-8 -*-
"""D273 验收（干净重启后）：只点「查看计划树」，验证主路径 + 配置零写入。

前置：新沙盒 PID=73940，设置文件里 explainStructuredRender 不在（默认 false），
      explainStructuredOfferedShown=true（上一轮误点「执行计划」遗留）。
因此本轮点「查看计划树」若再写 explainStructuredOfferedShown 之外的任何字段，
即可判为 D273 引入了新写入。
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
import robot as robot_mod  # noqa: E402

pyautogui.FAILSAFE = False
pyautogui.PAUSE = 0
OUT = r"F:\code\Java\Gitee\SongRenShuo\mpvs-d273\build\MPSV-D273-shots"
SB = r"F:\code\Java\Gitee\SongRenShuo\mpvs-d273\build\MPSV-D273-UI\mybatis-plus-sql-visualizer\IU-2024.3.7.1"
SETTINGS = os.path.join(SB, "config", "options", "mp-sql-visualizer.xml")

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


def dump(tag):
    if os.path.exists(SETTINGS):
        txt = open(SETTINGS, encoding="utf-8").read()
        print("[%s] settings sha=%s" % (tag, hashlib.sha256(txt.encode()).hexdigest()[:16]))
        print(txt)
    else:
        print("[%s] 无 mp-sql-visualizer.xml" % tag)


def front():
    import ctypes
    from ctypes import wintypes
    ctypes.windll.shcore.SetProcessDpiAwareness(2)
    u32 = ctypes.windll.user32
    E = ctypes.WINFUNCTYPE(ctypes.c_bool, wintypes.HWND, wintypes.LPARAM)
    global PID
    found = []

    def cb(h, l):
        p = wintypes.DWORD()
        u32.GetWindowThreadProcessId(h, ctypes.byref(p))
        if u32.IsWindowVisible(h):
            b = ctypes.create_unicode_buffer(256)
            u32.GetWindowTextW(h, b, 256)
            if "visualizer-demo" in b.value:
                found.append((p.value, h))
        return True

    u32.EnumWindows(E(cb), 0)
    PID, hwnd = found[0]
    u32.ShowWindow(wintypes.HWND(hwnd), 3)
    time.sleep(0.4)
    fg = u32.GetForegroundWindow()
    u32.AttachThreadInput(u32.GetWindowThreadProcessId(fg, None), u32.GetWindowThreadProcessId(hwnd, None), True)
    u32.SetForegroundWindow(wintypes.HWND(hwnd))
    u32.AttachThreadInput(u32.GetWindowThreadProcessId(fg, None), u32.GetWindowThreadProcessId(hwnd, None), False)
    r = wintypes.RECT()
    u32.GetWindowRect(wintypes.HWND(hwnd), ctypes.byref(r))
    print("front pid=%s hwnd=%s rect=%s size=%sx%s" % (PID, hwnd, (r.left, r.top, r.right, r.bottom),
                                                       r.right - r.left, r.bottom - r.top))
    return (r.left, r.top, r.right, r.bottom)


rect = front()
print("=== 点击前 ===")
dump("before")

# 等索引稳定
time.sleep(4.0)
print("shot:", shot("d273-60-idle"))

# 找预览面板：先看有没有已开的浮窗
import ctypes
from ctypes import wintypes
u32 = ctypes.windll.user32


def windows_for(pid):
    res = []

    def cb(h, l):
        p = wintypes.DWORD()
        u32.GetWindowThreadProcessId(h, ctypes.byref(p))
        if p.value == pid and u32.IsWindowVisible(h):
            b = ctypes.create_unicode_buffer(256)
            u32.GetWindowTextW(h, b, 256)
            r = wintypes.RECT()
            u32.GetWindowRect(h, ctypes.byref(r))
            res.append((h, b.value, (r.left, r.top, r.right, r.bottom)))
        return True

    u32.EnumWindows(E(cb), 0)
    return res


print("沙盒窗口:")
for h, t, rr in windows_for(PID):
    print("   %r %s" % (t[:60], rr))

# 按钮定位（DOM 顺序已实测：5=执行计划 6=查看计划树）
xp = "//div[@class='JButton']"
try:
    comps = robot_mod.find_components(xp)
    print("JButton %d 个" % len(comps))
    for i in range(1, len(comps) + 1):
        c = comps[i - 1]
        if c.get("height") == 34 and int(c.get("width", 0)) >= 60:
            try:
                xy = robot_mod.component_screen_center("(%s)[%d]" % (xp, i))
            except Exception as e:
                xy = e
            print("   DOM[%d] w=%s -> %s" % (i, c["width"], xy))
except Exception as e:
    print("robot 失败:", e)
