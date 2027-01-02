#!/bin/sh
# Rebuilds app/src/main/jniLibs/arm64-v8a/libacpty.so.
# Works with Termux's clang package (which targets Android bionic) or an NDK.
set -e
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/.." && pwd)
out="$root/app/src/main/jniLibs/arm64-v8a/libacpty.so"
mkdir -p "$(dirname "$out")"
if command -v clang >/dev/null 2>&1 && [ -f "${PREFIX:-/data/data/com.termux/files/usr}/include/jni.h" ]; then
    clang -shared -fPIC -O2 -Wall -Wextra -I"${PREFIX:-/data/data/com.termux/files/usr}/include" \
        "$here/acpty.c" -o "$out"
elif [ -n "$ANDROID_NDK_HOME" ] && [ -x "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android24-clang" ]; then
    "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android24-clang" \
        -shared -fPIC -O2 -Wall -Wextra "$here/acpty.c" -o "$out"
else
    echo "clang with jni.h (Termux clang) or ANDROID_NDK_HOME is required" >&2
    exit 1
fi
echo "$out"
