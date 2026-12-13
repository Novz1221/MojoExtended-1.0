//! Port abort_wait.c: thread yang menunggu sinyal keluar dari VM lalu memanggil ExitActivity.showExitMessage.
use crate::jni::*;
use crate::sys;
use std::sync::atomic::{AtomicI32, AtomicPtr, AtomicU32, AtomicBool, Ordering};

static FUTEX_WORD: AtomicU32 = AtomicU32::new(1);
static ABORT_CODE: AtomicI32 = AtomicI32::new(0);
static ABORT_IS_SIGNAL: AtomicBool = AtomicBool::new(false);

static EXIT_VM: AtomicPtr<std::ffi::c_void> = AtomicPtr::new(std::ptr::null_mut());
static EXIT_CLASS: AtomicPtr<std::ffi::c_void> = AtomicPtr::new(std::ptr::null_mut());
static EXIT_METHOD: AtomicPtr<std::ffi::c_void> = AtomicPtr::new(std::ptr::null_mut());
static EXIT_CONTEXT: AtomicPtr<std::ffi::c_void> = AtomicPtr::new(std::ptr::null_mut());

unsafe fn call_exit() -> ! {
    let vm = EXIT_VM.load(Ordering::Acquire) as Vm;
    let mut env: Env = std::ptr::null_mut();
    let mut r = vm_get_env(vm, &mut env as *mut Env as *mut *mut _, JNI_VERSION_1_6);
    if r == JNI_EDETACHED {
        r = vm_attach(vm, &mut env);
    }
    if r != JNI_OK {
        std::process::abort();
    }
    call_static_void_method_exit(
        env,
        EXIT_CLASS.load(Ordering::Acquire),
        EXIT_METHOD.load(Ordering::Acquire),
        EXIT_CONTEXT.load(Ordering::Acquire),
        ABORT_CODE.load(Ordering::Acquire),
        ABORT_IS_SIGNAL.load(Ordering::Acquire),
    );
    loop {
        std::hint::spin_loop();
    }
}

pub fn setup_abort_wait() {
    // thread tanpa std::thread agar tidak menyentuh TLS/handler Rust dari konteks sinyal
    let _ = std::thread::Builder::new().spawn(|| unsafe {
        sys::mojo_futex_wait(FUTEX_WORD.as_ptr(), 1);
        call_exit();
    });
}

/// Dipanggil dari hook exit/abort JVM (bisa dari konteks sinyal): hanya atomic + syscall.
pub fn abort_call(code: i32, is_signal: bool) -> ! {
    ABORT_CODE.store(code, Ordering::Release);
    ABORT_IS_SIGNAL.store(is_signal, Ordering::Release);
    FUTEX_WORD.store(0, Ordering::Release);
    // Sama seperti kode C asli: jumlah pewaris yang dibangunkan dikirim apa adanya (NULL = 0).
    unsafe {
        sys::mojo_futex_wake(FUTEX_WORD.as_ptr(), 0);
    }
    loop {
        std::hint::spin_loop();
    }
}

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_utils_jre_JavaRunner_nativeSetupExit(env: Env, _c: jclass, context: jobject) {
    let mut vm: Vm = std::ptr::null_mut();
    get_java_vm(env, &mut vm);
    EXIT_VM.store(vm as *mut _, Ordering::Release);
    let cls = find_class(env, cs!("git/artdeell/mojo/ExitActivity"));
    EXIT_CLASS.store(new_global_ref(env, cls), Ordering::Release);
    EXIT_METHOD.store(
        get_static_method_id(env, cls, cs!("showExitMessage"), cs!("(Landroid/content/Context;IZ)V")),
        Ordering::Release,
    );
    let old = EXIT_CONTEXT.swap(new_global_ref(env, context), Ordering::AcqRel);
    if !old.is_null() {
        delete_global_ref(env, old);
    }
}
