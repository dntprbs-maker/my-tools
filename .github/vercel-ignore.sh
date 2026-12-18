#!/usr/bin/env bash
# Vercel: 0 skips, 1 builds. Never infer the push range from HEAD^.
base=${VERCEL_GIT_PREVIOUS_SHA:-}
[[ $base =~ ^[0-9a-f]{40}$ && $base != 0000000000000000000000000000000000000000 ]] || exit 1
if ! git cat-file -e "$base^{commit}" 2>/dev/null; then
  # Vercel's shallow checkout can omit the last successful deployment.
  GIT_TERMINAL_PROMPT=0 timeout 20 git fetch --quiet --no-tags --depth=1     https://github.com/dntprbs-maker/my-tools.git "$base" || exit 1
fi
git cat-file -e "$base^{commit}" || exit 1
# Changes to the filter itself must deploy.
git diff --quiet "$base" HEAD -- .github/vercel-ignore.sh || exit 1
git diff --quiet "$base" HEAD -- .   ':(top,exclude)ai-usage-calculator/data/usage-history.jsonl' \
  ':(top,exclude)ai-usage-app' \
  ':(top,exclude)ai-usage-monitor' \
  ':(top,exclude)meeting-recorder' \
  ':(top,exclude)shinhan-raw-sync' \
  ':(top,exclude)README.md' \
  ':(top,exclude).github' || exit 1
echo "No website changes since $base"
exit 0
