use crate::sha::{hash_bytes, Kind};

// Nama berkas .part harus cocok dengan Base64.URL_SAFE | NO_PADDING | NO_WRAP.
fn long_hash(input: &[u8]) -> [u8; 27] {
    const ALPHABET: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    let digest = hash_bytes(Kind::Sha1, input);
    let mut out = [0; 27];
    for (src, dst) in digest.chunks(3).zip(out.chunks_mut(4)) {
        let bits = u32::from_be_bytes([0, src[0], src[1], src.get(2).copied().unwrap_or(0)]);
        for (i, byte) in dst.iter_mut().enumerate() {
            *byte = ALPHABET[((bits >> (18 - i * 6)) & 63) as usize];
        }
    }
    out
}

/// `input` berisi len byte UTF-8, `out` menampung 27 byte ASCII dan NUL.
#[no_mangle]
pub unsafe extern "C" fn mojo_long_hash(input: *const u8, len: usize, out: *mut u8) {
    let key = long_hash(std::slice::from_raw_parts(input, len));
    std::ptr::copy_nonoverlapping(key.as_ptr(), out, key.len());
    *out.add(key.len()) = 0;
}

pub(crate) fn decode_sha1(hex: &[u8; 40]) -> Option<[u8; 20]> {
    let mut digest = [0; 20];
    for (byte, pair) in digest.iter_mut().zip(hex.chunks_exact(2)) {
        let high = (pair[0] as char).to_digit(16)?;
        let low = (pair[1] as char).to_digit(16)?;
        *byte = ((high << 4) | low) as u8;
    }
    Some(digest)
}

/// `hex` berisi 40 byte. -1 meminta Java menangani format lain atau galat baca.
#[no_mangle]
pub unsafe extern "C" fn mojo_verify_sha1(path: *const u8, len: usize, hex: *const [u8; 40]) -> i32 {
    let Some(expected) = decode_sha1(&*hex) else {
        return -1;
    };
    let mut actual = [0; 32];
    if crate::mojo_hash_file(path, len, 0, actual.as_mut_ptr()) != 20 {
        return -1;
    }
    i32::from(actual[..20] == expected)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn compatible_part_names() {
        assert_eq!(&long_hash(b""), b"2jmj7l5rSw0yVb_vlWAYkK_YBwk");
        assert_eq!(&long_hash(b"abc"), b"qZk-NkcGgWq6PiVxeFDCbJzQ2J0");
        assert_eq!(&long_hash(&[b'a'; 120]), b"80wUiDhTRqVXCboFbd0IKA3UxtY");
        assert_eq!(&long_hash("unduhan/🎵.jar".as_bytes()), b"kfdFgI3Hy-Q8bVTeCRM05_Le-hs");
    }

    #[test]
    fn verify_download() {
        use std::os::unix::ffi::OsStrExt;
        let file = std::env::temp_dir().join(format!("mojo-{}.part", std::process::id()));
        let path = file.as_os_str().as_bytes();
        let verify = |hash: &[u8; 40]| unsafe {
            mojo_verify_sha1(path.as_ptr(), path.len(), hash)
        };
        let expected = b"a9993E364706816ABA3e25717850c26c9cd0d89d";
        std::fs::write(&file, b"abc").unwrap();
        assert_eq!(verify(expected), 1);
        assert_eq!(verify(&[b'x'; 40]), -1);
        std::fs::write(&file, b"abd").unwrap();
        assert_eq!(verify(expected), 0);
        std::fs::remove_file(&file).unwrap();
        assert_eq!(verify(expected), -1);
    }
}
