//! Logika pembacaan lirik dari `LyricsClient.java`: kunci cache, nama file,
//! baca/tulis cache disk, dan pemilihan hasil LRCLIB. UI & HTTP tetap di Java.

use std::path::Path;

/// `String.hashCode()` dari Java — dipakai supaya file cache lama tetap terbaca.
fn java_hash(value: &str) -> i32 {
    let mut hash = 0i32;
    for unit in value.encode_utf16() {
        hash = hash.wrapping_mul(31).wrapping_add(unit as i32);
    }
    hash
}

fn cache_file(dir: &str, key: &str) -> std::path::PathBuf {
    Path::new(dir).join(format!("{:x}.lrc", java_hash(key) as u32))
}

pub fn key(title: &str, artist: &str, duration_ms: i64) -> String {
    format!("{}|{}|{}", title, artist, duration_ms / 1000).to_lowercase()
}

pub fn read(dir: &str, key: &str) -> Option<String> {
    let text = std::fs::read_to_string(cache_file(dir, key)).ok()?;
    Some(text)
}

pub fn write(dir: &str, key: &str, lrc: &str) -> bool {
    if std::fs::create_dir_all(dir).is_err() {
        return false;
    }
    std::fs::write(cache_file(dir, key), lrc.as_bytes()).is_ok()
}

fn synced(value: Option<&serde_json::Value>) -> Option<String> {
    let text = value?.get("syncedLyrics")?.as_str()?;
    if text.is_empty() || text == "null" {
        None
    } else {
        Some(text.to_string())
    }
}

/// Pilih lirik terbaik dari respons LRCLIB (objek `get` atau array `search`).
pub fn pick(body: &str, duration_ms: i64) -> Option<String> {
    let json: serde_json::Value = serde_json::from_str(body).ok()?;
    if json.is_object() {
        return synced(Some(&json));
    }
    let items = json.as_array()?;
    let mut best: Option<String> = None;
    let mut best_diff = i64::MAX;
    for item in items {
        let Some(text) = synced(Some(item)) else {
            continue;
        };
        let seconds = item
            .get("duration")
            .and_then(|value| value.as_f64())
            .unwrap_or(0.0);
        let diff = if duration_ms > 0 {
            ((seconds * 1000.0) as i64 - duration_ms).abs()
        } else {
            0
        };
        if diff < best_diff {
            best_diff = diff;
            best = Some(text);
        }
    }
    if duration_ms > 0 && best_diff > 8000 {
        return None;
    }
    best
}

pub fn op(kind: u8, input: &str) -> Option<Vec<u8>> {
    let mut fields = input.split('\0');
    match kind {
        0 => {
            let title = fields.next()?;
            let artist = fields.next()?;
            let duration: i64 = fields.next()?.parse().ok()?;
            Some(key(title, artist, duration).into_bytes())
        }
        1 => {
            let dir = fields.next()?;
            let key = fields.next()?;
            Some(read(dir, key).unwrap_or_default().into_bytes())
        }
        2 => {
            let dir = fields.next()?;
            let key = fields.next()?;
            let lrc = fields.next()?;
            Some(u8::from(write(dir, key, lrc)).to_string().into_bytes())
        }
        3 => {
            let body = fields.next()?;
            let duration: i64 = fields.next()?.parse().ok()?;
            Some(pick(body, duration).unwrap_or_default().into_bytes())
        }
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn key_matches_java_format() {
        assert_eq!(key("Track", "Artist", 193000), "track|artist|193");
    }

    #[test]
    fn java_hash_matches_known_value() {
        assert_eq!(java_hash("hello"), 99162322);
        assert_eq!(format!("{:x}", java_hash("hello") as u32), "5e918d2");
    }

    #[test]
    fn pick_object_and_array() {
        let object = r#"{"syncedLyrics":"[00:01.00]line"}"#;
        assert_eq!(pick(object, 0).as_deref(), Some("[00:01.00]line"));
        let array = r#"[{"syncedLyrics":"[00:01.00]a","duration":190},
                        {"syncedLyrics":"[00:02.00]b","duration":193}]"#;
        assert_eq!(pick(array, 193000).as_deref(), Some("[00:02.00]b"));
        assert_eq!(pick(array, 60000), None); // selisih > 8 detik
    }

    #[test]
    fn wire_format() {
        let input = format!("Track\0Artist\0{}", 193000);
        assert_eq!(op(0, &input).unwrap(), b"track|artist|193");
        assert_eq!(op(3, "{\"syncedLyrics\":\"x\"}\00").unwrap(), b"x");
    }
}
