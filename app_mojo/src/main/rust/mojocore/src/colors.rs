//! Pembangkit piksel ARGB untuk color picker. Java tinggal `Bitmap.setPixels`.

fn hsv(hue: f32, saturation: f32, value: f32) -> u32 {
    let h = hue.rem_euclid(360.0) / 60.0;
    let c = value * saturation;
    let x = c * (1.0 - ((h % 2.0) - 1.0).abs());
    let m = value - c;
    let sector = h as u32 % 6;
    let (r, g, b) = match sector {
        0 => (c, x, 0.0),
        1 => (x, c, 0.0),
        2 => (0.0, c, x),
        3 => (0.0, x, c),
        4 => (x, 0.0, c),
        _ => (c, 0.0, x),
    };
    let byte = |v: f32| ((v + m) * 255.0 + 0.5).clamp(0.0, 255.0) as u32;
    0xFF00_0000 | (byte(r) << 16) | (byte(g) << 8) | byte(b)
}

#[no_mangle]
pub extern "C" fn mojo_hue_pixels(width: i32, height: i32, out: *mut u32) {
    if width <= 0 || height <= 0 || out.is_null() {
        return;
    }
    let (w, h) = (width as usize, height as usize);
    for y in 0..h {
        let hue = y as f32 * 360.0 / h as f32;
        let row = hsv(hue, 1.0, 1.0);
        unsafe {
            let start = out.add(y * w);
            for x in 0..w {
                *start.add(x) = row;
            }
        }
    }
}

#[no_mangle]
pub extern "C" fn mojo_sv_pixels(width: i32, height: i32, base: u32, out: *mut u32) {
    if width <= 0 || height <= 0 || out.is_null() {
        return;
    }
    let (w, h) = (width as usize, height as usize);
    let br = ((base >> 16) & 0xFF) as f32;
    let bg = ((base >> 8) & 0xFF) as f32;
    let bb = (base & 0xFF) as f32;
    for y in 0..h {
        let dark = 1.0 - y as f32 / (h - 1).max(1) as f32;
        unsafe {
            let start = out.add(y * w);
            for x in 0..w {
                let white = 1.0 - x as f32 / (w - 1).max(1) as f32;
                let r = white * 255.0 + (1.0 - white) * br;
                let g = white * 255.0 + (1.0 - white) * bg;
                let b = white * 255.0 + (1.0 - white) * bb;
                let r = (r * (1.0 - dark) + 0.5) as u32;
                let g = (g * (1.0 - dark) + 0.5) as u32;
                let b = (b * (1.0 - dark) + 0.5) as u32;
                *start.add(x) = 0xFF00_0000 | (r << 16) | (g << 8) | b;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hue_rows_are_opaque_and_varied() {
        let mut out = [0u32; 8];
        mojo_hue_pixels(1, 8, out.as_mut_ptr());
        assert_eq!(out[0], 0xFFFF0000);
        assert_ne!(out[0], out[4]);
        assert!(out.iter().all(|c| c >> 24 == 0xFF));
    }

    #[test]
    fn sv_corners() {
        let mut out = [0u32; 4];
        mojo_sv_pixels(2, 2, 0xFFFF0000, out.as_mut_ptr());
        assert_eq!(out[0], 0xFF000000); // atas: hitam (sama seperti LinearGradient Java)
        assert_eq!(out[3], 0xFFFF0000); // bawah kanan: warna dasar
    }
}
