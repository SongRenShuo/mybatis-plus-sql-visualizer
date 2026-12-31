# -*- coding: utf-8 -*-
"""D3 annotation-preview —— 注解 SQL 当模版（${ew.customSqlSegment}）的调用处入口。

文档页：features/annotation-preview.md「注解 SQL 当模版」节（hero 只演示注解行入口，
       调用处入口完全没有图 —— 这正是该节的核心）。

卖点：注解里写 `${ew.customSqlSegment}` 只是模版；在调用处的 wrapper 链上点 gutter 图标，
      wrapper 的条件片段就填进注解骨架 —— 列清单以注解写的为准，不会退化成实体全列。

分镜（约 10 秒）：
1. 视口停在 AnnoEwAcceptService.preview()：QueryWrapper 链（26-28 行）+ 调用行（29 行）
2. 鼠标移到第 26 行（wrapper 链起始行）的 gutter 图标，停一拍
3. 点击 → 预览弹窗出现（~1190×702）
4. 鼠标在 SQL 产物区滑过：SELECT id, order_no, status FROM t_order t1 WHERE (order_no = ? AND status = 1)
5. Esc 关闭 → 回到初始态（首尾一致）

靶子：demo 仓
  mybatis-visualizer-group-orm/mybatis-plus-demo/src/main/java/cn/song/mybatisplusdemo/accept/AnnoEwAcceptService.java
  - 第 26 行 QueryWrapper<Order> qw = new QueryWrapper<>();
  - 第 27 行 qw.eq(orderNo != null && !orderNo.isEmpty(), "order_no", orderNo);
  - 第 28 行 qw.eq("status", 1);
  - 第 29 行 mapper.selectByAnnotationEw(qw);
  Mapper：AnnoEwAcceptMapper.selectByAnnotationEw(@Param("ew") Wrapper<Order> ew)
         @Select("select id, order_no, status from t_order t1 ${ew.customSqlSegment}")

## 实测入口（2026-12-31，与文档措辞有出入，以实测为准）
- **gutter 图标在第 26 行**（wrapper 链起始行），不是文档写的调用行（29 行没有图标）。
- 点它 → 得到**注解骨架**产物（三列 + t_order t1 + wrapper WHERE）。
- 光标在 28 行按 Alt+Shift+Q → 得到**实体全列**（普通 wrapper 链，不是注解模版链）。
- 光标在 29 行按 Alt+Shift+Q → 「未在光标处找到可预览的 SQL 源」。

## 前置（脚本不负责摆，超出去就报错）
- AnnoEwAcceptService.java 已打开；视口显示第 26-29 行（第 26 行在 y≈366）
- 无弹窗；工具窗已隐藏

## 两阶段用法
    python scene_d3_annotation_preview_template.py --check   # 只自检 + 抓图
    python scene_d3_annotation_preview_template.py
"""
import sys
import time

from gifkit import Recorder, click, find_gutter_icons, move, pyautogui, shot

REGION = (148, 26, 1354, 974)
OUT = "perf/d3_annotation_preview_template.mp4"

# 第 26 行 gutter 图标的 y（region 相对）—— 实测视口下的基准值，±30 容差内动态取最近者
CHAIN_GUTTER_Y = 366
# gutter 图标所在条带（窗口左移到 140 后：stripe 47px + 行号区 → region 相对 x 60~120）
STRIP_X = (60, 120)

XP_PREVIEW = "//div[contains(@accessiblename,'SQL Visualizer')]"


def _preview_open():
    """预览弹窗是否在场：SQL Visualizer 组件里有宽度 > 500 的（stripe 按钮只有 47 宽）。"""
    import robot
    cs = robot.find_components(XP_PREVIEW)
    return any(c.get("width", 0) > 500 for c in cs)


def find_chain_gutter_icon():
    """找第 26 行（wrapper 链起始行）的 gutter 图标，返回 (x, y) region 相对坐标。"""
    shot(REGION, "perf/_d3_probe.png")
    icons = find_gutter_icons("perf/_d3_probe.png", strip_x=STRIP_X,
                              y_range=(100, 900), gap=25)
    if not icons:
        raise LookupError("gutter 图标一个都没检测到（视口/缩放变了？）")
    cand = min(icons, key=lambda t: abs(t[0] - CHAIN_GUTTER_Y))
    if abs(cand[0] - CHAIN_GUTTER_Y) > 30:
        raise LookupError(f"最近的 gutter 图标在 y={cand[0]}，离基准 {CHAIN_GUTTER_Y} 太远：{icons}")
    return cand[1], cand[0]


def main():
    mode = "check" if "--check" in sys.argv else "record"

    print("=== 前置自检 ===")
    if _preview_open():
        print("  [FAIL] 已经有预览弹窗开着，先关掉")
        return 2
    try:
        gx, gy = find_chain_gutter_icon()
        print(f"  [OK ] 第 26 行 gutter 图标 region=({gx},{gy}) → 屏幕 ({REGION[0]+gx},{REGION[1]+gy})")
    except Exception as e:
        print(f"  [FAIL] {e}")
        return 2
    shot(REGION, "perf/_d3_check.png")
    print("check shot: perf/_d3_check.png")
    if mode == "check":
        return 0

    # 开录前把鼠标移到中性位置并等 hover 高亮消退（否则首帧带 gutter hover 高亮、末帧没有 → seam 0.46）
    move(REGION[0] + 1150, REGION[1] + 880, dur=0.3)
    time.sleep(1.0)

    r = Recorder(REGION, OUT)
    time.sleep(1.2)
    r.start()
    time.sleep(0.45)

    # 1) 鼠标移到 gutter 图标上，停一拍（观众看清入口在哪）
    move(REGION[0] + gx, REGION[1] + gy, dur=0.5)
    time.sleep(0.9)

    # 2) 点 gutter 图标 → 预览弹窗
    click(REGION[0] + gx, REGION[1] + gy, move_dur=0.15)
    time.sleep(2.8)
    if not _preview_open():
        print("  [FAIL] 点了 gutter 图标但预览没出现，中止")
        print("frames:", r.stop())
        return 3
    print("  [OK ] 预览弹窗已出现")

    # 3) 鼠标在 SQL 产物区滑过
    move(REGION[0] + 700, REGION[1] + 330, dur=0.7)
    move(REGION[0] + 700, REGION[1] + 430, dur=0.7)
    time.sleep(0.8)

    # 4) Esc 关闭 → 回到初始态（首尾一致）
    pyautogui.press("escape")
    time.sleep(1.4)

    # 5) 鼠标移开
    move(REGION[0] + 1150, REGION[1] + 880, dur=0.4)
    time.sleep(0.8)

    print("frames:", r.stop())
    return 0


if __name__ == "__main__":
    sys.exit(main())
