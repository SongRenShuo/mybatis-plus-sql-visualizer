#!/usr/bin/env python3
"""
Mirror every Gitee Release to GitHub (T-DualRepo option C, 2026-10-22).

Three things, version by version:
  1. POST /repos/{owner}/{repo}/releases  create the GitHub Release (name + body + prerelease + tag_name)
  2. POST /releases/{id}/assets?name=...  upload the plugin zip (the only asset that needs uploading)
  3. GET  /releases/{id}                  read back and assert: asset name and size match the local file

Why the other two assets are not uploaded: every Gitee release carries three - the plugin zip, a source
zip and a source tar.gz. The latter two are source archives Gitee generates from the tag, and GitHub
generates same-named archives itself when the Release is created, so uploading them would only
duplicate. Only the plugin zip is uploaded.

Idempotent: an existing Release is skipped (local state is not trusted - the remote is looked up by
tag); when the tag exists but the asset is missing, the asset is uploaded. Safe to rerun.

Usage:
  python dev-support/mirror-releases-to-github.py --dry-run      # print the plan only
  python dev-support/mirror-releases-to-github.py                # execute
  python dev-support/mirror-releases-to-github.py --tag 2026.10.26   # handle the given version only
  python dev-support/mirror-releases-to-github.py --verify-only  # read back and verify only

Dependencies:
  - .local/github-token.json      GitHub PAT (fields github_personal_access_token / owner / repo)
  - .local/gitee-releases.json    raw Gitee releases JSON (the script does not fetch it itself, so
                                  there is only one fetch path)
  - .local/gh-release-assets/     directory of zips to upload; falls back to build/distributions/
"""
import argparse
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.dirname(SCRIPT_DIR)
LOCAL = os.path.join(REPO_ROOT, '.local')
ASSET_DIRS = [os.path.join(LOCAL, 'gh-release-assets'), os.path.join(REPO_ROOT, 'build', 'distributions')]

API = 'https://api.github.com'
# Uploading an asset goes to **another host**: uploads.github.com. Uploading through api.github.com
# returns 404 (measured 2026-10-22: same token, same release id, switching to the uploads. prefix
# returns 201).
UPLOAD_API = 'https://uploads.github.com'
PROXY = 'http://127.0.0.1:7890'

# Target repository name and Gitee owner: module-level constants. Never trust the `repo` field of a
# credential file (it is often copied from another repo, which is exactly how L47 shipped A's commits
# to B); the Gitee list URL below is built from them instead of hard-coding the path again.
REPO_NAME = 'mybatis-plus-sql-visualizer'
GITEE_OWNER = 'songrenshuo'


def load_github():
    path = os.path.join(LOCAL, 'github-token.json')
    if not os.path.exists(path):
        sys.exit('missing %s' % path)
    cfg = json.load(open(path, encoding='utf-8'))
    return (cfg['github_personal_access_token'],
            cfg.get('owner', 'SongRenShuo'),
            REPO_NAME)


def load_gitee_token():
    path = os.path.join(LOCAL, 'gitee-token.json')
    if not os.path.exists(path):
        return None
    cfg = json.load(open(path, encoding='utf-8'))
    return cfg.get('gitee_personal_access_token')


# T-CiMirrorTagMatch: the manifest cache needs a shelf life - long enough to cover one run, and it
# must be refetched across runs.
CACHE_TTL_SECONDS = 30 * 60


def load_gitee_releases(fresh=False):
    """The Gitee releases manifest.

    By default it reads .local/gitee-releases.json (the cache captured during the previous round); when
    the cache is missing, stale, or --fresh is given, it fetches a copy and writes it to disk. Going
    through the cache instead of refetching keeps "one and the same manifest" across the download,
    create and verify stages - a new version appearing on Gitee mid-run cannot skew this run.

    T-CiMirrorTagMatch (proven 2026-11-11): **the cache must have a shelf life**. The original
    implementation only refetched when the file was missing, so once written the cache never expired -
    the 18:14 cache of that day (newest entry 2026.11.11-beta.2) made the next day's
    `--tag 2026.11.12-beta.1` report "no matching tag", which looked like a tag naming problem while
    the new release simply was not in the cache; likewise batch mode would **silently skip mirroring**
    versions published after the cache was written. The shelf life only has to cover one run, so 30
    minutes.
    """
    path = os.path.join(LOCAL, 'gitee-releases.json')
    if os.path.exists(path) and not fresh:
        age = time.time() - os.path.getmtime(path)
        if age <= CACHE_TTL_SECONDS:
            return json.load(open(path, encoding='utf-8'))
        print('Gitee releases cache expired (%.1f hours old), refetching...' % (age / 3600.0),
              flush=True)

    tok = load_gitee_token()
    if not tok:
        sys.exit('missing %s, and there is no .local/gitee-token.json to fetch it with' % path)
    url = ('https://gitee.com/api/v5/repos/%s/%s/releases?access_token=%s&per_page=100'
           % (GITEE_OWNER, REPO_NAME, tok))
    # This one line stays Chinese on purpose: the release checklist points operators at exactly this
    # text as the troubleshooting anchor ("if you do not see it, you are reading a cache"). docs/** is
    # outside this batch, so the anchor is kept and recorded in the L47 baseline instead.
    print('拉取 Gitee releases…', flush=True)
    try:
        with urllib.request.urlopen(url, timeout=90) as resp:
            data = json.loads(resp.read())
    except Exception as e:
        sys.exit('fetching Gitee releases failed: %s' % e)
    os.makedirs(LOCAL, exist_ok=True)
    with open(path, 'w', encoding='utf-8') as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
    print('cached %d versions to %s' % (len(data), path), flush=True)
    return data


def find_asset_file(tag):
    fn = '%s-%s.zip' % (REPO_NAME, tag)
    for d in ASSET_DIRS:
        p = os.path.join(d, fn)
        if os.path.exists(p):
            return p
    return None


def download_asset(release, tag, attempts=3):
    """Download the asset from the Gitee Release when the local zip for that version is missing.

    Why not rerun buildPlugin: an old version needs the matching tag checked out plus the build
    scripts and dependencies of that time restored, and a rebuild is not necessarily byte-identical to
    the zip published back then (the plugin zip carries no timestamp, but dependency versions may have
    moved). The package that was actually published is the only correct mirror source.
    """
    fn = '%s-%s.zip' % (REPO_NAME, tag)
    url = None
    for a in (release.get('assets') or []):
        if a.get('name') == fn:
            url = a.get('browser_download_url')
            break
    if not url:
        return None

    outdir = ASSET_DIRS[0]
    os.makedirs(outdir, exist_ok=True)
    dst = os.path.join(outdir, fn)
    for i in range(1, attempts + 1):
        try:
            with urllib.request.urlopen(url, timeout=300) as resp, open(dst, 'wb') as f:
                f.write(resp.read())
            if os.path.getsize(dst) > 10_000:
                return dst
        except Exception as e:
            print('      download attempt %d/%d failed: %s' % (i, attempts, str(e)[:120]),
                  flush=True)
            if i < attempts:
                time.sleep(3)
    return None


def request(url, token, method='GET', data=None, headers=None, raw=False, timeout=180):
    hdrs = {
        'Authorization': 'Bearer %s' % token,
        'Accept': 'application/vnd.github+json',
        'User-Agent': 'mpv-dual-repo-mirror',
    }
    if headers:
        hdrs.update(headers)
    req = urllib.request.Request(url, data=data, method=method, headers=hdrs)

    # Proxy first, fall back to a direct connection (same policy as push-all.ps1: the local proxy
    # intermittently returns 000)
    last = None
    for opener in (urllib.request.build_opener(urllib.request.ProxyHandler({'https': PROXY, 'http': PROXY})),
                   urllib.request.build_opener(urllib.request.ProxyHandler({}))):
        try:
            with opener.open(req, timeout=timeout) as resp:
                body = resp.read()
                if raw:
                    return resp.status, body
                return resp.status, (json.loads(body) if body else None)
        except urllib.error.HTTPError as e:
            detail = e.read().decode('utf-8', 'replace')[:300]
            # A 4xx is a business error; switching channel is pointless, so raise right away
            if 400 <= e.code < 500:
                raise RuntimeError('HTTP %d: %s' % (e.code, detail))
            last = 'HTTP %d: %s' % (e.code, detail)
        except Exception as e:  # transport layer (timeout / connection reset / SSL)
            last = '%s: %s' % (type(e).__name__, e)
    raise RuntimeError(last or 'unknown transport error')


def get_release_by_tag(token, owner, repo, tag):
    try:
        _, data = request('%s/repos/%s/%s/releases/tags/%s' % (API, owner, repo,
                                                              urllib.parse.quote(tag)), token)
        return data
    except RuntimeError as e:
        if 'HTTP 404' in str(e):
            return None
        raise


def create_release(token, owner, repo, tag, name, body, prerelease):
    payload = json.dumps({
        'tag_name': tag,
        'name': name,
        'body': body,
        'prerelease': bool(prerelease),
        'draft': False,
    }).encode('utf-8')
    _, data = request('%s/repos/%s/%s/releases' % (API, owner, repo), token,
                      method='POST', data=payload,
                      headers={'Content-Type': 'application/json'})
    return data


def upload_asset(token, owner, repo, release_id, file_path, attempts=4):
    name = os.path.basename(file_path)
    url = '%s/repos/%s/%s/releases/%d/assets?name=%s' % (
        UPLOAD_API, owner, repo, release_id, urllib.parse.quote(name))
    size = os.path.getsize(file_path)
    last = None
    for i in range(1, attempts + 1):
        try:
            with open(file_path, 'rb') as f:
                content = f.read()
            _, data = request(url, token, method='POST', data=content,
                              headers={'Content-Type': 'application/zip'}, timeout=600)
            if data and data.get('name') == name and data.get('size') == size:
                return data
            last = 'asset mismatch: %s' % (data or {})
        except Exception as e:
            last = str(e)
            print('      upload attempt %d/%d failed: %s' % (i, attempts, last[:160]), flush=True)
            if i < attempts:
                time.sleep(5 * i)
    raise RuntimeError('upload failed after %d attempts: %s' % (attempts, last))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--dry-run', action='store_true')
    ap.add_argument('--verify-only', action='store_true')
    ap.add_argument('--tag', action='append', default=None, help='handle only this tag (repeatable)')
    ap.add_argument('--fresh', action='store_true',
                    help='refetch the Gitee releases manifest (ignore the cache)')
    ap.add_argument('--no-download', action='store_true',
                    help='do not download automatically when the local zip is missing')
    args = ap.parse_args()

    token, owner, repo = load_github()
    # T-CiMirrorTagMatch: **an explicit --tag always refetches** - it usually points at the release
    # that was just created or updated, which the cache almost certainly predates (proven 2026-11-11:
    # mirroring a beta right after creating it found the old cache without it and the script reported
    # "no matching tag", which misread as a tag naming problem).
    releases = load_gitee_releases(fresh=bool(args.tag) or args.fresh)
    # Gitee returns creation time ascending and GitHub is created in the same order, so the timelines
    # line up
    if args.tag:
        want = set(args.tag)
        releases = [r for r in releases if r['tag_name'] in want]
        if not releases:
            sys.exit(
                'Gitee has no release tagged %s (the manifest was force-refreshed, so this is not a '
                'cache problem). Confirm the Gitee release exists and that the tag matches the version '
                'in gradle.properties character for character, then rerun.'
                % ', '.join(args.tag)
            )

    print('versions: %d   target: %s/%s' % (len(releases), owner, repo), flush=True)
    stats = {'created': 0, 'existed': 0, 'uploaded': 0, 'verified': 0, 'failed': []}

    for i, r in enumerate(releases, 1):
        tag = r['tag_name']
        name = r.get('name') or tag
        body = r.get('body') or ''
        prerelease = r.get('prerelease', False)
        local = find_asset_file(tag)
        print('\n[%d/%d] %s  (prerelease=%s, zip=%s)' % (
            i, len(releases), tag, prerelease,
            '%d bytes' % os.path.getsize(local) if local else 'no local zip'), flush=True)

        try:
            remote = get_release_by_tag(token, owner, repo, tag)

            if args.verify_only:
                if not remote:
                    stats['failed'].append('%s: release does not exist' % tag)
                    print('      MISSING RELEASE', flush=True)
                    continue
                stats['existed'] += 1
            elif remote:
                stats['existed'] += 1
                print('      release exists, checking the asset', flush=True)
            else:
                if args.dry_run:
                    print('      [dry] would create the release', flush=True)
                    continue
                remote = create_release(token, owner, repo, tag, name, body, prerelease)
                stats['created'] += 1
                print('      created id=%s' % remote['id'], flush=True)

            # Asset handling
            have = {a['name']: a for a in (remote.get('assets') or [])}
            # Verification also needs the local zip to compare sizes, so verify-only triggers the
            # download too (--no-download turns that off, degrading to "asset present" without a size
            # comparison)
            if local is None and not args.no_download and not args.dry_run:
                print('      no local zip, downloading from Gitee...', flush=True)
                local = download_asset(r, tag)
                if local:
                    print('      downloaded %d bytes' % os.path.getsize(local), flush=True)
            if local is None:
                if args.verify_only:
                    if have:
                        stats['verified'] += 1
                        print('      asset present (no local zip, size not compared)', flush=True)
                    else:
                        stats['failed'].append('%s: asset missing' % tag)
                        print('      !! asset missing', flush=True)
                elif args.dry_run:
                    print('      [dry] would download and upload the asset', flush=True)
                else:
                    print('      !! cannot get the zip, nothing to upload', flush=True)
                    stats['failed'].append('%s: cannot get the zip' % tag)
                continue
            want_name = os.path.basename(local)
            want_size = os.path.getsize(local)

            if want_name in have:
                got = have[want_name]
                if got.get('size') == want_size:
                    stats['verified'] += 1
                    print('      asset OK (%d bytes)' % want_size, flush=True)
                else:
                    stats['failed'].append('%s: size mismatch %s vs %s' % (
                        tag, got.get('size'), want_size))
                    print('      !! size mismatch %s vs %s' % (got.get('size'), want_size), flush=True)
            elif args.dry_run:
                print('      [dry] would upload %s' % want_name, flush=True)
            elif args.verify_only:
                stats['failed'].append('%s: asset missing %s' % (tag, want_name))
                print('      !! asset missing', flush=True)
            else:
                upload_asset(token, owner, repo, remote['id'], local)
                stats['uploaded'] += 1
                stats['verified'] += 1
                print('      uploaded + verified (%d bytes)' % want_size, flush=True)

        except Exception as e:
            stats['failed'].append('%s: %s' % (tag, e))
            print('      FAILED: %s' % str(e)[:200], flush=True)

    print('\n===== summary =====', flush=True)
    print('created %d | existed %d | uploaded %d | verified %d' % (
        stats['created'], stats['existed'], stats['uploaded'], stats['verified']), flush=True)
    if stats['failed']:
        print('%d failures:' % len(stats['failed']), flush=True)
        for f in stats['failed']:
            print('  -', f, flush=True)
        sys.exit(1)
    print('all passed', flush=True)


if __name__ == '__main__':
    main()
