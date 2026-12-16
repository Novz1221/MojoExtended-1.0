//! Decode bundel signature dari `SignatureCheckUtil.java`.
//! Verifikasi RSA tetap di Java (butuh `java.security.Signature`).

const RSA4096_BYTES: usize = 512;

/// `String.split(delim)` dari Java: buang trailing empty fields.
fn java_split<'a>(input: &'a str, delim: char) -> Vec<&'a str> {
    let mut parts: Vec<&str> = input.split(delim).collect();
    while parts.last() == Some(&"") {
        parts.pop();
    }
    parts
}

fn decode_base64(input: &str) -> Option<Vec<u8>> {
    let mut out = Vec::with_capacity(input.len() * 3 / 4);
    let mut accum: u32 = 0;
    let mut bits: u32 = 0;
    let mut padded = false;
    for byte in input.bytes() {
        let value = match byte {
            b'A'..=b'Z' => byte - b'A',
            b'a'..=b'z' => byte - b'a' + 26,
            b'0'..=b'9' => byte - b'0' + 52,
            b'+' => 62,
            b'/' => 63,
            b'=' => {
                padded = true;
                continue;
            }
            b'\r' | b'\n' | b' ' | b'\t' => continue,
            _ => return None,
        };
        if padded {
            return None;
        }
        accum = (accum << 6) | u32::from(value);
        bits += 6;
        if bits >= 8 {
            bits -= 8;
            out.push((accum >> bits) as u8);
        }
    }
    Some(out)
}

fn hex(bytes: &[u8]) -> String {
    const DIGITS: &[u8; 16] = b"0123456789abcdef";
    let mut out = String::with_capacity(bytes.len() * 2);
    for &byte in bytes {
        out.push(char::from(DIGITS[(byte >> 4) as usize]));
        out.push(char::from(DIGITS[(byte & 0x0f) as usize]));
    }
    out
}

/// Baris `fileName:base64`, satu pasangan per baris. Hasil: `name\0hex\0...`.
pub fn decode_bundle(bundle: &str) -> Vec<u8> {
    let mut out = Vec::new();
    for line in java_split(bundle, '\n') {
        let parts = java_split(line, ':');
        if parts.len() != 2 {
            continue;
        }
        let Some(bytes) = decode_base64(parts[1]) else {
            continue;
        };
        if bytes.len() != RSA4096_BYTES {
            continue;
        }
        out.extend_from_slice(parts[0].as_bytes());
        out.push(0);
        out.extend_from_slice(hex(&bytes).as_bytes());
        out.push(0);
    }
    out
}

pub fn op(kind: u8, input: &str) -> Option<Vec<u8>> {
    match kind {
        0 => {
            let bytes = decode_base64(input)?;
            if bytes.len() != RSA4096_BYTES {
                Some(Vec::new())
            } else {
                Some(bytes)
            }
        }
        1 => Some(decode_bundle(input)),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn valid_base64() -> String {
        // 512 byte 0xAB, di-encode manual: 3 byte -> 4 char.
        let mut out = String::new();
        for i in 0..RSA4096_BYTES {
            if i % 3 == 0 {
                let b0 = 0xABu8;
                let b1: u8 = if i + 1 < RSA4096_BYTES { 0xAB } else { 0 };
                let b2: u8 = if i + 2 < RSA4096_BYTES { 0xAB } else { 0 };
                let n = (u32::from(b0) << 16) | (u32::from(b1) << 8) | u32::from(b2);
                const A: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
                out.push(char::from(A[((n >> 18) & 63) as usize]));
                out.push(char::from(A[((n >> 12) & 63) as usize]));
                out.push(char::from(A[((n >> 6) & 63) as usize]));
                out.push(char::from(A[(n & 63) as usize]));
            }
        }
        // 512 = 170*3 + 2, jadi char ke-4 grup terakhir jadi satu '=' padding.
        out.pop();
        out.push('=');
        out
    }

    #[test]
    fn decode_exact_512() {
        let encoded = valid_base64();
        let decoded = decode_base64(&encoded).unwrap();
        assert_eq!(decoded.len(), 512);
        assert!(decoded.iter().all(|&b| b == 0xAB));
    }

    #[test]
    fn reject_wrong_length_and_invalid_chars() {
        assert!(decode_base64("YWJj").is_some()); // 3 byte, bukan 512
        assert_eq!(op(0, "YWJj").unwrap(), Vec::<u8>::new());
        assert!(decode_base64("!!!").is_none());
    }

    #[test]
    fn bundle_skips_malformed_lines() {
        let good = valid_base64();
        let bundle = format!("a.tar.xz:{}\nmalformed\nb.tar.xz:{}\nc.tar.xz:YWJj\n", good, good);
        let decoded = decode_bundle(&bundle);
        // split() Rust menyimpan field trailing kosong (Java membuangnya).
        let fields: Vec<&str> = std::str::from_utf8(&decoded).unwrap().split('\0').collect();
        assert_eq!(fields.len(), 5);
        assert_eq!(fields[0], "a.tar.xz");
        assert_eq!(fields[2], "b.tar.xz");
        assert_eq!(fields[1].len(), 1024);
    }

    #[test]
    fn java_split_drops_trailing_empty() {
        assert_eq!(java_split("a:b:", ':'), vec!["a", "b"]);
        assert_eq!(java_split("a\n", '\n'), vec!["a"]);
    }
}
