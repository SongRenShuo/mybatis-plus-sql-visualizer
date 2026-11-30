# -*- coding: utf-8 -*-
"""D273 验收：按屏幕坐标（而非 DOM 顺序）定位「查看计划树」。

教训（本会话第二次踩）：robot 返回的 DOM 顺序会随面板状态漂移
（新出现的按钮插到 DOM[1]），按 DOM 索引点击必然误点。
稳固判据＝**按钮行 y≈322、宽 89 的第二个按钮**：
  宽 89 的只有两个 ——「关键字换行」(x=1031) 与「查看计划树」(x=1276)。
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
SETTINGS = os.path.join(SB, "config", "options", "mp-sql-visualizer.xml")


def shot(name):
    with mss.MSS() as s:
        m = s.monitors[1]
        img = s.grab({"left": m["left"], "top": m["top"], "width": m["width"], "height": m["height"]})
        p = os.path.join(OUT, name + ".png")
        mss.tools.to_png(img.rgb, img.size, output=p)
        return p


def dump(tag):
    if os.path.exists(SETTINGS):
        t = open(SETTINGS, encoding="utf-8").read()
        print("[%s] sha=%s" % (tag, hashlib.sha256(t.encode()).hexdigest()[:16]))
        print("    " + t.strip().replace("\n", "\n    "))
        return hashlib.sha256(t.encode()).hexdigest()
    print("[%s] 文件不存在" % tag)
    return None


def locate_buttons():
    """返回按钮行的 (screen_x, screen_y, width) 列表，按 screen_x 升序。"""
    xp = "//div[@class='JButton']"
    comps = robot_mod.find_components(xp)
    out = []
    for i in range(1, len(comps) + 1):
        c = comps[i - 1]
        if c.get("height") != 34 or int(c.get("width", 0)) < 60:
            continue
        try:
            xy = robot_mod.component_screen_center("(%s)[%d]" % (xp, i))
        except Exception:
            continue
        if xy and abs(xy[1] - 322) <= 6:
            out.append((xy[0], xy[1], int(c["width"])))
    out.sort()
    return out


print("=== 定位 ===")
btns = locate_buttons()
for i, (x, y, w) in enumerate(btns):
    print("  [%d] x=%s y=%s w=%s" % (i, x, y, w))

wide = [b for b in btns if b[2] == 89]
print("宽 89 的按钮:", wide)
assert len(wide) == 2, "宽 89 的按钮应恰为 2 个（关键字换行 / 查看计划树），实际 %d" % len(wide)
plan_tree = wide[1]  # 第二个 = 查看计划树
print(">>> 目标「查看计划树」=", plan_tree)

print("\n=== 点击前 ===")
before = dump("BEFORE")
print("shot:", shot("d273-80-before"))

pyautogui.click(plan_tree[0], plan_tree[1])
print("已点击 (%d,%d)" % (plan_tree[0], plan_tree[1]))
time.sleep(9.0)
print("shot:", shot("d273-81-after"))

print("\n=== 点击后 ===")
after = dump("AFTER")
print("\n结论：配置%s" % ("零写入（前后 sha 相同）" if before == after else "有变化——需逐字段核对"))
