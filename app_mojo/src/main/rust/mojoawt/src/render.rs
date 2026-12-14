//! Port awt_window.c: salin layar Cacio (int[]) ke ANativeWindow.
use crate::bridge::*;
use crate::jni::*;
use std::os::raw::{c_int, c_void};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Mutex;
use std::time::{Duration, Instant};

#[repr(C)]
struct ANativeWindowBuffer {
    width: i32,
    height: i32,
    stride: i32,
    format: i32,
    bits: *mut c_void,
    reserved: [u32; 6],
}

extern "C" {
    fn ANativeWindow_fromSurface(env: Env, surface: jobject) -> *mut c_void;
    fn ANativeWindow_lock(w: *mut c_void, out: *mut ANativeWindowBuffer, rect: *mut c_void) -> i32;
    fn ANativeWindow_unlockAndPost(w: *mut c_void) -> i32;
    fn ANativeWindow_release(w: *mut c_void);
    // glue C (jni/mojoawt_abi.c)
    fn mojo_anw_set_geometry(w: *mut c_void);
    fn mojo_anw_disconnect(w: *mut c_void);
}

static IS_RENDERING: AtomicBool = AtomicBool::new(false);
static THREAD: Mutex<Option<std::thread::JoinHandle<()>>> = Mutex::new(None);

struct CacioIds {
    cls: jclass,
    get_rgb: jmethodID,
}

unsafe fn setup_cacio(env: Env) -> Option<CacioIds> {
    let mut cls = find_class(env, cs!("net/java/openjdk/cacio/ctc/CTCScreen"));
    if exception_check(env) {
        exception_clear(env);
        cls = find_class(env, cs!("com/github/caciocavallosilano/cacio/ctc/CTCScreen"));
    }
    if cls.is_null() {
        exception_clear(env);
        return None;
    }
    let m = get_static_method_id(env, cls, cs!("getCurrentScreenRGB"), cs!("()[I"));
    if m.is_null() {
        exception_clear(env);
        return None;
    }
    Some(CacioIds { cls: new_global_ref(env, cls), get_rgb: m })
}

unsafe fn render_loop(window: usize) {
    let window = window as *mut c_void;
    // tunggu VM runtime terhubung (atau diminta berhenti)
    {
        let mut connected = VM_CONNECTED.0.lock().unwrap_or_else(|e| e.into_inner());
        while !*connected && IS_RENDERING.load(Ordering::Acquire) {
            connected = VM_CONNECTED.1.wait(connected).unwrap_or_else(|e| e.into_inner());
        }
    }
    if !IS_RENDERING.load(Ordering::Acquire) || RUNTIME_VM.load(Ordering::Acquire).is_null() {
        ANativeWindow_release(window);
        return;
    }
    let vm = RUNTIME_VM.load(Ordering::Acquire) as Vm;
    let mut env: Env = std::ptr::null_mut();
    if vm_attach_daemon(vm, &mut env) != JNI_OK {
        ANativeWindow_release(window);
        return;
    }
    let Some(ids) = setup_cacio(env) else {
        vm_detach(vm);
        ANativeWindow_release(window);
        return;
    };

    while IS_RENDERING.load(Ordering::Acquire) {
        let deadline = Instant::now() + Duration::from_millis(4);
        let arr = call_static_object_method_0(env, ids.cls, ids.get_rgb);
        if exception_check(env) {
            exception_clear(env);
        } else if !arr.is_null() {
            let src = get_primitive_array_critical(env, arr) as *const i32;
            if !src.is_null() {
                let src_len = get_array_length(env, arr) as usize;
                let mut buf: ANativeWindowBuffer = std::mem::zeroed();
                let res = ANativeWindow_lock(window, &mut buf, std::ptr::null_mut());
                if res != 0 {
                    crate::log::e("AWTRender", &format!("Failed to lock buffer: {}", res));
                } else {
                    let dst = buf.bits as *mut i32;
                    let (w, h, stride) = (buf.width.max(0) as usize, buf.height.max(0) as usize, buf.stride.max(0) as usize);
                    for y in 0..h {
                        // jangan baca di luar array (C asli tidak memeriksa)
                        if (y + 1) * w > src_len {
                            break;
                        }
                        std::ptr::copy_nonoverlapping(src.add(y * w), dst.add(y * stride), w);
                    }
                    ANativeWindow_unlockAndPost(window);
                }
                release_primitive_array_critical(env, arr, src as *mut c_void, 0);
            }
        }
        // thread native tidak punya frame lokal: tanpa ini satu referensi lokal bocor tiap frame (~250/detik)
        if !arr.is_null() {
            delete_local_ref(env, arr);
        }
        let now = Instant::now();
        if deadline > now {
            std::thread::sleep(deadline - now);
        }
    }

    vm_detach(vm);
    mojo_anw_disconnect(window);
    ANativeWindow_release(window);
}

fn shutdown() {
    IS_RENDERING.store(false, Ordering::Release);
    if let Ok(mut c) = VM_CONNECTED.0.lock() {
        let _ = &mut *c;
    }
    VM_CONNECTED.1.notify_all();
    let handle = THREAD.lock().ok().and_then(|mut t| t.take());
    if let Some(h) = handle {
        let _ = h.join();
    }
}

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_awt_AWTBridge_nativeBeginRendering(
    env: Env, _c: jclass, surface: jobject, bridge_width: jint, bridge_height: jint,
) {
    let window = ANativeWindow_fromSurface(env, surface);
    if window.is_null() {
        return;
    }
    mojo_anw_set_geometry(window);
    shutdown();
    update_dims(bridge_width, bridge_height);
    IS_RENDERING.store(true, Ordering::Release);
    let w = window as usize;
    match std::thread::Builder::new().name("AWTRender".into()).spawn(move || render_loop(w)) {
        Ok(h) => {
            if let Ok(mut t) = THREAD.lock() {
                *t = Some(h);
            }
        }
        Err(_) => {
            IS_RENDERING.store(false, Ordering::Release);
            ANativeWindow_release(window);
        }
    }
}

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_awt_AWTBridge_nativeEndRendering(_e: Env, _c: jclass) {
    shutdown();
}

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_awt_AWTBridge_nativeResize(_e: Env, _c: jclass, w: jint, h: jint) {
    update_dims(w, h);
}

#[allow(dead_code)]
fn _unused(_: c_int) {}
