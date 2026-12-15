//! Ekstraksi zip: baca central directory, inflate streaming, cek CRC, tulis paralel.
//! Menolak path berbahaya (zip-slip). Format yang tidak didukung (ZIP64, terenkripsi, metode selain
//! stored/deflate, nama bukan UTF-8) dikembalikan sebagai `Unsupported` supaya pemanggil memakai jalur lama.
use crate::inflate::{inflate, Out};
use std::fs::File;
use std::io::{BufWriter, Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Mutex;

#[derive(Debug, PartialEq)]
pub enum Fail {
    Unsupported(String),
    Error(String),
}

struct Entry {
    name: String,
    method: u16,
    crc: u32,
    csize: u64,
    usize_: u64,
    offset: u64,
}

fn u16le(b: &[u8], o: usize) -> Option<u16> {
    Some(u16::from_le_bytes(b.get(o..o + 2)?.try_into().ok()?))
}
fn u32le(b: &[u8], o: usize) -> Option<u32> {
    Some(u32::from_le_bytes(b.get(o..o + 4)?.try_into().ok()?))
}

fn crc_table() -> &'static [u32; 256] {
    static T: std::sync::OnceLock<[u32; 256]> = std::sync::OnceLock::new();
    T.get_or_init(|| {
        let mut t = [0u32; 256];
        for i in 0..256u32 {
            let mut c = i;
            for _ in 0..8 {
                c = if c & 1 != 0 { 0xEDB88320 ^ (c >> 1) } else { c >> 1 };
            }
            t[i as usize] = c;
        }
        t
    })
}

pub fn crc32_update(mut crc: u32, data: &[u8]) -> u32 {
    let t = crc_table();
    crc = !crc;
    for &b in data {
        crc = t[((crc ^ b as u32) & 0xff) as usize] ^ (crc >> 8);
    }
    !crc
}

fn read_entries(f: &mut File) -> Result<Vec<Entry>, Fail> {
    let io = |e: std::io::Error| Fail::Error(e.to_string());
    let len = f.metadata().map_err(io)?.len();
    let tail_len = len.min(65557);
    f.seek(SeekFrom::Start(len - tail_len)).map_err(io)?;
    let mut tail = vec![0u8; tail_len as usize];
    f.read_exact(&mut tail).map_err(io)?;
    let eocd = (0..tail.len().saturating_sub(21))
        .rev()
        .find(|&i| &tail[i..i + 4] == b"PK\x05\x06")
        .ok_or_else(|| Fail::Error("bukan file zip (EOCD tidak ditemukan)".into()))?;
    let total = u16le(&tail, eocd + 10).unwrap_or(0) as usize;
    let cd_size = u32le(&tail, eocd + 12).unwrap_or(0);
    let cd_off = u32le(&tail, eocd + 16).unwrap_or(0);
    if total == 0xFFFF || cd_size == 0xFFFF_FFFF || cd_off == 0xFFFF_FFFF {
        return Err(Fail::Unsupported("ZIP64".into()));
    }
    if cd_off as u64 + cd_size as u64 > len {
        return Err(Fail::Error("central directory rusak".into()));
    }
    f.seek(SeekFrom::Start(cd_off as u64)).map_err(io)?;
    let mut cd = vec![0u8; cd_size as usize];
    f.read_exact(&mut cd).map_err(io)?;
    let mut out = Vec::with_capacity(total);
    let mut p = 0usize;
    for _ in 0..total {
        if cd.get(p..p + 4) != Some(b"PK\x01\x02") {
            return Err(Fail::Error("entri central directory rusak".into()));
        }
        let flags = u16le(&cd, p + 8).ok_or_else(|| Fail::Error("rusak".into()))?;
        let method = u16le(&cd, p + 10).unwrap_or(0);
        let crc = u32le(&cd, p + 16).unwrap_or(0);
        let csize = u32le(&cd, p + 20).unwrap_or(0);
        let usize_ = u32le(&cd, p + 24).unwrap_or(0);
        let nlen = u16le(&cd, p + 28).unwrap_or(0) as usize;
        let elen = u16le(&cd, p + 30).unwrap_or(0) as usize;
        let clen = u16le(&cd, p + 32).unwrap_or(0) as usize;
        let offset = u32le(&cd, p + 42).unwrap_or(0);
        if csize == 0xFFFF_FFFF || usize_ == 0xFFFF_FFFF || offset == 0xFFFF_FFFF {
            return Err(Fail::Unsupported("ZIP64".into()));
        }
        if flags & 1 != 0 {
            return Err(Fail::Unsupported("terenkripsi".into()));
        }
        let name_bytes = cd.get(p + 46..p + 46 + nlen).ok_or_else(|| Fail::Error("rusak".into()))?;
        let name = std::str::from_utf8(name_bytes)
            .map_err(|_| Fail::Unsupported("nama bukan UTF-8".into()))?
            .to_string();
        out.push(Entry { name, method, crc, csize: csize as u64, usize_: usize_ as u64, offset: offset as u64 });
        p += 46 + nlen + elen + clen;
    }
    Ok(out)
}

/// Gabungkan `rel` ke `dest`; tolak ".." dan komponen aneh. Komponen kosong dan "." dilewati
/// (sama dengan perilaku `new File(dest, name)` untuk "/abs" dan "./x").
fn safe_join(dest: &Path, rel: &str) -> Result<PathBuf, Fail> {
    let mut p = dest.to_path_buf();
    for c in rel.split('/') {
        if c.is_empty() || c == "." {
            continue;
        }
        if c == ".." || c.contains('\0') {
            return Err(Fail::Error(format!("path berbahaya di dalam zip: {}", rel)));
        }
        p.push(c);
    }
    Ok(p)
}

fn extract_one(zip: &Path, e: &Entry, target: &Path) -> Result<(), Fail> {
    let io = |e: std::io::Error| Fail::Error(format!("{}: {}", target.display(), e));
    if let Some(parent) = target.parent() {
        std::fs::create_dir_all(parent).map_err(io)?;
    }
    let mut zf = File::open(zip).map_err(io)?;
    // header lokal: panjang nama + extra bisa beda dari central directory
    zf.seek(SeekFrom::Start(e.offset)).map_err(io)?;
    let mut lh = [0u8; 30];
    zf.read_exact(&mut lh).map_err(io)?;
    if &lh[..4] != b"PK\x03\x04" {
        return Err(Fail::Error(format!("header lokal rusak: {}", e.name)));
    }
    let data_off = e.offset + 30 + u16le(&lh, 26).unwrap_or(0) as u64 + u16le(&lh, 28).unwrap_or(0) as u64;
    zf.seek(SeekFrom::Start(data_off)).map_err(io)?;
    let src = zf.take(e.csize);

    let file = File::create(target).map_err(io)?;
    let mut w = BufWriter::with_capacity(128 * 1024, file);
    let mut crc = 0u32;
    let mut write_err: Option<std::io::Error> = None;
    let total;
    {
        let mut sink = |c: &[u8]| {
            crc = crc32_update(crc, c);
            match w.write_all(c) {
                Ok(()) => true,
                Err(e) => {
                    write_err = Some(e);
                    false
                }
            }
        };
        let mut out = Out::new(&mut sink, e.usize_);
        match e.method {
            0 => {
                let mut src = src;
                let mut buf = vec![0u8; 64 * 1024];
                loop {
                    let n = src.read(&mut buf).map_err(io)?;
                    if n == 0 {
                        break;
                    }
                    if !(out_sink_write(&mut out, &buf[..n])) {
                        break;
                    }
                }
                let _ = out.flush();
            }
            8 => {
                if inflate(src, &mut out).is_none() {
                    drop(out);
                    if let Some(e) = write_err {
                        return Err(io(e));
                    }
                    return Err(Fail::Error(format!("data zip rusak: {}", e.name)));
                }
            }
            m => return Err(Fail::Unsupported(format!("metode kompresi {}", m))),
        }
        total = out.total;
    }
    if let Some(e) = write_err {
        return Err(io(e));
    }
    w.flush().map_err(io)?;
    if total != e.usize_ {
        return Err(Fail::Error(format!("ukuran tidak cocok: {}", e.name)));
    }
    if crc != e.crc {
        return Err(Fail::Error(format!("CRC tidak cocok: {}", e.name)));
    }
    Ok(())
}

// Tulis blok stored lewat Out (jendela tidak dipakai untuk stored, tapi push menjaga batas + total).
fn out_sink_write(out: &mut Out, data: &[u8]) -> bool {
    out.write_stored(data)
}

/// Baca satu entri kecil ke memori. Dipakai pembaca metadata mod/pack.
pub fn read_entry(zip: &Path, wanted: &str) -> Result<Option<Vec<u8>>, Fail> {
    let mut f = File::open(zip).map_err(|e| Fail::Error(format!("{}: {}", zip.display(), e)))?;
    let entries = read_entries(&mut f)?;
    let wanted = wanted.trim_start_matches('/').replace('\\', "/");
    let Some(e) = entries.iter().find(|e| e.name.trim_start_matches('/') == wanted) else {
        return Ok(None);
    };
    if e.usize_ > 4 * 1024 * 1024 {
        return Err(Fail::Error("entri zip terlalu besar".into()));
    }
    f.seek(SeekFrom::Start(e.offset)).map_err(|e| Fail::Error(e.to_string()))?;
    let mut lh = [0u8; 30];
    f.read_exact(&mut lh).map_err(|e| Fail::Error(e.to_string()))?;
    if &lh[..4] != b"PK\x03\x04" {
        return Err(Fail::Error(format!("header lokal rusak: {}", e.name)));
    }
    let data_off = e.offset + 30 + u16le(&lh, 26).unwrap_or(0) as u64 + u16le(&lh, 28).unwrap_or(0) as u64;
    f.seek(SeekFrom::Start(data_off)).map_err(|e| Fail::Error(e.to_string()))?;
    let src = f.take(e.csize);

    let mut out = Vec::with_capacity(e.usize_ as usize);
    let total;
    {
        let mut sink = |c: &[u8]| {
            out.extend_from_slice(c);
            true
        };
        let mut o = Out::new(&mut sink, e.usize_);
        match e.method {
            0 => {
                let mut src = src;
                let mut buf = [0u8; 64 * 1024];
                loop {
                    let n = src.read(&mut buf).map_err(|e| Fail::Error(e.to_string()))?;
                    if n == 0 || !o.write_stored(&buf[..n]) { break; }
                }
                let _ = o.flush();
            }
            8 => {
                if inflate(src, &mut o).is_none() {
                    return Err(Fail::Error(format!("data zip rusak: {}", e.name)));
                }
            }
            m => return Err(Fail::Unsupported(format!("metode kompresi {}", m))),
        }
        total = o.total;
    }
    if total != e.usize_ {
        return Err(Fail::Error(format!("ukuran tidak cocok: {}", e.name)));
    }
    if crc32_update(0, &out) != e.crc {
        return Err(Fail::Error(format!("CRC tidak cocok: {}", e.name)));
    }
    Ok(Some(out))
}

/// Ekstrak semua entri file yang namanya diawali `prefix` ke `dest` (awalan dibuang).
pub fn extract(zip: &Path, prefix: &str, dest: &Path) -> Result<usize, Fail> {
    let mut f = File::open(zip).map_err(|e| Fail::Error(format!("{}: {}", zip.display(), e)))?;
    let entries = read_entries(&mut f)?;
    drop(f);
    let mut jobs: Vec<(usize, PathBuf)> = Vec::new();
    for (i, e) in entries.iter().enumerate() {
        if !e.name.starts_with(prefix) || e.name.ends_with('/') {
            continue;
        }
        jobs.push((i, safe_join(dest, &e.name[prefix.len()..])?));
    }
    let next = AtomicUsize::new(0);
    let failure: Mutex<Option<Fail>> = Mutex::new(None);
    let workers = std::thread::available_parallelism().map(|n| n.get()).unwrap_or(2).clamp(1, 4).min(jobs.len().max(1));
    std::thread::scope(|s| {
        for _ in 0..workers {
            s.spawn(|| loop {
                if failure.lock().map(|f| f.is_some()).unwrap_or(true) {
                    return;
                }
                let k = next.fetch_add(1, Ordering::Relaxed);
                let Some((i, target)) = jobs.get(k) else { return };
                if let Err(e) = extract_one(zip, &entries[*i], target) {
                    if let Ok(mut f) = failure.lock() {
                        // Unsupported menang atas Error biasa supaya pemanggil jatuh ke jalur lama bila memungkinkan
                        if f.is_none() {
                            *f = Some(e);
                        }
                    }
                    return;
                }
            });
        }
    });
    match failure.into_inner().ok().flatten() {
        Some(e) => Err(e),
        None => Ok(jobs.len()),
    }
}
