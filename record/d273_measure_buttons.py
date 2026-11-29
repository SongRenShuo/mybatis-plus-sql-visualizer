# -*- coding: utf-8 -*-
"""D273 验收：精确测量按钮行 8 个 JButton 的屏幕中心。

关键教训：robot 返回的 x 是**相对父组件**坐标；`(//div[@class='JButton'])[N]`
按 DOM 顺序索引，而 DOM 顺序未必等于 x 顺序。本脚本一次打全，按屏幕中心与
截图位置（1254~1329 = 查看计划树）比对确认。
"""
import sys

sys.path.insert(0, r"F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer\record")
sys.path.insert(0, r"F:\code\Java\Gitee\SongRenShuo\mybatis-plus-sql-visualizer\record\lib")
import robot as robot_mod  # noqa: E402

xp = "//div[@class='JButton']"
comps = robot_mod.find_components(xp)
print("DOM 顺序逐一测屏幕中心：")
for i in range(1, len(comps) + 1):
    c = comps[i - 1]
    try:
        xy = robot_mod.component_screen_center("(%s)[%d]" % (xp, i))
    except Exception as e:
        xy = "ERR:%s" % e
    print("  DOM[%2d]  relX=%3s w=%3s h=%2s -> screen=%s"
          % (i, c["x"], c["width"], c["height"], xy))
