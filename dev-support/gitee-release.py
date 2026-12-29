#!/usr/bin/env python3
"""
Gitee release automation (reusable).

Usage:
  # Create a release (first publication)
  python dev-support/gitee-release.py --version 2026.10.6 --notes docs/release-notes/<version>-notes.md
  # Beta channel
  python dev-support/gitee-release.py --version 2026.10.6-beta.1 --notes docs/release-notes/<version>.md --prerelease
  # Re-publish (an existing release on the same tag is deleted and rebuilt; use this when the source
  # tree changed and the asset has to be replaced)
  python dev-support/gitee-release.py --version 2026.10.9 --notes docs/release-notes/<version>.md --replace
  # Read back and verify the existing release only (asset sha256 compared against the local zip)
  python dev-support/gitee-release.py --version 2026.10.9 --verify-only
  # Delete the release only (the tag is untouched)
  python dev-support/gitee-release.py --version 2026.10.9 --delete-only
  # Take the asset from the GitHub Release and sync it to Gitee (used after the pipeline ran on the
  # GitHub side: nothing is rebuilt, the asset is the one the gates verified; a "yes" confirmation is
  # required on a terminal, non-interactive runs must pass --yes explicitly)
  python dev-support/gitee-release.py --version 2026.10.9 --notes docs/release-notes/<version>.md --from-github

NOTE: the real release-notes directory and its file suffixes are Chinese words; the paths above are
ASCII placeholders so this script stays pure ASCII (LESSONS L47).

What it does (section 3 of the Gitee release workflow document):
  1. Create the release (POST /releases; the body parameter name pitfall is handled below)
  2. Upload the zip asset (POST /releases/{id}/attach_files, multipart fields file + access_token)
  3. Read back and verify (GET /releases/{id}; assert the asset browser_download_url matches the
     expected downloadUrl character for character)
  4. Compare the asset sha256 (download the published asset and hash it against the same-named zip in
     build/distributions - proof that what ships online is this local file; a mismatch is a hard
     failure under --verify-only and only a warning in the create flow, see verify_artifact)
  5. Three re-publish and audit modes: --replace / --delete-only / --verify-only (looking a release up
     by tag goes through GET /releases/tags/{tag}, verified to be supported)
  6. --from-github: sync the same-named asset of the GitHub Release into a Gitee release (no local
     rebuild). The prerelease flag from the GitHub side is reused; a summary is printed before the
     release is created and human confirmation is required unless --yes is given.
     update/update.json is never touched - the beta channel data source stays owned by
     writeUpdateManifest, which maintains it locally.

Dependencies:
  - .local/gitee-token.json (fields: gitee_personal_access_token / owner / repo; gitignored.
    Moved from the repo root into .local/ on 2026-10-10; the old root path is kept as a fallback)
  - .local/github-token.json (needed by --from-github: github_personal_access_token / owner / repo)
  - build/distributions/mybatis-plus-sql-visualizer-{version}.zip already built (buildPlugin)
    or downloaded from the GitHub Release by --from-github
  - the remote tag {version} already pushed to Gitee (otherwise creating the release returns 400;
    --from-github checks this first and prints the fix)
"""
import argparse
import hashlib
import http.client
import json
import os
import subprocess
import sys
import urllib.error
import urllib.request
import urllib.parse

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.dirname(SCRIPT_DIR)
# Target repository name: one module-level constant. Never trust the `repo` field of a credential
# file (it is often copied from another repo, which is exactly how L47 shipped A's commits to B).
REPO_NAME = "mybatis-plus-sql-visualizer"


def load_config():
    # 2026-10-10 migration: the token is read from .local/gitee-token.json first, falling back to the
    # old repo-root path (so both migrated and not-yet-migrated machines work).
    candidates = [
        os.path.join(REPO_ROOT, ".local", "gitee-token.json"),
        os.path.join(REPO_ROOT, "gitee-token.json"),
    ]
    token_path = next((p for p in candidates if os.path.exists(p)), None)
    if token_path is None:
        raise SystemExit(
            "token file not found; create one of these paths:\n  - "
            + "\n  - ".join(candidates)
            + "\ncontent example: {\"gitee_personal_access_token\": \"...\", \"owner\": \"...\", \"repo\": \"...\"}"
        )
    with open(token_path, encoding="utf-8") as f:
        cfg = json.load(f)
    return (
        cfg["gitee_personal_access_token"],
        cfg.get("owner", "songrenshuo"),
        REPO_NAME,
    )


def create_release(token, owner, repo, version, name, body_md, prerelease=False):
    """Create the release. Pitfall: the parameter is named body, not description (the Gitee and
    GitHub APIs are not compatible here)."""
    url = f"https://gitee.com/api/v5/repos/{owner}/{repo}/releases"
    data = urllib.parse.urlencode({
        "access_token": token,
        "tag_name": version,
        "target_commitish": "master",
        "name": name,
        "body": body_md,
        "prerelease": "true" if prerelease else "false",
    }).encode()
    req = urllib.request.Request(url, data=data, method="POST")
    req.add_header("Content-Type", "application/x-www-form-urlencoded")
    resp = json.load(urllib.request.urlopen(req, timeout=60))
    return resp["id"]


def upload_zip(token, owner, repo, release_id, zip_path):
    """Upload the asset. Pitfalls: the only endpoint is attach_files (upload_files / assets both
    return 404); the attachment filename directly decides the tail of the download URL."""
    zip_name = os.path.basename(zip_path)
    boundary = "----UploadBoundary"
    with open(zip_path, "rb") as f:
        zip_data = f.read()
    body = (
        f"--{boundary}\r\n"
        f'Content-Disposition: form-data; name="file"; filename="{zip_name}"\r\n'
        f"Content-Type: application/zip\r\n\r\n"
    ).encode() + zip_data + (
        f"\r\n--{boundary}\r\n"
        f'Content-Disposition: form-data; name="access_token"\r\n\r\n'
        f"{token}\r\n--{boundary}--\r\n"
    ).encode()
    url = f"https://gitee.com/api/v5/repos/{owner}/{repo}/releases/{release_id}/attach_files"
    req = urllib.request.Request(url, data=body, method="POST")
    req.add_header("Content-Type", f"multipart/form-data; boundary={boundary}")
    resp = json.load(urllib.request.urlopen(req, timeout=180))
    return resp


def expected_prerelease(version):
    """Derive the expected prerelease flag from the version string, which is the single source of
    truth (beta channel carries a ``-beta.N`` suffix; a formal release is three plain numbers).

    --verify-only used to take the expectation from the explicit --prerelease flag, so passing that
    beta flag while verifying a formal release failed with an opaque ``prerelease mismatch`` even
    though the release itself was correct. Deriving it from the version removes the footgun; the
    explicit flag is still honored on the create path (where it may be re-inherited from the GitHub
    side by --from-github). A mismatch between CLI flag and derived value is reported, not silently
    trusted, so a genuinely mis-tagged release still shows up as a verify failure.
    """
    return "-" in version


def verify_release(token, owner, repo, release_id, version, zip_name, prerelease):
    """Read back and verify: prerelease flag, asset present, downloadUrl matches character for
    character."""
    url = f"https://gitee.com/api/v5/repos/{owner}/{repo}/releases/{release_id}?access_token={token}"
    resp = json.load(urllib.request.urlopen(url, timeout=60))
    assert resp.get("prerelease") == prerelease, \
        f"prerelease mismatch: expected {prerelease}, got {resp.get('prerelease')}"
    expected_url = f"https://gitee.com/{owner}/{repo}/releases/download/{version}/{zip_name}"
    assets = resp.get("assets", [])
    urls = {a["browser_download_url"] for a in assets}
    assert expected_url in urls, f"downloadUrl mismatch: expected {expected_url}, got {urls}"
    return resp


def _api(owner, repo):
    return f"https://gitee.com/api/v5/repos/{owner}/{repo}"


def find_release_by_tag(token, owner, repo, version):
    """Look the release up by tag; returns None when absent (`/releases/tags/{tag}` is verified to
    be supported, which saves paging through the list)."""
    url = f"{_api(owner, repo)}/releases/tags/{version}?access_token={token}"
    try:
        return json.load(urllib.request.urlopen(url, timeout=60))
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return None
        raise


def delete_release(token, owner, repo, release_id):
    """Delete the release (the remote tag is untouched). Gitee has no asset-edit endpoint, so
    replacing an attachment means delete and rebuild."""
    url = f"{_api(owner, repo)}/releases/{release_id}?access_token={token}"
    req = urllib.request.Request(url, method="DELETE")
    with urllib.request.urlopen(req, timeout=60) as resp:
        return resp.status


def _sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


# Asset download parameters: chunk size 1MB (only a per-chunk flush makes resume work), an overall
# round cap, and a cap on consecutive rounds that made no progress at all.
ASSET_CHUNK = 1 << 20
ASSET_MAX_ROUNDS = 24
ASSET_MAX_STALLED = 3


def _download_asset_resumable(asset_url, token, partial_path, expected_size):
    """Download a GitHub Release asset resumably; returns the number of bytes on disk.

    Why not a single `urlopen(...).read()` any more (measured 2026-11-12): one read has no resume
    semantics, and an 8MB asset on this kind of link is regularly cut at 1~2MB
    (`http.client.IncompleteRead`); "retrying" then just replays the same failure from the start -
    three consecutive attempts stopped at 0.83MB / 1.78MB / 1.97MB. With `Range` resuming from the
    bytes already on disk plus a per-chunk flush, the same file accumulates across rounds.

    Three criteria: the byte count equals the size GitHub reports; [ASSET_MAX_STALLED] consecutive
    rounds that add nothing means the link is unusable and an alternative channel is printed; the
    overall [ASSET_MAX_ROUNDS] cap prevents an endless loop.
    """
    have = os.path.getsize(partial_path) if os.path.exists(partial_path) else 0
    rounds = 0
    stalled = 0
    while True:
        if expected_size and have >= expected_size:
            return have
        if rounds >= ASSET_MAX_ROUNDS or stalled >= ASSET_MAX_STALLED:
            raise SystemExit(
                f"ERROR: asset download keeps breaking off ({have}/{expected_size} bytes on disk, "
                f"round {rounds}).\n"
                f"  If the link keeps cutting, fetch the same bytes over another channel and then "
                f"create the release from the local zip branch:\n"
                f"    gh run download <release-run-id> -n plugin-<n> -D build/distributions\n"
                f"    python dev-support/gitee-release.py --version <ver> --notes <md> --prerelease --yes"
            )
        rounds += 1
        headers = {
            "Authorization": "Bearer " + token,
            "Accept": "application/octet-stream",
            "User-Agent": "sql-visualizer-release-sync",
        }
        if have:
            headers["Range"] = f"bytes={have}-"
        before = have
        try:
            resp = urllib.request.urlopen(
                urllib.request.Request(asset_url, headers=headers), timeout=120
            )
            # 206 = resume accepted; 200 = the server ignored Range (sends from the start), so the
            # local file must be truncated to avoid splicing at the wrong offset
            if have and getattr(resp, "status", 200) != 206:
                have = 0
            with open(partial_path, "ab" if have else "wb") as f:
                while True:
                    chunk = resp.read(ASSET_CHUNK)
                    if not chunk:
                        break
                    f.write(chunk)
                    f.flush()
        except (http.client.IncompleteRead, urllib.error.URLError, OSError, TimeoutError) as e:  # noqa: BLE001
            print(f"  .. download interrupted ({os.path.getsize(partial_path) if os.path.exists(partial_path) else 0} bytes on disk): {type(e).__name__}")
        have = os.path.getsize(partial_path) if os.path.exists(partial_path) else 0
        stalled = stalled + 1 if have <= before else 0


# ---------------------------------------------------------------------------
# --from-github: sync the same-named asset of the GitHub Release into a Gitee release.
# Design constraint (set by the repo owner on 2026-10-26): Gitee is still the main repository, and a
# GitHub-triggered publication only lands a copy on Gitee **after a human confirmed it**; this script
# never runs automatically, is never called by CI, and never touches update/update.json (the beta
# channel data source).
# ---------------------------------------------------------------------------

def load_github_config():
    candidates = [
        os.path.join(REPO_ROOT, ".local", "github-token.json"),
        os.path.join(REPO_ROOT, "github-token.json"),
    ]
    token_path = next((p for p in candidates if os.path.exists(p)), None)
    if token_path is None:
        raise SystemExit(
            "GitHub token file not found (required by --from-github):\n  - "
            + "\n  - ".join(candidates)
            + "\nfield example: {\"github_personal_access_token\": \"...\", \"owner\": \"...\", \"repo\": \"...\"}"
        )
    with open(token_path, encoding="utf-8") as f:
        cfg = json.load(f)
    return (
        cfg["github_personal_access_token"],
        cfg.get("owner", "SongRenShuo"),
        REPO_NAME,
    )


def _github_get(url, token):
    req = urllib.request.Request(url, headers={
        "Authorization": "Bearer " + token,
        "Accept": "application/vnd.github+json",
        "User-Agent": "sql-visualizer-release-sync",
    })
    try:
        return json.load(urllib.request.urlopen(req, timeout=60))
    except urllib.error.HTTPError as e:
        if e.code in (404, 410):
            return None
        raise SystemExit(f"GitHub API {e.code}: {e.read().decode('utf-8', 'replace')[:300]}")


def ensure_gitee_tag(version):
    """Creating a release requires the tag to exist on Gitee (otherwise Gitee returns 400). This is a
    read-only check - it never pushes a tag."""
    try:
        proc = subprocess.run(
            ["git", "-C", REPO_ROOT, "ls-remote", "--tags", "origin", f"refs/tags/{version}"],
            capture_output=True, text=True, timeout=60,
        )
    except (OSError, subprocess.SubprocessError) as e:  # noqa: BLE001 - warn only when git is missing
        print(f"  WARN: cannot run git ({type(e).__name__}), skipping the tag pre-check")
        return
    if proc.returncode != 0:
        print(f"  WARN: git ls-remote failed ({proc.stderr.strip()[:120]}), skipping the tag pre-check")
        return
    if not proc.stdout.strip():
        raise SystemExit(
            f"ERROR: Gitee has no tag {version}; creating the release would return 400.\n"
            f"  Tag it locally first and push to both remotes: git tag {version} <target-commit> && "
            f"powershell -NoProfile -File dev-support/push-all.ps1 -Tags"
        )


def fetch_github_zip(version, zip_name, dest):
    """Fetch the asset named zip_name from the GitHub Release into dest, without rebuilding.

    Returns (prerelease, sha256, size). When a same-named local file already exists with a matching
    hash it is reused as-is; a different hash refuses to overwrite (so a local build artifact is never
    silently replaced).
    """
    token, gh_owner, gh_repo = load_github_config()
    rel = _github_get(f"https://api.github.com/repos/{gh_owner}/{gh_repo}/releases/tags/{version}", token)
    if rel is None:
        raise SystemExit(
            f"ERROR: GitHub has no release for tag {version}.\n"
            f"  Run build-plugin.yml in Actions first: mode=release (approve after the gates) or "
            f"mode=publish (reuse the gated artifact)"
        )
    if rel.get("draft"):
        raise SystemExit(f"ERROR: the GitHub release {version} is still a draft; publish it first, then sync")
    assets = rel.get("assets") or []
    asset = next((a for a in assets if a.get("name") == zip_name), None)
    if asset is None:
        names = ", ".join(a.get("name", "?") for a in assets) or "(no assets)"
        raise SystemExit(f"ERROR: the GitHub release {version} has no asset {zip_name}; present: {names}")
    expected = int(asset.get("size") or 0)
    # T-AssetResume: the resumable download lands in `.partial` and only moves to dest once verified -
    # that keeps the "a same-named local zip with different content refuses to overwrite" guard intact
    # (the download can never corrupt it before the hash comparison).
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    partial = dest + ".partial"
    size = _download_asset_resumable(asset["url"], token, partial, expected)
    if expected and size != expected:
        os.remove(partial)
        raise SystemExit(f"ERROR: download length mismatch: GitHub reports {expected} bytes, got {size}")
    sha = _sha256_file(partial)
    # Preferred criterion: the digest GitHub itself declares (`sha256:...`) - stronger than "equal
    # length", and it does not depend on trusting our own computation.
    declared = (asset.get("digest") or "").strip().lower()
    if declared.startswith("sha256:") and declared.split(":", 1)[1] != sha:
        os.remove(partial)
        raise SystemExit(
            f"ERROR: asset sha256 does not match the GitHub declaration (declared "
            f"{declared.split(':', 1)[1][:16]}... / computed {sha[:16]}...); "
            f"the half-written file was removed, rerun"
        )
    if os.path.exists(dest):
        local_sha = _sha256_file(dest)
        if local_sha != sha:
            os.remove(partial)
            raise SystemExit(
                f"ERROR: a same-named local zip exists with different content (local {local_sha[:16]}... / "
                f"GitHub {sha[:16]}...).\n"
                f"  If GitHub is authoritative, move it away first: {dest}"
            )
        os.remove(partial)
        print(f"  a same-named local zip already exists and its sha256 matches GitHub ({sha[:16]}...), reusing it")
        return bool(rel.get("prerelease")), sha, size
    os.replace(partial, dest)
    print(f"  downloaded {zip_name} from GitHub ({size} bytes, sha256 {sha[:16]}...)")
    return bool(rel.get("prerelease")), sha, size


def verify_artifact(token, owner, repo, version, zip_path, strict):
    """Compare the published asset against the local zip by sha256 - one notch stronger than comparing
    URL strings, because it proves that what ships is this local file.

    After a same-named attachment is re-uploaded the CDN may still serve the old package: the create
    flow only warns (strict=False), and a --verify-only run a bit later is the hard check
    (strict=True, a mismatch fails).
    """
    zip_name = os.path.basename(zip_path)
    url = f"https://gitee.com/{owner}/{repo}/releases/download/{version}/{zip_name}"
    try:
        data = urllib.request.urlopen(url, timeout=600).read()
    except Exception as e:  # noqa: BLE001 - any transport error just means "cannot download it"
        msg = f"artifact download failed: {type(e).__name__}: {e}"
        if strict:
            raise AssertionError(msg)
        print("  WARN:", msg)
        return
    local, remote = _sha256_file(zip_path), hashlib.sha256(data).hexdigest()
    if local == remote:
        print(f"  artifact sha256 OK ({remote[:16]}..., {len(data)} bytes)")
        return
    msg = (f"artifact sha256 mismatch: local={local[:16]}... remote={remote[:16]}... "
           f"(the CDN may still cache the old package after a same-named re-upload; "
           f"re-check with --verify-only later)")
    if strict:
        raise AssertionError(msg)
    print("  WARN:", msg)


def main():
    parser = argparse.ArgumentParser(description="Gitee release automation")
    parser.add_argument("--version", required=True,
                        help="version string, character for character the one in gradle.properties "
                             "(e.g. 2026.10.6 or 2026.10.6-beta.1)")
    parser.add_argument("--notes", required=False,
                        help="path to the release-notes markdown (its whole text becomes the release "
                             "body; required when creating a release)")
    parser.add_argument("--name", default=None,
                        help="release title (default: SQL Visualizer v{version}; pass an explicit "
                             "title to mark a beta)")
    parser.add_argument("--prerelease", action="store_true", help="mark as a preview (beta channel)")
    parser.add_argument("--skip-upload", action="store_true", help="skip the asset upload (create only)")
    parser.add_argument("--skip-verify", action="store_true", help="skip the read-back verification")
    parser.add_argument("--skip-sha256", action="store_true",
                        help="skip the asset sha256 comparison (the create flow compares but only "
                             "warns; a hard failure under --verify-only)")
    parser.add_argument("--replace", action="store_true",
                        help="delete and rebuild an existing release on the same tag (use this when "
                             "the source tree changed and the asset must be replaced)")
    parser.add_argument("--delete-only", action="store_true",
                        help="delete the release of that tag (the remote tag is untouched) and exit")
    parser.add_argument("--verify-only", action="store_true",
                        help="create nothing, upload nothing - only read back and verify the existing release")
    parser.add_argument("--from-github", action="store_true",
                        help="take the same-named asset from the GitHub Release and sync it to Gitee "
                             "(no rebuild; human confirmation required before creating)")
    parser.add_argument("--yes", action="store_true",
                        help="skip the human confirmation for --from-github; mandatory when non-interactive")
    args = parser.parse_args()

    version = args.version
    zip_name = f"{REPO_NAME}-{version}.zip"
    zip_path = os.path.join(REPO_ROOT, "build", "distributions", zip_name)
    name = args.name or f"\U0001f389 SQL Visualizer v{version}"

    token, owner, repo = load_config()
    existing = find_release_by_tag(token, owner, repo, version)

    # (1) delete only (used to replace an asset or withdraw a release; the remote tag is untouched -
    # only deleting the tag would cascade into deleting the release)
    if args.delete_only:
        if existing is None:
            print(f"tag {version} has no release, nothing to delete")
            return
        rid = existing["id"]
        status = delete_release(token, owner, repo, rid)
        print(f"deleted release id={rid} (HTTP {status}); remote tag {version} untouched")
        return

    # (1.5) sync source: take the asset from the GitHub Release (no local rebuild; CI never takes this
    # path, only a human does)
    if args.from_github:
        gh_prerelease, gh_sha, gh_size = fetch_github_zip(version, zip_name, zip_path)
        if gh_prerelease and not args.prerelease:
            args.prerelease = True
            print("  reusing the prerelease flag from the GitHub side (beta)")
        if not args.verify_only:
            ensure_gitee_tag(version)
            print("\nabout to sync the GitHub asset above into a Gitee release:")
            print(f"  version   : {version}")
            print(f"  asset     : {zip_name} ({gh_size} bytes, sha256 {gh_sha[:16]}...)")
            print(f"  prerelease: {'yes' if args.prerelease else 'no'}")
            print(f"  body      : {args.notes or '(missing --notes, creating the release will fail)'}")
            print(f"  Gitee     : https://gitee.com/{owner}/{repo}/releases/tag/{version}")
            if not args.yes:
                if not sys.stdin.isatty():
                    raise SystemExit("ERROR: syncing to Gitee in a non-interactive shell requires "
                                     "--yes explicitly (the double confirmation is intentional)")
                if input("upload to Gitee? type yes to continue: ").strip().lower() != "yes":
                    raise SystemExit("cancelled: nothing was written to Gitee")

    # (2) verify only (post-release re-check, especially after a same-named asset was re-uploaded and
    # the CDN has to be confirmed to serve the new bytes)
    if args.verify_only:
        if existing is None:
            print(f"ERROR: tag {version} has no release", file=sys.stderr)
            sys.exit(1)
        if not os.path.exists(zip_path):
            print(f"ERROR: local zip missing, cannot compare the asset: {zip_path}", file=sys.stderr)
            sys.exit(1)
        rid = existing["id"]
        # Expectation comes from the version string, not the CLI flag: a formal release carrying a
        # stray --prerelease used to fail here with a cryptic mismatch though the release was fine.
        expected = expected_prerelease(version)
        if args.prerelease != expected:
            print(f"  note: --prerelease={args.prerelease} but version '{version}' implies prerelease="
                  f"{expected}; using the version-derived value (flag ignored in --verify-only)")
        print(f"[1/3] Verifying release id={rid} ...")
        verify_release(token, owner, repo, rid, version, zip_name, expected)
        print("  state / downloadUrl OK")
        if not args.skip_sha256:
            print(f"[2/3] Comparing artifact sha256 against {zip_name} ...")
            verify_artifact(token, owner, repo, version, zip_path, strict=True)
        print("[3/3] Verified")
        print(f"  Release URL : https://gitee.com/{owner}/{repo}/releases/{rid}")
        return

    # (3) create the release: first publication, or a re-publish via --replace
    if not args.notes:
        print("ERROR: --notes is required (creating a release needs the release-notes body)", file=sys.stderr)
        sys.exit(1)
    notes_path = args.notes if os.path.isabs(args.notes) else os.path.join(REPO_ROOT, args.notes)
    if not os.path.exists(zip_path):
        print(f"ERROR: zip not found: {zip_path}\n  run ./gradlew buildPlugin first", file=sys.stderr)
        sys.exit(1)
    if not os.path.exists(notes_path):
        print(f"ERROR: notes not found: {notes_path}", file=sys.stderr)
        sys.exit(1)

    if existing is not None:
        if not args.replace:
            print(f"ERROR: tag {version} already has release id={existing['id']} - creating another on "
                  f"the same tag returns 400.\n"
                  f"  Add --replace to re-publish (delete then rebuild); use --delete-only to just delete.",
                  file=sys.stderr)
            sys.exit(1)
        old_id = existing["id"]
        status = delete_release(token, owner, repo, old_id)
        print(f"[0/4] old release id={old_id} deleted (HTTP {status}), rebuilding on the same tag")

    with open(notes_path, encoding="utf-8") as f:
        body_md = f.read()

    print(f"[1/4] Creating release v{version} ...")
    release_id = create_release(token, owner, repo, version, name, body_md, args.prerelease)
    print(f"  Release ID: {release_id}")

    if not args.skip_upload:
        print(f"[2/4] Uploading {zip_name} ...")
        upload_zip(token, owner, repo, release_id, zip_path)
        print("  Upload complete")
    else:
        print("[2/4] Skipped (--skip-upload)")

    if not args.skip_verify:
        print("[3/4] Verifying ...")
        verify_release(token, owner, repo, release_id, version, zip_name, args.prerelease)
        print("  state / downloadUrl OK")
        if not args.skip_sha256:
            print("  Comparing artifact sha256 ...")
            verify_artifact(token, owner, repo, version, zip_path, strict=False)
    else:
        print("[3/4] Skipped (--skip-verify)")

    print("[4/4] Done!")
    print(f"  Release URL : https://gitee.com/{owner}/{repo}/releases/{release_id}")
    print(f"  Download URL: https://gitee.com/{owner}/{repo}/releases/download/{version}/{zip_name}")


def self_test():
    """Zero-network checks for version-derived prerelease expectations."""
    cases = [
        ("2026.12.16", False),          # formal release
        ("2026.12.15-beta.3", True),    # beta channel
        ("2026.1.9", False),            # no leading zeros
        ("2026.12.16-beta.10", True),   # two-digit beta suffix
    ]
    for version, want in cases:
        got = expected_prerelease(version)
        assert got == want, f"self-test FAIL: {version} -> {got}, want {want}"
    print(f"self-test PASS: {len(cases)} version cases")


if __name__ == "__main__":
    if "--self-test" in sys.argv:
        self_test()
    else:
        main()
