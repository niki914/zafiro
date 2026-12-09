#!/usr/bin/env python3
import argparse
import json
import os
import sys
import urllib.request
import uuid
from urllib.parse import urlparse

UA = "Mozilla/5.0 (Linux; Android 14)"
DOWNLOAD_TIMEOUT = 120

# WHY: host replaces __DEFAULT_DOWNLOAD_DIR__ on seed; unresolved placeholder falls back to CWD for standalone CLI runs.
DEFAULT_DOWNLOAD_DIR = "__DEFAULT_DOWNLOAD_DIR__"


def resolve_dest(url, filename, download_dir):
    if filename:
        return os.path.join(download_dir, filename)
    name = os.path.basename(urlparse(url).path)
    if not name or "." not in name:
        name = str(uuid.uuid4())
    return os.path.join(download_dir, name)


def main(url, filename="", path=""):
    try:
        download_dir = path or DEFAULT_DOWNLOAD_DIR
        os.makedirs(download_dir, exist_ok=True)
        dest = resolve_dest(url, filename, download_dir)

        req = urllib.request.Request(url, headers={"User-Agent": UA})
        with urllib.request.urlopen(req, timeout=DOWNLOAD_TIMEOUT) as resp, open(dest, "wb") as f:
            while True:
                chunk = resp.read(8192)
                if not chunk:
                    break
                f.write(chunk)

        size = os.path.getsize(dest)
        print(json.dumps({"ok": True, "path": dest, "size": size}))
    except Exception as e:
        print(json.dumps({"ok": False, "error": str(e)}))


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("url", help="目标文件 URL")
    ap.add_argument("--filename", default="", help="期望文件名（不传由 URL 提取）")
    ap.add_argument("--path", default="", help="下载目录（不传用当前目录，宿主调用时注入私有目录）")
    args = ap.parse_args()
    main(args.url, filename=args.filename, path=args.path)
