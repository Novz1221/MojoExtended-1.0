//! Deklarasi libc yang dibutuhkan, plus glue dari jni/mojort_abi.c (konstanta/ukuran dari header NDK).
use std::os::raw::{c_char, c_int, c_long, c_void};

extern "C" {
    pub fn dlopen(path: *const c_char, flags: c_int) -> *mut c_void;
    pub fn dlsym(handle: *mut c_void, name: *const c_char) -> *mut c_void;
    pub fn dlclose(handle: *mut c_void) -> c_int;
    pub fn dlerror() -> *const c_char;
    pub fn getenv(name: *const c_char) -> *const c_char;
    pub fn pipe(fds: *mut c_int) -> c_int;
    pub fn dup2(a: c_int, b: c_int) -> c_int;
    pub fn fdatasync(fd: c_int) -> c_int;
    pub fn write(fd: c_int, buf: *const c_void, n: usize) -> isize;
    pub fn chdir(path: *const c_char) -> c_int;

    // mojort_abi.c
    pub fn mojo_rtld_now() -> c_int;
    pub fn mojo_rtld_global() -> c_int;
    pub fn mojo_rtld_noload() -> c_int;
    pub fn mojo_api_level() -> c_int;
    pub fn mojo_reset_signals();
    pub fn mojo_stdio_setup();
    pub fn mojo_futex_wait(word: *mut u32, val: u32) -> c_long;
    pub fn mojo_futex_wake(word: *mut u32, n: c_int) -> c_long;

    // mojoexec (library lain di APK)
    pub fn mojoexec_acq_vulkan_handle() -> *mut c_void;
    pub fn mojoexec_acq_egl_handle() -> *mut c_void;
}

pub fn dl_error_string() -> String {
    unsafe {
        let p = dlerror();
        if p.is_null() {
            "unspecified".to_string()
        } else {
            std::ffi::CStr::from_ptr(p).to_string_lossy().into_owned()
        }
    }
}
