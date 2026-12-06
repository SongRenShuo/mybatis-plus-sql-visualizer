# -*- coding: utf-8 -*-
"""批量验收 batch2：按**调用处行号**落光标（声明处不进预览入口，batch1 已证）。

覆盖 2.3 七形态 / 2.4 六方法 / 2.5 六方法，共 19 条。每条：
关预览 → 开文件 → goto 行 → 触发 → 确认预览窗新开 → 读文本 → 与上一条比对防「读到旧结果」。
"""
import json
import os
import sys
import time

REPO = r'F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer'
for p in (REPO + '/dev-support/acceptance', REPO + '/record'):
    if p not in sys.path:
        sys.path.insert(0, p)

import bc_common as bc

bc.DEV_TREE = REPO
bc.SHOTS_DIR = os.path.join(REPO, 'build', 'accept-243', 'shots')
os.makedirs(bc.SHOTS_DIR, exist_ok=True)
bc.DEMO_ROOT = r'F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer-demo'
os.environ['BC_SANDBOX'] = 'IU-2024.3.7.1'
LOCK = REPO + '/.intellijPlatform/sandbox/mybatis-plus-sql-visualizer/IU-2024.3.7.1/config/.lock'
bc.sandbox_pid = lambda: int(open(LOCK).read().strip())

import pyautogui  # noqa: E402
from clipread import read_clip  # noqa: E402

XP = "//div[@class='EditorComponentImpl']"
TOOL = 'customwrapperdemo/service/WrapperToolClassQueryService.java'
JOIN_USER = 'mpjdemo/service/impl/UserServiceImpl.java'
WRAP_EXT = 'mybatisplusdemo/service/impl/WrapperExtServiceImpl.java'
MPJ_EXT = 'mpjdemo/service/impl/MpjExtServiceImpl.java'

ITEMS = [
    ('D264-b', TOOL, 50, '2.3'), ('D264-c', TOOL, 61, '2.3'),
    ('D264-d', TOOL, 70, '2.3'), ('D264-e', TOOL, 81, '2.3'), ('D264-f', TOOL, 99, '2.3'),
    ('D264-g', TOOL, 110, '2.3'),
    ('H12-2', JOIN_USER, 238, '2.4'),
    ('H12-3', WRAP_EXT, 229, '2.4'), ('H12-4', WRAP_EXT, 242, '2.4'),
    ('H12-5', WRAP_EXT, 256, '2.4'), ('H12-6', WRAP_EXT, 269, '2.4'),
    ('SL-2', MPJ_EXT, 63, '2.5'), ('SL-3', MPJ_EXT, 79, '2.5'),
    ('SL-4', MPJ_EXT, 96, '2.5'), ('SL-5', MPJ_EXT, 111, '2.5'), ('SL-6', MPJ_EXT, 230, '2.5'),
]


def read_preview():
    comps = bc.robot_mod.find_components(XP)
    if len(comps) < 2:
        return None, len(comps)
    xy = bc.robot_mod.component_screen_center("(%s)[%d]" % (XP, len(comps)), comp=comps[-1])
    pyautogui.click(*xy)
    time.sleep(0.4)
    pyautogui.hotkey('ctrl', 'a')
    time.sleep(0.25)
    pyautogui.hotkey('ctrl', 'c')
    time.sleep(0.55)
    return read_clip(maxlen=6000), len(comps)


def main():
    rep = bc.Reporter('BATCH3')
    pid, hwnd, rect = bc.ide()
    ed = bc.editor_region(rect)
    pyautogui.click((ed[0] + ed[2]) // 2, (ed[1] + ed[3]) // 2)
    time.sleep(0.8)

    out, prev, cur_file = [], None, None
    for tag, f, line, group in ITEMS:
        rep.step('%s [%s] %s:%d' % (tag, group, os.path.basename(f), line))
        rec = {'tag': tag, 'group': group, 'file': f, 'line': line}
        try:
            bc.close_preview(pid)
            time.sleep(0.35)
            rec['residue'] = bc.preview_rect() is not None
            if rec['residue']:
                bc.esc()
                time.sleep(0.3)
            if f != cur_file:
                bc.open_file(f, rep=rep)
                cur_file = f
                time.sleep(0.6)
            bc.caret(line=line, col=24)
            time.sleep(0.55)
            bc.trigger_preview(rep)
            txt, n = read_preview()
            rec['editors'] = n
            rec['text'] = ' '.join(txt.split()) if txt else ''
            if rec['text'] and rec['text'] == prev:
                rec['stale'] = True
                print('    !! 与上一条逐字相同，判为读到旧结果')
            prev = rec['text'] or prev
            print('    -> %s' % (rec['text'][:180] or '（空）'))
            bc.shot('img2%s' % tag.replace('-', ''))
        except Exception as e:
            rec['error'] = '%s: %s' % (type(e).__name__, str(e)[:140])
            print('    !! %s' % rec['error'])
            bc.esc()
            time.sleep(0.4)
        out.append(rec)

    path = os.path.join(REPO, 'build', 'accept-243', 'batch3.json')
    json.dump(out, open(path, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    ok = [r for r in out if r.get('text') and not r.get('stale')]
    print('\n==== 有效读数 %d/%d ====' % (len(ok), len(out)))
    for r in out:
        flag = 'STALE' if r.get('stale') else ('OK   ' if r.get('text') else 'MISS ')
        print('  %s %-7s %s' % (flag, r['tag'], (r.get('text') or r.get('error', ''))[:140]))
    return 0


if __name__ == '__main__':
    sys.exit(main())
