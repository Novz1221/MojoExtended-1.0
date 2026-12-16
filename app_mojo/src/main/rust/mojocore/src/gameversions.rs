//! Deteksi versi Minecraft murni (dari `GameVersions.java`).
//! Tidak memakai regex crate: pola-pola di sini cukup sederhana untuk dipindai manual.

/// Cari token `\d+\.\d+(?:\.\d+)?` seperti `Matcher.find()`, kiri ke kanan.
fn version_tokens(input: &str) -> Vec<String> {
    let bytes = input.as_bytes();
    let mut found = Vec::new();
    let mut i = 0;
    while i < bytes.len() {
        if !bytes[i].is_ascii_digit() {
            i += 1;
            continue;
        }
        let start = i;
        while i < bytes.len() && bytes[i].is_ascii_digit() {
            i += 1;
        }
        if i >= bytes.len() || bytes[i] != b'.' {
            continue;
        }
        i += 1;
        let second_start = i;
        while i < bytes.len() && bytes[i].is_ascii_digit() {
            i += 1;
        }
        if i == second_start {
            continue;
        }
        // Bagian ketiga opsional; hanya dipakai bila ada digit setelah titik.
        if i < bytes.len() && bytes[i] == b'.' {
            let dot = i;
            let mut j = i + 1;
            let third_start = j;
            while j < bytes.len() && bytes[j].is_ascii_digit() {
                j += 1;
            }
            if j > third_start {
                i = j;
            } else {
                i = dot;
            }
        }
        found.push(input[start..i].to_string());
    }
    found
}

/// Versi Minecraft pertama yang bukanPrefiks loader (`0.x`).
pub fn detect_from_id(version_id: &str) -> Option<String> {
    version_tokens(version_id)
        .into_iter()
        .find(|token| !token.starts_with("0."))
}

fn leading_number(input: &str, prefix_len: usize) -> Option<(u32, usize)> {
    let bytes = input.as_bytes();
    let mut i = prefix_len;
    let start = i;
    while i < bytes.len() && bytes[i].is_ascii_digit() {
        i += 1;
    }
    if i == start {
        return None;
    }
    Some((input[start..i].parse::<u32>().ok()?, i))
}

/// Tri-state: Some(true) = legacy, Some(false) = modern, None = tidak diketahui.
pub fn is_legacy(game_version: &str) -> Option<bool> {
    if let Some(rest) = game_version.strip_prefix("1.") {
        if let Some((minor, _)) = leading_number(rest, 0) {
            return Some(minor <= 16);
        }
    }

    //Snapshot: dua digit, 'w', dua digit di awal string.
    let bytes = game_version.as_bytes();
    if bytes.len() >= 5
        && bytes[0].is_ascii_digit()
        && bytes[1].is_ascii_digit()
        && bytes[2] == b'w'
        && bytes[3].is_ascii_digit()
        && bytes[4].is_ascii_digit()
    {
        let year: u32 = game_version[0..2].parse().ok()?;
        let week: u32 = game_version[3..5].parse().ok()?;
        return Some(year < 20 || (year == 20 && week < 45));
    }

    // Label lama: [abc]<digit>, "rd-", atau "inf-".
    if bytes.len() >= 2 && matches!(bytes[0], b'a' | b'b' | b'c') && bytes[1].is_ascii_digit() {
        return Some(true);
    }
    if game_version.starts_with("rd-") || game_version.starts_with("inf-") {
        return Some(true);
    }
    None
}

pub fn op(kind: u8, input: &str) -> Option<Vec<u8>> {
    match kind {
        0 => Some(detect_from_id(input).map_or_else(Vec::new, |version| version.into_bytes())),
        1 => match is_legacy(input) {
            Some(true) => Some(b"1".to_vec()),
            Some(false) => Some(b"0".to_vec()),
            None => Some(Vec::new()),
        },
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn detect_plain_version() {
        assert_eq!(detect_from_id("1.21.4").as_deref(), Some("1.21.4"));
    }

    #[test]
    fn detect_skips_loader_version() {
        assert_eq!(
            detect_from_id("fabric-loader-0.20.1-26.3").as_deref(),
            Some("26.3")
        );
        assert_eq!(detect_from_id("forge-0.16.9-1.21.4").as_deref(), Some("1.21.4"));
    }

    #[test]
    fn detect_no_token() {
        assert_eq!(detect_from_id("custom"), None);
    }

    #[test]
    fn legacy_releases() {
        assert_eq!(is_legacy("1.16.5"), Some(true));
        assert_eq!(is_legacy("1.17"), Some(false));
        assert_eq!(is_legacy("1.21.4"), Some(false));
    }

    #[test]
    fn legacy_snapshots() {
        assert_eq!(is_legacy("20w45a"), Some(false));
        assert_eq!(is_legacy("20w44a"), Some(true));
        assert_eq!(is_legacy("21w01a"), Some(false));
        assert_eq!(is_legacy("19w46a"), Some(true));
    }

    #[test]
    fn legacy_old_labels_and_unknown() {
        assert_eq!(is_legacy("a1.0.1"), Some(true));
        assert_eq!(is_legacy("b1.8"), Some(true));
        assert_eq!(is_legacy("c0.2"), Some(true));
        assert_eq!(is_legacy("rd-132211"), Some(true));
        assert_eq!(is_legacy("inf-20100618"), Some(true));
        assert_eq!(is_legacy("release"), None);
    }

    #[test]
    fn wire_format() {
        assert_eq!(op(0, "fabric-loader-0.16.9-1.21.4").unwrap(), b"1.21.4");
        assert_eq!(op(1, "1.16.5").unwrap(), b"1");
        assert_eq!(op(1, "1.17").unwrap(), b"0");
        assert!(op(1, "unknown").unwrap().is_empty());
    }
}
