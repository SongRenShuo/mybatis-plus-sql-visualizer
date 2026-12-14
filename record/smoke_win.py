# -*- coding: utf-8 -*-
"""沙盒 IDE 窗口定位/截图/操作的小工具集（不依赖 bc_common 的 dev 树路径假设）。"""
import ctypes, time
from ctypes import wintypes

ctypes.windll.shcore.SetProcessDpiAwareness(2)
u32 = ctypes.windll.user32
k32 = ctypes.windll.kernel32

NEEDLE = "mybatis-plus-sql-visualizer-demo"

def find_ide():
    """返回 (hwnd, rect(l,t,r,b), title)。取标题含 NEEDLE 且面积最大的可见窗口。"""
    found = []
    def cb(hwnd, _):
        if not u32.IsWindowVisible(hwnd):
            return True
        buf = ctypes.create_unicode_buffer(512)
        u32.GetWindowTextW(hwnd, buf, 512)
        t = buf.value
        if NEEDLE.lower() in t.lower():
            r = wintypes.RECT()
            u32.GetWindowRect(hwnd, ctypes.byref(r))
            found.append((hwnd, (r.left, r.top, r.right, r.bottom), t))
        return True
    WNDENUMPROC = ctypes.WINFUNCTYPE(ctypes.c_bool, wintypes.HWND, wintypes.LPARAM)
    u32.EnumWindows(WNDENUMPROC(cb), 0)
    if not found:
        raise RuntimeError("沙盒 IDE 窗口未找到")
    return max(found, key=lambda x: (x[1][2]-x[1][0])*(x[1][3]-x[1][1]))

def shot(name):
    import mss
    with mss.MSS() as sct:
        img = sct.grab(sct.monitors[1])
        out = "record/perf/%s.png" % name
        mss.tools.to_png(img.rgb, img.size, output=out)
    return out

def focus_editor(rect, fx=0.42, fy=0.45):
    import pyautogui
    cx = rect[0] + int((rect[2]-rect[0]) * fx)
    cy = rect[1] + int((rect[3]-rect[1]) * fy)
    pyautogui.click(cx, cy)
    time.sleep(0.4)
    return cx, cy

if __name__ == "__main__":
    import sys
    hwnd, rect, title = find_ide()
    print("hwnd=%s rect=%s" % (hwnd, rect))
    print("title=%r" % title[:90])
    print("size=", (rect[2]-rect[0], rect[3]-rect[1]))
    if len(sys.argv) > 1 and sys.argv[1] == "shot":
        print(shot(sys.argv[2] if len(sys.argv) > 2 else "now"))
