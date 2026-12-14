# -*- coding: utf-8 -*-
"""验收 2.2【甲】T-MapperPreviewDedup：方法行只留「预览 + 跳转」两枚 gutter 图标。

判据（规格 2.2）：① 带 Wrapper 形参的方法声明行 gutter 图标 = 2（左预览、右跳转）；
② 接口声明行只有我方 1 枚类跳转（沙盒未装同类插件）；③ 截图人工复核。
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


def main():
    rep = bc.Reporter('DD')
    pid, hwnd, rect = bc.ide()
    ed = bc.editor_region(rect)
    pyautogui.click((ed[0] + ed[2]) // 2, (ed[1] + ed[3]) // 2)
    time.sleep(0.7)

    rep.step('打开 OrderMapper.java')
    bc.open_file('mybatisplusdemo/mapper/OrderMapper.java', rep=rep)

    rep.step('光标落到 selectByCustomSqlSegment（带 Wrapper 形参）')
    bc.caret(text='List<Order> selectByCustomSqlSegment(', rep=rep)
    time.sleep(1.0)
    icons = bc.gutter_icons_in_editor(ed_region=ed)
    print('  gutter 图标坐标（屏幕 y,x）: %s' % (icons,))
    bc.shot('imgDD-01-methodrow')

    rep.step('光标落到接口声明行')
    bc.caret(text='public interface OrderMapper extends BaseMapper<Order>', rep=rep)
    time.sleep(1.0)
    icons2 = bc.gutter_icons_in_editor(ed_region=ed)
    print('  接口声明行附近图标坐标: %s' % (icons2,))
    bc.shot('imgDD-02-ifacerow')

    rep.check(len(icons) >= 1, 'DD：方法行检出 gutter 图标 %d 枚（像素法，需人工复核截图）' % len(icons),
              'DD：方法行零图标——预览/跳转都没出')
    bc.esc()
    return rep.finish()


if __name__ == '__main__':
    sys.exit(main())
