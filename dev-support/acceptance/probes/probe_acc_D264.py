# -*- coding: utf-8 -*-
"""验收 2.3 D264 七形态（重跑版）：**落点自检**——行内容不含 selectJoinList 就拒绝执行。

教训：上一版按写死行号 goto，demo 文件被插入空行导致行号漂移，d/e/g 落到了注释行，
被误判成「三形态零预览」。本版每条执行前先读磁盘核对落点行。
"""
import json
import os
import sys
import time

REPO = r'F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer'
DEMO = r'F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer-demo'
for p in (REPO + '/dev-support/acceptance', REPO + '/dev-support/acceptance/probes', REPO + '/record'):
    if p not in sys.path:
        sys.path.insert(0, p)

import bc_common as bc
import demo_layout  # T-DemoLayoutSync：demo 仓物理布局双探测

bc.DEV_TREE = REPO
bc.SHOTS_DIR = os.path.join(REPO, 'build', 'accept-243', 'shots')
os.makedirs(bc.SHOTS_DIR, exist_ok=True)
bc.DEMO_ROOT = DEMO
os.environ['BC_SANDBOX'] = 'IU-2024.3.7.1'
LOCK = REPO + '/.intellijPlatform/sandbox/mybatis-plus-sql-visualizer/IU-2024.3.7.1/config/.lock'
bc.sandbox_pid = lambda: int(open(LOCK).read().strip())

import pyautogui  # noqa: E402
from clipread import read_clip  # noqa: E402

import ctypes  # noqa: E402
_u32 = ctypes.windll.user32


def kill_previews(pid):
    """用 WM_CLOSE 关掉该进程下所有非主窗窗口（预览是无边框窗，点 Esc 路线会落空）。"""
    killed = 0
    for hwnd, wpid, _title, r in list(bc.windows()):
        if wpid != pid:
            continue
        if (r[2] - r[0]) >= 1600 and (r[3] - r[1]) >= 950:
            continue
        _u32.PostMessageW(hwnd, 0x0010, 0, 0)
        killed += 1
    return killed


def residue(pid):
    return [r for hwnd, wpid, _t, r in bc.windows()
            if wpid == pid and not ((r[2] - r[0]) >= 1600 and (r[3] - r[1]) >= 950)]

XP = "//div[@class='EditorComponentImpl']"
REL = demo_layout.relative_path(DEMO, 'custom-wrapper-demo', 'src', 'main', 'java',
                                'cn', 'song', 'customwrapperdemo', 'service',
                                'WrapperToolClassQueryService.java')
QUERY = 'customwrapperdemo/service/WrapperToolClassQueryService.java'
ITEMS = [('D264-a', 39, 'viaSingleLayerHelper'), ('D264-b', 50, 'viaNestedHelperTwoLevels'),
         ('D264-c', 61, 'viaHelperReturnReassigned'), ('D264-d', 70, 'viaHelperBuildsWrapper'),
         ('D264-e', 81, 'viaHelperLocalAlias'), ('D264-f', 99, 'viaConditionalHelper'),
         ('D264-g', 110, 'viaStaticImportHelper')]


def read_preview():
    comps = bc.robot_mod.find_components(XP)
    if len(comps) < 2:
        return None
    xy = bc.robot_mod.component_screen_center("(%s)[%d]" % (XP, len(comps)), comp=comps[-1])
    pyautogui.click(*xy)
    time.sleep(0.4)
    pyautogui.hotkey('ctrl', 'a')
    time.sleep(0.25)
    pyautogui.hotkey('ctrl', 'c')
    time.sleep(0.55)
    return read_clip(maxlen=6000)


def main():
    lines = open(os.path.join(DEMO, REL), encoding='utf-8', errors='replace').read().split('\n')
    # 落点自检：每条的行必须是 selectJoinList 调用行，否则拒绝执行（防行号漂移重演）
    bad = [(t, n, lines[n - 1].strip()[:60]) for t, n, _ in ITEMS if 'selectJoinList(' not in lines[n - 1]]
    if bad:
        print('!! 落点自检失败，拒绝执行（demo 文件行号已漂移）：')
        for t, n, c in bad:
            print('   %s 行 %d 实际内容: %s' % (t, n, c))
        return 2
    print('落点自检通过：7 条行号都落在 selectJoinList 调用行')

    pid, hwnd, rect = bc.ide()
    ed = bc.editor_region(rect)
    pyautogui.click((ed[0] + ed[2]) // 2, (ed[1] + ed[3]) // 2)
    time.sleep(0.8)
    bc.open_file(QUERY)
    time.sleep(0.6)
    # 关键一步：让**编辑器缓冲区**与磁盘一致。
    # 血训：探针曾往编辑器里打字（多余空行），只做 git checkout 只清磁盘；
    # IDE 退出时又把它缓冲区的内容刷回磁盘（log: Saving global entities），
    # 于是「自检读磁盘、触发读缓冲区」两者不一致，d/e/g 落到注释行 → 假零预览。
    pyautogui.hotkey('ctrl', 'shift', 'a')
    time.sleep(0.9)
    pyautogui.typewrite('Reload from Disk', interval=0.03)
    time.sleep(0.9)
    pyautogui.press('enter')
    time.sleep(1.5)
    print('已执行 Reload from Disk：缓冲区应与磁盘一致')

    out = []
    for tag, line, method in ITEMS:
        kill_previews(pid)
        time.sleep(0.5)
        left = residue(pid)
        if left:
            print('  !! %s 前仍有残留窗 %s —— 跳过该条（不记读数）' % (tag, left))
            out.append({'tag': tag, 'method': method, 'line': line, 'text': '', 'residue': str(left)})
            continue
        bc.caret(line=line, col=30)
        time.sleep(0.55)
        bc.trigger_preview(bc.Reporter(tag))
        txt = read_preview()
        rec = {'tag': tag, 'method': method, 'line': line,
               'text': ' '.join(txt.split()) if txt else ''}
        out.append(rec)
        print('  %-7s %-28s %s' % (tag, method, (rec['text'] or '（零预览）')[:150]))
        bc.shot('img3%s' % tag.replace('-', ''))

    json.dump(out, open(os.path.join(REPO, 'build', 'accept-243', 'd264.json'), 'w', encoding='utf-8'),
              ensure_ascii=False, indent=1)
    ok = sum(1 for r in out if r['text'])
    print('\n==== D264 七形态：%d/7 出预览 ====' % ok)
    return 0 if ok == 7 else 1


if __name__ == '__main__':
    sys.exit(main())
