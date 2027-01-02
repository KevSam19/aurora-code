# Third-party notices

Aurora Code itself is released under the MIT licence (see `LICENSE`). Its
built-in Termux runtime bundles or downloads components from the Termux
project and other open-source projects. Those components keep their own
licences.

## Termux

- Termux packages and bootstrap: https://github.com/termux/termux-packages
- Bootstrap archive `bootstrap-aarch64.zip`, release `2026.12.27-r1+apt.android-7`
  (SHA-256 `92cdf1e22687cf116b5d8faac6748c47afc3ebd29ec3d7e8c7502a107aa46554`),
  downloaded from the termux-packages GitHub releases during the build.
- The bootstrap is a collection of packages under the licences recorded in
  `/data/data/com.termux/files/usr/share/doc/<package>/copyright` inside the
  installed runtime (also present in the archive under `share/doc/`). The
  source code of each package is available from the Termux packages
  repository and its upstream projects.

## proot (and its loader)

- Termux package `proot` 5.1.107.107, https://github.com/termux/proot
- Licence: GNU General Public License, version 2 (GPL-2.0). The full text is
  in `engine/termux/licenses/proot.copyright` and is copied into the app's
  assets under `termux/licenses/proot.copyright`.
- The bundled files are `engine/termux/proot` and `engine/termux/loader`
  (installed as the native library `libprootloader.so` so Android lets the
  process execute it). Corresponding source is available from the Termux
  proot repository and Termux's package build recipes at
  https://github.com/termux/termux-packages/tree/master/packages/proot.

## talloc

- Termux package `libtalloc` 2.6.0, https://talloc.samba.org/
- Licence: GNU Lesser General Public License, version 3 (LGPL-3.0). See
  `engine/termux/licenses/libtalloc.copyright` and
  `assets/termux/licenses/libtalloc.copyright` in the APK.
- Source: https://git.samba.org/?p=talloc.git and the Termux package recipe.

## libandroid-shmem

- Termux package `libandroid-shmem` 0.7,
  https://github.com/termux/libandroid-shmem
- Licence: BSD 3-Clause. See `engine/termux/licenses/libandroid-shmem.copyright`.
- Source: https://github.com/termux/libandroid-shmem and the Termux package
  recipe.

## libacpty

- Tiny PTY/JNI helper written for Aurora Code (`native/acpty.c`), MIT licence,
  compiled as `libacpty.so`.

## Other bundled components

- opencode runtime (MIT), Claude Code runtime and other components fetched by
  `engine/fetch-runtime.sh` keep their upstream licences.
- AndroidX, Kotlin, Coroutines, WireGuard tunnel, Material Components,
  HiddenApiBypass and Shizuku keep their respective licences.
