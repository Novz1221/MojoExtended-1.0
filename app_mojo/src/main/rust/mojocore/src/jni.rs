//! Binding JNI minimal (tanpa crate luar). Nomor slot diambil dari jni_slots.rs (dibuat dari jni.h).
#![allow(non_camel_case_types, dead_code)]
use crate::jni_slots::{env as E, vm as V};
use std::os::raw::{c_char, c_int, c_void};

pub type jint = i32;
pub type jlong = i64;
pub type jboolean = u8;
pub type jsize = i32;
pub type jobject = *mut c_void;
pub type jclass = jobject;
pub type jstring = jobject;
pub type jarray = jobject;
pub type jthrowable = jobject;
pub type jmethodID = *mut c_void;
/// JNIEnv* : pointer ke pointer tabel fungsi.
pub type Env = *mut *const *const c_void;
/// JavaVM* : pointer ke pointer tabel fungsi invoke.
pub type Vm = *mut *const *const c_void;

pub const JNI_OK: jint = 0;
pub const JNI_ERR: jint = -1;
pub const JNI_EDETACHED: jint = -2;
pub const JNI_VERSION_1_4: jint = 0x0001_0004;
pub const JNI_VERSION_1_6: jint = 0x0001_0006;
pub const JNI_ABORT: jint = 2;
pub const JNI_FALSE: jboolean = 0;
pub const JNI_TRUE: jboolean = 1;

#[repr(C)]
pub struct JNINativeMethod {
    pub name: *const c_char,
    pub signature: *const c_char,
    pub fn_ptr: *mut c_void,
}

#[repr(C)]
pub struct JavaVMOption {
    pub option_string: *const c_char,
    pub extra_info: *mut c_void,
}

#[repr(C)]
pub struct JavaVMInitArgs {
    pub version: jint,
    pub n_options: jint,
    pub options: *mut JavaVMOption,
    pub ignore_unrecognized: jboolean,
}

#[inline(always)]
unsafe fn slot<T: Copy>(table: *const *const c_void, idx: usize) -> T {
    let p = *table.add(idx);
    std::mem::transmute_copy::<*const c_void, T>(&p)
}

#[inline(always)]
unsafe fn tbl(env: Env) -> *const *const c_void {
    *env
}

// ---------------- JNIEnv ----------------
pub unsafe fn find_class(env: Env, name: *const c_char) -> jclass {
    let f: unsafe extern "C" fn(Env, *const c_char) -> jclass = slot(tbl(env), E::FindClass);
    f(env, name)
}
pub unsafe fn get_method_id(env: Env, cls: jclass, name: *const c_char, sig: *const c_char) -> jmethodID {
    let f: unsafe extern "C" fn(Env, jclass, *const c_char, *const c_char) -> jmethodID = slot(tbl(env), E::GetMethodID);
    f(env, cls, name, sig)
}
pub unsafe fn get_static_method_id(env: Env, cls: jclass, name: *const c_char, sig: *const c_char) -> jmethodID {
    let f: unsafe extern "C" fn(Env, jclass, *const c_char, *const c_char) -> jmethodID =
        slot(tbl(env), E::GetStaticMethodID);
    f(env, cls, name, sig)
}
pub unsafe fn throw(env: Env, t: jthrowable) -> jint {
    let f: unsafe extern "C" fn(Env, jthrowable) -> jint = slot(tbl(env), E::Throw);
    f(env, t)
}
pub unsafe fn throw_new(env: Env, cls: jclass, msg: *const c_char) -> jint {
    let f: unsafe extern "C" fn(Env, jclass, *const c_char) -> jint = slot(tbl(env), E::ThrowNew);
    f(env, cls, msg)
}
pub unsafe fn exception_occurred(env: Env) -> jthrowable {
    let f: unsafe extern "C" fn(Env) -> jthrowable = slot(tbl(env), E::ExceptionOccurred);
    f(env)
}
pub unsafe fn exception_describe(env: Env) {
    let f: unsafe extern "C" fn(Env) = slot(tbl(env), E::ExceptionDescribe);
    f(env)
}
pub unsafe fn exception_clear(env: Env) {
    let f: unsafe extern "C" fn(Env) = slot(tbl(env), E::ExceptionClear);
    f(env)
}
pub unsafe fn exception_check(env: Env) -> bool {
    let f: unsafe extern "C" fn(Env) -> jboolean = slot(tbl(env), E::ExceptionCheck);
    f(env) != 0
}
pub unsafe fn push_local_frame(env: Env, cap: jint) -> jint {
    let f: unsafe extern "C" fn(Env, jint) -> jint = slot(tbl(env), E::PushLocalFrame);
    f(env, cap)
}
pub unsafe fn pop_local_frame(env: Env, res: jobject) -> jobject {
    let f: unsafe extern "C" fn(Env, jobject) -> jobject = slot(tbl(env), E::PopLocalFrame);
    f(env, res)
}
pub unsafe fn new_global_ref(env: Env, o: jobject) -> jobject {
    let f: unsafe extern "C" fn(Env, jobject) -> jobject = slot(tbl(env), E::NewGlobalRef);
    f(env, o)
}
pub unsafe fn delete_global_ref(env: Env, o: jobject) {
    let f: unsafe extern "C" fn(Env, jobject) = slot(tbl(env), E::DeleteGlobalRef);
    f(env, o)
}
pub unsafe fn delete_local_ref(env: Env, o: jobject) {
    let f: unsafe extern "C" fn(Env, jobject) = slot(tbl(env), E::DeleteLocalRef);
    f(env, o)
}
pub unsafe fn new_local_ref(env: Env, o: jobject) -> jobject {
    let f: unsafe extern "C" fn(Env, jobject) -> jobject = slot(tbl(env), E::NewLocalRef);
    f(env, o)
}
pub unsafe fn new_string_utf16(env: Env, s: &[u16]) -> jstring {
    let f: unsafe extern "C" fn(Env, *const u16, jsize) -> jstring = slot(tbl(env), E::NewString);
    f(env, s.as_ptr(), s.len() as jsize)
}
pub unsafe fn new_object_str_int_int(env: Env, cls: jclass, ctor: jmethodID, a: jobject, b: jint, c: jint) -> jobject {
    // NewObject bervariasi (variadic)
    let f: unsafe extern "C" fn(Env, jclass, jmethodID, ...) -> jobject = slot(tbl(env), E::NewObject);
    f(env, cls, ctor, a, b, c)
}
pub unsafe fn new_string_utf(env: Env, s: *const c_char) -> jstring {
    let f: unsafe extern "C" fn(Env, *const c_char) -> jstring = slot(tbl(env), E::NewStringUTF);
    f(env, s)
}
pub unsafe fn get_string_utf_chars(env: Env, s: jstring) -> *const c_char {
    let f: unsafe extern "C" fn(Env, jstring, *mut jboolean) -> *const c_char = slot(tbl(env), E::GetStringUTFChars);
    f(env, s, std::ptr::null_mut())
}
pub unsafe fn release_string_utf_chars(env: Env, s: jstring, chars: *const c_char) {
    let f: unsafe extern "C" fn(Env, jstring, *const c_char) = slot(tbl(env), E::ReleaseStringUTFChars);
    f(env, s, chars)
}
pub unsafe fn get_array_length(env: Env, a: jarray) -> jsize {
    let f: unsafe extern "C" fn(Env, jarray) -> jsize = slot(tbl(env), E::GetArrayLength);
    f(env, a)
}
pub unsafe fn new_object_array(env: Env, len: jsize, cls: jclass, init: jobject) -> jobject {
    let f: unsafe extern "C" fn(Env, jsize, jclass, jobject) -> jobject = slot(tbl(env), E::NewObjectArray);
    f(env, len, cls, init)
}
pub unsafe fn get_object_array_element(env: Env, a: jobject, i: jsize) -> jobject {
    let f: unsafe extern "C" fn(Env, jobject, jsize) -> jobject = slot(tbl(env), E::GetObjectArrayElement);
    f(env, a, i)
}
pub unsafe fn set_object_array_element(env: Env, a: jobject, i: jsize, v: jobject) {
    let f: unsafe extern "C" fn(Env, jobject, jsize, jobject) = slot(tbl(env), E::SetObjectArrayElement);
    f(env, a, i, v)
}
pub unsafe fn new_byte_array(env: Env, len: jsize) -> jobject {
    let f: unsafe extern "C" fn(Env, jsize) -> jobject = slot(tbl(env), E::NewByteArray);
    f(env, len)
}
pub unsafe fn set_byte_array_region(env: Env, a: jobject, start: jsize, len: jsize, buf: *const i8) {
    let f: unsafe extern "C" fn(Env, jobject, jsize, jsize, *const i8) = slot(tbl(env), E::SetByteArrayRegion);
    f(env, a, start, len, buf)
}
pub unsafe fn get_byte_array_elements(env: Env, a: jobject) -> *mut i8 {
    let f: unsafe extern "C" fn(Env, jobject, *mut jboolean) -> *mut i8 = slot(tbl(env), E::GetByteArrayElements);
    f(env, a, std::ptr::null_mut())
}
pub unsafe fn release_byte_array_elements(env: Env, a: jobject, p: *mut i8, mode: jint) {
    let f: unsafe extern "C" fn(Env, jobject, *mut i8, jint) = slot(tbl(env), E::ReleaseByteArrayElements);
    f(env, a, p, mode)
}
pub unsafe fn register_natives(env: Env, cls: jclass, m: *const JNINativeMethod, n: jint) -> jint {
    let f: unsafe extern "C" fn(Env, jclass, *const JNINativeMethod, jint) -> jint = slot(tbl(env), E::RegisterNatives);
    f(env, cls, m, n)
}
pub unsafe fn get_java_vm(env: Env, out: *mut Vm) -> jint {
    let f: unsafe extern "C" fn(Env, *mut Vm) -> jint = slot(tbl(env), E::GetJavaVM);
    f(env, out)
}
pub unsafe fn call_void_method_1(env: Env, obj: jobject, m: jmethodID, a: jobject) {
    let f: unsafe extern "C" fn(Env, jobject, jmethodID, ...) = slot(tbl(env), E::CallVoidMethod);
    f(env, obj, m, a)
}
pub unsafe fn call_static_void_method_1(env: Env, cls: jclass, m: jmethodID, a: jobject) {
    let f: unsafe extern "C" fn(Env, jclass, jmethodID, ...) = slot(tbl(env), E::CallStaticVoidMethod);
    f(env, cls, m, a)
}
/// (Context, int code, boolean is_signal) -> void. Argumen kecil dipromosikan ke int seperti di C.
pub unsafe fn call_static_void_method_exit(env: Env, cls: jclass, m: jmethodID, ctx: jobject, code: jint, sig: bool) {
    let f: unsafe extern "C" fn(Env, jclass, jmethodID, ...) = slot(tbl(env), E::CallStaticVoidMethod);
    f(env, cls, m, ctx, code as c_int, sig as c_int)
}

// ---------------- JavaVM ----------------
pub unsafe fn vm_get_env(vm: Vm, out: *mut *mut c_void, version: jint) -> jint {
    let f: unsafe extern "C" fn(Vm, *mut *mut c_void, jint) -> jint = slot(*vm, V::GetEnv);
    f(vm, out, version)
}
pub unsafe fn vm_attach(vm: Vm, out: *mut Env) -> jint {
    let f: unsafe extern "C" fn(Vm, *mut Env, *mut c_void) -> jint = slot(*vm, V::AttachCurrentThread);
    f(vm, out, std::ptr::null_mut())
}
pub unsafe fn vm_attach_daemon(vm: Vm, out: *mut Env) -> jint {
    let f: unsafe extern "C" fn(Vm, *mut Env, *mut c_void) -> jint = slot(*vm, V::AttachCurrentThreadAsDaemon);
    f(vm, out, std::ptr::null_mut())
}
pub unsafe fn vm_detach(vm: Vm) -> jint {
    let f: unsafe extern "C" fn(Vm) -> jint = slot(*vm, V::DetachCurrentThread);
    f(vm)
}
pub unsafe fn vm_destroy(vm: Vm) -> jint {
    let f: unsafe extern "C" fn(Vm) -> jint = slot(*vm, V::DestroyJavaVM);
    f(vm)
}

/// JNIEnv untuk thread saat ini (attach sebagai daemon kalau perlu), atau null.
pub unsafe fn get_attached_env(vm: Vm) -> Env {
    let mut env: Env = std::ptr::null_mut();
    let mut r = vm_get_env(vm, &mut env as *mut Env as *mut *mut c_void, JNI_VERSION_1_4);
    if r == JNI_EDETACHED {
        r = vm_attach_daemon(vm, &mut env);
    }
    if r != JNI_OK {
        crate::log::out(&format!("get_attached_env failed: {}\n", r));
        return std::ptr::null_mut();
    }
    env
}

/// Literal C string dari &'static str ("abc" -> b"abc\0").
#[macro_export]
macro_rules! cs {
    ($s:expr) => {
        concat!($s, "\0").as_ptr() as *const std::os::raw::c_char
    };
}

// ---------------- tambahan untuk mojoawt ----------------
pub unsafe fn get_string_length(env: Env, s: jstring) -> jsize {
    let f: unsafe extern "C" fn(Env, jstring) -> jsize = slot(tbl(env), E::GetStringLength);
    f(env, s)
}
pub unsafe fn get_string_chars(env: Env, s: jstring) -> *const u16 {
    let f: unsafe extern "C" fn(Env, jstring, *mut jboolean) -> *const u16 = slot(tbl(env), E::GetStringChars);
    f(env, s, std::ptr::null_mut())
}
pub unsafe fn release_string_chars(env: Env, s: jstring, p: *const u16) {
    let f: unsafe extern "C" fn(Env, jstring, *const u16) = slot(tbl(env), E::ReleaseStringChars);
    f(env, s, p)
}
pub unsafe fn get_primitive_array_critical(env: Env, a: jarray) -> *mut c_void {
    let f: unsafe extern "C" fn(Env, jarray, *mut jboolean) -> *mut c_void = slot(tbl(env), E::GetPrimitiveArrayCritical);
    f(env, a, std::ptr::null_mut())
}
pub unsafe fn release_primitive_array_critical(env: Env, a: jarray, p: *mut c_void, mode: jint) {
    let f: unsafe extern "C" fn(Env, jarray, *mut c_void, jint) = slot(tbl(env), E::ReleasePrimitiveArrayCritical);
    f(env, a, p, mode)
}
pub unsafe fn get_field_id(env: Env, cls: jclass, name: *const c_char, sig: *const c_char) -> *mut c_void {
    let f: unsafe extern "C" fn(Env, jclass, *const c_char, *const c_char) -> *mut c_void = slot(tbl(env), E::GetFieldID);
    f(env, cls, name, sig)
}
pub unsafe fn get_int_field(env: Env, o: jobject, fid: *mut c_void) -> jint {
    let f: unsafe extern "C" fn(Env, jobject, *mut c_void) -> jint = slot(tbl(env), E::GetIntField);
    f(env, o, fid)
}
pub unsafe fn set_int_field(env: Env, o: jobject, fid: *mut c_void, v: jint) {
    let f: unsafe extern "C" fn(Env, jobject, *mut c_void, jint) = slot(tbl(env), E::SetIntField);
    f(env, o, fid, v)
}
pub unsafe fn new_object_0(env: Env, cls: jclass, ctor: jmethodID) -> jobject {
    let f: unsafe extern "C" fn(Env, jclass, jmethodID, ...) -> jobject = slot(tbl(env), E::NewObject);
    f(env, cls, ctor)
}
pub unsafe fn call_static_object_method_0(env: Env, cls: jclass, m: jmethodID) -> jobject {
    let f: unsafe extern "C" fn(Env, jclass, jmethodID, ...) -> jobject = slot(tbl(env), E::CallStaticObjectMethod);
    f(env, cls, m)
}
pub unsafe fn call_object_method_1(env: Env, obj: jobject, m: jmethodID, a: jobject) -> jobject {
    let f: unsafe extern "C" fn(Env, jobject, jmethodID, ...) -> jobject = slot(tbl(env), E::CallObjectMethod);
    f(env, obj, m, a)
}
pub unsafe fn call_static_void_method_0(env: Env, cls: jclass, m: jmethodID) {
    let f: unsafe extern "C" fn(Env, jclass, jmethodID, ...) = slot(tbl(env), E::CallStaticVoidMethod);
    f(env, cls, m)
}
pub unsafe fn call_static_void_method_2(env: Env, cls: jclass, m: jmethodID, a: jobject, b: jobject) {
    let f: unsafe extern "C" fn(Env, jclass, jmethodID, ...) = slot(tbl(env), E::CallStaticVoidMethod);
    f(env, cls, m, a, b)
}
pub unsafe fn call_static_void_method_5i(env: Env, cls: jclass, m: jmethodID, a: jint, b: jint, c: jint, d: jint, e: jint) {
    let f: unsafe extern "C" fn(Env, jclass, jmethodID, ...) = slot(tbl(env), E::CallStaticVoidMethod);
    f(env, cls, m, a as c_int, b as c_int, c as c_int, d as c_int, e as c_int)
}
