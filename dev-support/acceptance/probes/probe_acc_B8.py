# -*- coding: utf-8 -*-
"""乙组 #8 T-PerfSweep34 券02/券04：设置页切「让位」开关 + Apply。
判据：切换后 Apply 无异常；配置落地可读；切回再 Apply 同样无异常。
"""
import os, re, sys, time
R = r'F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer'
sys.path.insert(0, R + '/dev-support/acceptance'); sys.path.insert(0, R + '/record')
import bc_common as bc
bc.DEV_TREE = R
bc.SHOTS_DIR = os.path.join(R, 'build', 'accept-243', 'shots')
os.environ['BC_SANDBOX'] = 'IU-2024.3.7.1'
LOCK = R + '/.intellijPlatform/sandbox/mybatis-plus-sql-visualizer/IU-2024.3.7.1/config/.lock'
bc.sandbox_pid = lambda: int(open(LOCK).read().strip())
CFG = R + '/.intellijPlatform/sandbox/mybatis-plus-sql-visualizer/IU-2024.3.7.1/config/options/mp-sql-visualizer.xml'
LOG = R + '/.intellijPlatform/sandbox/mybatis-plus-sql-visualizer/IU-2024.3.7.1/log/idea.log'
import pyautogui

CHECKBOX = (731, 494)   # 「与同类 MyBatis 导航插件共存时让出 XML 与 Mapper 跳转图标」
APPLY = (1339, 712)


def cfg_val():
    if not os.path.exists(CFG):
        return '（无配置文件）'
    s = open(CFG, encoding='utf-8', errors='replace').read()
    m = re.search(r'name="mapperNavYield"\s+value="([^"]*)"', s)
    return m.group(1) if m else '（未写入，默认 true）'


def main():
    mark = os.path.getsize(LOG)
    print('  初始配置: mapperNavYield=%s' % cfg_val())
    pyautogui.click(*CHECKBOX); time.sleep(0.6)
    pyautogui.press('enter'); time.sleep(2.0)   # Enter = OK（保存并关闭）
    v1 = cfg_val(); print('  切一次后: %s' % v1)
    bc.shot('imgB8-off')
    pyautogui.click(*CHECKBOX); time.sleep(0.6)
    pyautogui.press('enter'); time.sleep(2.0)   # Enter = OK（保存并关闭）
    v2 = cfg_val(); print('  切回后:   %s' % v2)
    bc.shot('imgB8-back')
    with open(LOG, 'rb') as f:
        f.seek(mark); delta = f.read().decode('utf-8', 'replace')
    errs = [l for l in delta.splitlines() if ' ERROR ' in l or 'Exception' in l]
    print('  日志增量 %d 字节，ERROR/Exception %d 条' % (len(delta), len(errs)))
    for l in errs[:3]:
        print('    !! %s' % l[:140])
    print('\n  #8 判定: 两次 Apply 均落地=%s 无异常=%s' % (v1 != v2, not errs))
    return 0


if __name__ == '__main__':
    sys.exit(main())
