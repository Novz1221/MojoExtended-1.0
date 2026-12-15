use crate::sha::{hash_file, Kind};
use std::{
    collections::HashSet,
    fs, io,
    path::{Component, Path},
};

fn mod_state(name: &str) -> Option<bool> {
    if name.starts_with('.') || name.contains('/') {
        return None;
    }
    let lower = name.to_ascii_lowercase();
    if lower.ends_with(".jar") {
        Some(true)
    } else if lower.ends_with(".jar.disabled") {
        Some(false)
    } else {
        None
    }
}

fn mods(dir: &Path) -> Option<Vec<u8>> {
    let mut entries = Vec::new();
    for file in fs::read_dir(dir).ok()? {
        let file = file.ok()?;
        let name = file.file_name().into_string().ok()?;
        if let Some(active) = mod_state(&name) {
            if file.path().is_file() {
                let base = if active {
                    &name
                } else {
                    &name[..name.len() - 9]
                };
                entries.push((base.to_lowercase(), active, name));
            }
        }
    }
    entries.sort_unstable();
    let mut out = Vec::new();
    for (_, active, name) in entries {
        out.push(if active { b'1' } else { b'0' });
        out.extend_from_slice(name.as_bytes());
        out.push(0);
    }
    Some(out)
}

fn toggle(path: &Path) -> io::Result<()> {
    let name = path.file_name().and_then(|s| s.to_str()).unwrap_or("");
    let target = match mod_state(name) {
        Some(true) => path.with_file_name(format!("{name}.disabled")),
        Some(false) => path.with_file_name(&name[..name.len() - 9]),
        None => return Err(io::ErrorKind::InvalidInput.into()),
    };
    if !path.is_file() {
        return Err(io::ErrorKind::NotFound.into());
    }
    match target.symlink_metadata() {
        Err(e) if e.kind() == io::ErrorKind::NotFound => fs::rename(path, target),
        Err(e) => Err(e),
        Ok(_) => Err(io::ErrorKind::AlreadyExists.into()),
    }
}

// One batch per index. NUL separates the UTF-8 fields; names can contain tabs and newlines.
// Emit only pending objects as (relative path, remote path, size) triples.
fn assets(input: &str) -> Option<Vec<u8>> {
    let mut fields = input.split_terminator('\0');
    let base = Path::new(fields.next()?);
    let hashed = fields.next()? == "1";
    let mode = fields.next()?;
    let mut seen = HashSet::new();
    let mut pending = Vec::new();
    while let Some(hash) = fields.next() {
        let size = fields.next()?;
        let name = fields.next()?;
        let expected = crate::download::decode_sha1(hash.as_bytes().try_into().ok()?)?;
        let length = size.parse::<u64>().ok()?;
        if hashed && !seen.insert(hash) {
            continue;
        }
        let remote = format!("{}/{hash}", &hash[..2]);
        let relative = if hashed { remote.as_str() } else { name };
        if relative.is_empty()
            || !Path::new(relative)
                .components()
                .all(|c| matches!(c, Component::Normal(_)))
        {
            return None;
        }
        let path = base.join(relative);
        let valid = path.metadata().is_ok_and(|m| {
            m.is_file()
                && (mode == "exists"
                    || (m.len() == length
                        && (mode == "size"
                            || hash_file(Kind::Sha1, &path).is_ok_and(|h| h == expected))))
        });
        if !valid {
            pending.push((relative.to_owned(), remote, size));
        }
    }
    let mut dirs = HashSet::new();
    let mut result = Vec::new();
    for (relative, remote, size) in &pending {
        let parent = Path::new(relative).parent()?;
        if dirs.insert(parent) {
            fs::create_dir_all(base.join(parent)).ok()?;
        }
        for field in [relative.as_str(), remote.as_str(), *size] {
            result.extend_from_slice(field.as_bytes());
            result.push(0);
        }
    }
    Some(result)
}

#[no_mangle]
pub unsafe extern "C" fn mojo_catalog(
    op: i32,
    data: *const u8,
    len: usize,
    out_len: *mut usize,
) -> *mut u8 {
    let input = std::str::from_utf8(std::slice::from_raw_parts(data, len)).ok();
    let result = input.and_then(|s| match op {
        0 => mods(Path::new(s)),
        1 => Some(vec![match toggle(Path::new(s)) {
            Ok(()) => 0,
            Err(e) if e.kind() == io::ErrorKind::AlreadyExists => 1,
            Err(_) => 2,
        }]),
        2 => assets(s),
        _ => None,
    });
    let Some(bytes) = result else {
        return std::ptr::null_mut();
    };
    *out_len = bytes.len();
    Box::into_raw(bytes.into_boxed_slice()) as *mut u8
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn mod_lifecycle() {
        let dir = std::env::temp_dir().join(format!("mods-{}", std::process::id()));
        fs::create_dir(&dir).unwrap();
        for name in [".hidden.jar", "β.jar", "A.JAR.DISABLED", "other.zip"] {
            fs::write(dir.join(name), b"jar").unwrap();
        }
        assert_eq!(mods(&dir).unwrap(), "0A.JAR.DISABLED\01β.jar\0".as_bytes());
        toggle(&dir.join("A.JAR.DISABLED")).unwrap();
        assert!(dir.join("A.JAR").exists());
        fs::write(dir.join("A.JAR.disabled"), b"other").unwrap();
        assert_eq!(
            toggle(&dir.join("A.JAR")).unwrap_err().kind(),
            io::ErrorKind::AlreadyExists
        );
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn index_modes_and_aliases() {
        let dir = std::env::temp_dir().join(format!("index-{}", std::process::id()));
        let hash = "a9993e364706816aba3e25717850c26c9cd0d89d";
        let remote = format!("a9/{hash}");
        let input = |hashed, mode| {
            format!(
                "{}\0{hashed}\0{mode}\0{hash}\x003\0one\0{hash}\x003\0two\0",
                dir.display()
            )
        };
        let pending = format!("{remote}\0{remote}\x003\0");
        assert_eq!(assets(&input(1, "sha1")).unwrap(), pending.as_bytes());
        fs::write(dir.join(&remote), b"bad").unwrap();
        assert!(assets(&input(1, "size")).unwrap().is_empty());
        assert_eq!(assets(&input(1, "sha1")).unwrap(), pending.as_bytes());
        fs::write(dir.join(&remote), b"abc").unwrap();
        assert!(assets(&input(1, "sha1")).unwrap().is_empty());
        assert_eq!(
            assets(&input(0, "sha1")).unwrap(),
            format!("one\0{remote}\x003\0two\0{remote}\x003\0").as_bytes()
        );
        assert!(assets(&input(0, "sha1").replace("one", "../one")).is_none());
        fs::remove_dir_all(dir).unwrap();
    }
}
