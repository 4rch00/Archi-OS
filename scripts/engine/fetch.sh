#!/usr/bin/env bash
# Puts the current video engine in place of the older one in Git LFS. It lies on the branch "engine".
set -euo pipefail
cd "$(dirname "$0")/../.."
work="$(mktemp -d)"
from=https://raw.githubusercontent.com/4rch00/Archi-OS/engine
curl -fsSL --retry 5 --retry-all-errors -o "$work/engine.7z" "$from/mpv-dev-x86_64-20270101-d24e7fb002.7z"
curl -fsSL --retry 5 --retry-all-errors -o "$work/vulkan-1.dll" "$from/vulkan-1.dll"
sha256sum -c - <<EOF
adc8114ac6ef3b151cf12d833e922db87e5e5215933eb556eeb4e2971902ecb6  $work/engine.7z
c3d708675bc079989994a9dcaced998e6fec2e9a36bfe17630e6f2e794ae9383  $work/vulkan-1.dll
EOF
7z e -y -o"$work" "$work/engine.7z" libmpv-2.dll > /dev/null
mv -f "$work/libmpv-2.dll" "$work/vulkan-1.dll" composeApp/src/desktopMain/native/windows/runtime/
rm -rf "$work"
