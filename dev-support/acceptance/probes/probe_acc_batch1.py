# -*- coding: utf-8 -*-
"""批量验收探针：2.3 D264 七形态 + 2.4 手册靶子六方法 + 2.5 MpjExt 六方法。

只负责取读数（每条：是否出预览、预览全文），判据由主控在账上逐条判——
避免把脆弱的期望写死在探针里造成「探针绿=通过」的假象。
结果落 build/accept-243/batch1.json 并逐条打印。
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
    # (tag, file, caret, 组)
    ('D264-a', TOOL, 'viaSingleLayerHelper(Integer schemeId)', '2.3'),
    ('D264-b', TOOL, 'viaNestedHelperTwoLevels(Integer schemeId)', '2.3'),
    ('D264-c', TOOL, 'viaHelperReturnReassigned(Integer schemeId)', '2.3'),
    ('D264-d', TOOL, 'viaHelperBuildsWrapper(Integer schemeId)', '2.3'),
    ('D264-e', TOOL, 'viaHelperLocalAlias(Integer schemeId)', '2.3'),
    ('D264-f', TOOL, 'viaConditionalHelper(Integer schemeId, Integer stationId, List<String> names)', '2.3'),
    ('D264-g', TOOL, 'viaStaticImportHelper(Integer schemeId)', '2.3'),
    ('H12-1', JOIN_USER, 'public List<UserDTO> selectAllJoinedEntity()', '2.4'),
    ('H12-2', JOIN_USER, 'public List<UserDTO> selectAllWithTableAlias()', '2.4'),
    ('H12-3', WRAP_EXT, 'public boolean removeByIdWithVersionTail(User user)', '2.4'),
    ('H12-4', WRAP_EXT, 'public boolean removeByIdWithLimitTail(Integer id)', '2.4'),
    ('H12-5', WRAP_EXT, 'public boolean updateByIdWithLimitTail(Integer id, Integer status)', '2.4'),
    ('H12-6', WRAP_EXT, 'public boolean updateByIdWithOverwrittenTail(Integer id, Integer status)', '2.4'),
    ('SL-1', MPJ_EXT, 'public List<UserDTO> queryWrapperString()', '2.5'),
    ('SL-2', MPJ_EXT, 'public List<UserDTO> selectCollectionWithFilter()', '2.5'),
    ('SL-3', MPJ_EXT, 'public List<UserDTO> unionQuery()', '2.5'),
    ('SL-4', MPJ_EXT, 'public List<UserDTO> selectSubQuery()', '2.5'),
    ('SL-5', MPJ_EXT, 'public List<Map<String, Object>> distinctAndFunc()', '2.5'),
    ('SL-6', MPJ_EXT, 'public List<Map<String, Object>> selectCountAndGroupBy()', '2.5'),
]


def read_preview():
    comps = bc.robot_mod.find_components(XP)
    if len(comps) < 2:
        return None, len(comps)
    xy = bc.robot_mod.component_screen_center("(%s)[2]" % XP, comp=comps[1])
    pyautogui.click(*xy)
    time.sleep(0.45)
    pyautogui.hotkey('ctrl', 'a')
    time.sleep(0.25)
    pyautogui.hotkey('ctrl', 'c')
    time.sleep(0.6)
    return read_clip(maxlen=6000), len(comps)


def main():
    rep = bc.Reporter('BATCH1')
    pid, hwnd, rect = bc.ide()
    ed = bc.editor_region(rect)
    pyautogui.click((ed[0] + ed[2]) // 2, (ed[1] + ed[3]) // 2)
    time.sleep(0.8)

    out = []
    cur_file = None
    for tag, f, caret_text, group in ITEMS:
        rep.step('%s [%s] %s' % (tag, group, caret_text[:56]))
        rec = {'tag': tag, 'group': group, 'file': f, 'caret': caret_text}
        try:
            if f != cur_file:
                bc.open_file(f, rep=rep)
                cur_file = f
                time.sleep(0.5)
            bc.caret(text=caret_text, rep=rep)
            time.sleep(0.5)
            before = bc.preview_rect()
            bc.trigger_preview(rep)
            txt, n = read_preview()
            rec['editors'] = n
            rec['text'] = ' '.join(txt.split()) if txt else ''
            print('    -> %s' % (rec['text'][:190] or '（空）'))
            bc.shot('img%s' % tag.replace('-', ''))
            bc.close_preview(pid)
            time.sleep(0.6)
        except Exception as e:
            rec['error'] = '%s: %s' % (type(e).__name__, str(e)[:160])
            print('    !! %s' % rec['error'])
            bc.esc()
            time.sleep(0.5)
        out.append(rec)

    path = os.path.join(REPO, 'build', 'accept-243', 'batch1.json')
    json.dump(out, open(path, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    got = sum(1 for r in out if r.get('text'))
    print('\n==== 读数汇总：%d/%d 条取到预览文本（%s） ====' % (got, len(out), path))
    for r in out:
        print('  %-7s %-4s %s' % (r['tag'], r['group'], (r.get('text') or ('ERR ' + r.get('error', '')))[:150]))
    return 0


if __name__ == '__main__':
    sys.exit(main())
