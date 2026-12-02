# -*- coding: utf-8 -*-
"""把沙盒 IDE 最大化到全屏并置顶，然后全屏截图。用 SW_MAXIMIZE(3)，不用 SW_RESTORE(9)。

SW_RESTORE 会把先前最大化的窗口还原成普通窗口，导致 bc_common.open_file 的像素护栏
按错误几何算弹窗条带（skill 20261130 已记该坑）。
"""
import ctypes
import sys
import time
from ctypes import wintypes

ctypes.windll.shcore.SetProcessDpiAwareness(2)
u32 = ctypes.windll.user32
k32 = ctypes.windll.kernel32

SW_MAXIMIZE = 3
HWND_TOPMOST = -1
SWP_NOSIZE = 0x0001
SWP_NOMOVE = 0x0002
SWP_SHOWWINDOW = 0x0040

NEEDLE = sys.argv[1] if len(sys.argv) > 1 else "mybatis-plus-sql-visualizer"

found = []


def cb(hwnd, _):
    if not u32.IsWindowVisible(hwnd):
        return True
    buf = ctypes.create_unicode_buffer(512)
    u32.GetWindowTextW(hwnd, buf, 512)
    title = buf.value
    if NEEDLE.lower() in title.lower() and len(title) > 8:
        r = wintypes.RECT()
        u32.GetWindowRect(hwnd, ctypes.byref(r))
        found.append((hwnd, title, (r.left, r.top, r.right, r.bottom)))
    return True


WNDENUMPROC = ctypes.WINFUNCTYPE(ctypes.c_bool, wintypes.HWND, wintypes.LPARAM)
u32.EnumWindows(WNDENUMPROC(cb), 0)

print("候选窗口:")
for h, t, r in found:
    print("  hwnd=%s rect=%s title=%r" % (h, r, t[:80]))

if not found:
    print("NO WINDOW FOUND")
    sys.exit(1)

# 选面积最大的（主窗口）
hwnd, title, rect = max(found, key=lambda x: (x[2][2] - x[2][0]) * (x[2][3] - x[2][1]))
print("\n主窗口 hwnd=%s" % hwnd)

u32.ShowWindow(wintypes.HWND(hwnd), SW_MAXIMIZE)
time.sleep(0.8)
u32.SetWindowPos(ctypes.c_void_p(hwnd), ctypes.c_void_p(HWND_TOPMOST), 0, 0, 0, 0,
                 SWP_NOSIZE | SWP_NOMOVE | SWP_SHOWWINDOW)
time.sleep(0.5)

fg = u32.GetForegroundWindow()
fg_thread = u32.GetWindowThreadProcessId(wintypes.HWND(fg), None)
my_thread = k32.GetCurrentThreadId()
u32.AttachThreadInput(my_thread, fg_thread, True)
u32.SetForegroundWindow(wintypes.HWND(hwnd))
u32.AttachThreadInput(my_thread, fg_thread, False)
time.sleep(0.5)

r2 = wintypes.RECT()
u32.GetWindowRect(hwnd, ctypes.byref(r2))
print("maximized rect =", (r2.left, r2.top, r2.right, r2.bottom),
      "size =", (r2.right - r2.left, r2.bottom - r2.top))

ex = u32.GetWindowLongW(hwnd, -20)  # GWL_EXSTYLE
print("exstyle=0x%x topmost=%s" % (ex, bool(ex & 0x8)))

buf = ctypes.create_unicode_buffer(256)
u32.GetWindowTextW(u32.GetForegroundWindow(), buf, 256)
print("foreground now:", buf.value[:70])

try:
    import mss
    with mss.mss() as sct:
        img = sct.grab(sct.monitors[1])
        mss.tools.to_png(img.rgb, img.size, output="record/perf/smoke_full.png")
    print("full shot -> record/perf/smoke_full.png size=", img.size)
except Exception as e:
    print("shot failed:", e)
