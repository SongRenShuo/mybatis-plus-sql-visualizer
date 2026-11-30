# -*- coding: utf-8 -*-
"""D273 验收：点「查看计划树」按钮 —— 当前无已绑数据源状态。

期望（§3.4 第1步）：弹数据源选择器，而不是空树、也不是静默直送。
同时截图留证，并在点击前后记录 config/options 快照（§3.2 配置零写入的前置读数）。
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


def config_snapshot(tag):
    """记录沙盒 config 下所有 mp-sql / visualizer 相关 XML 的存在性与摘要。"""
    out = []
    for pat in ("options/*.xml", "options/**/*.xml"):
        for p in glob.glob(os.path.join(SB, "config", pat), recursive=True):
            if "mp-sql" in p or "visualizer" in p or "MpSqlVisualizer" in p:
                data = open(p, "rb").read()
                out.append((os.path.relpath(p, SB), len(data), hashlib.sha256(data).hexdigest()[:16]))
    print("[config %s] 命中 %d 个 mp-sql 设置文件" % (tag, len(out)))
    for r, n, h in out:
        print("   %s  size=%d  sha=%s" % (r, n, h))
    if not out:
        print("   （无——说明插件设置仍全默认，未落盘）")
    return out


print("=== 点击前 ===")
before = config_snapshot("before")
print("shot:", shot("d273-10-before-click"))

# 定位「查看计划树」：按钮行里宽度 89 的 JButton
xp = "//div[@class='JButton']"
comps = robot_mod.find_components(xp)
row = [c for c in comps if c.get("height") == 34 and int(c.get("width", 0)) >= 60]
row.sort(key=lambda c: int(c["x"]))
idx = next(i for i, c in enumerate(row) if int(c["width"]) == 89)
screen = robot_mod.component_screen_center("(%s)[%d]" % (xp, idx + 1))
print("「查看计划树」屏幕中心:", screen)

pyautogui.click(screen[0], screen[1])
time.sleep(3.0)
print("shot:", shot("d273-11-after-click"))

# 找新窗口（数据源选择器是模态对话框，会新建窗口）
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
            res.append((u32.GetWindowLongW(hwnd, -16) & 0xFFFFFFFF, hwnd, buf.value,
                        (r.left, r.top, r.right, r.bottom)))
        return True

    u32.EnumWindows(EnumProc(cb), 0)
    return res


ws = windows_for(pid_sandbox)
print("沙盒可见窗口:")
for style, hwnd, title, rect in ws:
    print("   hwnd=%s style=0x%x title=%r rect=%s" % (hwnd, style, title[:60], rect))
