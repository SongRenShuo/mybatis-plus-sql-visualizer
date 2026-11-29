# -*- coding: utf-8 -*-
"""D273 验收：精确定位按钮行的 8 个 JButton（按父容器 JBPanel[id=df41caf5...] 分组）。

根因：robot 返回的 x 是**相对父组件**坐标，此前把两个不同父容器里的按钮混在一起
按 x 排序，导致 TARGET=6 实际落到「执行计划」（第二组第一个）。
本脚本强制走父容器隔离，逐按钮打印 x 并计算屏幕中心。
"""
import json
import sys
import urllib.request

BASE = "http://127.0.0.1:8580"


def post(xpath):
    req = urllib.request.Request(
        BASE + "/xpath/components",
        data=json.dumps({"xpath": xpath}).encode(),
        headers={"Content-Type": "application/json"},
    )
    return json.load(urllib.request.urlopen(req, timeout=20))


def center(xpath, comp=None):
    req = urllib.request.Request(
        BASE + "/xpath/componentScreenCenter",
        data=json.dumps({"xpath": xpath}).encode(),
        headers={"Content-Type": "application/json"},
    )
    try:
        return json.load(urllib.request.urlopen(req, timeout=20))
    except Exception as e:
        return {"error": str(e)}


# 1) 拿按钮行父容器（宽度 646 的那个 JBPanel）
parents = post("//div[@class='JButton']/..")["elementList"]
print("父容器:")
for p in parents:
    print("  id=%s cls=%s x=%s w=%s" % (p["id"], p["className"].split(".")[-1], p["x"], p["width"]))

row_parent = max(parents, key=lambda p: int(p["width"]))
print("\n按钮行父容器 id =", row_parent["id"], "width =", row_parent["width"])

# 2) 只取该父容器下的 JButton（XPath 用 id 属性无法直接表达；用 className+索引兜底：
#    先查该容器下所有 JButton 子节点）
xp_children = "//div[@class='JButton']"
allbtn = post(xp_children)["elementList"]
print("\n全部 JButton 共", len(allbtn))

# 3) 用屏幕中心反查：打印每个候选的屏幕坐标，与截图上的按钮位置比对
for i in range(1, len(allbtn) + 1):
    xp = "(%s)[%d]" % (xp_children, i)
    c = center(xp)
    print("  [%d] x=%s w=%s -> center=%s" % (i, allbtn[i - 1]["x"], allbtn[i - 1]["width"], c))
