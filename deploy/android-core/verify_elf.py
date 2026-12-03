"""Verify the Android PIE/ABI and native page alignment of both staged executables."""
import hashlib
import struct
import sys
from pathlib import Path


def verify(path, arch):
    blob = path.read_bytes()
    if blob[:7] != b"\x7fELF\x02\x01\x01":
        raise ValueError(f"{path}: not ELF64 little-endian")
    typ, machine = struct.unpack_from("<HH", blob, 16)
    if (typ, machine) != (3, arch):
        raise ValueError(f"{path}: incorrect ELF type/architecture")
    phoff, = struct.unpack_from("<Q", blob, 32)
    size, count = struct.unpack_from("<HH", blob, 54)
    headers = [struct.unpack_from("<IIQQQQQQ", blob, phoff+i*size) for i in range(count)]
    ld = [blob[off:off+length].rstrip(b"\0") for kind, _, off, _, _, length, _, _ in headers if kind == 3]
    align = [n for kind, _, _, _, _, _, _, n in headers if kind == 1]
    if ld != [b"/system/bin/linker64"] or not align or min(align) < 16384:
        raise ValueError(f"{path}: must use Android linker64 and 16 KiB PT_LOAD alignment")
    return hashlib.sha256(blob).hexdigest()


if __name__ == "__main__":
    root = Path(sys.argv[1])
    for abi, arch in [("x86_64",62), ("arm64-v8a",183)]:
        path = root/abi/"libeasytier_core.so"
        print(verify(path, arch), path)
