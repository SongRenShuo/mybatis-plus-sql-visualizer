# -*- coding: utf-8 -*-
"""D1 源码 SQL 就地格式化——注解串接（T-DemoAssetGap）。

分镜（约 11 秒）：
1. 光标停在「一行压到底」的 @Select 注解内（AnnoMessySqlMapper.selectOneLongLine，第 26 行）
   停 1.3s，让观众看清格式化前有多乱（10 列名挤一行、逗号后无空格、末尾 WHERE 被右缘截断）
2. 按 Ctrl+Alt+L（FR-0068 条件接管：光标在注解 SQL 内就地格式化）
3. SQL 展开成逐列多行，停 2.4s
4. Ctrl+Z 单步回退 —— 证明「一笔可撤销命令」，停 1.5s
5. 首尾帧一致：回退后即起始形态，循环无跳

为什么用快捷键而不是右键菜单（本轮实测结论，已回填 skill 坑 15）：
- 菜单项「格式化注解/XML 中的 SQL」是 anchor=last，菜单全高约 900px 向下展开；
  本轮目标在文件第 26 行、文件仅 36 行，Ctrl+Home 后目标行仍在视口下部（y≈658），
  菜单末项被窗口下缘削掉，实测不可点
- Ctrl+Alt+L 正是 FR-0068 的主卖点（接管平台 Reformat Code），演示价值更高

靶子：demo 仓 mybatis-visualizer-group-orm/mybatis-plus-demo/
      src/test/java/cn/song/fr0068format/AnnoMessySqlMapper.java:26

环境前置（prep 已完成，脚本不重复做）：
- 沙盒已起、窗口 (277,25,1370,984)、工具窗隐藏、横幅与浮层已清
- 目标文件已打开、滚到顶部（第 26 行在窗口内 y≈658）

坑位对齐：15（菜单溢出，改用快捷键）/ 52（裸屏无光标，靠写回撑时长）/ 27（收尾别停代码上）

用法：python scene_d1_source_format_annot.py
"""
import sys
import time

from gifkit import Recorder, click, keys, move, shot, wait_stable

REGION = (148, 26, 1354, 974)   # 窗口左移到 x=140 后内缩 8px，右边界 1502 避开通州区
OUT = "perf/d1_source_format_annot.mp4"

# 第 26 行 @Select 注解内容：窗口内 (700, 658) + REGION origin → (985, 684)
ANNOT_CLICK = (148 + 700, 26 + 406)   # 第 26 行 @Select 内容（搜索定位到视口中上部 y≈406）

# 自检观察区：编辑器正文（避开 gutter 与右侧滚动条）
WATCH = (340, 200, 1150, 700)


def main():
    from verify import Guard

    shot(REGION, "perf/_d1_pre.png")
    g = Guard()
    g.mark("editor", region=WATCH)
    print("pre-flight shot: perf/_d1_pre.png")

    r = Recorder(REGION, OUT)
    time.sleep(1.2)
    r.start()
    time.sleep(0.45)

    # 1) 光标落到注解 SQL 内，停 1.3s 看压扁形态
    click(*ANNOT_CLICK, move_dur=0.38)
    time.sleep(1.3)

    # 2+3) Ctrl+Alt+L 就地格式化 → 展开
    keys("ctrl", "alt", "l")
    print("stable wait:", wait_stable(REGION))
    time.sleep(2.4)

    # 4) Ctrl+Z 单步回退
    keys("ctrl", "z")
    time.sleep(1.5)

    # 收尾：鼠标移到编辑器右下空白（避开代码与滚动条）
    move(REGION[0] + 1150, REGION[1] + 860, dur=0.4)
    time.sleep(0.9)

    print("frames:", r.stop())
    return 0


if __name__ == "__main__":
    sys.exit(main())
