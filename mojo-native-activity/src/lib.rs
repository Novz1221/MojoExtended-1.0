//! Placeholder NativeActivity Rust.
//!
//! Modul ini tetap dibangun dan dikemas sebagai `libmojo_native_activity.so`,
//! tetapi tidak dipakai sebagai UI. Activity peluncur tetap memakai Java.
//! Antarmuka `android_main` dipertahankan supaya build native CI tetap valid.

use android_activity::{MainEvent, PollEvent};

#[no_mangle]
fn android_main(app: android_activity::AndroidApp) {
    loop {
        let mut terminate = false;
        app.poll_events(None, |event| {
            if matches!(event, PollEvent::Main(MainEvent::Destroy)) {
                terminate = true;
            }
        });
        if terminate {
            break;
        }
    }
}
