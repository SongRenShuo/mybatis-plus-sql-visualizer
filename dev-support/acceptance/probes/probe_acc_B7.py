# -*- coding: utf-8 -*-
"""乙组 #7 T-PreviewFallbackEdtSlowOps L110：Mapper 方法 Alt+Shift+Q 走 XML 兜底，
判据：出预览且内容是 XML 里的 SQL；idea.log 无 SlowOperations；有 ConvertToSql 记录。
"""
import io, json, os, sys, time

REPO = r'F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer'
for p in (REPO + '/dev-support/acceptance', REPO + '/record'):
    if p not in sys.path:
        sys.path.insert(0, p)
import bc_common as bc

bc.DEV_TREE = REPO
bc.SHOTS_DIR = os.path.join(REPO, 'build', 'accept-243', 'shots')
bc.DEMO_ROOT = r'F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer-demo'
os.environ['BC_SANDBOX'] = 'IU-2024.3.7.1'
LOCK = REPO + '/.intellijPlatform/sandbox/mybatis-plus-sql-visualizer/IU-2024.3.7.1/config/.lock'
bc.sandbox_pid = lambda: int(open(LOCK).read().strip())
IDEA_LOG = REPO + '/.intellijPlatform/sandbox/mybatis-plus-sql-visualizer/IU-2024.3.7.1/log/idea.log'

import ctypes
import pyautogui
from clipread import read_clip

_u32 = ctypes.windll.user32
XP = "//div[@class='EditorComponentImpl']"


def kill_previews(pid):
    n = 0
    for hwnd, wpid, _t, r in list(bc.windows()):
        if wpid != pid or ((r[2] - r[0]) >= 1600 and (r[3] - r[1]) >= 950):
            continue
        _u32.PostMessageW(hwnd, 0x0010, 0, 0); n += 1
    return n


def log_size():
    return os.path.getsize(IDEA_LOG) if os.path.exists(IDEA_LOG) else 0


def main():
    pid, hwnd, rect = bc.ide()
    ed = bc.editor_region(rect)
    pyautogui.click((ed[0] + ed[2]) // 2, (ed[1] + ed[3]) // 2); time.sleep(0.8)
    kill_previews(pid); time.sleep(0.4)
    mark = log_size()

    bc.open_file('mybatisplusdemo/mapper/UserMapper.java'); time.sleep(0.8)
    bc.caret(text='selectUserListByXml(')
    time.sleep(0.8)
    bc.trigger_preview(bc.Reporter('B7'))
    comps = bc.robot_mod.find_components(XP)
    txt = ''
    if len(comps) >= 2:
        xy = bc.robot_mod.component_screen_center("(%s)[%d]" % (XP, len(comps)), comp=comps[-1])
        pyautogui.click(*xy); time.sleep(0.4)
        pyautogui.hotkey('ctrl', 'a'); time.sleep(0.25)
        pyautogui.hotkey('ctrl', 'c'); time.sleep(0.55)
        txt = ' '.join(read_clip(maxlen=4000).split())
    print('  预览(%d 编辑器): %s' % (len(comps), txt[:220] or '（无）'))
    bc.shot('imgB7-fallback')

    # 日志增量
    with open(IDEA_LOG, 'rb') as f:
        f.seek(mark)
        delta = f.read().decode('utf-8', 'replace')
    slow = [l for l in delta.splitlines() if 'SlowOperations' in l]
    conv = [l for l in delta.splitlines() if 'ConvertToSql' in l]
    print('  日志增量 %d 字节；SlowOperations 命中 %d；ConvertToSql 命中 %d' % (len(delta), len(slow), len(conv)))
    for l in conv[-3:]:
        print('    CTX> %s' % l[:150])

    ok_type = ('select' in txt.lower()) and ('user' in txt.lower())
    ok_xml = ('username like' in txt.lower()) or ('concat' in txt.lower())
    print('\n  #7 判定: 出预览=%s XML兜底特征=%s 无SlowOperations=%s ConvertToSql=%s'
          % (bool(txt), ok_xml, not slow, bool(conv)))
    json.dump({'text': txt, 'slow': len(slow), 'convert': len(conv)},
              open(os.path.join(REPO, 'build', 'accept-243', 'b7.json'), 'w', encoding='utf-8'),
              ensure_ascii=False, indent=1)
    return 0 if (txt and ok_xml and not slow and conv) else 1


if __name__ == '__main__':
    sys.exit(main())
