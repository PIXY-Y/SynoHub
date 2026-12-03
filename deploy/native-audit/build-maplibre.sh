#!/bin/sh
# Build locally, no signing or publishing. Upstream android-release.yml uses the same apackage target.
set -eu
cd "${1:?pass prepared maplibre source directory}"
# Upstream reads git rev-parse HEAD for its BuildConfig. Supply the real commit
# metadata without checking out files (all source is from the verified kit).
rev=9e2084d3a7707bfdbb4bafdeb1bd067578b31585
if [ ! -e .git ]; then
    git init -q .
    git fetch --no-tags --filter=tree:0 --depth=1 https://github.com/maplibre/maplibre-native.git "$rev"
    git update-ref HEAD FETCH_HEAD
fi
test "$(git rev-parse HEAD)" = "$rev"
export IS_LOCAL_DEVELOPMENT=false
npm ci --ignore-scripts
cd platform/android
RENDERER=opengl BUILDTYPE=Release make apackage
