# -*- coding: utf-8 -*-
"""合成输入的前台护栏与截图小工具（2026-12-14 沙盒全功能验收沉淀）。

三个坑的固化实现：
1. `SetForegroundWindow` 会静默失败 ⇒ 每次键盘/点击前断言「前台是 IDE」；
2. 模态对话框是**独立顶层窗口但同 pid** ⇒ 前台判定按 pid 归属，不按 hwnd 相等
   （否则一有「选择实体 / Trust / Confirm Exit」就误报「抢不到前台」）；
3. 截图是真 1920×1080，多模态看图常被缩成 1600×900 ⇒ 一切坐标按真实像素算，
   看不清就 `crop` 放大，别照看图的坐标点。

用法（探针里）：
    import sys; sys.path.insert(0, r"<repo>/record")
    import gui_guard as g
    g.SHOTS = r"<repo>/build/MPSV-XXX-shots"      # 证据帧落 build 生命周期目录
    g.ensure_front()                               # 抢不到就抛异常，绝不盲打
    g.click(1434, 116)                             # 屏幕物理像素
    g.shot("01-open.png")
    g.crop("01-open.png", (1420, 120, 1920, 300), "01-zoom.png")   # 放大读字

注意：本模块只做「前台 + 输入 + 截图」，不含业务判据；判据与降级口径仍按
SKILL.md「证据分级」「GUI 阻塞的替代收口」两条执行。
"""
import ctypes
import ctypes.wintypes as wintypes
import os
import time

import pyautogui

pyautogui.FAILSAFE = False

_u32 = ctypes.WinDLL("user32", use_last_error=True)
SW_MINIMIZE = 6
SW_MAXIMIZE = 3
HWND_TOPMOST = -1
SWP_NOSIZE, SWP_NOMOVE, SWP_SHOWWINDOW = 0x0001, 0x0002, 0x0040

# 沙盒窗口标题里一定有工程名；换工程时改这里或调用方传 marker
WINDOW_MARKER = "mybatis-plus-sql-visualizer-demo"

SHOTS = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "build", "gui-shots")


def _visible_windows():
    out = []

    @ctypes.WINFUNCTYPE(ctypes.c_bool, wintypes.HWND, wintypes.LPARAM)
    def cb(hwnd, lparam):
        if _u32.IsWindowVisible(hwnd):
            n = _u32.GetWindowTextLengthW(hwnd)
            if n:
                buf = ctypes.create_unicode_buffer(n + 1)
                _u32.GetWindowTextW(hwnd, buf, n + 1)
                out.append((hwnd, buf.value))
        return True

    _u32.EnumWindows(cb, 0)
    return out


def _win_pid(hwnd):
    pid = wintypes.DWORD()
    _u32.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
    return pid.value


def ide_hwnd(marker=None):
    marker = marker or WINDOW_MARKER
    for hwnd, title in _visible_windows():
        if marker in title:
            return hwnd
    raise RuntimeError("沙盒 IDE 窗口未找到（marker=%s）" % marker)


def ide_pid(marker=None):
    return _win_pid(ide_hwnd(marker))


def ensure_front(tries=4, marker=None):
    """最大化 + 置顶 + 抢前台；返回 hwnd。抢不到抛异常（绝不盲打）。

    已有模态在前台时直接返回，不再 raise 主窗（会把对话框顶到后面去）。
    """
    for _ in range(tries):
        hwnd = ide_hwnd(marker)
        pid = _win_pid(hwnd)
        fg = _u32.GetForegroundWindow()
        if fg and _win_pid(fg) == pid:
            return hwnd
        _u32.ShowWindow(hwnd, SW_MAXIMIZE)
        _u32.SetWindowPos(hwnd, HWND_TOPMOST, 0, 0, 0, 0,
                          SWP_NOSIZE | SWP_NOMOVE | SWP_SHOWWINDOW)
        _u32.SetForegroundWindow(hwnd)
        time.sleep(0.35)
        fg = _u32.GetForegroundWindow()
        if fg and _win_pid(fg) == pid:
            return hwnd
        # 兜底：最小化再还原，绕过前台锁
        _u32.ShowWindow(hwnd, SW_MINIMIZE)
        time.sleep(0.2)
        _u32.ShowWindow(hwnd, SW_MAXIMIZE)
        _u32.SetForegroundWindow(hwnd)
        time.sleep(0.3)
        fg = _u32.GetForegroundWindow()
        if fg and _win_pid(fg) == pid:
            return hwnd
    raise RuntimeError("IDE 抢不到前台（GetForegroundWindow 不属于 IDE 进程）")


def shot(name, marker=None):
    """全屏帧（screen 物理像素），落 SHOTS/name。"""
    ensure_front(marker=marker)
    os.makedirs(SHOTS, exist_ok=True)
    path = os.path.join(SHOTS, name)
    pyautogui.screenshot(path)
    return path


def crop(src_name_or_path, box, out_name, scale=3):
    """裁切 + 最近邻放大，用来读工具窗自绘列表/窄标签（robot 读不到文本时）。"""
    from PIL import Image
    src = src_name_or_path
    if not os.path.isabs(src):
        src = os.path.join(SHOTS, src)
    os.makedirs(SHOTS, exist_ok=True)
    out = os.path.join(SHOTS, out_name)
    im = Image.open(src)
    piece = im.crop(box)
    piece = piece.resize((piece.width * scale, piece.height * scale))
    piece.save(out)
    return out


def click(x, y, pause=0.6, marker=None):
    ensure_front(marker=marker)
    pyautogui.click(x, y)
    time.sleep(pause)


def double_click(x, y, pause=1.2, marker=None):
    ensure_front(marker=marker)
    pyautogui.doubleClick(x, y)
    time.sleep(pause)


def hotkey(*keys, pause=0.8, marker=None):
    ensure_front(marker=marker)
    pyautogui.hotkey(*keys)
    time.sleep(pause)


def type_text(text, pause=0.5, interval=0.02, marker=None):
    ensure_front(marker=marker)
    pyautogui.typewrite(text, interval=interval)
    time.sleep(pause)


def press(key, pause=0.6, marker=None):
    ensure_front(marker=marker)
    pyautogui.press(key)
    time.sleep(pause)


def find_action(text, marker=None):
    """Ctrl+Shift+A 搜动作并执行：**要连按两次 Enter**（第一次常被补全列表吃掉）。"""
    hotkey("ctrl", "shift", "a", pause=1.2, marker=marker)
    type_text(text, pause=1.4, marker=marker)
    press("enter", pause=0.9, marker=marker)
    press("enter", pause=2.5, marker=marker)


def clear_field(x, y, marker=None):
    """点进输入框 → Ctrl+A → Delete（残留字符会污染后续 paste）。"""
    click(x, y, pause=0.4, marker=marker)
    hotkey("ctrl", "a", pause=0.25, marker=marker)
    press("delete", pause=0.6, marker=marker)
