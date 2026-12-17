# Mojo Extended 1.0.1 Release — Changelog

**Tanggal:** 17 Desember 2026
**Tag:** `1.0.1`
**Nama rilis:** Mojo Extended 1.0.1 Release

Rilis ini adalah kelanjutan dari **Mojo Extended 1.0 Release** (`Release`, 13 Desember 2026).
Fokus utama: **migrasi besar-besaran ke Rust** untuk modul `mojocore`, stabilitas launcher,
dan perbaikan kompatibilitas Minecraft 26.3 / Fabric.

## Penambahan fitur (Rust)

- **Rust-drawn FPS monitor** di quick settings: overlay FPS dengan sakelar on/off, plus kontrol ukuran dan posisi (`c5ce439`, `284ba65`, `7046804`).
- **Rust Frame Pacing**: `mojocore` diekspor dengan SDL3-shared untuk frame pacing Android; dialog bantuan ditambahkan (`0a22e0f`, `32b6c21`, `f368c8e`).
- **Parser versi & mod-loader di Rust**: JVersionList dibangun dari wire format Rust tanpa Gson, dengan fallback Gson untuk profil Fabric (`a6ef0b0`, `cbdc04c`, `f84f712`, `80ba5b9`).
- **Evaluasi aturan library (`MoJsonRule`)**, MathUtils, MatrixUtils, DateUtils, KeycodeUtils, dan decoding signature dipindah ke Rust dengan unit test; fallback Java tetap ada (`2cc7266`, `3846db0`, `17fdfef`, `237f687`).
- **Cache & metadata di Rust**: cache download, verifikasi SHA-1, metadata konten, validasi aset, dan log ring (`97fd7ad`, `f8d57ad`).
- **Logcat game di Rust** dengan batasan update Android log viewer (`3f34a7a`).
- **Lirik & playlist**: cache lirik, hasil LRCLIB, playlist dan history parsing dipindah ke Rust (`dba6961`, `21e5881`).
- **Native Activity Rust**: fondasi NativeActivity, render EGL/GLES, input, dan UI Rust eksperimen — UI NativeActivity kemudian dihapus, modul dipertahankan sebagai placeholder (`bfbdd5c`, `f72a3b5`, `98a0ad9`, `6e73458`).

## Perbaikan & stabilitas

- Perbaikan berulang versi LWJGL untuk kompatibilitas profileFabric/26.3 (`15576d5` … `c99fd2f`).
- Linker Rust Android diperbaiki memakai NDK clang via `CARGO_TARGET_*_LINKER` (`34de8ca`, `701c390`).
- Fabric classpath: rules kosong kini dianggap allow, jar cache kosong ditolak, diagnostics `MoJsonDownloader` disimpan ke log bersama (`41793e8`, `1bc0cbd`, `858cbcc`).
- Fix warna/parameter versi, skin mesh wrapper, dan helper test Rust (`25b63ca`, `8d78f12`, `c6e1f9c`, `5100b90`, `d58002a`).
- Nama aplikasi/referensi diganti dari **MojoLauncher** menjadi **MojoExtended 1** (`3d85489`).
- `libc++_shared.so` sempat ditambahkan lalu dihapus lagi karena build MobileGlues final sudah link statis (`9572007`, `1eea53f`).

## Catatan versi

- `versionName` sekarang **`1.0.1`** (sebelumnya `justicia-<tanggal>-<commit>-<branch>`).
- `versionCode` tetap berbasis nomor run GitHub Actions / tanggal.
- APK tetap terpisah per arsitektur: `arm64-v8a` dan `armeabi-v7a` (full & noruntime, debug & release).
