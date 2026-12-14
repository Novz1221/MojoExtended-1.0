//! mojoawt: jembatan AWT (Cacio) <-> Android, ditulis ulang dari C (jni/awt/*.c).
//! Modul JNI/log/sys dipakai bersama dengan crate mojocore.
#![allow(dead_code)]
#[macro_use]
#[path = "../../mojocore/src/jni.rs"]
mod jni;
#[path = "../../mojocore/src/jni_slots.rs"]
mod jni_slots;
#[path = "../../mojocore/src/log.rs"]
mod log;
#[path = "../../mojocore/src/sys.rs"]
mod sys;

mod bridge;
mod render;

use jni::*;
use std::os::raw::c_void;

/// Dipanggil sekali per VM yang memuat library: pertama VM Android (Dalvik/ART), lalu VM runtime Java.
#[no_mangle]
pub unsafe extern "C" fn JNI_OnLoad(vm: Vm, _reserved: *mut c_void) -> jint {
    bridge::on_load(vm);
    JNI_VERSION_1_4
}
