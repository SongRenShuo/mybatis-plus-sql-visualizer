# -*- coding: utf-8 -*-
"""乙组 #11-A5：同名多方言（databaseId）应弹选择器而不是直接出预览。"""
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
u32 = ctypes.windll.user32
pid, hwnd, rect = bc.ide()
ed = bc.editor_region(rect)
for h, p, t, r in list(bc.windows()):
    if p == pid and not ((r[2]-r[0]) >= 1600 and (r[3]-r[1]) >= 950):
        u32.PostMessageW(h, 0x0010, 0, 0)
time.sleep(0.8)
pyautogui.click((ed[0]+ed[2])//2, (ed[1]+ed[3])//2); time.sleep(0.7)
bc.open_file('mybatisplusdemo/mapper/UserMapper.java'); time.sleep(1.0)
bc.caret(text='List<User> selectUserListByXml('); time.sleep(0.9)
bc.trigger_preview(bc.Reporter('A5')); time.sleep(2.2)
wins = [(t, (r[2]-r[0], r[3]-r[1])) for h, p, t, r in bc.windows() if p == pid]
print('  窗口:', wins)
print('  选择器文案命中: 选择要预览的 SQL=%s' % bool(bc.find_contains('选择要预览的 SQL')))
print('  [mysql] 标记命中: %s' % bool(bc.find_contains('[mysql]')))
print('shot', bc.shot('imgA5-02-picker'))
json.dump({'wins': wins}, open(os.path.join(R, 'build', 'accept-243', 'a5.json'), 'w', encoding='utf-8'), ensure_ascii=False)
