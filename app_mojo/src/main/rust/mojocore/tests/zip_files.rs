// Uji ekstraksi zip dengan arsip buatan Python di /tmp/ziptest (dilewati kalau tidak ada).
use std::fs;
use std::path::{Path, PathBuf};

fn walk(dir: &Path, base: &Path, out: &mut Vec<(String, Vec<u8>)>) {
    for e in fs::read_dir(dir).unwrap() {
        let p = e.unwrap().path();
        if p.is_dir() {
            walk(&p, base, out);
        } else {
            out.push((p.strip_prefix(base).unwrap().to_string_lossy().into_owned(), fs::read(&p).unwrap()));
        }
    }
}
fn tree(d: &Path) -> Vec<(String, Vec<u8>)> {
    let mut v = Vec::new();
    walk(d, d, &mut v);
    v.sort();
    v
}
fn tmp(name: &str) -> PathBuf {
    let p = PathBuf::from(format!("/tmp/ziptest/out_{name}"));
    let _ = fs::remove_dir_all(&p);
    fs::create_dir_all(&p).unwrap();
    p
}

#[test]
fn zip_cases() {
    if !Path::new("/tmp/ziptest/good.zip").exists() {
        return;
    }
    // 1. normal, awalan overrides/
    let d = tmp("good");
    let n = mojocore::zip_extract(Path::new("/tmp/ziptest/good.zip"), "overrides/", &d).unwrap();
    assert_eq!(n, 7);
    assert_eq!(tree(&d), tree(Path::new("/tmp/ziptest/expected")));
    // 2. awalan kosong: semua file
    let d = tmp("all");
    assert_eq!(mojocore::zip_extract(Path::new("/tmp/ziptest/good.zip"), "", &d).unwrap(), 10);
    assert!(d.join("modrinth.index.json").exists() && d.join("other/skip.txt").exists());
    // 3. zip-slip ditolak dan tidak menulis di luar tujuan
    let d = tmp("slip");
    let r = mojocore::zip_extract(Path::new("/tmp/ziptest/slip.zip"), "overrides/", &d);
    assert!(matches!(r, Err((_, false))), "{r:?}");
    assert!(!Path::new("/tmp/ziptest/evil.txt").exists() && !Path::new("/tmp/evil.txt").exists());
    // 4. metode tidak didukung -> Unsupported (pemanggil pakai jalur Java)
    let r = mojocore::zip_extract(Path::new("/tmp/ziptest/bz.zip"), "overrides/", &tmp("bz"));
    assert!(matches!(r, Err((_, true))), "{r:?}");
    // 5. CRC rusak -> error
    let r = mojocore::zip_extract(Path::new("/tmp/ziptest/crcbad.zip"), "overrides/", &tmp("crc"));
    assert!(matches!(r, Err((ref m, false)) if m.contains("CRC")), "{r:?}");
    // 6. bukan zip / tidak ada
    assert!(matches!(mojocore::zip_extract(Path::new("/tmp/ziptest/expected/options.txt"), "", &tmp("nz")), Err((_, false))));
    assert!(matches!(mojocore::zip_extract(Path::new("/tmp/ziptest/none.zip"), "", &tmp("nf")), Err((_, false))));
}
