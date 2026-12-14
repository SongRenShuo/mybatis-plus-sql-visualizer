# -*- coding: utf-8 -*-
"""乙组 #10 第 9 步引号告警：数据源去掉 ANSI_QUOTES 后预览应报 perf.dialect_quote_mismatch_ansi_quotes。"""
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
for h, p, t, r in list(bc.windows()):
    if p == pid and not ((r[2]-r[0]) >= 1600 and (r[3]-r[1]) >= 950):
        u32.PostMessageW(h, 0x0010, 0, 0)
time.sleep(0.8)
pyautogui.click((ed[0]+ed[2])//2, (ed[1]+ed[3])//2); time.sleep(0.7)
bc.open_file('mpjdemo/service/impl/UserServiceImpl.java'); time.sleep(1.0)
bc.caret(line=223, col=30); time.sleep(0.8)
bc.trigger_preview(bc.Reporter('B10')); time.sleep(2.0)
c = bc.robot_mod.find_components(XP)
print('  编辑器组件数:', len(c))
for s in ['标识符使用了', 'ANSI_QUOTES', '方言默认不接受', '性能建议', 'perf.dialect_quote']:
    print('  命中 %-16s %s' % (s, bool(bc.find_contains(s))))
print('shot', bc.shot('imgB10-quote'))
