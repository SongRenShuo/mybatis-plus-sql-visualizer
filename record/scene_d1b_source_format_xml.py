# -*- coding: utf-8 -*-
"""D1b 源码 SQL 就地格式化——mapper XML 语句体（T-DemoAssetGap）。

与 scene_d1_source_format_annot.py 配对：source-format 文档页写了「两种形态」，
注解串接那张已录，本脚本录 XML 语句体那张。

分镜（约 11 秒）：
1. 光标停在「一行压到底」的 <insert> 语句体内（Fr0068MessyMapper.xml:17）
   停 1.3s，画面里同时能看到第 22 行关键字黏连的 <update>，比对样本丰富
2. Ctrl+Alt+L（FR-0068 条件接管）就地格式化
3. INSERT 展开成逐列多行；动态标签（本文件是静态 SQL，另有 Fr0068DynamicTagMapper 覆盖）
4. Ctrl+Z 单步回退 —— 证明「一笔可撤销命令」
5. 首尾帧一致，循环无跳

靶子：demo 仓 mybatis-visualizer-group-orm/mybatis-plus-demo/
      src/test/resources/fr0068/Fr0068MessyMapper.xml:17
      —— FR-0068 专用 XML 乱写法夹具（INSERT 一行压到底、逗号后无空格）

环境前置（prep 已完成）：
- 窗口 (140,25,1370,984) 左移避开通州区；录制区 (148,26,1354,974) 右边界 1502
- 工具窗已隐藏、方言通知已「本项目不再提示」、Alma 浮层已隐藏
- 目标文件已打开、滚到顶部（第 17 行在窗口内 y≈549）

坑位对齐：15（菜单溢出 → 改快捷键）/ 52（裸屏无光标，靠写回撑时长）/ 27（收尾别停代码上）

用法：python scene_d1b_source_format_xml.py
"""
import sys
import time

from gifkit import Recorder, click, keys, move, shot, wait_stable

REGION = (148, 26, 1354, 974)
OUT = "perf/d1b_source_format_xml.mp4"

# 第 17 行 <insert> 语句体内容的屏幕点击点：窗口内 (700, 549) + REGION origin
STMT_CLICK = (148 + 700, 26 + 549)

# 自检观察区：编辑器正文
WATCH = (200, 200, 1150, 700)


def main():
    from verify import Guard

    shot(REGION, "perf/_d1b_pre.png")
    g = Guard()
    g.mark("editor", region=WATCH)
    print("pre-flight shot: perf/_d1b_pre.png")

    r = Recorder(REGION, OUT)
    time.sleep(1.2)
    r.start()
    time.sleep(0.45)

    # 1) 光标落到 <insert> 语句体内，停 1.3s 看压扁形态
    click(*STMT_CLICK, move_dur=0.38)
    time.sleep(1.3)

    # 2+3) Ctrl+Alt+L 就地格式化 → 展开
    keys("ctrl", "alt", "l")
    print("stable wait:", wait_stable(REGION))
    time.sleep(2.4)

    # 4) Ctrl+Z 单步回退
    keys("ctrl", "z")
    time.sleep(1.5)

    # 收尾：鼠标移到编辑器右下空白（避开代码）
    move(REGION[0] + 1150, REGION[1] + 860, dur=0.4)
    time.sleep(0.9)

    print("frames:", r.stop())
    return 0


if __name__ == "__main__":
    sys.exit(main())
