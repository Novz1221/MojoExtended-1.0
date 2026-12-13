//! Port jre_launcher.c: memuat libjvm, membuat VM, memasang hook, menjalankan main class.
use crate::hinter::Hinter;
use crate::jni::*;
use crate::nativelib::{api_hints, install_class_loader_hooks, throw_load_exception};
use crate::util::{hstr_take, hstr_to_jni};
use crate::{abort, hooks, sys};
use std::ffi::{CStr, CString};
use std::os::raw::c_void;

const STAGE_LOAD_RUNTIME: jint = 0;
const STAGE_CREATE_RUNTIME: jint = 1;
const STAGE_RUN_MAIN: jint = 6;

type CreateJavaVm = unsafe extern "C" fn(*mut Vm, *mut Env, *mut c_void) -> jint;

unsafe extern "C" fn vm_exit(code: jint) {
    abort::abort_call(code, false)
}
unsafe extern "C" fn vm_abort() {
    abort::abort_call(0, true)
}

unsafe fn execute_main(vm_env: Env, main_class: &str, app_args: jobject) -> bool {
    let slashed = CString::new(main_class.replace('.', "/")).unwrap_or_default();
    macro_rules! check {
        () => {
            if exception_check(vm_env) {
                exception_describe(vm_env);
                return false;
            }
        };
    }
    let cls = find_class(vm_env, slashed.as_ptr());
    check!();
    let m = get_static_method_id(vm_env, cls, cs!("main"), cs!("([Ljava/lang/String;)V"));
    check!();
    call_static_void_method_1(vm_env, cls, m, app_args);
    check!();
    true
}

unsafe fn prepare_signal_handlers() {
    sys::mojo_reset_signals();
}

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_utils_jre_JavaRunner_nativeLoadJVM(
    env: Env, _c: jclass, vmpath: jstring, vm_args_l: jlong, main_class: jstring, app_args_l: jlong, has_agents: jboolean,
) -> jboolean {
    let vm_args = hstr_take(vm_args_l);
    let app_args = hstr_take(app_args_l);
    abort::setup_abort_wait();
    prepare_signal_handlers();

    // ---- initializeJavaVM ----
    let Some(path) = crate::util::jstring_to_string(env, vmpath) else {
        throw_load_exception(env, STAGE_LOAD_RUNTIME, JNI_ERR, Some("Bad runtime path"));
        return JNI_FALSE;
    };
    let cpath = CString::new(path).unwrap_or_default();
    let handle = sys::dlopen(cpath.as_ptr(), sys::mojo_rtld_now() | sys::mojo_rtld_global());
    if handle.is_null() {
        throw_load_exception(env, STAGE_LOAD_RUNTIME, JNI_ERR, Some(&sys::dl_error_string()));
        return JNI_FALSE;
    }
    let create = sys::dlsym(handle, cs!("JNI_CreateJavaVM"));
    if create.is_null() {
        throw_load_exception(env, STAGE_LOAD_RUNTIME, JNI_ERR, Some(&sys::dl_error_string()));
        return JNI_FALSE;
    }
    let create: CreateJavaVm = std::mem::transmute(create);

    let vm_args = vm_args.unwrap_or_else(|| Box::new(crate::util::HStr(Vec::new())));
    let mut opts: Vec<JavaVMOption> = Vec::with_capacity(vm_args.0.len() + 2);
    for a in vm_args.0.iter() {
        crate::log::i("jre_launcher", &format!("VM arg: {}", a.to_string_lossy()));
        opts.push(JavaVMOption { option_string: a.as_ptr(), extra_info: std::ptr::null_mut() });
    }
    opts.push(JavaVMOption { option_string: cs!("exit"), extra_info: vm_exit as *mut c_void });
    opts.push(JavaVMOption { option_string: cs!("abort"), extra_info: vm_abort as *mut c_void });
    let mut init = JavaVMInitArgs {
        version: JNI_VERSION_1_6,
        n_options: opts.len() as jint,
        options: opts.as_mut_ptr(),
        ignore_unrecognized: JNI_TRUE,
    };

    // hinter: awt_headless, nio, (instrument kalau ada java agent)
    let hints = api_hints();
    let (mut h_awt, mut h_nio, mut h_ins) = (Hinter::new(), Hinter::new(), Hinter::new());
    if hints {
        h_awt.process("libawt_headless.so");
        h_nio.process("libnio.so");
        if has_agents != 0 {
            h_ins.process("libinstrument.so");
        }
    }
    let mut vm: Vm = std::ptr::null_mut();
    let mut vm_env: Env = std::ptr::null_mut();
    let result = create(&mut vm, &mut vm_env, &mut init as *mut _ as *mut c_void);
    if hints {
        h_awt.free();
        h_nio.free();
        if has_agents != 0 {
            h_ins.free();
        }
    }
    drop(vm_args);
    if result < 0 {
        sys::dlclose(handle);
        throw_load_exception(env, STAGE_CREATE_RUNTIME, result, None);
        return JNI_FALSE;
    }

    if !install_class_loader_hooks(env, vm_env) {
        return JNI_FALSE;
    }
    hooks::hook_exec(vm_env);

    let args_j = match app_args {
        Some(a) => hstr_to_jni(vm_env, a),
        None => std::ptr::null_mut(),
    };
    let main_name = crate::util::jstring_to_string(env, main_class).unwrap_or_default();
    let ok = execute_main(vm_env, &main_name, args_j);
    vm_detach(vm);
    vm_destroy(vm);
    // unloadJavaVM() di C: DestroyJavaVM lagi lalu dlclose
    vm_destroy(vm);
    sys::dlclose(handle);
    if !ok {
        throw_load_exception(env, STAGE_RUN_MAIN, JNI_ERR, Some("Failed to start the main class. Check latestlog.txt"));
        JNI_FALSE
    } else {
        JNI_TRUE
    }
}

#[no_mangle]
pub unsafe extern "C" fn Java_git_artdeell_mojo_utils_jre_JavaRunner_nativeTransferArguments(env: Env, _c: jclass, args: jobject) -> jlong {
    crate::util::hstr_from_jni(env, args) as usize as jlong
}

#[allow(dead_code)]
fn _unused(_: &CStr) {}
