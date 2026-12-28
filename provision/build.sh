#!/usr/bin/env bash
# Builds the guest programs (guest/*.c) for ARM64 Windows with clang and lld from LLVM, the way kernel/tests/build.sh
# does, and host/drive.c for the device with the NDK. Output: OUT, by default work/build/provision.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
W="$(cd "$HERE/.." && pwd)"
ROOT="${ROOT:-$W/work/rootfs/core/c}" OUT="${OUT:-$W/work/build/provision}"
LLVM="${LLVM:-/opt/homebrew/opt/llvm@22/bin}" LLD="${LLD:-/opt/homebrew/opt/lld@22/bin}"
mkdir -p "$OUT/lib"
for src in "$HERE"/guest/*.c; do
    name="$(basename "$src" .c)" libs=()
    for dll in $(sed -n 's|^// link: ||p' "$src"); do
        lib="$OUT/lib/$dll.lib"
        if [ ! -f "$lib" ]; then
            python3 "$W/kernel/tools/pe.py" "$ROOT/Windows/System32/$dll" > "$OUT/lib/$dll.def"
            "$LLVM/llvm-dlltool" -m arm64 -d "$OUT/lib/$dll.def" -l "$lib"
        fi
        libs+=("$lib")
    done
    "$LLVM/clang" --target=aarch64-pc-windows-msvc -O1 -ffreestanding -fshort-wchar -fms-extensions -Wall \
        -Wno-unused-function -I "$W/kernel/tests/src" -c "$src" -o "$OUT/$name.obj"
    "$LLD/lld-link" /nologo /machine:arm64 /entry:start /nodefaultlib /subsystem:console \
        "/out:$OUT/$name.exe" "$OUT/$name.obj" "${libs[@]}"
done
NDK="${NDK:-$HOME/Library/Android/sdk/ndk/28.2.13676358}"
"$NDK/toolchains/llvm/prebuilt/darwin-x86_64/bin/aarch64-linux-android31-clang" -O2 -Wall -o "$OUT/drive" "$HERE/host/drive.c"
