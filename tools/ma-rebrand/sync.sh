#!/usr/bin/env bash
# Merge an upstream ref into the long-lived ma/main fork branch and re-apply the
# mechanical rename.  This script never fetches: fetch first, then run it.
set -euo pipefail

ref="${1:-origin/main}"
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$root"

if [[ -n "$(git status --porcelain)" ]]; then
    echo "sync: working tree or index is dirty; commit or stash first" >&2
    exit 1
fi

if [[ "$(git rev-parse --abbrev-ref HEAD)" == "main" ]]; then
    echo "sync: refusing to merge into main; check out ma/main" >&2
    exit 1
fi

if git merge-base --is-ancestor "$ref" HEAD; then
    echo "already up to date"
    exit 0
fi

git merge --no-ff --no-commit "$ref" || true

# Inside the rename scope the branch's only change is the mechanical rename, so
# the upstream version plus renormalize is the correct resolution: take stage 3
# (theirs) when it exists, otherwise drop the path.
while IFS= read -r path; do
    [[ -z "$path" ]] && continue
    case "$path" in
        music/*|camera/*|auto/*|docs/structure/exceptions.tsv) ;;
        *) continue ;;
    esac
    if git cat-file -e ":3:$path" 2>/dev/null; then
        git checkout --theirs -- "$path"
        git add -- "$path"
    else
        git rm -q -- "$path"
    fi
done < <(git diff --name-only --diff-filter=U)

remaining="$(git diff --name-only --diff-filter=U)"
if [[ -n "$remaining" ]]; then
    echo "sync: conflicts outside the rename scope need manual resolution:" >&2
    echo "$remaining" >&2
    echo "Resolve them, then run tools/ma-rebrand/renormalize.py and commit." >&2
    exit 1
fi

python3 tools/ma-rebrand/renormalize.py
git add -A -- music camera auto docs/structure/exceptions.tsv
python3 tools/ma-rebrand/renormalize.py --check

if git rev-parse -q --verify MERGE_HEAD >/dev/null; then
    git commit --no-edit
fi

cat <<'EOF'
Next verification:
  ./gradlew :music:compileDevKotlin :camera:compileDevKotlin :auto:compileDevKotlin
  ./gradlew :music:ktlintCheck :camera:ktlintCheck :auto:ktlintCheck --continue
  ./gradlew :music:testDevUnitTest :camera:testDevUnitTest
  ./check structure
EOF
