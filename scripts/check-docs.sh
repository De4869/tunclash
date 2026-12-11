#!/usr/bin/env bash
# Fails the build when version-carrying docs are stale; warns when screenshots lag.
set -u
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT" || exit 1

fail=0
warn=0

version=$(sed -n 's/^ *versionName *= *"\([^"]*\)".*/\1/p' Android/app/build.gradle.kts | head -n 1)
if [ -z "$version" ]; then
  echo "::error::cannot read versionName from Android/app/build.gradle.kts"
  exit 1
fi
echo "docs check for v$version"

# 1) CHANGELOG must document the version that is about to ship.
if ! grep -qx "## v$version" CHANGELOG.md; then
  echo "::error::CHANGELOG.md has no '## v$version' section"
  fail=1
fi

# 2) Strings that were true in older releases and must not come back.
for stale in "99-tunclash.sh" "开机 25 秒"; do
  if grep -qF "$stale" README.md; then
    echo "::error::README.md still contains stale text: $stale"
    fail=1
  fi
done

# 3) The feature table must mention every shipped feature group.
for feature in "场景策略" "自动化" "连接管理" "规则中心"; do
  if ! grep -qF "$feature" README.md; then
    echo "::error::README.md is missing feature: $feature"
    fail=1
  fi
done

# 4) Every image referenced by README must exist.
for img in $(grep -o 'docs/img/[A-Za-z0-9._-]*' README.md | sort -u); do
  if [ ! -f "$img" ]; then
    echo "::error::README.md references a missing image: $img"
    fail=1
  fi
done

# 5) Keep root update.json strictly aligned with module.prop (used by direct raw updateJson channel).
if [ -f "update.json" ] && [ -f "module/module.prop" ]; then
  mod_vc=$(sed -n 's/^versionCode=//p' module/module.prop | tr -d ' \r\n')
  upd_ver=$(sed -n 's/.*"version"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' update.json | head -n 1)
  upd_vc=$(sed -n 's/.*"versionCode"[[:space:]]*:[[:space:]]*\([0-9]*\).*/\1/p' update.json | head -n 1)
  if [ "$upd_ver" != "v$version" ]; then
    echo "::error::update.json version ($upd_ver) != v$version"
    fail=1
  fi
  if [ -n "$mod_vc" ] && [ "$upd_vc" != "$mod_vc" ]; then
    echo "::error::update.json versionCode ($upd_vc) != module.prop versionCode ($mod_vc)"
    fail=1
  fi
fi

# 6) Screenshots cannot be generated from code; warn when they lag the version.
marker="docs/img/.version"
if [ -f "$marker" ]; then
  shot_version=$(tr -d ' \r\n' < "$marker")
  if [ "$shot_version" != "v$version" ]; then
    echo "::warning::screenshots in docs/img were taken at $shot_version, current is v$version; refresh them before release"
    warn=1
  fi
else
  echo "::warning::docs/img/.version is missing; screenshots cannot be verified"
  warn=1
fi

if [ "$fail" -ne 0 ]; then
  exit 1
fi
if [ "$warn" -ne 0 ]; then
  echo "docs check passed (with warnings)"
else
  echo "docs check passed"
fi
