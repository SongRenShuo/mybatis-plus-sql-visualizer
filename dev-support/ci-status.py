#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
CI 运行与 Release 状态查询（2026-11-11 沉淀，T-ExecPsiGate 发行轮次产出）

背景：发行链路是 gate → publish → Gitee 同步，每一步都要「这次 run 绿没绿 / 产物在不在 /
两个平台的发行版指向哪个 sha」，此前每次都是在临时目录里现写一段 python。本脚本把它收口成
一条命令，避免再次散落在会话里。

子命令：
  runs [--limit N]              最近 N 次 build-plugin.yml 运行（id / 状态 / 结论 / sha / 事件）
  run <run_id>                  单次运行详情（含每个 job 的状态与结论）
  wait <run_id> [--timeout-min] 轮询到结束并打印结论；退出码 0 = success，1 = 其它（后台任务用）
  release <tag>                 某 tag 的 GitHub Release（id / prerelease / 附件名与字节数）
  pick-artifact <run_id>        列出该 run 产出的插件 zip 附件（文件名 + 字节数），供发行核对
  verify-feed                   发布后 feed 只读字节核验（P0-9，不以 CI 绿灯为准）

为什么单独一个脚本而不是并进 mirror-releases-to-github.py：那个负责「Gitee → GitHub」的镜像写操作；
本脚本只读（查询/轮询/字节核验），发行与镜像都不该被它的失败牵连。

依赖：runs/run/wait/release/pick-artifact 需 `.local/github-token.json`（字段
github_personal_access_token；owner / repo 可取默认）；`verify-feed` 与 `--self-test` 不需要令牌。
代理：先走本机 127.0.0.1:7890，失败回退直连（与 push-all.ps1 / mirror 脚本同策略）。
网络超时：所有网络请求带 `--max-time`（默认 20s）与 `--connect-timeout`（默认 8s）等价硬上界，
daemon 线程 + join 超时，禁止无界等待。

用法示例：
  python dev-support/ci-status.py runs
  python dev-support/ci-status.py wait 42989276892            # 后台跑，完成即出结论
  python dev-support/ci-status.py release 2026.11.12-beta.2
  python dev-support/ci-status.py pick-artifact 42989276892
  python -I dev-support/ci-status.py verify-feed --version 2026.12.25
  python -I dev-support/ci-status.py verify-feed --remote-feed https://gitee.com/.../raw/master/update/update.json
  python -I dev-support/ci-status.py --self-test
"""
import argparse
import json
import os
import re
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.dirname(SCRIPT_DIR)
API = 'https://api.github.com'
PROXY = 'http://127.0.0.1:7890'
WORKFLOW = 'build-plugin.yml'
DEFAULT_MAX_TIME = 20
DEFAULT_CONNECT_TIMEOUT = 8


def die(msg):
    print('ERROR:', msg, file=sys.stderr)
    raise SystemExit(2)


def load_token():
    path = os.path.join(REPO_ROOT, '.local', 'github-token.json')
    if not os.path.exists(path):
        die('缺少 %s' % path)
    cfg = json.load(open(path, encoding='utf-8'))
    tok = cfg.get('github_personal_access_token')
    if not tok:
        die('%s 里没有 github_personal_access_token' % path)
    return tok, cfg.get('owner', 'SongRenShuo'), cfg.get('repo', 'mybatis-plus-sql-visualizer')


def request(url, token, timeout=60):
    """GET JSON；代理优先、失败回退直连；4xx 直接报错（换通道没意义）。"""
    req = urllib.request.Request(url, headers={
        'Authorization': 'Bearer %s' % token,
        'Accept': 'application/vnd.github+json',
        'User-Agent': 'mpv-ci-status',
    })
    last = None
    for handler in (urllib.request.ProxyHandler({'https': PROXY, 'http': PROXY}),
                    urllib.request.ProxyHandler({})):
        opener = urllib.request.build_opener(handler)
        try:
            with opener.open(req, timeout=timeout) as resp:
                return json.loads(resp.read() or b'null')
        except urllib.error.HTTPError as e:
            detail = e.read().decode('utf-8', 'replace')[:300]
            if 400 <= e.code < 500:
                raise RuntimeError('HTTP %d: %s' % (e.code, detail))
            last = 'HTTP %d: %s' % (e.code, detail)
        except Exception as e:  # 网络层：超时/连接重置/SSL
            last = '%s: %s' % (type(e).__name__, e)
    raise RuntimeError(last or 'unknown transport error')


def api(path, token):
    return request(API + path, token)


def cmd_runs(args, token, owner, repo):
    data = api('/repos/%s/%s/actions/workflows/%s/runs?per_page=%d'
               % (owner, repo, WORKFLOW, args.limit), token)
    print('%-12s %-10s %-9s %-9s %-20s %s' % ('run_id', 'status', 'conclusion', 'sha', 'created_at', 'event'))
    for r in data.get('workflow_runs') or []:
        print('%-12s %-10s %-9s %-9s %-20s %s' % (
            r['id'], r['status'], r['conclusion'] or '-', r['head_sha'][:9], r['created_at'], r['event']))


def cmd_run(args, token, owner, repo):
    r = api('/repos/%s/%s/actions/runs/%s' % (owner, repo, args.run_id), token)
    print('run %s  status=%s  conclusion=%s  branch=%s  sha=%s'
          % (r['id'], r['status'], r['conclusion'] or '-', r['head_branch'], r['head_sha'][:9]))
    jobs = api('/repos/%s/%s/actions/runs/%s/jobs?per_page=100' % (owner, repo, args.run_id), token)
    for j in jobs.get('jobs') or []:
        print('  %-28s %-10s %s' % (j.get('name'), j.get('status'), j.get('conclusion') or '-'))


def cmd_wait(args, token, owner, repo):
    deadline = time.time() + args.timeout_min * 60
    last = None
    while time.time() < deadline:
        try:
            r = api('/repos/%s/%s/actions/runs/%s' % (owner, repo, args.run_id), token)
        except Exception as e:  # 轮询期网络抖动不该判失败
            print('poll error: %s' % e, flush=True)
            time.sleep(args.interval)
            continue
        state = (r['status'], r['conclusion'])
        if state != last:
            print('%s status=%s conclusion=%s' % (r['id'], r['status'], r['conclusion'] or '-'), flush=True)
            last = state
        if r['status'] == 'completed':
            ok = r['conclusion'] == 'success'
            print('FINAL %s %s' % (r['id'], r['conclusion']), flush=True)
            raise SystemExit(0 if ok else 1)
        time.sleep(args.interval)
    print('TIMEOUT after %d min waiting for %s' % (args.timeout_min, args.run_id), flush=True)
    raise SystemExit(1)


def cmd_release(args, token, owner, repo):
    r = api('/repos/%s/%s/releases/tags/%s' % (owner, repo, args.tag), token)
    print('release id=%s  tag=%s  name=%s  prerelease=%s  draft=%s'
          % (r['id'], r['tag_name'], r.get('name'), r['prerelease'], r['draft']))
    for a in r.get('assets') or []:
        print('  asset %-60s %d bytes  state=%s' % (a['name'], a['size'], a.get('state')))
    if not (r.get('assets') or []):
        print('  （无附件）')


def cmd_pick_artifact(args, token, owner, repo):
    arts = api('/repos/%s/%s/actions/runs/%s/artifacts' % (owner, repo, args.run_id), token)
    found = False
    for a in arts.get('artifacts') or []:
        found = True
        print('%-32s %d bytes  expired=%s  id=%s' % (a['name'], a['size_in_bytes'], a['expired'], a['id']))
    if not found:
        print('该 run 没有可下载的 artifact（gate 模式通常只产 plugin-* 一个）')


# ── P0-9：发布后 feed 只读字节核验（对应上游 verify-release-feed.ts / electron/release-feed.ts） ──

def _bounded_http(url, method='GET', headers=None, max_time=DEFAULT_MAX_TIME,
                  connect_timeout=DEFAULT_CONNECT_TIMEOUT, read_limit=4096):
    """只读 HTTP 请求；daemon 线程 join(max_time) 硬上界，杜绝无界等待。

    返回 (status, headers_dict, body_bytes)；HTTP 4xx/5xx 作为有效读数返回，不抛异常。
    """
    deadline = time.monotonic() + max_time
    box = {}
    parsed = urllib.parse.urlparse(url)
    handlers = ((urllib.request.ProxyHandler({}),)
                if parsed.hostname in ('127.0.0.1', 'localhost')
                else (urllib.request.ProxyHandler({'https': PROXY, 'http': PROXY}),
                      urllib.request.ProxyHandler({})))

    def worker():
        req = urllib.request.Request(url, headers=headers or {}, method=method)
        last = None
        for handler in handlers:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                last = 'total deadline reached'
                break
            try:
                opener = urllib.request.build_opener(handler)
                with opener.open(req, timeout=min(connect_timeout, remaining)) as resp:
                    body = resp.read(read_limit + 1) if method != 'HEAD' else b''
                    box['value'] = (resp.status, dict(resp.headers.items()), body)
                    return
            except urllib.error.HTTPError as e:
                box['value'] = (e.code, dict(e.headers.items()), e.read(1024))
                return
            except Exception as e:  # 超时/连接重置/SSL
                last = '%s: %s' % (type(e).__name__, e)
        box['error'] = last or 'unknown transport error'

    t = threading.Thread(target=worker, daemon=True)
    t.start()
    t.join(timeout=max_time)
    if t.is_alive():
        raise RuntimeError('网络请求超过 --max-time %ss（禁止无界等待）: %s' % (max_time, url))
    if 'error' in box:
        raise RuntimeError(box['error'])
    return box['value']


def _content_range_total(value):
    """'bytes 0-0/9412973' -> 9412973；'bytes 0-0/*' 或缺失 -> None。"""
    if not value:
        return None
    m = re.search(r'/(\d+)\s*$', value)
    return int(m.group(1)) if m else None


def _plugins_xml_size(path, version, url):
    """从 update/plugins.xml 只读提取同版同 URL 的 size 属性（feed 声明字节数）。"""
    if not os.path.isfile(path):
        return None
    text = open(path, encoding='utf-8').read()
    for m in re.finditer(r'<plugin\b([^>]*?)/?>', text, re.S):
        attrs = dict(re.findall(r'(\w[\w-]*)="([^"]*)"', m.group(1)))
        if attrs.get('version') == version and (url is None or attrs.get('url') == url):
            sz = attrs.get('size')
            return int(sz) if sz and sz.isdigit() else None
    return None


def _resolve_path(path):
    return path if os.path.isabs(path) else os.path.join(REPO_ROOT, path)


def cmd_verify_feed(args, token=None, owner=None, repo=None):
    """只读核验：feed 版本一致 + HTTP 200 + Content-Length / Range GET 字节数与 feed 一致。

    退出码：0 = 全部通过；1 = 任一核验失败（含网络超时）；2 = 参数/本地 feed 错误。
    只读，不改 update/update.json，不触发任何发布动作。
    """
    max_time, connect_timeout = args.max_time, args.connect_timeout
    if max_time <= 0 or connect_timeout <= 0 or connect_timeout > max_time:
        die('--max-time/--connect-timeout 须为正数且 --connect-timeout <= --max-time')
    feed_path = _resolve_path(args.feed)
    if not os.path.isfile(feed_path):
        die('缺少 feed 文件: %s' % feed_path)
    try:
        feed = json.load(open(feed_path, encoding='utf-8'))
    except (OSError, ValueError) as e:
        die('feed 解析失败 %s: %s' % (feed_path, e))
    version = feed.get('version')
    url = args.url or feed.get('downloadUrl')
    if not version or not url:
        die('feed 缺少 version / downloadUrl: %s' % feed_path)

    checks = []

    def record(label, ok, detail):
        checks.append((label, bool(ok), detail))
        print('  [%s] %s: %s' % ('OK' if ok else 'FAIL', label, detail))

    print('VERIFY-FEED feed=%s  version=%s  url=%s' % (feed_path, version, url))
    print('  超时边界: --max-time %ss --connect-timeout %ss（只读 HEAD/GET，无界等待禁用）'
          % (max_time, connect_timeout))
    record('feed-version', args.version is None or version == args.version,
           'version=%s expect=%s' % (version, args.version or '(feed 自身)'))
    record('url-version', ('/%s/' % version) in url,
           'downloadUrl 含本版 tag 段 /%s/' % version)

    plugins_path = _resolve_path('update/plugins.xml')
    declared = args.size if args.size is not None else _plugins_xml_size(plugins_path, version, url)
    if args.size is not None:
        record('feed-size', True, 'size=%d（--size 显式给出）' % args.size)
    else:
        record('feed-size', declared is not None,
               'declared=%s（来源 %s；正式版无 plugins.xml 条目时传 --size 或 --local-zip）'
               % (declared, plugins_path))
    if args.local_zip:
        zip_path = _resolve_path(args.local_zip)
        if not os.path.isfile(zip_path):
            die('缺少本地产物: %s' % zip_path)
        zip_size = os.path.getsize(zip_path)
        record('local-zip', declared is not None and zip_size == declared,
               '%s=%d bytes declared=%s' % (zip_path, zip_size, declared))

    if args.remote_feed:
        try:
            st, _, body = _bounded_http(args.remote_feed, max_time=max_time,
                                        connect_timeout=connect_timeout, read_limit=1 << 20)
            remote = json.loads(body.decode('utf-8', 'replace'))
            record('remote-feed', st == 200 and remote.get('version') == version
                   and remote.get('downloadUrl') == url,
                   'HTTP %s version=%s url_match=%s'
                   % (st, remote.get('version'), remote.get('downloadUrl') == url))
        except Exception as e:
            record('remote-feed', False, '%s: %s' % (args.remote_feed, e))

    # HEAD：优先拿 Content-Length；若 CDN 拒 HEAD / 超时 / 无长度，显式记 FALLBACK，
    # 由 Range GET 字节回读兜底（上游 release-feed.ts:142-152；Gitee 实测 HEAD 会超时而 GET 正常）
    try:
        st, hdrs, _ = _bounded_http(url, method='HEAD', max_time=max_time,
                                    connect_timeout=connect_timeout)
        clen = hdrs.get('Content-Length') or hdrs.get('content-length')
        head_size = int(clen) if clen and clen.isdigit() else None
        if st == 200 and declared is not None and head_size == declared:
            record('head', True, 'HTTP %s Content-Length=%s declared=%s' % (st, head_size, declared))
        else:
            print('  [FALLBACK] head: HTTP %s Content-Length=%s declared=%s -> 转 Range GET 字节回读'
                  % (st, head_size, declared))
    except Exception as e:
        print('  [FALLBACK] head: %s -> 转 Range GET 字节回读' % e)

    # Range GET：CDN 不给 Content-Length 时用 bytes=0-0 的 Content-Range 总数回读（上游 :154-162）
    try:
        st, hdrs, body = _bounded_http(url, headers={'Range': 'bytes=0-0'},
                                       max_time=max_time, connect_timeout=connect_timeout,
                                       read_limit=4096)
        cr = hdrs.get('Content-Range') or hdrs.get('content-range')
        cr_total = _content_range_total(cr)
        clen = hdrs.get('Content-Length') or hdrs.get('content-length')
        get_size = cr_total if cr_total is not None else (int(clen) if clen and clen.isdigit() else None)
        record('range-get', st in (200, 206) and declared is not None and get_size == declared,
               'HTTP %s Content-Range=%s Content-Length=%s read_bytes=%d'
               % (st, cr or '-', clen or '-', len(body)))
    except Exception as e:
        record('range-get', False, 'Range GET %s: %s' % (url, e))

    failed = [c for c in checks if not c[1]]
    if failed:
        print('VERIFY-FEED FAIL: %d/%d checks failed (%s)'
              % (len(failed), len(checks), ', '.join(c[0] for c in failed)))
        raise SystemExit(1)
    print('VERIFY-FEED PASS: %d/%d checks, %s bytes（不以 CI 绿灯为准）'
          % (len(checks), len(checks), declared))
    return 0


def self_test():
    """本地回环 HTTP 自检：正对照 + 字节不符 / 404 / 版本不符 / 超时四个反例，无外网、不改仓库。"""
    import http.server

    payload = b'X' * 4096
    feed_version = '2026.12.25'
    path_in_url = '/download/%s/plugin.zip' % feed_version

    class Handler(http.server.BaseHTTPRequestHandler):
        head_fallback = False

        def do_HEAD(self):
            if self.path != path_in_url:
                self.send_error(404)
                return
            if Handler.head_fallback:
                self.send_error(405)
                return
            self.send_response(200)
            self.send_header('Content-Length', str(len(payload)))
            self.end_headers()

        def do_GET(self):
            if self.path != path_in_url:
                self.send_error(404)
                return
            if self.headers.get('Range') == 'bytes=0-0':
                self.send_response(206)
                self.send_header('Content-Range', 'bytes 0-0/%d' % len(payload))
                self.send_header('Content-Length', '1')
                self.end_headers()
                self.wfile.write(payload[:1])
            else:
                self.send_response(200)
                self.send_header('Content-Length', str(len(payload)))
                self.end_headers()
                self.wfile.write(payload)

        def log_message(self, *a):
            pass

    srv = http.server.ThreadingHTTPServer(('127.0.0.1', 0), Handler)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    base = 'http://127.0.0.1:%d' % srv.server_address[1]
    try:
        with __import__('tempfile').TemporaryDirectory(prefix='verify-feed-') as td:
            feed_path = os.path.join(td, 'update.json')
            json.dump({'version': feed_version,
                       'downloadUrl': base + path_in_url},
                      open(feed_path, 'w', encoding='utf-8'))
            base_args = argparse.Namespace(feed=feed_path, version=None, url=None, size=len(payload),
                                           local_zip=None, remote_feed=None,
                                           max_time=DEFAULT_MAX_TIME, connect_timeout=DEFAULT_CONNECT_TIMEOUT)
            print('-- 正对照 --')
            assert cmd_verify_feed(base_args) == 0
            print('-- 正对照 2：HEAD 405 时 Range GET 兜底 --')
            Handler.head_fallback = True
            assert cmd_verify_feed(base_args) == 0
            Handler.head_fallback = False
            print('-- 反例 1：字节数不符 --')
            try:
                cmd_verify_feed(argparse.Namespace(**{**vars(base_args), 'size': len(payload) + 1}))
                raise AssertionError('size mismatch should fail')
            except SystemExit as e:
                assert e.code == 1
            print('-- 反例 2：HTTP 404 --')
            try:
                cmd_verify_feed(argparse.Namespace(**{**vars(base_args), 'url': base + '/missing.zip'}))
                raise AssertionError('404 should fail')
            except SystemExit as e:
                assert e.code == 1
            print('-- 反例 3：feed 版本不符 --')
            try:
                cmd_verify_feed(argparse.Namespace(**{**vars(base_args), 'version': '1999.1.1'}))
                raise AssertionError('version mismatch should fail')
            except SystemExit as e:
                assert e.code == 1
            print('-- 反例 4：有界超时（1s） --')
            t0 = time.monotonic()
            try:
                _bounded_http('http://10.255.255.1:81/probe', max_time=1, connect_timeout=1)
                raise AssertionError('timeout should raise')
            except RuntimeError as e:
                assert 'max-time' in str(e), str(e)
            elapsed = time.monotonic() - t0
            print('  bounded timeout elapsed=%.2fs' % elapsed)
            assert elapsed < 5, 'unbounded wait!'
    finally:
        srv.shutdown()
    print('SELF-TEST PASS: verify-feed 正对照绿（含 HEAD 405 兜底）+ 4 反例红 + 超时有界')
    return 0


def main():
    ap = argparse.ArgumentParser(description='CI 运行与 Release 状态查询（只读）')
    ap.add_argument('--self-test', action='store_true',
                    help='verify-feed 本地回环自检（无外网、不改任何文件）')
    sub = ap.add_subparsers(dest='cmd', required=False)

    p = sub.add_parser('runs', help='最近若干次 build-plugin.yml 运行')
    p.add_argument('--limit', type=int, default=5)
    p.set_defaults(func=cmd_runs)

    p = sub.add_parser('run', help='单次运行详情（含各 job）')
    p.add_argument('run_id')
    p.set_defaults(func=cmd_run)

    p = sub.add_parser('wait', help='轮询到结束；退出码 0 = success')
    p.add_argument('run_id')
    p.add_argument('--timeout-min', type=int, default=40)
    p.add_argument('--interval', type=int, default=30)
    p.set_defaults(func=cmd_wait)

    p = sub.add_parser('release', help='某 tag 的 GitHub Release 与附件')
    p.add_argument('tag')
    p.set_defaults(func=cmd_release)

    p = sub.add_parser('pick-artifact', help='该 run 的 artifact 清单')
    p.add_argument('run_id')
    p.set_defaults(func=cmd_pick_artifact)

    p = sub.add_parser('verify-feed', help='发布后 feed 只读字节核验（版本一致 + HTTP 200 + 字节数）')
    p.add_argument('--feed', default='update/update.json', help='本地 feed 路径（默认 update/update.json）')
    p.add_argument('--version', help='预期版本号（须与 feed 的 version 一致）')
    p.add_argument('--url', help='覆盖 downloadUrl（默认取 feed 的 downloadUrl）')
    p.add_argument('--size', type=int, help='feed 声明字节数（默认从 update/plugins.xml 同版条目读取）')
    p.add_argument('--local-zip', help='本地 zip 路径，额外核对其字节数等于 feed 声明')
    p.add_argument('--remote-feed', help='线上 raw feed URL，额外核对版本与 downloadUrl 一致')
    p.add_argument('--max-time', type=int, default=DEFAULT_MAX_TIME,
                   help='单次请求总超时秒数（等价 curl --max-time，默认 20）')
    p.add_argument('--connect-timeout', type=int, default=DEFAULT_CONNECT_TIMEOUT,
                   help='连接超时秒数（等价 curl --connect-timeout，默认 8）')
    p.set_defaults(func=cmd_verify_feed)

    args = ap.parse_args()
    # Windows 控制台默认 GBK：不重设会把中文/emoji 打成乱码或直接抛 UnicodeEncodeError
    try:
        sys.stdout.reconfigure(encoding='utf-8')
    except Exception:
        pass
    if args.self_test:
        raise SystemExit(self_test())
    if not args.cmd:
        ap.error('需要子命令（或用 --self-test）')
    if args.cmd != 'verify-feed':
        token, owner, repo = load_token()
        args.func(args, token, owner, repo)
    else:
        args.func(args)


if __name__ == '__main__':
    main()
