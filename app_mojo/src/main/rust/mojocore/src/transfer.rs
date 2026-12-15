use crate::sha::{hash_file, Kind};
use std::{
    ffi::c_void,
    fs::{self, OpenOptions},
    io::Write,
    path::Path,
};

// JNI runs synchronously on the downloader worker. offset >= 0 opens HTTP,
// -1 reads a chunk. A rejected range starts a new request from zero.
const READ: i64 = -1;
const NETWORK: i32 = -1;
const CANCEL: i32 = -2;
const RANGE: i32 = -3;
const DISK: i32 = -4;
const INVALID: i32 = -5;

fn transfer(
    part: &Path,
    target: &Path,
    size: i64,
    sha: Option<[u8; 20]>,
    mut exchange: impl FnMut(i64, &mut [u8]) -> i32,
) -> i32 {
    let mut buf = vec![0u8; 65536];
    let mut restart = false;
    let mut failure = NETWORK;
    'attempt: for _ in 0..6 {
        let n = part.metadata().map(|m| m.len() as i64).unwrap_or(0);
        let mut written = if !restart && n <= size { n } else { 0 };
        restart = false;
        if written == 0 || written != size {
            match exchange(written, &mut buf) {
                CANCEL => return CANCEL,
                RANGE => {
                    restart = true;
                    failure = NETWORK;
                    continue;
                }
                0 => (),
                _ => {
                    failure = NETWORK;
                    continue;
                }
            }
            let Ok(mut out) = OpenOptions::new()
                .create(true)
                .write(true)
                .append(written > 0)
                .truncate(written == 0)
                .open(part)
            else {
                return DISK;
            };
            loop {
                let count = exchange(READ, &mut buf);
                match count {
                    CANCEL => return CANCEL,
                    0 => break,
                    n if n > 0 && n as usize <= buf.len() => {
                        written += i64::from(n);
                        if size >= 0 && written > size {
                            restart = true;
                            failure = INVALID;
                            continue 'attempt;
                        }
                        if out.write_all(&buf[..n as usize]).is_err() {
                            return DISK;
                        }
                    }
                    _ => {
                        failure = NETWORK;
                        continue 'attempt;
                    }
                }
            }
        }
        if size >= 0 && written != size {
            failure = INVALID;
            continue;
        }
        if let Some(expected) = sha {
            match hash_file(Kind::Sha1, part) {
                Err(_) => return DISK,
                Ok(actual) if actual != expected => {
                    restart = true;
                    failure = INVALID;
                    continue;
                }
                _ => (),
            }
        }
        return if fs::rename(part, target).is_ok() {
            0
        } else {
            DISK
        };
    }
    failure
}

type Exchange = unsafe extern "C" fn(*mut c_void, i64, *mut u8, usize) -> i32;

#[no_mangle]
pub unsafe extern "C" fn mojo_transfer(
    data: *const u8,
    len: usize,
    size: i64,
    ctx: *mut c_void,
    exchange: Exchange,
) -> i32 {
    let Ok(input) = std::str::from_utf8(std::slice::from_raw_parts(data, len)) else {
        return INVALID;
    };
    let mut fields = input.split('\0');
    let (Some(part), Some(target), Some(hash), None) =
        (fields.next(), fields.next(), fields.next(), fields.next())
    else {
        return INVALID;
    };
    let sha = if hash.is_empty() {
        None
    } else {
        let Some(digest) = hash
            .as_bytes()
            .try_into()
            .ok()
            .and_then(crate::download::decode_sha1)
        else {
            return INVALID;
        };
        Some(digest)
    };
    transfer(
        Path::new(part),
        Path::new(target),
        size,
        sha,
        |offset, buf| exchange(ctx, offset, buf.as_mut_ptr(), buf.len()),
    )
}

#[test]
fn resume_retry_and_commit() {
    let dir = std::env::temp_dir().join(format!("transfer-{}", std::process::id()));
    fs::create_dir(&dir).unwrap();
    let part = dir.join("cache.part");
    let target = dir.join("destination");
    fs::write(&target, b"old").unwrap();
    fs::write(&part, b"xxx").unwrap();
    let sha = crate::download::decode_sha1(b"a9993e364706816aba3e25717850c26c9cd0d89d");
    assert_eq!(transfer(&part, &target, 3, sha, |_, _| CANCEL), CANCEL);
    assert_eq!(fs::read(&target).unwrap(), b"old");
    let mut events = [
        (0, 0),
        (READ, 1),
        (READ, NETWORK),
        (1, RANGE),
        (0, 0),
        (READ, 3),
        (READ, 0),
    ]
    .into_iter();
    assert_eq!(
        transfer(&part, &target, 3, sha, |offset, buf| {
            let (expected, result) = events.next().unwrap();
            assert_eq!(offset, expected);
            buf[..3].copy_from_slice(b"abc");
            result
        }),
        0
    );
    assert_eq!(fs::read(&target).unwrap(), b"abc");
    assert!(!part.exists());
    fs::remove_dir_all(dir).unwrap();
}
