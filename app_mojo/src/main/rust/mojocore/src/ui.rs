//! Bagian UI yang dikerjakan Rust:
//!  - `lyric_index`: baris lirik yang sedang aktif (pencarian biner).
//!  - animasi kecil (putaran loading, equalizer musik) yang digambar langsung ke ANativeWindow
//!    milik TextureView, dengan thread sendiri. Jendela diakses lewat tabel fungsi `WinApi`
//!    (di Android dicari dengan dlsym dari libandroid.so, jadi tidak ada ketergantungan link).
use std::f32::consts::PI;
use std::os::raw::{c_char, c_int, c_void};
use std::sync::atomic::{AtomicBool, AtomicI32, AtomicU32, Ordering};
use std::sync::Arc;
use std::thread::JoinHandle;
use std::time::{Duration, Instant};

pub const MODE_SPINNER: i32 = 0;
pub const MODE_EQUALIZER: i32 = 1;
/// Bar progres horizontal: level 0..1 = persen terisi, level < 0 = indeterminate (segmen bergeser).
pub const MODE_BAR: i32 = 2;
/// Penggeser (seek/volume): level 0..1000 = posisi. Warna isi = argb; warna jalur dan jempol lewat set_style.
pub const MODE_SLIDER: i32 = 3;
/// Monitor FPS: angka putih ber-outline hitam di tengah atas, latar transparan.
pub const MODE_FPS: i32 = 4;
/// Dipakai bersama oleh Rust dan Java: tinggi jempol (radius) dan jalur sebagai pecahan tinggi view.
pub const SLIDER_THUMB: f32 = 0.27;
pub const SLIDER_PRESS_GROW: f32 = 1.35;
pub const SLIDER_TRACK: f32 = 0.18;

/// Indeks baris terakhir dengan `times[i] <= pos + slack`, atau -1. `times` harus terurut naik.
pub fn lyric_index(times: &[i64], pos: i64, slack: i64) -> i32 {
    if pos < 0 {
        return -1;
    }
    let limit = pos.saturating_add(slack);
    // jumlah elemen yang <= limit
    let n = times.partition_point(|&t| t <= limit);
    n as i32 - 1
}

// ------------------------------------------------------------------ menggambar

fn clamp01(v: f32) -> f32 {
    if v < 0.0 {
        0.0
    } else if v > 1.0 {
        1.0
    } else {
        v
    }
}

/// Tulis satu piksel RGBA8888 (premultiplied). `cov` 0..1.
#[inline]
fn put(buf: &mut [u8], idx: usize, rgb: [u8; 3], alpha: u8, cov: f32) {
    if cov <= 0.0 || idx + 4 > buf.len() {
        return;
    }
    let a = clamp01(cov) * (alpha as f32 / 255.0);
    let q = |c: u8| (c as f32 * a + 0.5) as u8;
    buf[idx] = q(rgb[0]);
    buf[idx + 1] = q(rgb[1]);
    buf[idx + 2] = q(rgb[2]);
    buf[idx + 3] = (a * 255.0 + 0.5) as u8;
}

/// Gambar satu frame ke `buf` (byte RGBA, baris sepanjang `stride` piksel). `level` 0..1 (equalizer).
/// Buffer dibersihkan (transparan) lebih dulu. Ukuran/stride aneh tidak membuat panik.
pub fn draw(buf: &mut [u8], w: usize, h: usize, stride: usize, mode: i32, t_ms: u64, level: f32, argb: u32) {
    if w == 0 || h == 0 || stride < w || buf.len() < stride.saturating_mul(h).saturating_mul(4) {
        return;
    }
    for b in buf.iter_mut().take(stride * h * 4) {
        *b = 0;
    }
    let alpha = (argb >> 24) as u8;
    let rgb = [(argb >> 16) as u8, (argb >> 8) as u8, argb as u8];
    let t = t_ms as f32 / 1000.0;
    match mode {
        MODE_EQUALIZER => draw_equalizer(buf, w, h, stride, t, clamp01(level), rgb, alpha),
        MODE_BAR => draw_bar(buf, w, h, stride, t, level, rgb, alpha),
        MODE_SLIDER => draw_slider(buf, w, h, stride, clamp01(level), 0.0, argb, (argb & 0x00FF_FFFF) | 0x5500_0000, argb),
        MODE_FPS => draw_fps(buf, w, h, stride, argb),
        _ => draw_spinner(buf, w, h, stride, t, rgb, alpha),
    }
}

/// Isi persegi RGBA8888 (premultiplied) ke buffer ANativeWindow.
fn fill_rect(
    buf: &mut [u8],
    w: usize,
    h: usize,
    stride: usize,
    x: f32,
    y: f32,
    width: f32,
    height: f32,
    rgb: [u8; 3],
    alpha: u8,
) {
    let x0 = x.floor().max(0.0) as usize;
    let y0 = y.floor().max(0.0) as usize;
    let x1 = ((x + width).ceil().min(w as f32)) as usize;
    let y1 = ((y + height).ceil().min(h as f32)) as usize;
    for row in y0..y1 {
        for col in x0..x1 {
            put(buf, row * stride * 4 + col * 4, rgb, alpha, 1.0);
        }
    }
}

/// Kunjungi tiap piksel glyph yang menyala pada teks yang dipusatkan.
fn for_glyph_pixels(text: &str, x0: f32, y: f32, scale: f32, mut visit: impl FnMut(f32, f32)) {
    let mut cursor = x0;
    for byte in text.bytes() {
        for (row, bits) in crate::font::glyph(byte).iter().enumerate() {
            for column in 0..5 {
                if *bits & (1u8 << (4 - column)) != 0 {
                    visit(cursor + column as f32 * scale, y + row as f32 * scale);
                }
            }
        }
        cursor += 6.0 * scale;
    }
}

/// Teks FPS: dua pass (outline hitam dulu, lalu isi putih) supaya outline
/// tidak menimpa isi. Latar tidak diisi — tetap transparan.
fn draw_fps(buf: &mut [u8], w: usize, h: usize, stride: usize, argb: u32) {
    if w == 0 || h == 0 || stride < w || buf.len() < stride * h * 4 {
        return;
    }
    let fps = crate::pacing::mojo_pacer_fps().max(0);
    let text = format!("{} FPS", fps);
    let scale = (h as f32 / 11.0).max(1.0);
    let total_width = text.len() as f32 * 6.0 * scale;
    let x = (w as f32 - total_width) / 2.0;
    let y = scale;
    let rgb = [(argb >> 16) as u8, (argb >> 8) as u8, argb as u8];
    let alpha = if (argb >> 24) as u8 == 0 { 255 } else { (argb >> 24) as u8 };

    for_glyph_pixels(&text, x, y, scale, |px, py| {
        fill_rect(buf, w, h, stride, px - scale * 0.3, py - scale * 0.3,
            scale * 1.6, scale * 1.6, [0, 0, 0], 255);
    });
    for_glyph_pixels(&text, x, y, scale, |px, py| {
        fill_rect(buf, w, h, stride, px, py, scale, scale, rgb, alpha);
    });
}

fn draw_spinner(buf: &mut [u8], w: usize, h: usize, stride: usize, t: f32, rgb: [u8; 3], alpha: u8) {
    let side = w.min(h) as f32;
    let stroke = (side / 9.0).max(2.0);
    let r = side / 2.0 - stroke / 2.0 - 0.5;
    if r <= 1.0 {
        return;
    }
    let (cx, cy) = (w as f32 / 2.0, h as f32 / 2.0);
    // kepala berputar, panjang busur naik turun 40..270 derajat
    let head = (t / 1.1).fract() * 2.0 * PI;
    let len = (40.0 + 230.0 * (0.5 + 0.5 * (t * 2.0 * PI / 1.7).sin())) * PI / 180.0;
    let half = stroke / 2.0;
    for y in 0..h {
        let dy = y as f32 + 0.5 - cy;
        for x in 0..w {
            let dx = x as f32 + 0.5 - cx;
            let d = (dx * dx + dy * dy).sqrt();
            let ring = clamp01(half + 0.5 - (d - r).abs());
            if ring <= 0.0 {
                continue;
            }
            let mut off = dy.atan2(dx) - head;
            off = off.rem_euclid(2.0 * PI);
            // jarak (px) dari awal dan akhir busur, untuk tepi yang halus
            let c = clamp01(off * r + 0.5).min(clamp01((len - off) * r + 0.5));
            put(buf, (y * stride + x) * 4, rgb, alpha, ring * c);
        }
    }
}

fn rrect_cov(px: f32, py: f32, x0: f32, y0: f32, x1: f32, y1: f32, rad: f32) -> f32 {
    let (cx, cy) = ((x0 + x1) / 2.0, (y0 + y1) / 2.0);
    let (hx, hy) = ((x1 - x0) / 2.0 - rad, (y1 - y0) / 2.0 - rad);
    let qx = (px - cx).abs() - hx;
    let qy = (py - cy).abs() - hy;
    let outside = (qx.max(0.0).powi(2) + qy.max(0.0).powi(2)).sqrt();
    let inside = qx.max(qy).min(0.0);
    clamp01(0.5 - (outside + inside - rad))
}

/// Komposisi "over" untuk piksel premultiplied. `argb` tidak premultiplied, `cov` 0..1.
#[inline]
fn over(buf: &mut [u8], idx: usize, argb: u32, cov: f32) {
    if cov <= 0.0 || idx + 4 > buf.len() {
        return;
    }
    let sa = clamp01(cov) * ((argb >> 24) as f32 / 255.0);
    if sa <= 0.0 {
        return;
    }
    let src = [(argb >> 16) as u8, (argb >> 8) as u8, argb as u8];
    for i in 0..3 {
        let v = src[i] as f32 * sa + buf[idx + i] as f32 * (1.0 - sa);
        buf[idx + i] = (v + 0.5).min(255.0) as u8;
    }
    let a = sa * 255.0 + buf[idx + 3] as f32 * (1.0 - sa);
    buf[idx + 3] = (a + 0.5).min(255.0) as u8;
}

/// Penggeser horizontal. Jalur dan jempol memakai pecahan tinggi view (lihat SLIDER_*), jempol membesar
/// saat `press` (0..1) naik. Tepi kiri/kanan disisakan sebesar jempol terbesar supaya tidak terpotong.
fn draw_slider(buf: &mut [u8], w: usize, h: usize, stride: usize, progress: f32, press: f32, fill: u32, track: u32, thumb: u32) {
    let (wf, hf) = (w as f32, h as f32);
    let inset = hf * SLIDER_THUMB * SLIDER_PRESS_GROW;
    let len = wf - 2.0 * inset;
    if len <= 1.0 {
        return;
    }
    let th = (hf * SLIDER_TRACK).max(2.0);
    let (ty0, ty1) = ((hf - th) / 2.0, (hf + th) / 2.0);
    let px = inset + progress * len;
    let r = hf * SLIDER_THUMB * (1.0 + (SLIDER_PRESS_GROW - 1.0) * clamp01(press));
    let cy = hf / 2.0;
    let xs = ((inset - th / 2.0).floor().max(0.0)) as usize;
    let xe = (((wf - inset + th / 2.0).ceil() as usize) + 1).min(w);
    let tx0 = (px - r - 1.0).floor().max(0.0) as usize;
    let tx1 = ((px + r + 1.0).ceil() as usize + 1).min(w);
    let fill_end = (px).max(inset + th);
    for y in 0..h {
        let fy = y as f32 + 0.5;
        for x in xs..xe {
            let fx = x as f32 + 0.5;
            let idx = (y * stride + x) * 4;
            let ct = rrect_cov(fx, fy, inset - th / 2.0, ty0, wf - inset + th / 2.0, ty1, th / 2.0);
            over(buf, idx, track, ct);
            let cf = rrect_cov(fx, fy, inset - th / 2.0, ty0, fill_end, ty1, th / 2.0);
            over(buf, idx, fill, cf);
        }
        for x in tx0..tx1 {
            let (dx, dy) = (x as f32 + 0.5 - px, fy - cy);
            let c = clamp01(r + 0.5 - (dx * dx + dy * dy).sqrt());
            over(buf, (y * stride + x) * 4, thumb, c);
        }
    }
}

/// Lingkaran anti-alias ukuran `size` x `size`, piksel ARGB tidak premultiplied (siap untuk Bitmap.setPixels).
pub fn circle_argb(size: usize, argb: u32) -> Vec<u32> {
    let mut out = vec![0u32; size * size];
    if size == 0 {
        return out;
    }
    let c = size as f32 / 2.0;
    let a = (argb >> 24) as f32;
    for y in 0..size {
        for x in 0..size {
            let (dx, dy) = (x as f32 + 0.5 - c, y as f32 + 0.5 - c);
            let cov = clamp01(c + 0.5 - (dx * dx + dy * dy).sqrt());
            if cov > 0.0 {
                out[y * size + x] = (((a * cov + 0.5) as u32) << 24) | (argb & 0x00FF_FFFF);
            }
        }
    }
    out
}

fn draw_bar(buf: &mut [u8], w: usize, h: usize, stride: usize, t: f32, level: f32, rgb: [u8; 3], alpha: u8) {
    let wf = w as f32;
    let (a, b) = if level < 0.0 {
        let seg = wf * 0.4;
        let start = -seg + (t / 1.4).fract() * (wf + seg);
        (start.max(0.0), (start + seg).min(wf))
    } else {
        (0.0, clamp01(level) * wf)
    };
    if b <= a {
        return;
    }
    for x in (a.floor() as usize)..(b.ceil() as usize).min(w) {
        let cov = ((x as f32 + 1.0).min(b) - (x as f32).max(a)).clamp(0.0, 1.0);
        for y in 0..h {
            put(buf, (y * stride + x) * 4, rgb, alpha, cov);
        }
    }
}

fn draw_equalizer(buf: &mut [u8], w: usize, h: usize, stride: usize, t: f32, level: f32, rgb: [u8; 3], alpha: u8) {
    const BARS: usize = 4;
    const SPEED: [f32; BARS] = [5.1, 6.7, 4.3, 7.9];
    const PHASE: [f32; BARS] = [0.0, 1.7, 3.1, 4.6];
    let (wf, hf) = (w as f32, h as f32);
    let bw = wf / (BARS as f32 * 2.0 - 1.0);
    let rad = bw / 2.0;
    for i in 0..BARS {
        let wave = 0.5 + 0.5 * (t * SPEED[i] + PHASE[i]).sin();
        // diam: titik kecil; main: tinggi mengikuti gelombang
        let bh = (hf * (0.16 + 0.84 * level * (0.25 + 0.75 * wave))).clamp(bw.min(hf), hf);
        let x0 = i as f32 * bw * 2.0;
        let (x1, y0, y1) = (x0 + bw, hf - bh, hf);
        let xs = (x0.floor() as usize).min(w);
        let xe = ((x1.ceil() as usize) + 1).min(w);
        let ys = (y0.floor().max(0.0) as usize).min(h);
        for y in ys..h {
            for x in xs..xe {
                let cov = rrect_cov(x as f32 + 0.5, y as f32 + 0.5, x0, y0, x1, y1, rad);
                put(buf, (y * stride + x) * 4, rgb, alpha, cov);
            }
        }
    }
}

// ------------------------------------------------------------------ jendela (ANativeWindow)

/// Struktur ANativeWindow_Buffer dari NDK.
#[repr(C)]
pub struct WinBuf {
    pub width: i32,
    pub height: i32,
    pub stride: i32,
    pub format: i32,
    pub bits: *mut c_void,
    reserved: [u32; 6],
}

impl WinBuf {
    pub fn empty() -> WinBuf {
        WinBuf { width: 0, height: 0, stride: 0, format: 0, bits: std::ptr::null_mut(), reserved: [0; 6] }
    }
}

#[derive(Clone, Copy)]
pub struct WinApi {
    pub from_surface: unsafe extern "C" fn(*mut c_void, *mut c_void) -> *mut c_void,
    pub set_geometry: unsafe extern "C" fn(*mut c_void, i32, i32, i32) -> i32,
    pub lock: unsafe extern "C" fn(*mut c_void, *mut WinBuf, *mut c_void) -> i32,
    pub unlock_post: unsafe extern "C" fn(*mut c_void) -> i32,
    pub release: unsafe extern "C" fn(*mut c_void),
}

extern "C" {
    fn dlopen(path: *const c_char, flags: c_int) -> *mut c_void;
    fn dlsym(h: *mut c_void, name: *const c_char) -> *mut c_void;
}

/// Cari fungsi ANativeWindow di libandroid.so (hanya ada di Android).
pub fn android_api() -> Option<WinApi> {
    unsafe {
        let h = dlopen(b"libandroid.so\0".as_ptr() as *const c_char, 2 /* RTLD_NOW */);
        if h.is_null() {
            return None;
        }
        let f = |n: &[u8]| dlsym(h, n.as_ptr() as *const c_char);
        let (a, b, c, d, e) = (
            f(b"ANativeWindow_fromSurface\0"),
            f(b"ANativeWindow_setBuffersGeometry\0"),
            f(b"ANativeWindow_lock\0"),
            f(b"ANativeWindow_unlockAndPost\0"),
            f(b"ANativeWindow_release\0"),
        );
        if a.is_null() || b.is_null() || c.is_null() || d.is_null() || e.is_null() {
            return None;
        }
        Some(WinApi {
            from_surface: std::mem::transmute(a),
            set_geometry: std::mem::transmute(b),
            lock: std::mem::transmute(c),
            unlock_post: std::mem::transmute(d),
            release: std::mem::transmute(e),
        })
    }
}

struct Shared {
    stop: AtomicBool,
    visible: AtomicBool,
    level: AtomicI32, // 0..1000
    track: AtomicU32,
    thumb: AtomicU32,
    press: AtomicI32, // 0..1000
}

pub struct Anim {
    shared: Arc<Shared>,
    thread: Option<JoinHandle<()>>,
}

/// Mulai animasi pada jendela `win` (sudah di-acquire; akan dilepas saat berhenti).
pub fn start(api: WinApi, win: *mut c_void, mode: i32, argb: u32) -> Option<Box<Anim>> {
    if win.is_null() {
        return None;
    }
    let shared = Arc::new(Shared { stop: AtomicBool::new(false), visible: AtomicBool::new(true), level: AtomicI32::new(0),
        track: AtomicU32::new((argb & 0x00FF_FFFF) | 0x5500_0000), thumb: AtomicU32::new(argb), press: AtomicI32::new(0) });
    let sh = shared.clone();
    let wp = win as usize;
    let th = std::thread::Builder::new()
        .name("mojo-ui-anim".into())
        .spawn(move || run(api, wp as *mut c_void, mode, argb, sh))
        .ok();
    match th {
        Some(t) => Some(Box::new(Anim { shared, thread: Some(t) })),
        None => {
            unsafe { (api.release)(win) };
            None
        }
    }
}

#[allow(clippy::too_many_arguments)]
fn draw_slider_frame(buf: &mut [u8], w: usize, h: usize, stride: usize, progress: f32, press: f32, fill: u32, sh: &Shared) {
    if w == 0 || h == 0 || stride < w || buf.len() < stride.saturating_mul(h).saturating_mul(4) {
        return;
    }
    for b in buf.iter_mut().take(stride * h * 4) {
        *b = 0;
    }
    draw_slider(buf, w, h, stride, progress, press, fill, sh.track.load(Ordering::Relaxed), sh.thumb.load(Ordering::Relaxed));
}

fn run(api: WinApi, win: *mut c_void, mode: i32, argb: u32, sh: Arc<Shared>) {
    unsafe { (api.set_geometry)(win, 0, 0, 1 /* RGBA_8888 */) };
    let t0 = Instant::now();
    let mut eased = 0.0f32;
    let mut press = 0.0f32;
    let mut last = t0;
    let mut failures = 0;
    while !sh.stop.load(Ordering::Acquire) {
        if !sh.visible.load(Ordering::Acquire) {
            std::thread::sleep(Duration::from_millis(100));
            last = Instant::now();
            continue;
        }
        let now = Instant::now();
        let dt = now.duration_since(last).as_secs_f32().min(0.2);
        last = now;
        let raw = sh.level.load(Ordering::Relaxed);
        let press_t = sh.press.load(Ordering::Relaxed) as f32 / 1000.0;
        press += (press_t - press) * (1.0 - (-dt * 18.0).exp());
        let shown = if mode == MODE_SLIDER {
            raw.clamp(0, 1000) as f32 / 1000.0 // penggeser mengikuti jari tanpa jeda
        } else if raw < 0 {
            eased = 0.0;
            -1.0 // indeterminate
        } else {
            let target = raw as f32 / 1000.0;
            eased += (target - eased) * (1.0 - (-dt * 9.0).exp()); // naik/turun halus
            eased
        };
        let mut b = WinBuf::empty();
        let rc = unsafe { (api.lock)(win, &mut b, std::ptr::null_mut()) };
        if rc != 0 || b.bits.is_null() {
            // jendela belum siap / sudah dihancurkan: coba lagi sebentar, lalu menyerah
            failures += 1;
            if failures > 200 {
                break;
            }
            std::thread::sleep(Duration::from_millis(30));
            continue;
        }
        failures = 0;
        if b.format == 1 || b.format == 2 {
            let (w, h, s) = (b.width.max(0) as usize, b.height.max(0) as usize, b.stride.max(0) as usize);
            let bytes = s.saturating_mul(h).saturating_mul(4);
            let slice = unsafe { std::slice::from_raw_parts_mut(b.bits as *mut u8, bytes) };
            if mode == MODE_SLIDER {
                draw_slider_frame(slice, w, h, s, shown, press, argb, &sh);
            } else {
                draw(slice, w, h, s, mode, t0.elapsed().as_millis() as u64, shown, argb);
            }
        }
        unsafe { (api.unlock_post)(win) };
        // ~30 fps; bagi tidur supaya stop cepat terdeteksi
        std::thread::sleep(Duration::from_millis(33));
    }
    unsafe { (api.release)(win) };
}

impl Anim {
    pub fn set_level(&self, l: i32) {
        self.shared.level.store(l.clamp(-1, 1000), Ordering::Relaxed);
    }
    pub fn set_style(&self, track: u32, thumb: u32, pressed: bool) {
        self.shared.track.store(track, Ordering::Relaxed);
        self.shared.thumb.store(thumb, Ordering::Relaxed);
        self.shared.press.store(if pressed { 1000 } else { 0 }, Ordering::Relaxed);
    }
    pub fn set_visible(&self, v: bool) {
        self.shared.visible.store(v, Ordering::Release);
    }
    pub fn stop(mut self: Box<Self>) {
        self.shared.stop.store(true, Ordering::Release);
        if let Some(t) = self.thread.take() {
            let _ = t.join();
        }
    }
}

// ------------------------------------------------------------------ FFI

#[no_mangle]
pub unsafe extern "C" fn mojo_lyric_index(times: *const i64, n: usize, pos: i64, slack: i64) -> c_int {
    if times.is_null() || n == 0 {
        return -1;
    }
    lyric_index(std::slice::from_raw_parts(times, n), pos, slack)
}

/// Mulai animasi untuk `surface` (android.view.Surface). Return handle, atau 0 kalau gagal.
#[no_mangle]
pub unsafe extern "C" fn mojo_ui_start(env: *mut c_void, surface: *mut c_void, mode: c_int, argb: u32) -> usize {
    let api = match android_api() {
        Some(a) => a,
        None => return 0,
    };
    let win = (api.from_surface)(env, surface);
    match start(api, win, mode, argb) {
        Some(b) => Box::into_raw(b) as usize,
        None => 0,
    }
}

#[no_mangle]
pub unsafe extern "C" fn mojo_ui_set_level(h: usize, level: c_int) {
    if h != 0 {
        (*(h as *const Anim)).set_level(level);
    }
}

#[no_mangle]
pub unsafe extern "C" fn mojo_ui_set_visible(h: usize, visible: c_int) {
    if h != 0 {
        (*(h as *const Anim)).set_visible(visible != 0);
    }
}

#[no_mangle]
pub unsafe extern "C" fn mojo_ui_stop(h: usize) {
    if h != 0 {
        Box::from_raw(h as *mut Anim).stop();
    }
}

#[no_mangle]
pub unsafe extern "C" fn mojo_ui_set_style(h: usize, track: u32, thumb: u32, pressed: c_int) {
    if h != 0 {
        (*(h as *const Anim)).set_style(track, thumb, pressed != 0);
    }
}

/// Isi `out` (size*size uint32) dengan lingkaran ARGB. Return 1 kalau berhasil.
#[no_mangle]
pub unsafe extern "C" fn mojo_render_circle(size: c_int, argb: u32, out: *mut u32) -> c_int {
    if size <= 0 || size > 4096 || out.is_null() {
        return 0;
    }
    let v = circle_argb(size as usize, argb);
    std::ptr::copy_nonoverlapping(v.as_ptr(), out, v.len());
    1
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fps_text_has_pixels_but_transparent_background() {
        let (w, h, stride) = (160usize, 30usize, 160usize);
        let mut buffer = vec![0u8; stride * h * 4];
        draw(&mut buffer, w, h, stride, MODE_FPS, 0, 0.0, 0xFFFFFFFF);
        assert!(buffer.chunks(4).any(|pixel| pixel[3] != 0));
        assert_eq!(buffer[3], 0); // sudut tetap bening
    }
}
