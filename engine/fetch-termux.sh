#!/bin/sh
# Prepares the files bundled for Aurora Code's built-in Termux runtime.
#
# The bootstrap archive is downloaded once (cached in engine/dl/), verified
# against its SHA-256 and copied into assets. proot, its loader, talloc and
# libandroid-shmem live in engine/termux/ with their licence texts.
set -e
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/.." && pwd)
assets="$root/app/src/main/assets/termux"
jni="$root/app/src/main/jniLibs/arm64-v8a"
version=2026.12.27-r1+apt.android-7
sha=92cdf1e22687cf116b5d8faac6748c47afc3ebd29ec3d7e8c7502a107aa46554
tag=$(printf '%s' "$version" | sed 's/+/%2B/')
url="https://github.com/termux/termux-packages/releases/download/bootstrap-${tag}/bootstrap-aarch64.zip"

mkdir -p "$here/dl" "$assets/lib" "$assets/licenses" "$jni"

# Host-side proot and guest-side helper libraries.
cp "$here/termux/proot" "$assets/proot"
cp "$here/termux/lib/libtalloc.so.2" "$assets/lib/libtalloc.so.2"
cp "$here/termux/lib/libandroid-shmem.so" "$assets/lib/libandroid-shmem.so"
cp "$here/termux/licenses/"*.copyright "$assets/licenses/"
cp "$here/termux/loader" "$jni/libprootloader.so"
cp "$root/native/prebuilt/arm64-v8a/libacpty.so" "$jni/libacpty.so"
chmod 644 "$assets/proot" "$assets/lib/"* "$assets/licenses/"*
chmod 755 "$jni/libprootloader.so" "$jni/libacpty.so"

zip="$here/dl/bootstrap-aarch64.zip"
# Reuse an already bundled copy before hitting the network.
if [ ! -f "$zip" ] && [ -f "$assets/bootstrap-aarch64.zip" ]; then
    if echo "$sha  $assets/bootstrap-aarch64.zip" | sha256sum -c - >/dev/null 2>&1; then
        cp "$assets/bootstrap-aarch64.zip" "$zip"
    fi
fi
if [ ! -f "$zip" ]; then
    echo "Downloading Termux bootstrap $version..."
    curl -fsSL -o "$zip.part" "$url"
    mv "$zip.part" "$zip"
fi
echo "$sha  $zip" | sha256sum -c - >/dev/null
cp "$zip" "$assets/bootstrap-aarch64.zip"
chmod 644 "$assets/bootstrap-aarch64.zip"
echo "Termux assets ready: $assets"
