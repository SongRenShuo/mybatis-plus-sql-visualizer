"""优雅关闭 runIde 沙盒 IDE，供验收脚本收尾复用。

做的事（顺序固定，别改成直接 taskkill）：
  1. 用 `bc_common.ide()` 定位沙盒主窗（pid / hwnd / rect 一起打出来，便于和截图坐标对上）；
  2. 向主窗 `PostMessageW(WM_CLOSE)` —— 让 IDE 走正常退出流程，索引与缓存落盘，下一轮冷启动
     不会因为残留 `.lock` 或半写索引报错；
  3. 等主窗消失，最多 `--timeout` 秒（默认 90）；
  4. 超时才 `taskkill /F`，并明确打印「强杀」——强杀会留下 sandbox 里的锁文件，下一轮若
     `prepareTestSandbox` 报 `Device or resource busy`，按 docs/LESSONS.md 的 L139/L140 处理。

为什么值得留：仓库里此前没有任何脚本做这件事，每次验收收尾都是临时拼一段 ctypes +
taskkill；而「关不干净」是本仓验收最常见的假故障来源之一（jar 被占、沙盒目录删不掉）。

用法：
    python record/close_sandbox_ide.py MPSV-ACCEPT1202
    python record/close_sandbox_ide.py MPSV-ACCEPT1202 --timeout 120
    BC_SANDBOX=MPSV-ACCEPT1202 python record/close_sandbox_ide.py

退出码：0 = 主窗已消失（正常退出或强杀后确认）；1 = 强杀后主窗仍在。
"""
import argparse
import ctypes
import os
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

WM_CLOSE = 0x0010


def main():
    parser = argparse.ArgumentParser(add_help=True)
    parser.add_argument("sandbox", nargs="?", default=os.environ.get("BC_SANDBOX", ""),
                        help="沙盒名，如 MPSV-ACCEPT1202（也可用环境变量 BC_SANDBOX）")
    parser.add_argument("--timeout", type=int, default=90, help="等主窗消失的秒数，默认 90")
    args = parser.parse_args()

    if not args.sandbox:
        print("[close] 缺沙盒名：python record/close_sandbox_ide.py <MPSV-XXX> 或设 BC_SANDBOX")
        return 2

    os.environ["BC_SANDBOX"] = args.sandbox
    import bc_common as bc

    bc.DEV_TREE = REPO_ROOT

    u = ctypes.windll.user32
    pid, hwnd, rect = bc.ide()
    print("[close] sandbox=%s pid=%s hwnd=%s rect=%s" % (args.sandbox, pid, hwnd, rect))

    u.PostMessageW(hwnd, WM_CLOSE, 0, 0)

    deadline = time.time() + args.timeout
    while time.time() < deadline:
        if not u.IsWindow(hwnd):
            print("[close] 主窗已消失（正常退出）")
            time.sleep(2.0)
            return 0
        time.sleep(1.0)

    print("[close] %ss 未关闭 → 强杀（注意 sandbox 可能残留锁文件）" % args.timeout)
    os.system("taskkill /PID %s /F" % pid)
    time.sleep(3.0)
    if u.IsWindow(hwnd):
        print("[close] 强杀后主窗仍在，需人工确认")
        return 1
    print("[close] 强杀后主窗已消失")
    return 0


if __name__ == "__main__":
    sys.exit(main())
