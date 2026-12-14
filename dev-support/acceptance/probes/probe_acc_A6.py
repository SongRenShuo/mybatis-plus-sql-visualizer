# -*- coding: utf-8 -*-
"""验收 2.1【甲】T-MapperMethodSqlPreview A6：无 XML 语句回落原链。

基线 master 11d86e090；沙盒 .intellijPlatform/sandbox/mybatis-plus-sql-visualizer/IU-2024.3.7.1
跑法：cmd /c record\_run_elev.bat <本文件绝对路径>（沙盒 IDE 是提权进程，非提权 SendInput 被 UIPI 拦）
判据（规格 2.1）：① EditorComponentImpl ≥ 2；② 预览文本含 FROM user WHERE id；③ 无错误对话框；④ 状态栏截图存档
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

# 本批沙盒在 .intellijPlatform/sandbox 下；bc.sandbox_pid() 的 glob 只认 DEV_TREE/build/*——
# 显式指到真实锁（读数：.lock = 77220），不猜。
LOCK = REPO + '/.intellijPlatform/sandbox/mybatis-plus-sql-visualizer/IU-2024.3.7.1/config/.lock'


def _pid():
    return int(open(LOCK).read().strip())


bc.sandbox_pid = _pid

import pyautogui  # noqa: E402
from clipread import read_clip  # noqa: E402

XP_EDITOR = "//div[@class='EditorComponentImpl']"


def read_preview(rep, tag):
    """读第二个 EditorComponentImpl 全文（Ctrl+A / Ctrl+C + clipread；禁用 bc.clipboard_get_text）。"""
    comps = bc.robot_mod.find_components(XP_EDITOR)
    print('  [%s] EditorComponentImpl 个数 = %d' % (tag, len(comps)))
    if len(comps) < 2:
        rep.fail('%s：预览面板未出（EditorComponentImpl %d/2）' % (tag, len(comps)))
        return None
    xy = bc.robot_mod.component_screen_center("(%s)[2]" % XP_EDITOR, comp=comps[1])
    print('  预览编辑器中心 = %s' % (xy,))
    pyautogui.click(*xy)
    time.sleep(0.5)
    pyautogui.hotkey('ctrl', 'a')
    time.sleep(0.3)
    pyautogui.hotkey('ctrl', 'c')
    time.sleep(0.7)
    return read_clip(maxlen=6000)


def no_error_dialog(rep, tag):
    hits = []
    for needle in ('选择要预览的 SQL', '未在光标处找到'):
        if bc.find_contains(needle) is not None:
            hits.append(needle)
    rep.check(not hits, '%s：无错误对话框（0/1 在场）' % tag,
              '%s：出现错误对话框 %s' % (tag, hits))
    return not hits


def main():
    rep = bc.Reporter('A6')
    pid, hwnd, rect = bc.ide()
    print('IDE pid=%s hwnd=%s rect=%s' % (pid, hwnd, rect))

    rep.step('点击编辑器取焦（置顶≠前台）')
    ed = bc.editor_region(rect)
    pyautogui.click((ed[0] + ed[2]) // 2, (ed[1] + ed[3]) // 2)
    time.sleep(0.8)
    bc.shot('imgA6-01-open')

    rep.step('打开 UserMapper.java（带模块段，避 4 份同名）')
    bc.open_file('mybatisplusdemo/mapper/UserMapper.java', rep=rep)
    bc.shot('imgA6-02-caret')

    rep.step('光标落到 selectByAnnotationId')
    bc.caret(text='User selectByAnnotationId(', rep=rep)
    time.sleep(0.5)

    rep.step('Alt+Shift+Q 触发预览')
    bc.trigger_preview(rep)
    bc.shot('imgA6-03-preview')

    rep.step('读预览文本')
    txt = read_preview(rep, 'A6')
    if txt is not None:
        flat = ' '.join(txt.split())
        print('  预览文本（前 240 字）: %s' % flat[:240])
        # 方言是 MySQL，标识符带反引号：归一化去掉 ` " ' 再比，避免把「有反引号」误判成「不含目标片段」
        norm = ' '.join(flat.replace('`', '').replace('"', '').replace("'", '').upper().split())
        rep.check('FROM USER WHERE ID' in norm,
                  'A6：预览文本含 FROM user WHERE id（归一化后）', 'A6：预览文本不含目标片段')
        rep.check('SELECT' in flat.upper(), 'A6：预览为 SELECT 语句', 'A6：预览不是 SELECT')

    rep.step('无错误对话框')
    no_error_dialog(rep, 'A6')

    bc.close_preview(pid)
    bc.esc()
    return rep.finish()


if __name__ == '__main__':
    sys.exit(main())
