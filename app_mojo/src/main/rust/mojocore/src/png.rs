//! Baca alpha satu piksel dari PNG (tanpa interlace) untuk deteksi skin model slim.
use crate::inflate::zlib_decompress;

pub struct Info {
    pub width: u32,
    pub height: u32,
}

fn be32(b: &[u8]) -> u32 {
    u32::from_be_bytes([b[0], b[1], b[2], b[3]])
}

/// Alpha piksel (x, y) 0..=255. None kalau format tidak didukung / rusak.
pub fn alpha_at(png: &[u8], fx: impl Fn(u32, u32) -> (u32, u32)) -> Option<(Info, u8)> {
    if png.len() < 33 || &png[..8] != b"\x89PNG\r\n\x1a\n" {
        return None;
    }
    let mut pos = 8;
    let (mut w, mut h, mut depth, mut ctype, mut interlace) = (0u32, 0u32, 0u8, 0u8, 0u8);
    let mut idat = Vec::new();
    let mut trns: Vec<u8> = Vec::new();
    let mut got_ihdr = false;
    while pos + 8 <= png.len() {
        let len = be32(&png[pos..]) as usize;
        let ty = &png[pos + 4..pos + 8];
        let body = png.get(pos + 8..pos + 8 + len)?;
        match ty {
            b"IHDR" if len >= 13 => {
                w = be32(body);
                h = be32(&body[4..]);
                depth = body[8];
                ctype = body[9];
                interlace = body[12];
                got_ihdr = true;
            }
            b"tRNS" => trns = body.to_vec(),
            b"IDAT" => idat.extend_from_slice(body),
            b"IEND" => break,
            _ => {}
        }
        pos += 12 + len;
    }
    if !got_ihdr || w == 0 || h == 0 || w > 16384 || h > 16384 || interlace != 0 {
        return None;
    }
    let info = Info { width: w, height: h };
    let (x, y) = fx(w, h);
    if x >= w || y >= h {
        return None;
    }
    let channels: usize = match ctype {
        0 | 3 => 1,
        2 => 3,
        4 => 2,
        6 => 4,
        _ => return None,
    };
    if !matches!(depth, 1 | 2 | 4 | 8 | 16) {
        return None;
    }
    let bits_pp = channels * depth as usize;
    let stride = (w as usize * bits_pp + 7) / 8;
    let bpp = (bits_pp + 7) / 8;
    let raw = zlib_decompress(&idat, (stride + 1) * h as usize)?;
    if raw.len() < (stride + 1) * (y as usize + 1) {
        return None;
    }
    // unfilter baris 0..=y
    let mut prev = vec![0u8; stride];
    let mut cur = vec![0u8; stride];
    for row in 0..=y as usize {
        let base = row * (stride + 1);
        let ft = raw[base];
        cur.copy_from_slice(&raw[base + 1..base + 1 + stride]);
        for i in 0..stride {
            let a = if i >= bpp { cur[i - bpp] as i32 } else { 0 };
            let b = prev[i] as i32;
            let c = if i >= bpp { prev[i - bpp] as i32 } else { 0 };
            let add = match ft {
                0 => 0,
                1 => a,
                2 => b,
                3 => (a + b) / 2,
                4 => {
                    let p = a + b - c;
                    let (pa, pb, pc) = ((p - a).abs(), (p - b).abs(), (p - c).abs());
                    if pa <= pb && pa <= pc { a } else if pb <= pc { b } else { c }
                }
                _ => return None,
            };
            cur[i] = cur[i].wrapping_add(add as u8);
        }
        std::mem::swap(&mut prev, &mut cur);
    }
    let row = &prev; // setelah swap, baris y ada di prev
    let x = x as usize;
    let alpha = match (ctype, depth) {
        (6, 8) => row[x * 4 + 3],
        (6, 16) => row[x * 8 + 6],
        (4, 8) => row[x * 2 + 1],
        (4, 16) => row[x * 4 + 2],
        (3, d) => {
            let d = d as usize;
            let bit = x * d;
            let idx = ((row[bit / 8] >> (8 - d - bit % 8)) & ((1u16 << d) - 1) as u8) as usize;
            trns.get(idx).copied().unwrap_or(255)
        }
        _ => 255,
    };
    Some((info, alpha))
}

/// 1 = slim (Alex), 0 = klasik (Steve), -1 = tidak bisa ditentukan (pakai fallback Java).
pub fn skin_slim(png: &[u8]) -> i32 {
    match alpha_at(png, |w, h| (w * 55 / 64, h * 20 / 64)) {
        Some((info, a)) => {
            if info.width != info.height {
                0
            } else if a == 0 {
                1
            } else {
                0
            }
        }
        None => -1,
    }
}
