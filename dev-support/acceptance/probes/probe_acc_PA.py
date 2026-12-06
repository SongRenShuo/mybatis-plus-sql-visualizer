# -*- coding: utf-8 -*-
"""验收 2.6【甲】T-CustomDaoPageArgs：自定义 DAO 分页实参进预览。

判据（规格 2.6）：① findByBoxNo 预览尾部出现分页段（H2/MySQL 方言 LIMIT 10 或 LIMIT 10, 10）；
② 主体 SELECT/WHERE/ORDER BY 在场；③ 对照组 findByQuery 无分页段。
"""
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

XP_EDITOR = "//div[@class='EditorComponentImpl']"


def norm(s):
    return ' '.join(s.replace('`', '').replace('"', '').replace("'", '').upper().split())


def read_preview(rep, tag):
    comps = bc.robot_mod.find_components(XP_EDITOR)
    print('  [%s] EditorComponentImpl 个数 = %d' % (tag, len(comps)))
    if len(comps) < 2:
        rep.fail('%s：预览面板未出（%d/2）' % (tag, len(comps)))
        return None
    xy = bc.robot_mod.component_screen_center("(%s)[2]" % XP_EDITOR, comp=comps[1])
    pyautogui.click(*xy)
    time.sleep(0.5)
    pyautogui.hotkey('ctrl', 'a')
    time.sleep(0.3)
    pyautogui.hotkey('ctrl', 'c')
    time.sleep(0.7)
    return read_clip(maxlen=6000)


def focus(rep):
    pid, hwnd, rect = bc.ide()
    ed = bc.editor_region(rect)
    pyautogui.click((ed[0] + ed[2]) // 2, (ed[1] + ed[3]) // 2)
    time.sleep(0.7)
    return pid


def one(rep, tag, query, caret_text, shot_name):
    rep.step('%s：开文件 %s' % (tag, query))
    bc.open_file(query, rep=rep)
    rep.step('%s：光标落位' % tag)
    bc.caret(text=caret_text, rep=rep)
    time.sleep(0.4)
    rep.step('%s：触发预览' % tag)
    bc.trigger_preview(rep)
    bc.shot(shot_name)
    txt = read_preview(rep, tag)
    if txt is not None:
        print('  [%s] 预览文本（前 300 字）: %s' % (tag, ' '.join(txt.split())[:300]))
    return txt


def main():
    rep = bc.Reporter('PA')
    pid = focus(rep)

    main_txt = one(rep, 'PA-主', 'jarmodeldemo/service/WmsInventoryInheritedQueryService.java',
                   'public List<?> findByBoxNo(String boxNo)', 'imgPA-01-findByBoxNo')
    if main_txt is not None:
        n = norm(main_txt)
        rep.check('LIMIT' in n, 'PA：主方法预览含分页段（LIMIT）', 'PA：主方法预览无 LIMIT —— 分页实参未进预览')
        rep.check('FROM WMSINVENTORY' in n or 'FROM WMS_INVENTORY' in n,
                  'PA：主方法预览含主表', 'PA：主方法预览不含主表')
        # 列名是 box_no（snake_case），别写成 BOXNO——首轮就是这里误报
        rep.check('BOX_NO' in n, 'PA：主方法预览含 WHERE 条件（box_no）', 'PA：主方法预览缺 WHERE 条件')
        rep.check('ORDER BY' in n, 'PA：主方法预览含 ORDER BY', 'PA：主方法预览缺 ORDER BY')
        rep.check('LIMIT 10' in n, 'PA：分页段为 LIMIT 10（偏移 0 省略形态）',
                  'PA：分页段不是 LIMIT 10（实际见上）')
    bc.close_preview(pid)
    time.sleep(0.8)

    # 对照组要「字面量 HQL + 无分页参数」才构成有效对照：DemoDataSeeder.run() 调
    # findByQuery("from WmsInventoryEntity inv order by inv.id")。
    # （首轮拿 WmsJarCommonDaoImpl.findByQuery 本身当对照，预览只出变量名 `hql`，
    #   未生成 SQL ⇒「无 LIMIT」是空过，不构成对照，已改）
    ctrl_txt = one(rep, 'PA-对照', 'jarmodeldemo/config/DemoDataSeeder.java',
                   'findByQuery("from WmsInventoryEntity', 'imgPA-03-noPaging-control')
    if ctrl_txt is not None:
        n = norm(ctrl_txt)
        rep.check('SELECT' in n, 'PA：对照组生成了 SQL（有效对照）', 'PA：对照组未生成 SQL（对照无效）')
        rep.check('LIMIT' not in n, 'PA：对照组无分页段（符合预期）',
                  'PA：对照组出现 LIMIT（不该有）')
    bc.close_preview(pid)
    bc.esc()
    return rep.finish()


if __name__ == '__main__':
    sys.exit(main())
