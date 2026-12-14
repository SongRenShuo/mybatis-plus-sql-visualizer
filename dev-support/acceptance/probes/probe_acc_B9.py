# -*- coding: utf-8 -*-
"""乙组 #9 T-PreviewWarnActionParity 余下方言（SQL Server 档）：meta + 更多菜单。"""
import ctypes, json, os, sys, time
R = r'F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer'
sys.path.insert(0, R + '/dev-support/acceptance'); sys.path.insert(0, R + '/record')
import bc_common as bc
bc.DEV_TREE = R
bc.SHOTS_DIR = os.path.join(R, 'build', 'accept-243', 'shots')
os.environ['BC_SANDBOX'] = 'IU-2024.3.7.1'
LOCK = R + '/.intellijPlatform/sandbox/mybatis-plus-sql-visualizer/IU-2024.3.7.1/config/.lock'
bc.sandbox_pid = lambda: int(open(LOCK).read().strip())
import pyautogui
from clipread import read_clip
u32 = ctypes.windll.user32
XP = "//div[@class='EditorComponentImpl']"

pid, hwnd, rect = bc.ide()
ed = bc.editor_region(rect)
pyautogui.click((ed[0]+ed[2])//2, (ed[1]+ed[3])//2); time.sleep(0.8)
for h, p, t, r in list(bc.windows()):
    if p == pid and not ((r[2]-r[0]) >= 1600 and (r[3]-r[1]) >= 950):
        u32.PostMessageW(h, 0x0010, 0, 0)
time.sleep(0.8)
bc.open_file('mpjdemo/service/impl/UserServiceImpl.java'); time.sleep(0.9)
bc.caret(line=223, col=30); time.sleep(0.8)
bc.trigger_preview(bc.Reporter('B9')); time.sleep(1.5)
c = bc.robot_mod.find_components(XP)
txt = ''
if len(c) >= 2:
    xy = bc.robot_mod.component_screen_center("(%s)[%d]" % (XP, len(c)), comp=c[-1])
    pyautogui.click(*xy); time.sleep(0.4)
    pyautogui.hotkey('ctrl', 'a'); time.sleep(0.25)
    pyautogui.hotkey('ctrl', 'c'); time.sleep(0.55)
    txt = ' '.join(read_clip(maxlen=4000).split())
print('  SQL: %s' % (txt[:170] or '（无）'))
print('  meta 手动指定: %s' % bool(bc.find_contains('手动指定')))
print('  meta SQL Server: %s' % bool(bc.find_contains('SQL Server')))
print('shot', bc.shot('imgB9-panel'))
json.dump({'sql': txt}, open(os.path.join(R, 'build', 'accept-243', 'b9.json'), 'w', encoding='utf-8'), ensure_ascii=False)
