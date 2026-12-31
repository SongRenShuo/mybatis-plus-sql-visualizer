# -*- coding: utf-8 -*-
"""D2 独立 SQL 预览工作台（T-DemoAssetGap）。

文档页：features/sql-preview-workbench.md（零素材页，86 行）
卖点一句话：不打开工程文件也能调 SQL —— 贴进来，解析，看结果。

## 分镜（约 12 秒）
1. 工作台已就绪（前置：工具窗已创建 → manager 已初始化）
2. 键盘输入一段 SQL 进输入区
3. 点「解析预览」（robot.click_component 精确定位）
4. 下方出参数行（#{...} 逐个列成可填框）+ 性能建议行
5. 收尾鼠标移开

## 前置（本脚本不负责摆，超出去就报错）
- 沙盒起好、窗口 (140,25,1370,984)、浮层清干净
- **SQL Visualizer 工具窗已创建并被 `Alt+Shift+P` 切到「SQL 预览」页**
  （manager 懒创建：不先建工具窗，快捷键静默失效 —— 见 skill 坑 91）
- 编辑器与工具窗的分隔条位置已确定（本片用默认宽度）

## 两阶段用法
    第一步  python scene_d2_sql_preview_workbench.py --check
            只做前置自检 + 抓图 perf/_d2_check.png，不录制
    第二步  python scene_d2_sql_preview_workbench.py

坑位对齐：52（裸屏无光标 → 靠解析后结果变化撑时长）/ 27（收尾别停代码上）/ 90-91（paste 语义、静默失效）
"""
import sys
import time

import robot
from gifkit import Recorder, click, keys, move, paste, shot, wait_stable

REGION = (148, 26, 1354, 974)
OUT = "perf/d2_sql_preview_workbench.mp4"

# 工作台工具栏按钮：全部走 robot 组件身份定位，不写死坐标（skill 定位优先序第 1 项）
XP_PARSE = "//div[@accessiblename='解析预览']"
XP_CLEAR = "//div[@accessiblename='清空']"
# 工作台输入区。踩过的坑（2026-12-31）：
#   ✗ @class 精确匹配 → robot 的 XPath 引擎返回 0，必须 contains(@class,...)
#   ✗ [last()] / @width<1000 属性谓词 → 不支持
#   ✗ 序号索引 [2] → 组件树随内容变化（实测 3 个 EditorComponentImpl，序号会漂）
#   ✗ 语义嵌套 SqlPreview —— 清空后该类名组件消失（0 命中）
#   ✓ 语义嵌套 SqlStandalonePreviewPanel（面板的固定类名，祖先链里实测在）—— 唯一命中
XP_INPUT = "//div[contains(@class,'SqlStandalonePreviewPanel')]//div[contains(@class,'EditorComponentImpl')]"


def find_input_area():
    """返回工作台输入区组件。"""
    comp = robot.find_one(XP_INPUT)
    if comp is None:
        raise LookupError("输入区组件查不到")
    return comp

# 靶子 SQL：命中 SELECT * 静态检查 + 两个具名参数
SQL = "SELECT * FROM t_user WHERE name LIKE #{keyword} AND status = #{status} ORDER BY id DESC"


def _precheck():
    """前置自检：工作台输入区在不在、解析按钮在不在。"""
    ok = True
    try:
        c = robot.find_one(XP_PARSE)
        print(f"  [OK ] 解析预览按钮 {c.get('x')},{c.get('y')} {c.get('width')}x{c.get('height')}")
    except Exception as e:
        print(f"  [FAIL] 解析预览按钮查不到：{e}")
        ok = False
    try:
        box = find_input_area()
        print(f"  [OK ] 输入区 {box['x']},{box['y']} {box['width']}x{box['height']}")
    except Exception as e:
        print(f"  [FAIL] 输入区查不到：{e}")
        ok = False
    return ok


def main():
    mode = "check" if "--check" in sys.argv else "record"

    print("=== 前置自检 ===")
    if not _precheck():
        print("前置不满足，退出。先把工具窗打开并切到「SQL 预览」页。")
        return 2

    shot(REGION, "perf/_d2_check.png")
    print("check shot: perf/_d2_check.png")
    if mode == "check":
        return 0

    from verify import Guard

    r = Recorder(REGION, OUT)
    time.sleep(1.2)
    r.start()
    time.sleep(0.45)

    # 1) 输入 SQL：先点进输入区确保焦点，再粘贴
    robot.click_component(XP_INPUT)   # 走 robot 的祖先链累加，别自己算坐标
    time.sleep(0.5)
    paste(SQL)
    time.sleep(1.1)

    # 2) 点「解析预览」——robot 组件身份定位
    robot.click_component(XP_PARSE)
    # 片段解析约 0.8s 静默（SqlPreviewDialog 400ms×2），不能急
    print("stable wait:", wait_stable(REGION))
    time.sleep(2.6)

    # 3) 光标移到参数行区域停一下，让观众看清
    move(REGION[0] + 300, REGION[1] + 500, dur=0.35)
    time.sleep(1.4)

    # 4) 收尾：点「清空」回到空态 → 首尾一致，循环无缝
    robot.click_component(XP_CLEAR)
    time.sleep(1.2)

    # 5) 鼠标移到空白处
    move(REGION[0] + 1200, REGION[1] + 900, dur=0.4)
    time.sleep(0.9)

    print("frames:", r.stop())
    return 0


if __name__ == "__main__":
    sys.exit(main())
