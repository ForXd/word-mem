#!/usr/bin/env python3
"""Prepare matching APK and update manifest assets for a Wordfolio GitHub Release."""
import argparse
import hashlib
import json
import re
import shutil
from pathlib import Path

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("apk", type=Path)
parser.add_argument("version", help="Stable release version, e.g. 1.0.0")
parser.add_argument("--out", type=Path, required=True)
parser.add_argument("--notes", type=Path)
args = parser.parse_args()
if not re.fullmatch(r"(?:0|[1-9][0-9]{0,5})(?:\.(?:0|[1-9][0-9]{0,5})){2}", args.version):
    parser.error("Expected a numeric major.minor.patch release")
args.out.mkdir(parents=True, exist_ok=True)
name = f"wordfolio-{args.version}.apk"
destination = args.out / name
if args.apk.resolve() != destination.resolve():
    shutil.copyfile(args.apk, destination)
digest = hashlib.sha256(destination.read_bytes()).hexdigest()
release = "https://github.com/ForXd/word-mem/releases"
tag = "v" + args.version
manifest = {
    "tag_name": tag, "draft": False, "prerelease": False,
    "html_url": f"{release}/tag/{tag}",
    "body": args.notes.read_text(encoding="utf-8")[:2000] if args.notes else "",
    "assets": [{"name": name, "state": "uploaded", "size": destination.stat().st_size,
                "browser_download_url": f"{release}/download/{tag}/{name}", "digest": "sha256:" + digest}],
}
(args.out / "update.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(name, digest)
