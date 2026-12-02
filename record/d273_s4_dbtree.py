# -*- coding: utf-8 -*-
"""D273 验收：在 Database 工具窗里把 mpj_demo@localhost 连上（双击即建连）。

环境形态：7 个数据源已注册但 runners=0（IDEA 侧未建过连接），
导致 boundConsoleDataSource() 拿不到源，所有 EXPLAIN 都停在「未绑定」。
这一步只建连，不改任何插件设置。
"""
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


# 先看当前 Database 工具窗里的树节点
try:
    nodes = robot_mod.find_components("//div[@class='DatabaseViewTreeComponent']//div")
    print("树节点数:", len(nodes))
    for n in nodes:
        t = n.get("text") or n.get("accessiblename") or ""
        if t.strip():
            print("   ", repr(t[:50]), n.get("x"), n.get("y"), n.get("width"), n.get("height"))
except Exception as e:
    print("树查询失败:", e)

print("shot:", shot("d273-30-dbtree"))
