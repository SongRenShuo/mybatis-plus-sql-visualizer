# -*- coding: utf-8 -*-
"""乙组 #18 预览对话框初始尺寸 + #17 Oracle 分页形态横幅（同一次重启后连做）。"""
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


def small_wins(pid):
    return [r for h, p, t, r in bc.windows() if p == pid and not ((r[2]-r[0]) >= 1600 and (r[3]-r[1]) >= 950)]


def close_all(pid):
    for h, p, t, r in list(bc.windows()):
        if p == pid and not ((r[2]-r[0]) >= 1600 and (r[3]-r[1]) >= 950):
            u32.PostMessageW(h, 0x0010, 0, 0)
    time.sleep(0.8)


def read_text():
    c = bc.robot_mod.find_components(XP)
    if len(c) < 2:
        return ''
    xy = bc.robot_mod.component_screen_center("(%s)[%d]" % (XP, len(c)), comp=c[-1])
    pyautogui.click(*xy); time.sleep(0.4)
    pyautogui.hotkey('ctrl', 'a'); time.sleep(0.25)
    pyautogui.hotkey('ctrl', 'c'); time.sleep(0.55)
    return ' '.join(read_clip(maxlen=5000).split())


def main():
    out = {}
    pid, hwnd, rect = bc.ide()
    ed = bc.editor_region(rect)
    pyautogui.click((ed[0]+ed[2])//2, (ed[1]+ed[3])//2); time.sleep(0.8)
    close_all(pid)

    # ---- #18：首次打开量尺寸 ----
    bc.open_file('mybatisplusdemo/mapper/UserMapper.java'); time.sleep(0.8)
    bc.caret(text='selectByAnnotationId('); time.sleep(0.7)
    bc.trigger_preview(bc.Reporter('B18'))
    time.sleep(1.2)
    w1 = small_wins(pid)
    out['first_rect'] = w1[0] if w1 else None
    if w1:
        l, t, r, b = w1[0]
        out['first_size'] = [r - l, b - t]
        out['onscreen'] = (l >= -8 and t >= -8 and r <= 1920 and b <= 1080)
    print('  #18 首次 rect=%s size=%s 屏内=%s' % (out.get('first_rect'), out.get('first_size'), out.get('onscreen')))
    bc.shot('imgB18-first')
    close_all(pid); time.sleep(1.0)
    bc.trigger_preview(bc.Reporter('B18b')); time.sleep(1.2)
    w2 = small_wins(pid)
    if w2:
        l, t, r, b = w2[0]
        out['second_size'] = [r - l, b - t]
    print('  #18 二次 size=%s（应沿用记忆尺寸）' % out.get('second_size'))
    close_all(pid); time.sleep(0.8)

    # ---- #17：Oracle 横幅 ----
    bc.open_file('jarmodeldemo/service/WmsInventoryInheritedQueryService.java'); time.sleep(0.9)
    bc.caret(text='public List<?> findByBoxNo('); time.sleep(0.7)
    bc.trigger_preview(bc.Reporter('B17')); time.sleep(1.5)
    txt = read_text()
    out['b17_text'] = txt[:400]
    print('  #17 SQL: %s' % (txt[:180] or '（无）'))
    out['has_rownum'] = 'ROWNUM' in txt.upper()
    out['meta_manual'] = bc.find_contains('手动指定')
    out['banner_info'] = bc.find_contains('Oracle 分页形态')
    out['banner_text'] = bc.find_contains('5.x（Spring Boot 2.x）')
    print('  #17 ROWNUM=%s 手动指定=%s 横幅=%s 横幅原文=%s'
          % (out['has_rownum'], out['meta_manual'], out['banner_info'], out['banner_text']))
    bc.shot('imgB17-oracle')
    json.dump(out, open(os.path.join(R, 'build', 'accept-243', 'b1718.json'), 'w', encoding='utf-8'),
              ensure_ascii=False, indent=1)
    return 0


if __name__ == '__main__':
    sys.exit(main())
