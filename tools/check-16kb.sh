#!/usr/bin/env bash
# Checks that every native library in an app bundle or APK loads on 16 KB memory pages, as Google Play requires:
# each ELF LOAD segment must be aligned to at least 16384 bytes, and nothing writable may share a 16 KB page with the end
# of the part made read-only after loading (RELRO). Android makes whole pages read-only, so the first write to such data
# crashes. Google Play flagged libconscrypt_jni.so 2.5.3, whose LOAD segments are aligned and whose data is not clear of it.
#
# Usage: tools/check-16kb.sh release/play/pocketxr-1.5.2-182.aab
# Exits 1 if any library is not ready for 16 KB pages.
set -euo pipefail

if [ $# -ne 1 ] || [ ! -f "$1" ]; then
    echo "Usage: $0 <bundle.aab or app.apk>" >&2
    exit 2
fi

PY=$(command -v python3 || command -v python)

"$PY" - "$1" <<'EOF'
import struct, sys, zipfile

bad = 0
with zipfile.ZipFile(sys.argv[1]) as z:
    libs = sorted(n for n in z.namelist() if n.endswith(".so"))
    for name in libs:
        b = z.read(name)
        if b[:4] != b"\x7fELF" or b[4] != 2:
            print(f"skip  (not a 64-bit ELF)  {name}")
            continue
        phoff, = struct.unpack_from("<Q", b, 0x20)
        phentsize, phnum = struct.unpack_from("<HH", b, 0x36)
        headers = [struct.unpack_from("<IIQQQQQQ", b, phoff + i * phentsize) for i in range(phnum)]
        loads = [h[7] for h in headers if h[0] == 1]  # PT_LOAD: p_align
        low = min(loads) if loads else 0
        cut = False
        for h in headers:
            if h[0] != 0x6474E552:  # PT_GNU_RELRO: p_vaddr, p_memsz
                continue
            end = h[3] + h[6]
            page_end = (end + 16383) // 16384 * 16384
            # A writable LOAD segment with bytes between the RELRO's end and the end of its last page.
            cut |= any(l[0] == 1 and l[1] & 2 and l[3] < page_end and l[3] + l[6] > end for l in headers)
        ok = low >= 16384 and not cut
        bad += not ok
        print(f"{'ok ' if ok else 'BAD'}  {low:>6}  {name}{'  writable data on RELRO last 16 KB page' if cut else ''}")
    print(f"{len(libs)} libraries, {bad} not ready for 16 KB pages")
sys.exit(1 if bad else 0)
EOF
