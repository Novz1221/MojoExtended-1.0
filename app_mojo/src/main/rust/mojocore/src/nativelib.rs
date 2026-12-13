//! Port native_library_hook.c: hook System.load native (Java 8 / 17 / 21) untuk preload LWJGL dan redirect path.
use crate::hinter::Hinter;
use crate::jni::*;
use crate::{hooks, sys};
use std::ffi::CStr;
use std::os::raw::{c_char, c_void};
use std::sync::atomic::{AtomicPtr, Ordering};
use std::sync::Mutex;

const TAG: &str = "native_library_hook";

static ORIGINAL: AtomicPtr<c_void> = AtomicPtr::new(std::ptr::null_mut());
static OVERRIDES: Mutex<Option<(String, String)>> = Mutex::new(None);

fn api_requires_hints() -> bool {
    static CACHE: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    *CACHE.get_or_init(|| unsafe { sys::mojo_api_level() >= 24 })
}
pub fn api_hints() -> bool {
    api_requires_hints()
}

unsafe fn preload_hook(env: Env, name: &str) {
    let file = name.rsplit('/').next().unwrap_or(name);
    if file == "liblwjgl.so" {
        crate::log::i(TAG, "Running LWJGL preload hooks...");
        hooks::install_lwjgl_dlopen_hook(env);
        hooks::install_emui_mitigation(env);
    }
}

unsafe fn redirect_hook(env: Env, original: jstring, name: &str) -> jstring {
    let guard = OVERRIDES.lock().ok();
    let Some(g) = guard else { return original };
    let Some((dir, repl)) = g.as_ref() else { return original };
    let base = name.rsplit('/').next().unwrap_or(name);
    if !repl.contains(base) {
        return original;
    }
    let new_path = format!("{}/{}", dir, base);
    crate::log::out(&format!("Redirecting library load: {} -> {}\n", name, new_path));
    let Ok(c) = std::ffi::CString::new(new_path) else { return original };
    new_string_utf(env, c.as_ptr())
}

/// Bagian bersama ketiga hook. Mengembalikan jstring nama yang dipakai dan jalankan hinter lewat closure.
unsafe fn with_hook<R>(env: Env, name: jstring, call: impl FnOnce(jstring) -> R) -> R {
    let name_c = get_string_utf_chars(env, name);
    let name_s = if name_c.is_null() { String::new() } else { CStr::from_ptr(name_c).to_string_lossy().into_owned() };
    preload_hook(env, &name_s);
    let new_name = redirect_hook(env, name, &name_s);
    let hints = api_requires_hints();
    let mut hinter = Hinter::new();
    if hints {
        hinter.process(&name_s);
    }
    if !name_c.is_null() {
        release_string_utf_chars(env, name, name_c);
    }
    let r = call(new_name);
    if hints {
        hinter.free();
    }
    r
}

type J21 = unsafe extern "C" fn(Env, jclass, jobject, jstring, jboolean, jboolean) -> jboolean;
type J17 = unsafe extern "C" fn(Env, jclass, jobject, jstring, jboolean, jboolean, jboolean) -> jboolean;
type J8 = unsafe extern "C" fn(Env, jobject, jstring, jboolean);

unsafe extern "C" fn hook_j21(env: Env, cls: jclass, lib: jobject, name: jstring, builtin: jboolean, throw_fail: jboolean) -> jboolean {
    let f: J21 = std::mem::transmute(ORIGINAL.load(Ordering::Acquire));
    with_hook(env, name, |n| f(env, cls, lib, n, builtin, throw_fail))
}
unsafe extern "C" fn hook_j17(env: Env, cls: jclass, lib: jobject, name: jstring, builtin: jboolean, is_jni: jboolean, throw_fail: jboolean) -> jboolean {
    let f: J17 = std::mem::transmute(ORIGINAL.load(Ordering::Acquire));
    with_hook(env, name, |n| f(env, cls, lib, n, builtin, is_jni, throw_fail))
}
unsafe extern "C" fn hook_j8(env: Env, this: jobject, name: jstring, builtin: jboolean) {
    let f: J8 = std::mem::transmute(ORIGINAL.load(Ordering::Acquire));
    with_hook(env, name, |n| f(env, this, n, builtin))
}

unsafe fn test_method(vm_env: Env, cls: jclass, sig: *const c_char) -> bool {
    if !get_static_method_id(vm_env, cls, cs!("load"), sig).is_null() {
        true
    } else {
        exception_clear(vm_env);
        false
    }
}

pub unsafe fn throw_load_exception(env: Env, stage: jint, code: jint, info: Option<&str>) {
    crate::log::e(TAG, &format!("load failure stage={} code={} info={}", stage, code, info.unwrap_or("unspecified")));
    let cls = find_class(env, cs!("git/artdeell/mojo/utils/jre/VMLoadException"));
    if cls.is_null() {
        let ex = exception_occurred(env);
        throw(env, ex);
        return;
    }
    let ctor = get_method_id(env, cls, cs!("<init>"), cs!("(Ljava/lang/String;II)V"));
    let info = std::ffi::CString::new(info.unwrap_or("unspecified").replace('\0', " ")).unwrap_or_default();
    let js = new_string_utf(env, info.as_ptr());
    let t = new_object_str_int_int(env, cls, ctor, js, stage, code);
    delete_local_ref(env, js);
    delete_local_ref(env, cls);
    throw(env, t);
}

pub const STAGE_FIND_HOOKS_NATIVE: jint = 2;
pub const STAGE_FIND_HOOKS: jint = 3;
pub const STAGE_INSERT_HOOKS: jint = 4;

pub unsafe fn install_class_loader_hooks(env: Env, vm_env: Env) -> bool {
    let libjava = sys::dlopen(cs!("libjava.so"), sys::mojo_rtld_noload());
    if libjava.is_null() {
        throw_load_exception(env, STAGE_FIND_HOOKS_NATIVE, JNI_ERR, Some("Failed to find libjava.so after VM startup"));
        return false;
    }
    let mut hook_cls = find_class(vm_env, cs!("java/lang/ClassLoader$NativeLibrary"));
    let mut sig: *const c_char = cs!("(Ljava/lang/String;Z)V");
    let fn_ptr: *mut c_void;
    if !hook_cls.is_null() {
        ORIGINAL.store(sys::dlsym(libjava, cs!("Java_java_lang_ClassLoader_00024NativeLibrary_load")), Ordering::Release);
        fn_ptr = hook_j8 as *mut c_void;
    } else {
        exception_clear(vm_env);
        hook_cls = find_class(vm_env, cs!("jdk/internal/loader/NativeLibraries"));
        if hook_cls.is_null() {
            throw_load_exception(env, STAGE_FIND_HOOKS, JNI_ERR, Some("Cannot find hook target."));
            return false;
        }
        ORIGINAL.store(sys::dlsym(libjava, cs!("Java_jdk_internal_loader_NativeLibraries_load")), Ordering::Release);
        let s17 = cs!("(Ljdk/internal/loader/NativeLibraries$NativeLibraryImpl;Ljava/lang/String;ZZZ)Z");
        let s21 = cs!("(Ljdk/internal/loader/NativeLibraries$NativeLibraryImpl;Ljava/lang/String;ZZ)Z");
        if test_method(vm_env, hook_cls, s17) {
            sig = s17;
            fn_ptr = hook_j17 as *mut c_void;
        } else if test_method(vm_env, hook_cls, s21) {
            sig = s21;
            fn_ptr = hook_j21 as *mut c_void;
        } else {
            // C asli: melempar lalu tetap mencoba mendaftarkan (signature kosong). Di sini langsung gagal.
            throw_load_exception(env, STAGE_FIND_HOOKS, JNI_ERR, Some("Cannot find hook target."));
            return false;
        }
    }
    if ORIGINAL.load(Ordering::Acquire).is_null() {
        throw_load_exception(env, STAGE_FIND_HOOKS_NATIVE, JNI_ERR, Some("Original load() not found in libjava"));
        return false;
    }
    let m = [JNINativeMethod { name: cs!("load"), signature: sig, fn_ptr }];
    let r = register_natives(vm_env, hook_cls, m.as_ptr(), 1);
    if r != JNI_OK {
        if exception_check(vm_env) {
            exception_describe(vm_env);
        }
        throw_load_exception(env, STAGE_INSERT_HOOKS, r, Some("Cannot register hooks"));
        return false;
    }
    true
}

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_utils_JREUtils_setLibraryOverrides(env: Env, _c: jclass, base: jstring, libs: jstring) {
    let b = crate::util::jstring_to_string(env, base);
    let l = crate::util::jstring_to_string(env, libs);
    if let (Some(b), Some(l), Ok(mut g)) = (b, l, OVERRIDES.lock()) {
        *g = Some((b, l));
    }
}
