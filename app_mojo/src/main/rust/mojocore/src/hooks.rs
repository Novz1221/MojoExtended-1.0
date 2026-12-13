//! Port jvm_hooks/*.c: hook ke dalam JVM (LWJGL dlopen, mitigasi EMUI, forkAndExec).
use crate::jni::*;
use crate::sys;
use std::ffi::CStr;
use std::os::raw::{c_char, c_void};
use std::sync::atomic::{AtomicPtr, Ordering};

const TAG: &str = "jvm_hooks";

// ---------- EMUI ----------
unsafe extern "C" fn get_library_path_fix(_env: Env, _cls: jclass, _lib: jlong, _out: jlong, _size: jint) -> jint {
    0
}

pub unsafe fn install_emui_mitigation(env: Env) {
    crate::log::i(TAG, "Installing...");
    let cls = find_class(env, cs!("org/lwjgl/system/SharedLibraryUtil"));
    if cls.is_null() {
        crate::log::e(TAG, "Failed to find target class");
        exception_clear(env);
        return;
    }
    let m = [JNINativeMethod {
        name: cs!("getLibraryPath"),
        signature: cs!("(JJI)I"),
        fn_ptr: get_library_path_fix as *mut c_void,
    }];
    if register_natives(env, cls, m.as_ptr(), 1) != 0 {
        crate::log::e(TAG, "Failed to register the mitigation method");
        exception_clear(env);
    }
}

// ---------- LWJGL dlopen ----------
unsafe extern "C" fn ndlopen_bugfix(_env: Env, _cls: jclass, filename_ptr: jlong, mode: jint) -> jlong {
    let filename = filename_ptr as usize as *const c_char;
    let name = CStr::from_ptr(filename).to_bytes();
    if name.starts_with(b"libvulkan.so") {
        crate::log::out("LWJGL linkerhook: replacing load for libvulkan.so with custom driver\n");
        return sys::mojoexec_acq_vulkan_handle() as usize as jlong;
    }
    if name.starts_with(b"libGLMojo.so") {
        crate::log::out("LWJGL linkerhook: replacing OpenGL with renderspec driver\n");
        return sys::mojoexec_acq_egl_handle() as usize as jlong;
    }
    sys::dlopen(filename, mode) as usize as jlong
}

pub unsafe fn install_lwjgl_dlopen_hook(env: Env) {
    crate::log::i(TAG, "Installing LWJGL dlopen() hook");
    let cls = find_class(env, cs!("org/lwjgl/system/linux/DynamicLinkLoader"));
    if cls.is_null() {
        crate::log::e(TAG, "Failed to find the target class");
        exception_clear(env);
        return;
    }
    let m = [JNINativeMethod { name: cs!("ndlopen"), signature: cs!("(JI)J"), fn_ptr: ndlopen_bugfix as *mut c_void }];
    if register_natives(env, cls, m.as_ptr(), 1) != 0 {
        crate::log::e(TAG, "Failed to register the hooked method");
        exception_clear(env);
    }
}

// ---------- forkAndExec ----------
type ForkAndExec = unsafe extern "C" fn(
    Env, jobject, jint, jobject, jobject, jobject, jint, jobject, jint, jobject, jobject, jboolean,
) -> jint;

static ORIG_FORK: AtomicPtr<c_void> = AtomicPtr::new(std::ptr::null_mut());

unsafe fn string_to_bytes(env: Env, s: &[u8]) -> jobject {
    // sama seperti C: ikut menyalin NUL penutup
    let arr = new_byte_array(env, (s.len() + 1) as jsize);
    let mut buf = s.to_vec();
    buf.push(0);
    set_byte_array_region(env, arr, 0, buf.len() as jsize, buf.as_ptr() as *const i8);
    arr
}

unsafe fn replace_lib_path_in_env_block(env: Env, env_block: &mut jobject, envc: &mut jint, dir: &[u8]) {
    let mut v = Vec::new();
    v.extend_from_slice(b"LD_LIBRARY_PATH=");
    v.extend_from_slice(dir);
    v.push(0);
    v.extend_from_slice(b"PATH=");
    v.extend_from_slice(dir);
    v.push(0);
    let arr = new_byte_array(env, v.len() as jsize);
    set_byte_array_region(env, arr, 0, v.len() as jsize, v.as_ptr() as *const i8);
    *env_block = arr;
    *envc = 2;
}

unsafe extern "C" fn hooked_fork_and_exec(
    env: Env, process: jobject, mode: jint, helperpath: jobject, prog: jobject, arg_block: jobject, argc: jint,
    mut env_block: jobject, mut envc: jint, dir: jobject, std_fds: jobject, redirect: jboolean,
) -> jint {
    let mut prog = prog;
    let p = get_byte_array_elements(env, prog) as *const c_char;
    let full = CStr::from_ptr(p).to_bytes().to_vec();
    release_byte_array_elements(env, prog, p as *mut i8, 0);
    let base: &[u8] = match full.iter().rposition(|&c| c == b'/') {
        Some(i) => &full[i + 1..],
        None => &full[..],
    };

    if base == b"xdg-open" {
        let el = get_byte_array_elements(env, arg_block);
        crate::util::open_link(el as *const c_char);
        release_byte_array_elements(env, arg_block, el, JNI_ABORT);
        return 0;
    } else if base == b"ffmpeg" {
        let fp = sys::getenv(cs!("POJAV_FFMPEG_PATH"));
        if !fp.is_null() {
            let path = CStr::from_ptr(fp).to_bytes();
            let dir_end = path.iter().rposition(|&c| c == b'/').unwrap_or(0);
            let dirname: &[u8] = if dir_end == 0 { if path.first() == Some(&b'/') { b"/" } else { b"." } } else { &path[..dir_end] };
            replace_lib_path_in_env_block(env, &mut env_block, &mut envc, dirname);
            prog = string_to_bytes(env, path);
        }
    }
    let orig = ORIG_FORK.load(Ordering::Acquire);
    if orig.is_null() {
        return -1;
    }
    let orig: ForkAndExec = std::mem::transmute(orig);
    orig(env, process, mode, helperpath, prog, arg_block, argc, env_block, envc, dir, std_fds, redirect)
}

pub unsafe fn hook_exec(env: Env) {
    let libjava = sys::dlopen(cs!("libjava.so"), sys::mojo_rtld_noload());
    if libjava.is_null() {
        crate::log::out("Failed to register forkAndExec: libjava not found\n");
        return;
    }
    let cls;
    let mut orig = sys::dlsym(libjava, cs!("Java_java_lang_UNIXProcess_forkAndExec"));
    if orig.is_null() {
        orig = sys::dlsym(libjava, cs!("Java_java_lang_ProcessImpl_forkAndExec"));
        cls = find_class(env, cs!("java/lang/ProcessImpl"));
    } else {
        cls = find_class(env, cs!("java/lang/UNIXProcess"));
    }
    ORIG_FORK.store(orig, Ordering::Release);
    if cls.is_null() {
        exception_describe(env);
        exception_clear(env);
        return;
    }
    let m = [JNINativeMethod {
        name: cs!("forkAndExec"),
        signature: cs!("(I[B[B[BI[BI[B[IZ)I"),
        fn_ptr: hooked_fork_and_exec as *mut c_void,
    }];
    register_natives(env, cls, m.as_ptr(), 1);
    if exception_check(env) {
        exception_describe(env);
        exception_clear(env);
    } else {
        crate::log::out("Registered forkAndExec\n");
    }
}
