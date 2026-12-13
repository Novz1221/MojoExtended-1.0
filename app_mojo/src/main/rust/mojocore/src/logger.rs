//! Port stdio_is.c: alihkan stdout/stderr ke pipe, tulis ke latestlog.txt dan kirim ke listener Java.
use crate::jni::*;
use crate::sys;
use std::io::Read;
use std::os::unix::io::{FromRawFd, IntoRawFd};
use std::sync::atomic::{AtomicI32, AtomicPtr, Ordering};

static LOG_FD: AtomicI32 = AtomicI32::new(-1);
static LISTENER: AtomicPtr<std::ffi::c_void> = AtomicPtr::new(std::ptr::null_mut());
static ON_EVENT: AtomicPtr<std::ffi::c_void> = AtomicPtr::new(std::ptr::null_mut());

fn contains(hay: &[u8], needle: &[u8]) -> bool {
    hay.windows(needle.len()).any(|w| w == needle)
}

/// true = baris boleh diteruskan ke listener
fn record_buffer(buf: &[u8]) -> bool {
    if contains(buf, b"Session ID is") {
        return false;
    }
    let fd = LOG_FD.load(Ordering::Acquire);
    if fd != -1 {
        unsafe {
            sys::write(fd, buf.as_ptr() as *const _, buf.len());
            sys::fdatasync(fd);
        }
    }
    true
}

fn logger_thread(vm: usize, read_fd: i32) {
    unsafe {
        let vm = vm as Vm;
        let mut env: Env = std::ptr::null_mut();
        if vm_attach(vm, &mut env) != JNI_OK {
            return;
        }
        let mut f = std::fs::File::from_raw_fd(read_fd);
        let mut buf = [0u8; 2050];
        loop {
            let n = match f.read(&mut buf[..2049]) {
                Ok(0) | Err(_) => break,
                Ok(n) => n,
            };
            let record = record_buffer(&buf[..n]);
            let mut len = n;
            if buf[len - 1] == b'\n' {
                len -= 1;
            }
            buf[len] = 0;
            let listener = LISTENER.load(Ordering::Acquire);
            if record && !listener.is_null() {
                // NewStringUTF membaca sampai NUL pertama, sama seperti kode C
                let js = new_string_utf(env, buf.as_ptr() as *const _);
                call_void_method_1(env, listener, ON_EVENT.load(Ordering::Acquire), js);
                delete_local_ref(env, js);
            }
        }
        let _ = f.into_raw_fd();
        vm_detach(vm);
    }
}

unsafe fn throw_io(env: Env, msg: &str) {
    let cls = find_class(env, cs!("java/io/IOException"));
    let m = std::ffi::CString::new(msg.replace('\0', " ")).unwrap_or_default();
    throw_new(env, cls, m.as_ptr());
}

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_Logger_begin(env: Env, _c: jclass, log_path: jstring) {
    let old = LOG_FD.swap(-1, Ordering::AcqRel);
    if old != -1 {
        drop(std::fs::File::from_raw_fd(old));
    }
    if ON_EVENT.load(Ordering::Acquire).is_null() {
        let cls = find_class(env, cs!("git/artdeell/mojo/Logger$eventLogListener"));
        ON_EVENT.store(
            get_method_id(env, cls, cs!("onEventLogged"), cs!("(Ljava/lang/String;)V")),
            Ordering::Release,
        );
    }
    sys::mojo_stdio_setup();

    let mut pfd = [0i32; 2];
    sys::pipe(pfd.as_mut_ptr());
    sys::dup2(pfd[1], 1);
    sys::dup2(pfd[1], 2);

    let Some(path) = crate::util::jstring_to_string(env, log_path) else { return };
    match std::fs::OpenOptions::new().write(true).truncate(true).open(&path) {
        Ok(f) => LOG_FD.store(f.into_raw_fd(), Ordering::Release),
        Err(e) => {
            LOG_FD.store(0, Ordering::Release);
            throw_io(env, &e.to_string());
            return;
        }
    }
    let mut vm: Vm = std::ptr::null_mut();
    get_java_vm(env, &mut vm);
    let (vmu, rfd) = (vm as usize, pfd[0]);
    if let Err(e) = std::thread::Builder::new().spawn(move || logger_thread(vmu, rfd)) {
        let fd = LOG_FD.swap(-1, Ordering::AcqRel);
        if fd > 0 {
            drop(std::fs::File::from_raw_fd(fd));
        }
        throw_io(env, &e.to_string());
    }
}

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_Logger_appendToLog(env: Env, _c: jclass, text: jstring) {
    let p = get_string_utf_chars(env, text);
    if p.is_null() {
        return;
    }
    let mut v = std::ffi::CStr::from_ptr(p).to_bytes().to_vec();
    release_string_utf_chars(env, text, p);
    v.push(b'\n');
    let listener = LISTENER.load(Ordering::Acquire);
    if record_buffer(&v) && !listener.is_null() {
        call_void_method_1(env, listener, ON_EVENT.load(Ordering::Acquire), text);
    }
}

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_Logger_setLogListener(env: Env, _c: jclass, l: jobject) {
    let new = if l.is_null() { std::ptr::null_mut() } else { new_global_ref(env, l) };
    let old = LISTENER.swap(new, Ordering::AcqRel);
    if !old.is_null() {
        delete_global_ref(env, old);
    }
}
