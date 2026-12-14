//! Keadaan global, util VM ganda, input, clipboard, dan jendela (port awt.c, awt_util.c, awt_input.c, awt_clipboard.c).
use crate::jni::*;
use std::os::raw::{c_int, c_void};
use std::sync::atomic::{AtomicBool, AtomicPtr, AtomicU32, Ordering};
use std::sync::{Condvar, Mutex};

pub const EVENT_TYPE_CHAR: jint = 1000;
pub const EVENT_TYPE_CURSOR_POS: jint = 1003;
pub const EVENT_TYPE_KEY: jint = 1005;
pub const EVENT_TYPE_MOUSE_BUTTON: jint = 1006;
pub const CANVAS_WIDTH: i32 = 1024;
pub const CANVAS_HEIGHT: i32 = 768;

type P = AtomicPtr<c_void>;
const NULL: P = AtomicPtr::new(std::ptr::null_mut());

pub static ANDROID_VM: P = NULL;
pub static RUNTIME_VM: P = NULL;
static CLASS_AWT_BRIDGE: P = NULL;
static M_OPEN_LINK: P = NULL;
static M_NOTIFY_WINDOW: P = NULL;
static M_QUERY_CLIP: P = NULL;
static M_PUT_CLIP: P = NULL;

// clipboard sisi runtime
static CLASS_CLIPBOARD: P = NULL;
static M_CLIP_RECEIVED: P = NULL;
// input sisi runtime
static CLASS_INPUT: P = NULL;
static M_RECEIVE_INPUT: P = NULL;

pub static VM_CONNECTED: (Mutex<bool>, Condvar) = (Mutex::new(false), Condvar::new());
pub static IS_VM_CONNECTED: AtomicBool = AtomicBool::new(false);

static X_RATIO: AtomicU32 = AtomicU32::new(0);
static Y_RATIO: AtomicU32 = AtomicU32::new(0);

pub fn update_dims(width: jint, height: jint) {
    X_RATIO.store((CANVAS_WIDTH as f32 / width as f32).to_bits(), Ordering::Relaxed);
    Y_RATIO.store((CANVAS_HEIGHT as f32 / height as f32).to_bits(), Ordering::Relaxed);
}

pub unsafe fn on_load(vm: Vm) {
    if ANDROID_VM.load(Ordering::Acquire).is_null() {
        ANDROID_VM.store(vm as *mut _, Ordering::Release);
        let mut env: Env = std::ptr::null_mut();
        vm_get_env(vm, &mut env as *mut Env as *mut *mut c_void, JNI_VERSION_1_4);
        if env.is_null() {
            return;
        }
        let cls = find_class(env, cs!("git/artdeell/mojo/awt/AWTBridge"));
        let g = new_global_ref(env, cls);
        CLASS_AWT_BRIDGE.store(g, Ordering::Release);
        M_OPEN_LINK.store(get_static_method_id(env, g, cs!("openLink"), cs!("(Ljava/lang/String;)V")), Ordering::Release);
        M_NOTIFY_WINDOW.store(get_static_method_id(env, g, cs!("notifyWindowOpened"), cs!("()V")), Ordering::Release);
        M_QUERY_CLIP.store(get_static_method_id(env, g, cs!("queryClipboardString"), cs!("()V")), Ordering::Release);
        M_PUT_CLIP.store(get_static_method_id(env, g, cs!("putClipboardString"), cs!("(Ljava/lang/String;)V")), Ordering::Release);
    } else if RUNTIME_VM.load(Ordering::Acquire) as usize != vm as usize {
        RUNTIME_VM.store(vm as *mut _, Ordering::Release);
        IS_VM_CONNECTED.store(true, Ordering::Release);
        if let Ok(mut c) = VM_CONNECTED.0.lock() {
            *c = true;
        }
        VM_CONNECTED.1.notify_all();
    }
}

/// JNIEnv thread ini untuk VM runtime (attach daemon bila perlu), atau null kalau VM belum terhubung.
pub unsafe fn runtime_env() -> Env {
    let vm = RUNTIME_VM.load(Ordering::Acquire) as Vm;
    if vm.is_null() {
        return std::ptr::null_mut();
    }
    let mut env: Env = std::ptr::null_mut();
    let mut r = vm_get_env(vm, &mut env as *mut Env as *mut *mut c_void, JNI_VERSION_1_4);
    if r == JNI_EDETACHED {
        r = vm_attach_daemon(vm, &mut env);
    }
    if r != JNI_OK {
        return std::ptr::null_mut();
    }
    env
}

/// Jalankan f dengan JNIEnv VM Android; attach/detach sementara kalau thread belum terpasang (DVMENV_ENTER/EXIT).
unsafe fn with_android_env(f: impl FnOnce(Env)) {
    let vm = ANDROID_VM.load(Ordering::Acquire) as Vm;
    if vm.is_null() {
        return;
    }
    let mut env: Env = std::ptr::null_mut();
    let mut detach = false;
    if vm_get_env(vm, &mut env as *mut Env as *mut *mut c_void, JNI_VERSION_1_6) == JNI_EDETACHED {
        if vm_attach(vm, &mut env) != JNI_OK {
            return;
        }
        detach = true;
    }
    f(env);
    if detach {
        vm_detach(vm);
    }
}

fn bridge_cls() -> jclass {
    CLASS_AWT_BRIDGE.load(Ordering::Acquire)
}

// ---------------- util: openFile / openUri / window ----------------
unsafe fn open_link_impl(env: Env, s: jstring) {
    let chars = get_string_utf_chars(env, s);
    if chars.is_null() {
        return;
    }
    with_android_env(|d| {
        let js = new_string_utf(d, chars);
        call_static_void_method_1(d, bridge_cls(), M_OPEN_LINK.load(Ordering::Acquire), js);
    });
    release_string_utf_chars(env, s, chars);
}

unsafe fn toplevel_created() {
    with_android_env(|d| call_static_void_method_0(d, bridge_cls(), M_NOTIFY_WINDOW.load(Ordering::Acquire)));
}

// ---------------- clipboard ----------------
unsafe fn query_clipboard_impl(env: Env, clazz: jclass) {
    if M_CLIP_RECEIVED.load(Ordering::Acquire).is_null() {
        CLASS_CLIPBOARD.store(new_global_ref(env, clazz), Ordering::Release);
        M_CLIP_RECEIVED.store(
            get_static_method_id(env, clazz, cs!("systemClipboardDataReceived"), cs!("(Ljava/lang/String;Ljava/lang/String;)V")),
            Ordering::Release,
        );
    }
    with_android_env(|d| call_static_void_method_0(d, bridge_cls(), M_QUERY_CLIP.load(Ordering::Acquire)));
}

unsafe fn put_clipboard_impl(env: Env, data: jstring) {
    let chars = get_string_utf_chars(env, data);
    if chars.is_null() {
        return;
    }
    with_android_env(|d| {
        let js = new_string_utf(d, chars);
        call_static_void_method_1(d, bridge_cls(), M_PUT_CLIP.load(Ordering::Acquire), js);
    });
    release_string_utf_chars(env, data, chars);
}

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_awt_AWTBridge_nativeClipboardReceived(env: Env, _c: jclass, data: jstring, mime: jstring) {
    let m = M_CLIP_RECEIVED.load(Ordering::Acquire);
    let cls = CLASS_CLIPBOARD.load(Ordering::Acquire);
    if m.is_null() || cls.is_null() {
        return;
    }
    let renv = runtime_env();
    if renv.is_null() {
        return;
    }
    let dc = if data.is_null() { std::ptr::null() } else { get_string_utf_chars(env, data) };
    let mc = if mime.is_null() { std::ptr::null() } else { get_string_utf_chars(env, mime) };
    let jd = if dc.is_null() { std::ptr::null_mut() } else { new_string_utf(renv, dc) };
    let jm = if mc.is_null() { std::ptr::null_mut() } else { new_string_utf(renv, mc) };
    call_static_void_method_2(renv, cls, m, jd, jm);
    if !jd.is_null() {
        delete_local_ref(renv, jd);
    }
    if !jm.is_null() {
        delete_local_ref(renv, jm);
    }
    if !dc.is_null() {
        release_string_utf_chars(env, data, dc);
    }
    if !mc.is_null() {
        release_string_utf_chars(env, mime, mc);
    }
}

// ---------------- input ----------------
unsafe fn invoke_receive_input(ty: jint, a: jint, b: jint, c: jint, d: jint) {
    let env = runtime_env();
    if env.is_null() {
        return;
    }
    if M_RECEIVE_INPUT.load(Ordering::Acquire).is_null() {
        let mut cls = find_class(env, cs!("net/java/openjdk/cacio/ctc/CTCAndroidInput"));
        if exception_check(env) {
            exception_clear(env);
            cls = find_class(env, cs!("com/github/caciocavallosilano/cacio/ctc/CTCAndroidInput"));
        }
        if cls.is_null() {
            exception_clear(env);
            return;
        }
        let m = get_static_method_id(env, cls, cs!("receiveData"), cs!("(IIIII)V"));
        if m.is_null() {
            exception_clear(env);
            return;
        }
        CLASS_INPUT.store(new_global_ref(env, cls), Ordering::Release);
        M_RECEIVE_INPUT.store(m, Ordering::Release);
    }
    call_static_void_method_5i(env, CLASS_INPUT.load(Ordering::Acquire), M_RECEIVE_INPUT.load(Ordering::Acquire), ty, a, b, c, d);
}

extern "C" {
    fn mojo_awt_keycode(android_keycode: c_int) -> c_int;
    fn mojo_awt_mouse(android_button: c_int) -> c_int;
}

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_awt_AWTBridge_nativeSendCursorPos(_e: Env, _c: jclass, x: jint, y: jint) {
    let xr = f32::from_bits(X_RATIO.load(Ordering::Relaxed));
    let yr = f32::from_bits(Y_RATIO.load(Ordering::Relaxed));
    invoke_receive_input(EVENT_TYPE_CURSOR_POS, (x as f32 * xr) as jint, (y as f32 * yr) as jint, 0, 0);
}

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_awt_AWTBridge_nativeSendKeyEvent(
    _e: Env, _c: jclass, keycode: jint, state: jint, _mods: jint, codepoint: jint,
) -> jboolean {
    let t = mojo_awt_keycode(keycode);
    if keycode != 0 && t == 0 {
        return JNI_FALSE;
    }
    invoke_receive_input(EVENT_TYPE_KEY, codepoint, t, state, 0);
    JNI_TRUE
}

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_awt_AWTBridge_nativeSendMouseEvent(_e: Env, _c: jclass, button: jint, state: jint, _mods: jint) {
    let t = mojo_awt_mouse(button);
    if t == -1 {
        return;
    }
    invoke_receive_input(EVENT_TYPE_MOUSE_BUTTON, t, state, 0, 0);
}

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_awt_AWTBridge_nativeTypeChars(env: Env, _c: jclass, chars: jstring) {
    let len = get_string_length(env, chars);
    let p = get_string_chars(env, chars);
    if p.is_null() {
        return;
    }
    for i in 0..len as usize {
        invoke_receive_input(EVENT_TYPE_CHAR, *p.add(i) as jint, 0, 0, 0);
    }
    release_string_chars(env, chars, p);
}

// ---------------- pindah jendela ----------------
struct FrameIds {
    frame_cls: jclass,
    rect_cls: jclass,
    get_frames: jmethodID,
    get_bounds: jmethodID,
    set_bounds: jmethodID,
    rect_ctor: jmethodID,
    field_x: *mut c_void,
    field_y: *mut c_void,
}
unsafe impl Send for FrameIds {}
unsafe impl Sync for FrameIds {}
static FRAME_IDS: std::sync::OnceLock<Option<FrameIds>> = std::sync::OnceLock::new();

unsafe fn frame_ids(env: Env) -> Option<&'static FrameIds> {
    FRAME_IDS
        .get_or_init(|| {
            let fc = find_class(env, cs!("java/awt/Frame"));
            let rc = find_class(env, cs!("java/awt/Rectangle"));
            if fc.is_null() || rc.is_null() {
                exception_clear(env);
                return None;
            }
            let ids = FrameIds {
                frame_cls: new_global_ref(env, fc),
                rect_cls: new_global_ref(env, rc),
                get_frames: get_static_method_id(env, fc, cs!("getFrames"), cs!("()[Ljava/awt/Frame;")),
                get_bounds: get_method_id(env, fc, cs!("getBounds"), cs!("(Ljava/awt/Rectangle;)Ljava/awt/Rectangle;")),
                set_bounds: get_method_id(env, fc, cs!("setBounds"), cs!("(Ljava/awt/Rectangle;)V")),
                rect_ctor: get_method_id(env, rc, cs!("<init>"), cs!("()V")),
                field_x: get_field_id(env, rc, cs!("x"), cs!("I")),
                field_y: get_field_id(env, rc, cs!("y"), cs!("I")),
            };
            if ids.get_frames.is_null() || ids.get_bounds.is_null() || ids.set_bounds.is_null()
                || ids.rect_ctor.is_null() || ids.field_x.is_null() || ids.field_y.is_null() {
                exception_clear(env);
                return None;
            }
            Some(ids)
        })
        .as_ref()
}

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_awt_AWTBridge_nativeMoveWindow(_e: Env, _c: jclass, xoff: jint, yoff: jint) {
    let env = runtime_env();
    if env.is_null() {
        return;
    }
    let Some(ids) = frame_ids(env) else { return };
    let rect = new_object_0(env, ids.rect_cls, ids.rect_ctor);
    let frames = call_static_object_method_0(env, ids.frame_cls, ids.get_frames);
    if frames.is_null() {
        delete_local_ref(env, rect);
        return;
    }
    for i in 0..get_array_length(env, frames) {
        let frame = get_object_array_element(env, frames, i);
        call_object_method_1(env, frame, ids.get_bounds, rect);
        set_int_field(env, rect, ids.field_x, get_int_field(env, rect, ids.field_x) + xoff);
        set_int_field(env, rect, ids.field_y, get_int_field(env, rect, ids.field_y) + yoff);
        call_void_method_1(env, frame, ids.set_bounds, rect);
        delete_local_ref(env, frame);
    }
    delete_local_ref(env, rect);
    delete_local_ref(env, frames);
}

// ---------------- simbol JNI untuk kelas Cacio (dua nama paket) ----------------
macro_rules! cacio_natives {
    ($pkg:ident, $open_file:ident, $open_uri:ident, $toplevel:ident, $query:ident, $put:ident) => {
        #[no_mangle]
        pub unsafe extern "C" fn $open_file(env: Env, _c: jclass, path: jstring) {
            open_link_impl(env, path)
        }
        #[no_mangle]
        pub unsafe extern "C" fn $open_uri(env: Env, _c: jclass, uri: jstring) {
            open_link_impl(env, uri)
        }
        #[no_mangle]
        pub unsafe extern "C" fn $toplevel(_env: Env, _c: jclass) {
            toplevel_created()
        }
        #[no_mangle]
        pub unsafe extern "C" fn $query(env: Env, clazz: jclass) {
            query_clipboard_impl(env, clazz)
        }
        #[no_mangle]
        pub unsafe extern "C" fn $put(env: Env, _c: jclass, data: jstring, _mime: jstring) {
            put_clipboard_impl(env, data)
        }
    };
}

cacio_natives!(
    net_java_openjdk,
    Java_net_java_openjdk_cacio_ctc_CTCDesktopPeer_openFile,
    Java_net_java_openjdk_cacio_ctc_CTCDesktopPeer_openUri,
    Java_net_java_openjdk_cacio_ctc_NotifierWindowFactory_onToplevelWindowCreated,
    Java_net_java_openjdk_cacio_ctc_CTCClipboard_nQuerySystemClipboard,
    Java_net_java_openjdk_cacio_ctc_CTCClipboard_nPutClipboardData
);

// Nama paket lama (com.github.caciocavallosilano): CTCDesktopPeer tidak ada di C asli, jadi hanya tiga yang sama.
#[no_mangle]
pub unsafe extern "C" fn Java_com_github_caciocavallosilano_cacio_ctc_NotifierWindowFactory_onToplevelWindowCreated(_env: Env, _c: jclass) {
    toplevel_created()
}
#[no_mangle]
pub unsafe extern "C" fn Java_com_github_caciocavallosilano_cacio_ctc_CTCClipboard_nQuerySystemClipboard(env: Env, clazz: jclass) {
    query_clipboard_impl(env, clazz)
}
#[no_mangle]
pub unsafe extern "C" fn Java_com_github_caciocavallosilano_cacio_ctc_CTCClipboard_nPutClipboardData(env: Env, _c: jclass, data: jstring, _mime: jstring) {
    put_clipboard_impl(env, data)
}
