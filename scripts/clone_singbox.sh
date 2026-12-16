#!/usr/bin/env bash
# Clones the latest stable sing-box release into ./sing-box (shallow).
set -euo pipefail
TAG="$(git ls-remote --tags --refs https://github.com/SagerNet/sing-box.git \
  | awk -F/ '{print $3}' | grep -v -- '-' | sort -V | tail -1)"
if [ -z "$TAG" ]; then
  echo "No stable sing-box tag found" >&2
  exit 1
fi
echo "Using sing-box $TAG"
rm -rf sing-box
git clone --depth 1 --branch "$TAG" https://github.com/SagerNet/sing-box.git sing-box
echo "SINGBOX_TAG=$TAG" >> "${GITHUB_ENV:-/dev/null}"
