# -*- coding: utf-8 -*-
"""D273 验收：沙盒置前 + 最大化（全屏）+ 置顶，并打印主窗口矩形。"""
import ctypes
import time
from ctypes import wintypes

ctypes.windll.shcore.SetProcessDpiAwareness(2)
u32 = ctypes.windll.user32
k32 = ctypes.windll.kernel32

PID = 54548

EnumProc = ctypes.WINFUNCTYPE(ctypes.c_bool, wintypes.HWND, wintypes.LPARAM)


def windows():
    out = []

    def cb(hwnd, lparam):
        pid = wintypes.DWORD()
        u32.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
        if pid.value != PID:
            return True
        if not u32.IsWindowVisible(hwnd):
            return True
        r = wintypes.RECT()
        u32.GetWindowRect(hwnd, ctypes.byref(r))
        w, h = r.right - r.left, r.bottom - r.top
        buf = ctypes.create_unicode_buffer(256)
        u32.GetWindowTextW(hwnd, buf, 256)
        out.append((w * h, hwnd, buf.value, (r.left, r.top, r.right, r.bottom)))
        return True

    u32.EnumWindows(EnumProc(cb), 0)
    out.sort(reverse=True)
    return out


ws = windows()
print("windows for pid", PID, ":")
for a, hwnd, title, rect in ws[:8]:
    print("  hwnd=%s area=%s title=%r rect=%s" % (hwnd, a, title[:70], rect))
if not ws:
    raise SystemExit("no visible window for pid %s" % PID)

hwnd = ws[0][1]
# 1) 显示到前台并最大化
u32.ShowWindow(wintypes.HWND(hwnd), 3)  # SW_MAXIMIZE
time.sleep(0.5)
fg = u32.GetForegroundWindow()
fg_thread = u32.GetWindowThreadProcessId(wintypes.HWND(fg), None)
my_thread = k32.GetCurrentThreadId()
u32.AttachThreadInput(my_thread, fg_thread, True)
u32.SetForegroundWindow(wintypes.HWND(hwnd))
u32.AttachThreadInput(my_thread, fg_thread, False)
time.sleep(0.4)
# 2) 置顶
u32.SetWindowPos.argtypes = [ctypes.c_void_p, ctypes.c_void_p, ctypes.c_int, ctypes.c_int,
                             ctypes.c_int, ctypes.c_int, ctypes.c_uint]
u32.SetWindowPos(ctypes.c_void_p(hwnd), ctypes.c_void_p(-1), 0, 0, 0, 0, 0x0001 | 0x0002 | 0x0010)
time.sleep(0.6)

fg = u32.GetForegroundWindow()
buf = ctypes.create_unicode_buffer(256)
u32.GetWindowTextW(fg, buf, 256)
ex = u32.GetWindowLongW(wintypes.HWND(hwnd), -20)
r = wintypes.RECT()
u32.GetWindowRect(hwnd, ctypes.byref(r))
print("fg now: %r" % buf.value[:70])
print("hwnd=%s exstyle=0x%x topmost=%s rect=%s size=%sx%s" % (
    hwnd, ex & 0xFFFFFFFF, bool(ex & 0x8), (r.left, r.top, r.right, r.bottom),
    r.right - r.left, r.bottom - r.top))
