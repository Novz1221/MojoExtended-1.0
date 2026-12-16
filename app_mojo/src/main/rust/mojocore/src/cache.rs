//! Cache pembacaan lokal (options.txt dan daftar mod) supaya pindah layar
//! tidak perlu baca+parse ulang dari disk. Validasi memakai mtime dari Java.

use crate::catalog;
use std::collections::HashMap;
use std::sync::Mutex;

struct Entry {
    mtime: i64,
    data: Vec<u8>,
}

static CACHE: Mutex<Option<HashMap<String, Entry>>> = Mutex::new(None);

/// Ambil data dari cache bila mtime masih sama; jika tidak, hitung ulang.
fn cached<F>(key: &str, mtime: i64, produce: F) -> Option<Vec<u8>>
where
    F: FnOnce() -> Option<Vec<u8>>,
{
    if let Ok(mut guard) = CACHE.lock() {
        let map = guard.get_or_insert_with(HashMap::new);
        if let Some(entry) = map.get(key) {
            if entry.mtime == mtime {
                return Some(entry.data.clone());
            }
        }
    }
    let data = produce()?;
    if let Ok(mut guard) = CACHE.lock() {
        let map = guard.get_or_insert_with(HashMap::new);
        map.insert(key.to_string(), Entry { mtime, data: data.clone() });
    }
    Some(data)
}

/// `options.txt`: setiap baris `k:v` jadi dua field `k\0v`.
fn parse_options(text: &str) -> Vec<u8> {
    let mut out = Vec::new();
    for line in text.lines() {
        if let Some((key, value)) = line.split_once(':') {
            out.extend_from_slice(key.as_bytes());
            out.push(0);
            out.extend_from_slice(value.as_bytes());
            out.push(0);
        }
    }
    out
}

fn read_options(path: &str) -> Option<Vec<u8>> {
    let text = std::fs::read_to_string(path).ok()?;
    Some(parse_options(&text))
}

fn read_mods(path: &str) -> Option<Vec<u8>> {
    catalog::mods(std::path::Path::new(path))
}

pub fn op(kind: u8, input: &str) -> Option<Vec<u8>> {
    let (path, mtime) = input.split_once('\0')?;
    let mtime: i64 = mtime.parse().ok()?;
    match kind {
        0 => cached(&format!("options\0{}", path), mtime, || read_options(path)),
        1 => cached(&format!("mods\0{}", path), mtime, || read_mods(path)),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parse_options_skips_lines_without_colon() {
        let parsed = parse_options("gamma:1.0\nfullscreen:true\nbadline\nfov:70\n");
        let fields: Vec<&str> = std::str::from_utf8(&parsed).unwrap().split('\0').collect();
        assert_eq!(fields, vec!["gamma", "1.0", "fullscreen", "true", "fov", "70", ""]);
    }

    #[test]
    fn cache_reuses_same_mtime() {
        let mut calls = 0;
        let first = cached("k", 7, || {
            calls += 1;
            Some(b"data".to_vec())
        });
        let second = cached("k", 7, || {
            calls += 1;
            Some(b"other".to_vec())
        });
        assert_eq!(first, second);
        assert_eq!(calls, 1);
    }
}
