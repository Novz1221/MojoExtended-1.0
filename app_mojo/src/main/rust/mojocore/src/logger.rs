//! Port stdio_is.c: alihkan stdout/stderr ke pipe, tulis ke latestlog.txt dan kirim ke listener Java.
use crate::jni::*;
use crate::sys;
use std::fs::File;
use std::io::{self, Read, Write};
use std::os::unix::io::FromRawFd;
use std::process::{Command, Stdio};
use std::sync::atomic::{AtomicPtr, Ordering};
use std::sync::Mutex;

static LOG: Mutex<Option<File>> = Mutex::new(None);
static RING: Mutex<Vec<u8>> = Mutex::new(Vec::new());
const RING_LIMIT: usize = 64 * 1024;
static LISTENER_LOCK: Mutex<()> = Mutex::new(());
static LISTENER: AtomicPtr<std::ffi::c_void> = AtomicPtr::new(std::ptr::null_mut());
static ON_EVENT: AtomicPtr<std::ffi::c_void> = AtomicPtr::new(std::ptr::null_mut());

fn contains(hay: &[u8], needle: &[u8]) -> bool {
    hay.windows(needle.len()).any(|w| w == needle)
}

fn record_buffer(buf: &[u8]) {
    // Write immediately to the kernel page cache. Let Android schedule disk writeback.
    if let Some(file) = LOG.lock().unwrap().as_mut() {
        let _ = file.write_all(buf);
    }
}

fn ring_push(bytes: &[u8]) {
    if let Ok(mut ring) = RING.lock() {
        ring.extend_from_slice(bytes);
        if ring.len() > RING_LIMIT {
            let drop = ring.len() - RING_LIMIT;
            ring.drain(..drop);
        }
    }
}

fn ring_push_line(bytes: &[u8]) {
    let line = bytes.strip_suffix(b"\n").unwrap_or(bytes);
    let mut record = Vec::with_capacity(line.len() + 1);
    record.extend_from_slice(line);
    record.push(b'\n');
    ring_push(&record);
}

// Keep the Java listener alive while the overlay can be closed on another thread.
unsafe fn listener_ref(env: Env) -> jobject {
    if LISTENER.load(Ordering::Acquire).is_null() {
        return std::ptr::null_mut();
    }
    let _guard = LISTENER_LOCK.lock().unwrap();
    new_local_ref(env, LISTENER.load(Ordering::Acquire))
}

unsafe fn publish(env: Env, bytes: &[u8], chars: &mut Vec<u16>) {
    record_buffer(bytes);
    ring_push_line(bytes);
    let listener = listener_ref(env);
    if listener.is_null() { return; }
    let text = bytes.strip_suffix(b"\n").unwrap_or(bytes);
    chars.clear();
    chars.extend(String::from_utf8_lossy(text).encode_utf16());
    let js = new_string_utf16(env, chars);
    if chars.capacity() > 16384 { *chars = Vec::new(); }
    if !js.is_null() {
        call_void_method_1(env, listener, ON_EVENT.load(Ordering::Acquire), js);
        delete_local_ref(env, js);
    }
    delete_local_ref(env, listener);
}

// Preserve partial lines across reads. Drop oversized records until their newline
// so a split filter marker cannot leak and a noisy producer cannot grow memory.
fn pump(mut input: impl Read, mut emit: impl FnMut(&[u8])) -> io::Result<()> {
    const LIMIT: usize = 64 * 1024;
    let mut buf = [0u8; 16384];
    let mut line = Vec::new();
    let mut batch = Vec::new();
    let mut skipping = false;
    loop {
        let n = match input.read(&mut buf) {
            Err(e) if e.kind() == io::ErrorKind::Interrupted => continue,
            result => result?,
        };
        if n == 0 {
            if !line.is_empty() && !contains(&line, b"Session ID is") { emit(&line); }
            return Ok(());
        }
        for part in buf[..n].split_inclusive(|&b| b == b'\n') {
            if !skipping && line.is_empty() && part.ends_with(b"\n") {
                if !contains(part, b"Session ID is") { batch.extend_from_slice(part); }
                continue;
            }
            if line.len() + part.len() > LIMIT {
                line.clear();
                skipping = true;
            }
            if !skipping { line.extend_from_slice(part); }
            if part.ends_with(b"\n") {
                if !skipping && !contains(&line, b"Session ID is") {
                    batch.extend_from_slice(&line);
                }
                skipping = false;
                line.clear();
            }
        }
        if !batch.is_empty() {
            emit(&batch);
            batch.clear();
            if batch.capacity() > 2 * buf.len() { batch = Vec::new(); }
        }
        if line.is_empty() && line.capacity() > buf.len() { line = Vec::new(); }
    }
}

fn capture(env: Env) -> io::Result<()> {
    let mut child = Command::new("/system/bin/logcat")
        .args(["-T", "1", "-v", "brief", "-s", "jrelog", "LIBGL", "NativeInput"])
        .stdout(Stdio::piped()).stderr(Stdio::null()).spawn()?;
    let mut chars = Vec::new();
    let result = pump(child.stdout.take().unwrap(), |bytes| unsafe { publish(env, bytes, &mut chars) });
    if result.is_err() { let _ = child.kill(); }
    let status = child.wait()?;
    result?;
    if status.success() { Ok(()) } else { Err(io::Error::other(status.to_string())) }
}

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_Logger_captureLogcat(env: Env, _c: jclass) {
    if let Err(e) = capture(env) { throw_io(env, &e.to_string()); }
}

fn logger_thread(vm: usize, read_fd: i32) {
    unsafe {
        let vm = vm as Vm;
        let mut env: Env = std::ptr::null_mut();
        if vm_attach(vm, &mut env) != JNI_OK {
            return;
        }
        let f = File::from_raw_fd(read_fd);
        let mut chars = Vec::new();
        let _ = pump(f, |bytes| publish(env, bytes, &mut chars));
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
        Ok(f) => *LOG.lock().unwrap() = Some(f),
        Err(e) => {
            throw_io(env, &e.to_string());
            return;
        }
    }
    let mut vm: Vm = std::ptr::null_mut();
    get_java_vm(env, &mut vm);
    let (vmu, rfd) = (vm as usize, pfd[0]);
    if let Err(e) = std::thread::Builder::new().spawn(move || logger_thread(vmu, rfd)) {
        *LOG.lock().unwrap() = None;
        throw_io(env, &e.to_string());
    }
}

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_Logger_appendToLog(env: Env, _c: jclass, text: jstring) {
    let p = get_string_utf_chars(env, text);
    if p.is_null() {
        return;
    }
    let bytes = std::ffi::CStr::from_ptr(p).to_bytes();
    if contains(bytes, b"Session ID is") {
        release_string_utf_chars(env, text, p);
        return;
    }
    let mut v = Vec::with_capacity(bytes.len() + 1);
    v.extend_from_slice(bytes);
    release_string_utf_chars(env, text, p);
    v.push(b'\n');
    record_buffer(&v);
    ring_push(&v);
    let listener = listener_ref(env);
    if !listener.is_null() {
        call_void_method_1(env, listener, ON_EVENT.load(Ordering::Acquire), text);
        delete_local_ref(env, listener);
    }
}

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_Logger_nativeLogSnapshot(env: Env, _c: jclass) -> jstring {
    let data = RING.lock().map(|ring| ring.clone()).unwrap_or_default();
    let chars: Vec<u16> = String::from_utf8_lossy(&data).encode_utf16().collect();
    new_string_utf16(env, &chars)
}

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_Logger_setLogListener(env: Env, _c: jclass, l: jobject) {
    let new = if l.is_null() { std::ptr::null_mut() } else { new_global_ref(env, l) };
    let _guard = LISTENER_LOCK.lock().unwrap();
    let old = LISTENER.swap(new, Ordering::AcqRel);
    if !old.is_null() {
        delete_global_ref(env, old);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ring_keeps_last_lines() {
        *RING.lock().unwrap() = Vec::new();
        ring_push_line(b"first\n");
        ring_push_line(b"second");
        assert_eq!(String::from_utf8_lossy(&RING.lock().unwrap()), "first\nsecond\n");
        ring_push(&vec![b'x'; RING_LIMIT]);
        let ring = RING.lock().unwrap();
        assert_eq!(ring.len(), RING_LIMIT);
        assert!(!ring.starts_with(b"first"));
    }

    #[test]
    fn split_records_and_filter() {
        let text = "first\nSession ID is private\n🎵\nlast".as_bytes();
        for i in 0..=text.len() {
            let mut output = Vec::new();
            pump((&text[..i]).chain(&text[i..]), |b| output.extend_from_slice(b)).unwrap();
            assert_eq!(output, "first\n🎵\nlast".as_bytes());
        }
    }

    #[test]
    fn keep_partial_record_after_large_batch() {
        let mut input = vec![b'a'; 20000];
        input.push(b'\n');
        input.extend_from_slice(&vec![b'b'; 20000]);
        input.push(b'\n');
        let mut output = Vec::new();
        pump(input.as_slice(), |b| output.extend_from_slice(b)).unwrap();
        assert_eq!(output, input);
    }

    #[test]
    fn batch_and_recover_after_oversized_line() {
        let mut text = vec![b'x'; 65537];
        text.extend_from_slice(b"\na\nb\nc\n");
        let mut events = Vec::new();
        pump(text.as_slice(), |b| events.push(b.to_vec())).unwrap();
        assert_eq!(events, vec![b"a\nb\nc\n".to_vec()]);
    }
}
