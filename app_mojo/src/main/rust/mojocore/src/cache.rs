//! Cache pembacaan lokal (options.txt dan daftar mod) supaya pindah layar
//! tidak perlu baca+parse ulang dari disk. Validasi memakai mtime dari Java.

use crate::catalog;
use std::collections::hash_map::DefaultHasher;
use std::collections::HashMap;
use std::hash::{Hash, Hasher};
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

fn content_hash(value: &str) -> i64 {
    let mut hasher = DefaultHasher::new();
    value.hash(&mut hasher);
    hasher.finish() as i64
}

fn field(value: Option<&serde_json::Value>, key: &str) -> String {
    value
        .and_then(|object| object.get(key))
        .and_then(|item| item.as_str())
        .unwrap_or("")
        .to_string()
}

/// Playlist: tiap lagu jadi 5 field `id\0title\0artist\0thumb\0duration`.
fn parse_playlist(json: &str) -> Option<Vec<u8>> {
    let array = serde_json::from_str::<serde_json::Value>(json).ok()?;
    let items = array.as_array()?;
    let mut out = Vec::new();
    for item in items {
        for key in ["id", "title", "artist", "thumb", "duration"] {
            out.extend_from_slice(field(Some(item), key).as_bytes());
            out.push(0);
        }
    }
    Some(out)
}

/// Riwayat pencarian: string per field.
fn parse_history(json: &str) -> Option<Vec<u8>> {
    let array = serde_json::from_str::<serde_json::Value>(json).ok()?;
    let items = array.as_array()?;
    let mut out = Vec::new();
    for item in items {
        if let Some(text) = item.as_str() {
            out.extend_from_slice(text.as_bytes());
            out.push(0);
        }
    }
    Some(out)
}

pub fn op(kind: u8, input: &str) -> Option<Vec<u8>> {
    match kind {
        0 | 1 => {
            let fields: Vec<&str> = input.split('\0').collect();
            let path = fields.first()?;
            // Kunci cache memakai mtime milidetik + ukuran, bukan detik.
            // Dua penulisan dalam satu detik yang sama tidak boleh mengembalikan isi lama.
            let version: i64 = fields.get(1)?.parse().ok()?;
            let size: i64 = fields.get(2)?.parse().ok()?;
            let stamp = version.wrapping_mul(1_000_003).wrapping_add(size);
            match kind {
                0 => cached(&format!("options\0{}", path), stamp, || read_options(path)),
                _ => cached(&format!("mods\0{}", path), stamp, || read_mods(path)),
            }
        }
        2 => {
            let hash = content_hash(input);
            cached(&format!("playlist\0{}", hash), hash, || parse_playlist(input))
        }
        3 => {
            let hash = content_hash(input);
            cached(&format!("history\0{}", hash), hash, || parse_history(input))
        }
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
    fn parse_music_json() {
        let playlist = r#"[{"id":"a","title":"A","artist":"B","thumb":"t","duration":"3:00"}]"#;
        let parsed = parse_playlist(playlist).unwrap();
        let fields: Vec<&str> = std::str::from_utf8(&parsed).unwrap().split('\0').collect();
        assert_eq!(fields, vec!["a", "A", "B", "t", "3:00", ""]);

        let history = r#"["one","two"]"#;
        let parsed = parse_history(history).unwrap();
        let fields: Vec<&str> = std::str::from_utf8(&parsed).unwrap().split('\0').collect();
        assert_eq!(fields, vec!["one", "two", ""]);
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
