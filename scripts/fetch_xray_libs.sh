#!/usr/bin/env bash
set -euo pipefail

mkdir -p app/libs app/src/main/assets
AAR_URL="https://github.com/2dust/AndroidLibXrayLite/releases/download/v26.11.9/libv2ray.aar"

if [ ! -f "app/libs/libv2ray.aar" ]; then
  echo "Downloading libv2ray.aar from $AAR_URL..."
  curl -fsSL "$AAR_URL" -o app/libs/libv2ray.aar
fi

echo "Extracting geoip.dat and geosite.dat into app/src/main/assets/..."
unzip -o -j app/libs/libv2ray.aar "assets/geoip.dat" "assets/geosite.dat" -d app/src/main/assets/
ls -lh app/libs/libv2ray.aar app/src/main/assets/geoip.dat app/src/main/assets/geosite.dat
