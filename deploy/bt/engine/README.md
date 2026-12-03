# SynoHubBT — native x86_64 download engine

This is a NAS download engine, not a proxy to the phone and not Download Station. The data plane uses upstream C++ libtorrent-rasterbar 2.0.11 (the library family used by TorrDroid's Android libtorrent4j binding); the two executables are built from public source/Alpine packages, not extracted from TorrDroid.

## Build (Linux amd64)

Use Alpine 3.22 x86_64 (release build used Alpine minirootfs 3.22.1, GCC 14.2.0-r6, Go 1.24.13-r0, OpenSSL 3.5.10-r0, Boost 1.84.0-r3, musl 1.2.5-r13). Install development tools in a builder only; no build tools or third-party runtimes on the NAS:

```
apk add g++ binutils pkgconf boost-dev go openssl-dev openssl-libs-static     libtorrent-rasterbar-dev=2.0.11-r0 libtorrent-rasterbar-static=2.0.11-r0
sh deploy/bt/engine/build-alpine.sh "$PWD/releases/bt-build"
```

Both binaries are static amd64 Linux ELF; the build rejects an ELF interpreter or dynamic NEEDED entry. The DSM package must ship both files in the same directory plus the accompanying licenses.

## Interfaces

```
bt-engine --torrent /private/uploaded.torrent --dest /exclusive/job-directory --resume /private/job.resume
bt-engine --magnet-file /private/job.magnet --dest /exclusive/job-directory --resume /private/job.resume
```

The task manager creates a fresh destination per job and preserves it for resume. Metadata and resume are manager-owned. Provide exactly one input. One NDJSON status per line (bytes; bytes/second). Exit 0 when verified complete, 75 on a checkpointed SIGTERM/SIGINT pause, 1 on failure. Reuse the same input, destination and resume path on resume. The session exits after completion rather than remaining as a seed. During download, normal BT peers on established outgoing connections may exchange pieces.

The bt-engine frontend obtains peers via HTTP(S)/UDP tracker announcements and a read-only BEP 5 lookup for public torrents, then passes endpoints over a private subprocess pipe. TCP payload connections originate from the NAS. Libtorrent's listen_interfaces is deliberately empty; no TCP/uTP acceptor, UPnP/NAT-PMP, multicast local discovery, RPC or inbound DHT service is started. The tracker is told port zero (no advertised incoming service). Trackers which require an open port, unreachable-only swarms, and UDP-only peers may not work. Nothing in the engine changes router config. A torrent marked private uses only the supplied tracker(s), not DHT or PEX. Use the .torrent file supplied by a private tracker: its peers may deliberately not share BEP 9 metadata. A magnet with tracker(s) stays off DHT until metadata identifies a public torrent. Hash-only magnets are treated as public DHT lookups.

## Real isolated transfer test

Install python3 in the builder. To keep even DHT bootstrap from reaching a public host, run the transfer test in a new network namespace with only loopback. The test seeder listens on localhost **in that namespace only**; it is not packaged. From the repo root:

```
pkgconf --version
g++ -std=c++17 -O2 deploy/bt/engine/tests/seeder.cpp $(pkgconf --cflags --libs libtorrent-rasterbar) -o /tmp/bt-test-seed
unshare -n sh -c 'ip link set lo up; exec su -s /bin/sh nobody -c "python3 deploy/bt/engine/tests/transfer.py releases/bt-build/bt-engine /tmp/bt-test-seed"'
```

The test seeds a synthetic 4 MiB fixture, downloads a private .torrent to an isolated job directory, pauses at nonzero progress, restarts using its checkpoint, and verifies SHA-256. A second, public fixture tests metadata acquisition by magnet and the same content digest. It samples /proc socket ownership for **both** production processes during transfer and rejects listening sockets. Two invalid .torrent cases exercise path/symlink rejection. The test is not a public swarm throughput benchmark.

## Package queue integration (disposable Alpine builder only)

After building all three release binaries, the following test runs the real package worker and both engine processes. The harness makes a temporary chroot with a simulated DSM share layout and a stub which returns the fixture administrator/service ACL; DSM Package Center, File Station ACL inheritance, Android login and physical NAS hardware are **not** simulated by these components. The worker is launched with UID 65534 after entering the chroot. No public network is present. It submits the Android JSON requests for add/pause/resume and a second magnet add, verifies four receipts, checks the final reported filenames and bytes, and reads and hashes both downloaded files.

```
(cd deploy/bt/engine/discovery && go test -v ./...)
unshare -mn sh -c 'mount --make-rprivate /; ip link set lo up; python3 -B deploy/bt/engine/tests/worker_integration.py releases/bt-build /tmp/bt-test-seed'
```
