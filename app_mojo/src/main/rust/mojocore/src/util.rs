//! Array string di heap (dipindahkan lewat jlong ke Java dan kembali) + native util kecil.
use crate::jni::*;
use crate::sys;
use std::ffi::{CStr, CString};

pub struct HStr(pub Vec<CString>);

pub unsafe fn jstring_to_string(env: Env, s: jstring) -> Option<String> {
    if s.is_null() {
        return None;
    }
    let p = get_string_utf_chars(env, s);
    if p.is_null() {
        return None;
    }
    let r = CStr::from_ptr(p).to_string_lossy().into_owned();
    release_string_utf_chars(env, s, p);
    Some(r)
}

/// Salin String[] Java menjadi array di heap. Mengembalikan pointer mentah (atau null).
pub unsafe fn hstr_from_jni(env: Env, arr: jobject) -> *mut HStr {
    let n = get_array_length(env, arr);
    let mut v = Vec::with_capacity(n.max(0) as usize);
    push_local_frame(env, n);
    for i in 0..n {
        let entry = get_object_array_element(env, arr, i);
        match jstring_to_string(env, entry) {
            Some(s) => match CString::new(s.into_bytes()) {
                Ok(c) => v.push(c),
                Err(_) => {
                    pop_local_frame(env, std::ptr::null_mut());
                    return std::ptr::null_mut();
                }
            },
            None => {
                pop_local_frame(env, std::ptr::null_mut());
                return std::ptr::null_mut();
            }
        }
    }
    pop_local_frame(env, std::ptr::null_mut());
    crate::log::out(&format!("allocated array length {}\n", v.len()));
    Box::into_raw(Box::new(HStr(v)))
}

/// Ubah ke String[] Java dan bebaskan array (autofree).
pub unsafe fn hstr_to_jni(env: Env, h: Box<HStr>) -> jobject {
    let cls = find_class(env, cs!("java/lang/String"));
    let dst = new_object_array(env, h.0.len() as jsize, cls, std::ptr::null_mut());
    delete_local_ref(env, cls);
    push_local_frame(env, h.0.len() as jint);
    for (i, s) in h.0.iter().enumerate() {
        let js = new_string_utf(env, s.as_ptr());
        if js.is_null() {
            pop_local_frame(env, std::ptr::null_mut());
            return std::ptr::null_mut();
        }
        set_object_array_element(env, dst, i as jsize, js);
    }
    pop_local_frame(env, std::ptr::null_mut());
    dst
}

pub unsafe fn hstr_take(p: jlong) -> Option<Box<HStr>> {
    if p == 0 {
        None
    } else {
        Some(Box::from_raw(p as usize as *mut HStr))
    }
}

// ---- openLink (minibridge) ----
use std::sync::atomic::{AtomicPtr, Ordering};
static VM: AtomicPtr<std::ffi::c_void> = AtomicPtr::new(std::ptr::null_mut());
static CLS_CALLBACK: AtomicPtr<std::ffi::c_void> = AtomicPtr::new(std::ptr::null_mut());
static M_OPEN_LINK: AtomicPtr<std::ffi::c_void> = AtomicPtr::new(std::ptr::null_mut());

pub unsafe fn open_link(link: *const std::os::raw::c_char) {
    let vm = VM.load(Ordering::Acquire) as Vm;
    if vm.is_null() {
        return;
    }
    let env = get_attached_env(vm);
    if env.is_null() {
        return;
    }
    let js = new_string_utf(env, link);
    call_static_void_method_1(
        env,
        CLS_CALLBACK.load(Ordering::Acquire),
        M_OPEN_LINK.load(Ordering::Acquire),
        js,
    );
    // env ini milik thread yang di-attach sebagai daemon, jadi referensi lokal tidak dibersihkan otomatis
    if !js.is_null() {
        delete_local_ref(env, js);
    }
}

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_CallbackBridge_minibridgeInit(env: Env, clazz: jclass) {
    let mut vm: Vm = std::ptr::null_mut();
    get_java_vm(env, &mut vm);
    VM.store(vm as *mut _, Ordering::Release);
    CLS_CALLBACK.store(new_global_ref(env, clazz), Ordering::Release);
    M_OPEN_LINK.store(
        get_static_method_id(env, clazz, cs!("openLink"), cs!("(Ljava/lang/String;)V")),
        Ordering::Release,
    );
}

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_utils_JREUtils_chdir(env: Env, _c: jclass, name: jstring) -> jint {
    let p = get_string_utf_chars(env, name);
    if p.is_null() {
        return -1;
    }
    let r = sys::chdir(p);
    release_string_utf_chars(env, name, p);
    r
}

type UpdateLdPath = unsafe extern "C" fn(*const std::os::raw::c_char);

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_utils_JREUtils_setLdLibraryPath(env: Env, _c: jclass, ld: jstring) {
    let libdl = sys::dlopen(cs!("libdl.so"), 1 /* RTLD_LAZY */);
    let mut f = sys::dlsym(libdl, cs!("android_update_LD_LIBRARY_PATH"));
    if f.is_null() {
        f = sys::dlsym(libdl, cs!("__loader_android_update_LD_LIBRARY_PATH"));
        if f.is_null() {
            crate::log::e("jrelog", &format!("Error getting symbol android_update_LD_LIBRARY_PATH: {}", sys::dl_error_string()));
        }
    }
    crate::log::i("jrelog", &format!("updateLdLibPath: {:?}", f));
    if f.is_null() {
        return; // di C ini akan crash; di sini dilewati
    }
    let upd: UpdateLdPath = std::mem::transmute(f);
    let p = get_string_utf_chars(env, ld);
    if p.is_null() {
        return;
    }
    upd(p);
    release_string_utf_chars(env, ld, p);
}
