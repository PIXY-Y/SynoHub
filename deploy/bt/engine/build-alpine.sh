#!/bin/sh
# Alpine Linux 3.22 x86_64; produces only static Linux binaries (no DSM glibc requirement).
set -eu
here=$(CDPATH= cd -- "$(dirname "$0")" && pwd)
out=${1:?usage: build-alpine.sh /absolute/output/path}
mkdir -p "$out/licenses"; out=$(cd "$out" && pwd)
[ "$(uname -m)" = x86_64 ]
[ "$(pkgconf --modversion libtorrent-rasterbar)" = 2.0.11 ]
cd "$here/discovery"
CGO_ENABLED=0 GOARCH=amd64 GOAMD64=v1 go build -buildvcs=false -trimpath -ldflags='-s -w -buildid=' -o "$out/bt-engine" .
cd "$here"
g++ -std=c++17 -march=x86-64 -mtune=generic -O2 -static -s -o "$out/bt-session" session.cpp $(pkgconf --static --cflags --libs libtorrent-rasterbar) -pthread
cp licenses/*.txt "$out/licenses"; cp LICENSES.md "$out/licenses/DEPENDENCIES.md"
for bin in "$out/bt-engine" "$out/bt-session"; do
    if readelf -lWd "$bin" | grep -qE 'INTERP|NEEDED';then echo "Unexpected dynamic linker or dependency" >&2; exit 1; fi
done
(cd "$out" && sha256sum bt-engine bt-session > engine.SHA256)
