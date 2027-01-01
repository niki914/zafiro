#!/usr/bin/env bash
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"

count_lines() {
  tr '\n' '\0' | xargs -0 awk 'NF {c++} END {print c+0}'
}

kt_lines=$(git ls-files '*.kt' | grep -vE '(^|/)(build|generated)/|/src/[^/]*([Tt][Ee][Ss][Tt])[^/]*/' | count_lines)
swift_lines=$(git ls-files '*.swift' | grep -vE '(^|/)(build|generated)/|/[^/]*([Tt][Ee][Ss][Tt])[^/]*/|/Package\.swift$' | count_lines)
py_lines=$(git ls-files '*/src/main/python/*.py' 'app/src/main/res/raw/seed_*.py' | grep -vE '(^|/)(build|generated)/' | count_lines)

if [ "$kt_lines" -eq 0 ] || [ "$swift_lines" -eq 0 ] || [ "$py_lines" -eq 0 ]; then
  echo "error: empty language count kt=$kt_lines swift=$swift_lines py=$py_lines" >&2
  exit 1
fi

lines=$((kt_lines + swift_lines + py_lines))
k=$(awk -v n="$lines" 'BEGIN { printf "%.1fk", n/1000 }')
badge="https://img.shields.io/badge/Code-${k}-a503fc?logo=kotlin&logoColor=white&style=for-the-badge&labelColor=6b02a3"

python3 - <<EOF
import re, sys

badge = "${badge}"
for path in ["README.md", "README_CN.md"]:
    with open(path, "r", encoding="utf-8") as f:
        content = f.read()
    new_content, count = re.subn(r'https://img\.shields\.io/badge/(?:[Kk]otlin|Code)-[0-9.]*k-[^"\s]+', badge, content)
    if count == 0:
        print(f"error: code badge not found in {path}", file=sys.stderr)
        sys.exit(1)
    with open(path, "w", encoding="utf-8") as f:
        f.write(new_content)
EOF

echo "updated: kt=$kt_lines swift=$swift_lines py=$py_lines total=$lines lines -> ${badge}"
