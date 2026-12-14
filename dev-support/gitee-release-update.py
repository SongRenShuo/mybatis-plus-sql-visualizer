#!/usr/bin/env python3
"""Re-publish on the same tag while **keeping the release creation time**: PATCH the body, delete the
old asset, then upload the new one.

Difference from `gitee-release.py --replace`: that one DELETEs the whole release and rebuilds it, which
refreshes the creation time; this script updates in place so `created_at` stays put (Gitee takes no
created_at parameter, and a PATCH keeps the original value automatically).

Usage:
  python dev-support/gitee-release-update.py --version 2026.10.23 --notes docs/release-notes/<version>.md
  python dev-support/gitee-release-update.py --version 2026.10.23 --verify-only

NOTE: the real release-notes directory and file suffixes are Chinese words; the path above is an ASCII
placeholder so this script stays pure ASCII (LESSONS L47).

Prerequisites: the remote tag is pushed and
`build/distributions/mybatis-plus-sql-visualizer-{version}.zip` is built.
"""
import argparse
import hashlib
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.dirname(SCRIPT_DIR)
# Target repository name: one module-level constant. Never trust the `repo` field of a credential
# file (it is often copied from another repo, which is exactly how L47 shipped A's commits to B).
REPO_NAME = "mybatis-plus-sql-visualizer"


def load_config():
    for rel in (os.path.join(".local", "gitee-token.json"), "gitee-token.json"):
        p = os.path.join(REPO_ROOT, rel)
        if os.path.exists(p):
            with open(p, encoding="utf-8") as f:
                cfg = json.load(f)
            return (
                cfg["gitee_personal_access_token"],
                cfg.get("owner", "songrenshuo"),
                REPO_NAME,
            )
    raise SystemExit("cannot find .local/gitee-token.json")


def api(owner, repo):
    return f"https://gitee.com/api/v5/repos/{owner}/{repo}"


def find_release(token, owner, repo, version):
    url = f"{api(owner, repo)}/releases/tags/{version}?access_token={token}"
    try:
        return json.load(urllib.request.urlopen(url, timeout=60))
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return None
        raise


def patch_release(token, owner, repo, rid, version, name, body_md, prerelease):
    """PATCH the release. Gitee takes no created_at parameter, so the creation time keeps its value.

    Pitfall (measured 20261025): Gitee's PATCH requires **tag_name and name to be present together**;
    sending only body returns 400 `{"messages":["tag_name is missing","name is missing"]}` - unlike
    GitHub's partial-update semantics, the full set of fields must be sent.
    """
    url = f"{api(owner, repo)}/releases/{rid}"
    data = urllib.parse.urlencode({
        "access_token": token,
        "tag_name": version,
        "name": name,
        "body": body_md,
        "prerelease": "true" if prerelease else "false",
    }).encode()
    req = urllib.request.Request(url, data=data, method="PATCH")
    req.add_header("Content-Type", "application/x-www-form-urlencoded")
    return json.load(urllib.request.urlopen(req, timeout=120))


def delete_asset(token, owner, repo, rid, asset_id):
    url = f"{api(owner, repo)}/releases/{rid}/attach_files/{asset_id}?access_token={token}"
    req = urllib.request.Request(url, method="DELETE")
    return urllib.request.urlopen(req, timeout=60).status


def upload_zip(token, owner, repo, rid, zip_path):
    zip_name = os.path.basename(zip_path)
    boundary = "----UploadBoundary"
    with open(zip_path, "rb") as f:
        data = f.read()
    body = (
        f"--{boundary}\r\n"
        f'Content-Disposition: form-data; name="file"; filename="{zip_name}"\r\n'
        f"Content-Type: application/zip\r\n\r\n"
    ).encode() + data + (
        f"\r\n--{boundary}\r\n"
        f'Content-Disposition: form-data; name="access_token"\r\n\r\n'
        f"{token}\r\n--{boundary}--\r\n"
    ).encode()
    url = f"{api(owner, repo)}/releases/{rid}/attach_files"
    req = urllib.request.Request(url, data=body, method="POST")
    req.add_header("Content-Type", f"multipart/form-data; boundary={boundary}")
    return json.load(urllib.request.urlopen(req, timeout=300))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--version", required=True)
    ap.add_argument("--notes")
    ap.add_argument("--verify-only", action="store_true")
    args = ap.parse_args()

    token, owner, repo = load_config()
    ver = args.version
    zip_name = f"{REPO_NAME}-{ver}.zip"
    zip_path = os.path.join(REPO_ROOT, "build", "distributions", zip_name)

    rel = find_release(token, owner, repo, ver)
    if rel is None:
        print(f"ERROR: tag {ver} has no release", file=sys.stderr)
        sys.exit(1)
    rid = rel["id"]
    created_before = rel.get("created_at")
    print(f"[info] release id={rid} created_at={created_before} prerelease={rel.get('prerelease')}")

    if args.verify_only:
        if not os.path.exists(zip_path):
            print(f"ERROR: local zip missing: {zip_path}", file=sys.stderr)
            sys.exit(1)
        rel2 = find_release(token, owner, repo, ver)
        expected = f"https://gitee.com/{owner}/{repo}/releases/download/{ver}/{zip_name}"
        urls = {a["browser_download_url"] for a in rel2.get("assets", [])}
        assert expected in urls, f"downloadUrl mismatch: {urls}"
        print("  state / downloadUrl OK")
        data = urllib.request.urlopen(expected, timeout=600).read()
        local = hashlib.sha256(open(zip_path, "rb").read()).hexdigest()
        remote = hashlib.sha256(data).hexdigest()
        if local != remote:
            print(f"ERROR: sha256 mismatch local={local[:16]} remote={remote[:16]}", file=sys.stderr)
            sys.exit(1)
        print(f"  artifact sha256 OK ({remote[:16]}..., {len(data)} bytes)")
        print(f"  created_at={rel2.get('created_at')} (should stay {created_before})")
        return

    if not args.notes:
        print("ERROR: --notes is required", file=sys.stderr)
        sys.exit(1)
    notes_path = args.notes if os.path.isabs(args.notes) else os.path.join(REPO_ROOT, args.notes)
    with open(notes_path, encoding="utf-8") as f:
        body_md = f.read()

    print("[1/3] PATCH the release body (creation time stays unchanged) ...")
    patch_release(token, owner, repo, rid, ver, rel.get("name"), body_md,
                  bool(rel.get("prerelease")))
    print("[2/3] delete the old asset + upload the new one ...")
    # Pitfall (measured 20261025): `assets` in the release detail only carries name /
    # browser_download_url and **no id**; deleting therefore needs
    # `GET /releases/{id}/attach_files` to obtain the id, otherwise KeyError.
    # Also: same-named assets are allowed to coexist (no automatic overwrite) and a download hits the
    # one uploaded first - so the old one must be deleted before uploading, or the published package
    # stays the old one (sha256 never matches).
    assets = json.load(urllib.request.urlopen(
        f"{api(owner, repo)}/releases/{rid}/attach_files?access_token={token}", timeout=60))
    for a in assets:
        if a.get("name") == zip_name:
            st = delete_asset(token, owner, repo, rid, a["id"])
            print(f"  old asset id={a['id']} ({a.get('size')} bytes) deleted (HTTP {st})")
    upload_zip(token, owner, repo, rid, zip_path)
    print("[3/3] read back and verify ...")
    rel2 = find_release(token, owner, repo, ver)
    expected = f"https://gitee.com/{owner}/{repo}/releases/download/{ver}/{zip_name}"
    urls = {a["browser_download_url"] for a in rel2.get("assets", [])}
    assert expected in urls, f"downloadUrl mismatch: {urls}"
    data = urllib.request.urlopen(expected, timeout=600).read()
    local = hashlib.sha256(open(zip_path, "rb").read()).hexdigest()
    remote = hashlib.sha256(data).hexdigest()
    assert local == remote, f"sha256 mismatch local={local[:16]} remote={remote[:16]}"
    created_after = rel2.get("created_at")
    print(f"  sha256 OK ({remote[:16]}..., {len(data)} bytes)")
    print(f"  created_at: {created_before} -> {created_after}")
    if created_after != created_before:
        print("  WARN: the creation time changed", file=sys.stderr)
    print(f"  Release URL: https://gitee.com/{owner}/{repo}/releases/{rid}")


if __name__ == "__main__":

    main()
