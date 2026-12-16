#!/usr/bin/env bash
# Builds libbox.aar from the cloned sing-box source using sing-box's own Makefile.
set -euo pipefail
cd sing-box
make lib_install
make lib_android
AAR="$(find . -maxdepth 2 -name 'libbox*.aar' | head -1)"
if [ -z "$AAR" ]; then
  echo "libbox AAR not produced" >&2
  exit 1
fi
mkdir -p ../libbox-out
cp "$AAR" ../libbox-out/libbox.aar
ls -lh ../libbox-out/libbox.aar
