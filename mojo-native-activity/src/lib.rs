//! Activity Android murni Rust. Sistem memanggil `android_main`; tidak ada kelas
//! Activity Java milik aplikasi yang diperlukan untuk entri ini.

use android_activity::{MainEvent, PollEvent};

#[no_mangle]
fn android_main(app: android_activity::AndroidApp) {
    loop {
        let mut terminate = false;
        app.poll_events(None, |event| {
            if matches!(event, PollEvent::Main(MainEvent::Terminate { .. })) {
                terminate = true;
            }
        });
        if terminate {
            break;
        }
    }
}
