#!/usr/bin/env python3

import argparse
import re
import sys
from pathlib import Path

REMOTE_PATTERN = re.compile(
    r"https?://(?:raw\.githubusercontent\.com/[^/]+/zafiro/[^/]+|github\.com/[^/]+/zafiro/(?:blob|raw)/[^/]+)/(res/[^\s\"'>\)]+)"
)

LOCAL_PATTERN = re.compile(
    r"(?<![a-zA-Z0-9_\-\./])(?:\./)?(res/[^\s\"'>\)]+)"
)

DEFAULT_REMOTE_PREFIX = "https://github.com/niki914/zafiro/blob/main"


def to_local_path(match: re.Match) -> str:
    path_inside_repo = match.group(1)
    clean_path = path_inside_repo.split("?")[0]
    return clean_path


def to_remote_url(match: re.Match, base_url: str = DEFAULT_REMOTE_PREFIX) -> str:
    path_inside_repo = match.group(1)
    clean_path = path_inside_repo.split("?")[0]
    return f"{base_url}/{clean_path}?raw=true"


def process_content(content: str, mode: str, base_url: str = DEFAULT_REMOTE_PREFIX) -> tuple[str, int]:
    count = 0

    if mode == "local":
        def repl(m: re.Match) -> str:
            nonlocal count
            count += 1
            return to_local_path(m)

        new_content = REMOTE_PATTERN.sub(repl, content)

    elif mode == "remote":
        # WHY: LOCAL_PATTERN uses a negative lookbehind so existing remote https://.../res/... URLs are not double-wrapped.
        def repl(m: re.Match) -> str:
            nonlocal count
            count += 1
            return to_remote_url(m, base_url)

        new_content = LOCAL_PATTERN.sub(repl, content)

    else:
        raise ValueError(f"Unknown mode: {mode}")

    return new_content, count


def main():
    parser = argparse.ArgumentParser(
        description="Swap image URLs between local relative paths and remote GitHub URLs in Markdown files."
    )
    parser.add_argument("files", nargs="+", help="Markdown file(s) to process (e.g. README.md)")
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--local", action="store_true", help="Switch images to local paths (./res/...)")
    group.add_argument("--remote", action="store_true", help="Switch images to remote URLs (https://github.com/.../res/...)")
    parser.add_argument(
        "--base-url",
        default=DEFAULT_REMOTE_PREFIX,
        help=f"Base GitHub URL for remote mode (default: {DEFAULT_REMOTE_PREFIX})",
    )
    parser.add_argument("--dry-run", action="store_true", help="Print changes without modifying files")

    args = parser.parse_args()
    mode = "local" if args.local else "remote"

    for file_str in args.files:
        file_path = Path(file_str)
        if not file_path.is_file():
            print(f"Error: {file_path} is not a valid file.", file=sys.stderr)
            continue

        try:
            content = file_path.read_text(encoding="utf-8")
        except Exception as e:
            print(f"Error reading {file_path}: {e}", file=sys.stderr)
            continue

        new_content, count = process_content(content, mode, args.base_url)

        if count == 0:
            print(f"[{file_path}] No matching images found to swap to {mode}.")
            continue

        if args.dry_run:
            print(f"[{file_path}] (Dry-run) Would swap {count} image(s) to {mode}.")
        else:
            file_path.write_text(new_content, encoding="utf-8")
            print(f"[{file_path}] Successfully swapped {count} image(s) to {mode}.")


if __name__ == "__main__":
    main()
