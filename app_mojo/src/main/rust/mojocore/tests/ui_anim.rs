use mojocore::ui::*;
use std::os::raw::c_void;
use std::sync::atomic::{AtomicI32, AtomicUsize, Ordering};
use std::sync::Mutex;

fn alpha_sum(b: &[u8]) -> u64 {
    b.chunks(4).map(|p| p[3] as u64).sum()
}

#[test]
fn lyric_index_cases() {
    let t = [1000i64, 2000, 3000];
    assert_eq!(lyric_index(&t, -1, 150), -1);
    assert_eq!(lyric_index(&t, 0, 150), -1);
    assert_eq!(lyric_index(&t, 850, 150), 0); // tepat 1000 dengan slack
    assert_eq!(lyric_index(&t, 2500, 150), 1);
    assert_eq!(lyric_index(&t, 99999, 150), 2);
    assert_eq!(lyric_index(&[], 5, 150), -1);
    assert_eq!(lyric_index(&t, i64::MAX, 150), 2); // tanpa overflow
    // sama dengan loop Java lama
    for pos in 0..4000 {
        let mut idx = -1i32;
        for (i, &x) in t.iter().enumerate() {
            if x <= pos + 150 { idx = i as i32 } else { break }
        }
        assert_eq!(lyric_index(&t, pos, 150), idx);
    }
}

#[test]
fn spinner_draws_ring_not_center() {
    let (w, h) = (64usize, 64usize);
    let mut b = vec![0xAAu8; w * h * 4];
    draw(&mut b, w, h, w, MODE_SPINNER, 300, 0.0, 0xFFFFFFFF);
    assert!(alpha_sum(&b) > 0);
    let c = (32 * w + 32) * 4;
    assert_eq!(b[c + 3], 0, "tengah harus transparan");
    // berubah seiring waktu
    let mut b2 = vec![0u8; w * h * 4];
    draw(&mut b2, w, h, w, MODE_SPINNER, 800, 0.0, 0xFFFFFFFF);
    assert_ne!(b, b2);
}

#[test]
fn equalizer_level_changes_height() {
    let (w, h) = (40usize, 40usize);
    let mut lo = vec![0u8; w * h * 4];
    let mut hi = vec![0u8; w * h * 4];
    draw(&mut lo, w, h, w, MODE_EQUALIZER, 500, 0.0, 0xFF3399FF);
    draw(&mut hi, w, h, w, MODE_EQUALIZER, 500, 1.0, 0xFF3399FF);
    assert!(alpha_sum(&hi) > alpha_sum(&lo) * 2);
    assert!(alpha_sum(&lo) > 0, "titik kecil tetap terlihat saat diam");
    // premultiplied: tidak ada kanal lebih besar dari alpha
    for p in hi.chunks(4) {
        assert!(p[0] <= p[3] && p[1] <= p[3] && p[2] <= p[3]);
    }
}

#[test]
fn draw_survives_bad_sizes() {
    let mut b = vec![0u8; 16];
    draw(&mut b, 0, 0, 0, 0, 1, 0.5, 0xFFFFFFFF);
    draw(&mut b, 1, 1, 1, 0, 1, 0.5, 0xFFFFFFFF);
    draw(&mut b, 1, 1, 1, 1, 1, 0.5, 0xFFFFFFFF);
    draw(&mut b, 100, 100, 100, 1, 1, 0.5, 0xFFFFFFFF); // buffer terlalu kecil
    draw(&mut b, 3, 2, 2, 1, 1, 0.5, 0xFFFFFFFF); // stride < lebar
    let mut big = vec![0u8; 10 * 10 * 4];
    draw(&mut big, 10, 10, 12, 1, 1, 9.0, 0xFFFFFFFF); // stride > lebar (buffer kurang)
}

// ---- thread dengan jendela palsu
static FRAMES: AtomicUsize = AtomicUsize::new(0);
static RELEASED: AtomicUsize = AtomicUsize::new(0);
static LOCK_FAILS: AtomicI32 = AtomicI32::new(3);
static BUF: Mutex<Vec<u8>> = Mutex::new(Vec::new());

unsafe extern "C" fn f_from(_e: *mut c_void, _s: *mut c_void) -> *mut c_void { 1usize as *mut c_void }
unsafe extern "C" fn f_geo(_w: *mut c_void, _a: i32, _b: i32, _c: i32) -> i32 { 0 }
unsafe extern "C" fn f_lock(_w: *mut c_void, b: *mut WinBuf, _r: *mut c_void) -> i32 {
    if LOCK_FAILS.fetch_sub(1, Ordering::SeqCst) > 0 { return -19; }
    let mut g = BUF.lock().unwrap();
    if g.is_empty() { g.resize(32 * 32 * 4, 0); }
    (*b).width = 32; (*b).height = 32; (*b).stride = 32; (*b).format = 1;
    (*b).bits = g.as_mut_ptr() as *mut c_void;
    0
}
unsafe extern "C" fn f_unlock(_w: *mut c_void) -> i32 { FRAMES.fetch_add(1, Ordering::SeqCst); 0 }
unsafe extern "C" fn f_rel(_w: *mut c_void) { RELEASED.fetch_add(1, Ordering::SeqCst); }

#[test]
fn thread_lifecycle() {
    let api = WinApi { from_surface: f_from, set_geometry: f_geo, lock: f_lock, unlock_post: f_unlock, release: f_rel };
    let a = start(api, 1usize as *mut c_void, MODE_EQUALIZER, 0xFFFFFFFF).expect("start");
    std::thread::sleep(std::time::Duration::from_millis(600));
    assert!(FRAMES.load(Ordering::SeqCst) >= 3, "frame tergambar meski lock sempat gagal");
    a.set_level(1000);
    std::thread::sleep(std::time::Duration::from_millis(400));
    let before = alpha_sum(&BUF.lock().unwrap());
    assert!(before > 0);
    a.set_visible(false);
    std::thread::sleep(std::time::Duration::from_millis(150));
    let f = FRAMES.load(Ordering::SeqCst);
    std::thread::sleep(std::time::Duration::from_millis(250));
    assert!(FRAMES.load(Ordering::SeqCst) <= f + 1, "tidak menggambar saat tidak terlihat");
    a.set_visible(true);
    let t = std::time::Instant::now();
    a.stop();
    assert!(t.elapsed().as_millis() < 500, "stop cepat");
    assert_eq!(RELEASED.load(Ordering::SeqCst), 1, "jendela dilepas tepat sekali");
}
