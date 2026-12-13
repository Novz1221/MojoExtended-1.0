//! Log ke logcat (Android) dan stdout (yang dialihkan ke latestlog.txt oleh Logger).
use std::ffi::CString;
use std::os::raw::{c_char, c_int};

#[cfg(target_os = "android")]
extern "C" {
    fn __android_log_write(prio: c_int, tag: *const c_char, text: *const c_char) -> c_int;
}

#[cfg(not(target_os = "android"))]
unsafe fn __android_log_write(_prio: c_int, tag: *const c_char, text: *const c_char) -> c_int {
    let t = std::ffi::CStr::from_ptr(tag).to_string_lossy();
    let m = std::ffi::CStr::from_ptr(text).to_string_lossy();
    out(&format!("[{}] {}\n", t, m));
    0
}

fn write_log(prio: c_int, tag: &str, msg: &str) {
    let (Ok(t), Ok(m)) = (CString::new(tag), CString::new(msg.replace('\0', " "))) else { return };
    unsafe {
        __android_log_write(prio, t.as_ptr(), m.as_ptr());
    }
}

pub fn i(tag: &str, msg: &str) {
    write_log(4, tag, msg)
}
pub fn w(tag: &str, msg: &str) {
    write_log(5, tag, msg)
}
pub fn e(tag: &str, msg: &str) {
    write_log(6, tag, msg)
}

/// printf() ke stdout (fd 1) tanpa panic kalau pipe tertutup.
pub fn out(s: &str) {
    unsafe {
        crate::sys::write(1, s.as_ptr() as *const _, s.len());
    }
}
