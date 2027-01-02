//! mojocore: bagian inti Mojo Extended yang ditulis ulang dengan Rust.
//! Semua fungsi `extern "C"` dipanggil dari shim JNI (jni/mojocore_jni.c).
mod inflate;
mod zip;
mod lrc;
mod png;
pub use png::skin_slim;
mod sha;
mod download;
mod catalog;
mod transfer;
mod motion;
mod maven;
mod contentmeta;
mod version;
mod rules;
mod mathutils;
mod gameversions;
mod datetime;
mod keycodes;
mod signature;
mod matrix;
mod cropper;
mod content;
mod cache;
mod font;
mod lyrics;
mod gamepad;
mod colors;
mod skin;
mod touch;
mod gyro;
mod pacing;
mod recording;
pub mod ui;

use std::os::raw::c_int;

/// Hash file. kind: 0 = SHA-1, 1 = SHA-256. out minimal 32 byte. Return panjang hash, atau -1 kalau gagal.
#[no_mangle]
pub unsafe extern "C" fn mojo_hash_file(path: *const u8, len: usize, kind: c_int, out: *mut u8) -> c_int {
    use std::os::unix::ffi::OsStrExt;
    if path.is_null() || out.is_null() {
        return -1;
    }
    let p = std::path::Path::new(std::ffi::OsStr::from_bytes(std::slice::from_raw_parts(path, len)));
    let k = if kind == 1 { sha::Kind::Sha256 } else { sha::Kind::Sha1 };
    match sha::hash_file(k, p) {
        Ok(h) => {
            std::ptr::copy_nonoverlapping(h.as_ptr(), out, h.len());
            h.len() as c_int
        }
        Err(_) => -1,
    }
}

/// Parse LRC (UTF-8). Keluaran: baris "ms\tteks\n" (teks tanpa tab/newline). Bebaskan dengan mojo_free.
#[no_mangle]
pub unsafe extern "C" fn mojo_parse_lrc(data: *const u8, len: usize, out_len: *mut usize) -> *mut u8 {
    if data.is_null() || out_len.is_null() {
        return std::ptr::null_mut();
    }
    let s = String::from_utf8_lossy(std::slice::from_raw_parts(data, len));
    let mut res = String::new();
    for l in lrc::parse(&s) {
        res.push_str(&l.t.to_string());
        res.push('\t');
        res.push_str(&l.text.replace(['\t', '\r', '\n'], " "));
        res.push('\n');
    }
    let mut v = res.into_bytes().into_boxed_slice();
    *out_len = v.len();
    let p = v.as_mut_ptr();
    std::mem::forget(v);
    p
}

/// Ekstrak zip. Status ditulis ke out_status: 0 = ok, 1 = tidak didukung (pakai jalur lama), 2 = gagal.
/// Pesan (UTF-8) dikembalikan lewat buffer yang dibebaskan dengan mojo_free.
#[no_mangle]
pub unsafe extern "C" fn mojo_zip_extract(
    zip: *const u8, zip_len: usize, prefix: *const u8, prefix_len: usize, dest: *const u8, dest_len: usize,
    out_status: *mut c_int, out_len: *mut usize,
) -> *mut u8 {
    use std::os::unix::ffi::OsStrExt;
    if zip.is_null() || dest.is_null() || out_status.is_null() || out_len.is_null() {
        return std::ptr::null_mut();
    }
    let zp = std::path::Path::new(std::ffi::OsStr::from_bytes(std::slice::from_raw_parts(zip, zip_len)));
    let dp = std::path::Path::new(std::ffi::OsStr::from_bytes(std::slice::from_raw_parts(dest, dest_len)));
    let prefix_bytes: &[u8] = if prefix.is_null() { &[] } else { std::slice::from_raw_parts(prefix, prefix_len) };
    let (status, msg) = match std::str::from_utf8(prefix_bytes) {
        Err(_) => (1, "awalan bukan UTF-8".to_string()),
        Ok(pfx) => match zip::extract(zp, pfx, dp) {
            Ok(n) => (0, n.to_string()),
            Err(zip::Fail::Unsupported(m)) => (1, m),
            Err(zip::Fail::Error(m)) => (2, m),
        },
    };
    *out_status = status;
    let mut v = msg.into_bytes().into_boxed_slice();
    *out_len = v.len();
    let p = v.as_mut_ptr();
    std::mem::forget(v);
    p
}

/// Untuk uji: ekstrak zip, kembalikan jumlah file atau Err(pesan, apakah_tidak_didukung).
pub fn zip_extract(zip: &std::path::Path, prefix: &str, dest: &std::path::Path) -> Result<usize, (String, bool)> {
    zip::extract(zip, prefix, dest).map_err(|e| match e {
        zip::Fail::Unsupported(m) => (m, true),
        zip::Fail::Error(m) => (m, false),
    })
}

#[no_mangle]
pub unsafe extern "C" fn mojo_free(p: *mut u8, len: usize) {
    if !p.is_null() {
        drop(Box::from_raw(std::slice::from_raw_parts_mut(p, len)));
    }
}

/// 1 = slim, 0 = klasik, -1 = tidak diketahui.
#[no_mangle]
pub unsafe extern "C" fn mojo_skin_slim(data: *const u8, len: usize) -> c_int {
    if data.is_null() {
        return -1;
    }
    png::skin_slim(std::slice::from_raw_parts(data, len))
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn ffi_lrc_roundtrip() {
        let src = b"[00:01.00]a\tb\n[00:00.50]c";
        unsafe {
            let mut n = 0usize;
            let p = mojo_parse_lrc(src.as_ptr(), src.len(), &mut n);
            let s = std::str::from_utf8(std::slice::from_raw_parts(p, n)).unwrap().to_string();
            mojo_free(p, n);
            assert_eq!(s, "500\tc\n1000\ta b\n");
        }
    }
}

// ---- loader / JNI untuk libmojort (menggantikan kode C di jni/jre_launcher, jvm_hooks, dst.) ----
#[macro_use]
mod jni;
mod jni_slots;
mod log;
mod sys;
mod util;
mod abort;
mod hinter;
mod hooks;
mod nativelib;
mod logger;
mod launcher;
