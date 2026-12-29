#!/bin/bash
# يضع نتائج التجربة (بيانات وهمية) في فرع ci-results ليمكن مراجعتها.
set -eu
name="$1"; src="$2"
git config --global user.name "ci"; git config --global user.email "ci@users.noreply.github.com"
url="https://x-access-token:${GH_TOKEN}@github.com/${GITHUB_REPOSITORY}.git"
base=$(mktemp -d); d="$base/repo"
git clone -q --depth 1 -b ci-results "$url" "$d" 2>/dev/null || { git init -q -b ci-results "$d"; git -C "$d" remote add origin "$url"; }
git -C "$d" rm -rqf --ignore-unmatch -- "${name:?}"
mkdir -p "$d/$name"; cp -r $src "$d/$name/" 2>/dev/null || true
echo "$GITHUB_SHA run=$GITHUB_RUN_ID" > "$d/$name/commit.txt"
git -C "$d" add -A; git -C "$d" commit -qm "$name $GITHUB_SHA"; git -C "$d" push -q origin ci-results
