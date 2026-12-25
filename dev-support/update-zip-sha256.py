#!/usr/bin/env python3
"""Compute the SHA-256 of a built plugin zip for update.json's optional `sha256` field (SEC-04).

`update/update.json` is edited by the owner only (AGENTS.md rule 7) - this helper just prints the
digest line so the owner can paste it into the manifest by hand:

  python dev-support/update-zip-sha256.py --version 2026.12.15
  python dev-support/update-zip-sha256.py --zip build/distributions/mybatis-plus-sql-visualizer-2026.12.15.zip

Output (single line, 64 lowercase hex chars) goes to stdout; extra context goes to stderr, so
`SHA=$(python dev-support/update-zip-sha256.py --version X | tail -1)` keeps working either way.
Pure stdlib, read-only.
"""
import argparse
import hashlib
import os
import sys

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.dirname(SCRIPT_DIR)
PLUGIN_NAME = "mybatis-plus-sql-visualizer"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--version", help="plugin version -> build/distributions/<name>-<version>.zip")
    ap.add_argument("--zip", help="explicit zip path (overrides --version)")
    args = ap.parse_args()

    if args.zip:
        zip_path = args.zip if os.path.isabs(args.zip) else os.path.join(REPO_ROOT, args.zip)
    elif args.version:
        zip_path = os.path.join(REPO_ROOT, "build", "distributions", f"{PLUGIN_NAME}-{args.version}.zip")
    else:
        ap.error("one of --version / --zip is required")

    if not os.path.isfile(zip_path):
        print(f"ERROR: zip not found: {zip_path}", file=sys.stderr)
        sys.exit(1)

    digest = hashlib.sha256()
    with open(zip_path, "rb") as f:
        for chunk in iter(lambda: f.read(64 * 1024), b""):
            digest.update(chunk)
    hex_digest = digest.hexdigest()

    print(f"zip: {zip_path} ({os.path.getsize(zip_path)} bytes)", file=sys.stderr)
    print("paste into update.json as: \"sha256\": \"<digest>\"", file=sys.stderr)
    print(hex_digest)


if __name__ == "__main__":
    main()
